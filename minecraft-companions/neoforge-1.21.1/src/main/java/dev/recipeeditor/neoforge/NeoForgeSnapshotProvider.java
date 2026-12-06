package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.CompanionIdentity;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.companionserver.SnapshotProvider;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;

import java.time.Instant;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Converts only bounded batches of live Minecraft objects on the integrated or dedicated server thread.
 */
final class NeoForgeSnapshotProvider implements SnapshotProvider {
  // Leave time to encode and transfer the registry dataset before the 300-second request deadline.
  private static final long VIEWER_DEADLINE_NANOS = TimeUnit.SECONDS.toNanos(270);
  private volatile MinecraftServer server;
  private volatile long generation;
  private volatile String build = "UNKNOWN";
  private Job active;

  @Override
  public boolean ready() {
    return server != null;
  }

  @Override
  public long generation() {
    return generation;
  }

  @Override
  public List<String> datasetCapabilities() {
    final var ids = new ArrayList<>(List.of("snapshot-v1", "registries-v1", "recipes-v1", "recipe-types-v1", "tags-v1", "recipe-validation-v1"));
    if (!ClientRuntimeBridge.viewerSources().isEmpty()) ids.add(RecipeViewSlots.CAPABILITY);
    return List.copyOf(ids);
  }

  @Override
  public CompletableFuture<String> validateRecipe(final long expectedGeneration, final String id, final com.google.gson.JsonObject recipe) {
    final var current = server;
    if (current == null) return CompletableFuture.completedFuture("Open a world before validating recipes");
    final var result = new CompletableFuture<String>();
    current.execute(() -> {
      if (result.isDone()) return;
      if (current != server || expectedGeneration != generation) {
        result.complete("World or datapacks changed; collect a new runtime snapshot");
        return;
      }
      try {
        final var ops = net.minecraft.resources.RegistryOps.create(com.mojang.serialization.JsonOps.INSTANCE,
            current.registryAccess());
        final var decoded = net.minecraft.world.item.crafting.Recipe.CODEC.parse(ops, recipe);
        result.complete(decoded.error().map(error -> error.message()).orElse(""));
      } catch (RuntimeException | LinkageError failed) {
        result.complete("Game serializer failed: " + failed.getClass().getSimpleName());
      }
    });
    return result;
  }

  void start(final MinecraftServer value) {
    server = value;
    invalidate();
  }

  void stop() {
    server = null;
    invalidate();
  }

  void invalidate() {
    generation++;
    if (active != null) {
      active.result.completeExceptionally(new IllegalStateException("World or datapacks changed during collection"));
      active = null;
    }
  }

  @Override
  public Map<String, String> connectionMetadata() {
    final boolean client = FMLEnvironment.dist.isClient();
    return Map.of("minecraftVersion", "1.21.1", "loader", "NEOFORGE", "loaderVersion", loaderVersion(),
        "javaVersion", System.getProperty("java.version"), "sourceInstance", gameDirectory(),
        "physicalDistribution", client ? "CLIENT" : "DEDICATED_SERVER",
        "sessionType", client ? ready() ? "INTEGRATED_SERVER" : "CLIENT_WITHOUT_LOCAL_WORLD" : "DEDICATED_SERVER",
        "gitRevision", CompanionIdentity.gitRevision(), "companionBuild", build,
        "recipeViewSources", String.join(",", ClientRuntimeBridge.viewerSources()));
  }

  void resolveBuildIdentity() {
    try {
      final var archive = ModList.get().getModFileById("mre_companion").getFile().getFilePath();
      final var digest = MessageDigest.getInstance("SHA-256");
      try (var stream = new DigestInputStream(Files.newInputStream(archive), digest)) {
        stream.transferTo(java.io.OutputStream.nullOutputStream());
      }
      build = HexFormat.of().formatHex(digest.digest());
    } catch (Exception unavailable) {
      com.mojang.logging.LogUtils.getLogger().debug("Packaged Companion SHA-256 unavailable", unavailable);
    }
  }

  @Override
  public CompletableFuture<RuntimeData.Snapshot> capture(final String session, final BooleanSupplier cancelled,
                                                         final Consumer<String> progress) {
    final var current = server;
    if (current == null)
      return CompletableFuture.failedFuture(new IllegalStateException("Open a local world or start a dedicated server"));
    final long expected = generation;
    final long viewerDeadline = System.nanoTime() + VIEWER_DEADLINE_NANOS;
    final var result = new CompletableFuture<RuntimeData.Snapshot>();
    progress.accept("Collecting localized registry presentation");
    ClientRuntimeBridge.names().whenComplete((names, error) -> current.execute(() -> {
      try {
        if (cancelled.getAsBoolean()) throw new CancellationException();
        if (current != server || expected != generation) throw new IllegalStateException("Runtime changed");
        if (active != null) throw new IllegalStateException("Collection already active");
        active = new Job(current, session, expected, cancelled, progress, result, error == null ? names : Map.of());
        scheduleBatch(current, active);
      } catch (RuntimeException | LinkageError failure) {
        result.completeExceptionally(failure);
      }
    }));
    return result.thenComposeAsync(snapshot -> {
      if (ClientRuntimeBridge.viewerSources().isEmpty()) return CompletableFuture.completedFuture(snapshot);
      final var query = viewerQuery(snapshot);
      final long remaining = viewerDeadline - System.nanoTime();
      final var timedOut = new RecipeViewerCapture.Result(Map.of(),
          List.of(RecipeViewSlots.CAPABILITY + " collection skipped or timed out within the snapshot request"));
      if (remaining <= 0) return CompletableFuture.completedFuture(attachViews(snapshot, timedOut));
      progress.accept("Collecting client recipe viewer slots");
      return ClientRuntimeBridge.viewerSlots(query, () -> cancelled.getAsBoolean() || server != current
              || generation != expected || System.nanoTime() >= viewerDeadline)
          .completeOnTimeout(timedOut, remaining, TimeUnit.NANOSECONDS)
          .thenApplyAsync(views -> {
            if (cancelled.getAsBoolean() || server != current || generation != expected) throw new CancellationException();
            return attachViews(snapshot, System.nanoTime() >= viewerDeadline && views.recipes().isEmpty() ? timedOut : views);
          });
    });
  }

  private static RecipeViewerCapture.Query viewerQuery(final RuntimeData.Snapshot snapshot) {
    final var ids = new HashSet<String>();
    long available = ProtocolCodec.MAX_DATASET_BYTES;
    final long maxBaseRow = ProtocolCodec.MAX_RECORD_BYTES
        - (RecipeViewerCapture.MAX_ROW_BYTES + 64L) * RecipeViewerCapture.MAX_VIEWS_PER_RECIPE;
    for (final var recipe : snapshot.recipes()) {
      final int bytes = ProtocolCodec.GSON.toJson(recipe).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
      available -= bytes + Integer.BYTES;
      if (bytes <= maxBaseRow) ids.add(recipe.id());
    }
    return new RecipeViewerCapture.Query(ids, Math.max(0, Math.min(RecipeViewerCapture.MAX_VIEW_BYTES, available)));
  }

  private static RuntimeData.Snapshot attachViews(final RuntimeData.Snapshot snapshot, final RecipeViewerCapture.Result views) {
    if (views.recipes().isEmpty() && views.diagnostics().isEmpty()) return snapshot;
    final var recipes = snapshot.recipes().stream().map(recipe -> {
      final var rows = views.recipes().get(recipe.id());
      if (rows == null) return recipe;
      final var properties = recipe.properties();
      properties.add(RecipeViewSlots.CAPABILITY, ProtocolCodec.GSON.toJsonTree(rows));
      return new RuntimeData.Recipe(recipe.id(), recipe.type(), recipe.serializer(), recipe.runtimeClass(), recipe.adapter(),
          recipe.status(), properties, recipe.sourceInformation(), recipe.diagnostics());
    }).toList();
    final var diagnostics = new ArrayList<>(snapshot.diagnostics());
    diagnostics.addAll(views.diagnostics());
    return new RuntimeData.Snapshot(snapshot.schemaVersion(), snapshot.snapshotId(), snapshot.complete(), snapshot.environment(),
        snapshot.registries(), snapshot.tags(), recipes, snapshot.mods(), diagnostics, snapshot.materials());
  }

  private void scheduleBatch(final MinecraftServer current, final Job job) {
    CompletableFuture.delayedExecutor(50, TimeUnit.MILLISECONDS).execute(() -> {
      current.execute(() -> collectBatch(current, job));
    });
  }

  private void collectBatch(final MinecraftServer current, final Job job) {
    if (active != job) return;
    try {
      if (job.result.isDone() || job.cancelled.getAsBoolean()) throw new CancellationException("Collection cancelled");
      final long deadline = System.nanoTime() + 4_000_000L;
      final int before = job.completed;
      while (job.work.hasNext() && job.completed - before < 128 && System.nanoTime() < deadline) {
        job.work.next().run();
        job.completed++;
      }
      if (before / 512 != job.completed / 512) {
        job.progress.accept("Collected " + job.completed + " / " + job.total + " registry, tag and recipe records");
      }
      if (!job.work.hasNext()) {
        active = null;
        job.result.complete(job.snapshot());
      } else scheduleBatch(current, job);
    } catch (RuntimeException | LinkageError failure) {
      active = null;
      job.result.completeExceptionally(failure);
    }
  }

  private static String loaderVersion() {
    return ModList.get().getModContainerById("neoforge").orElseThrow().getModInfo().getVersion().toString();
  }

  private static String gameDirectory() {
    return FMLPaths.GAMEDIR.get().toAbsolutePath().normalize().toString();
  }

  private static final class Job {
    private final List<RuntimeData.Registry> registries = new ArrayList<>();
    private final List<RuntimeData.Tag> tags = new ArrayList<>();
    private final List<RuntimeData.Recipe> recipes = new ArrayList<>();
    private final List<RuntimeData.Mod> mods;
    private final List<String> diagnostics = new ArrayList<>();
    private final Iterator<Runnable> work;
    private final int total;
    private final String session;
    private final long generation;
    private final BooleanSupplier cancelled;
    private final Consumer<String> progress;
    private final CompletableFuture<RuntimeData.Snapshot> result;
    private int completed;

    private Job(final MinecraftServer server, final String session, final long generation, final BooleanSupplier cancelled,
                final Consumer<String> progress, final CompletableFuture<RuntimeData.Snapshot> result,
                final Map<String, Map<String, String>> names) {
      this.session = session;
      this.generation = generation;
      this.cancelled = cancelled;
      this.progress = progress;
      this.result = result;
      mods = ModList.get().getMods().stream()
          .map(mod -> new RuntimeData.Mod(mod.getModId(), mod.getVersion().toString(), mod.getDisplayName())).toList();
      final var jobs = new ArrayList<Runnable>();
      final var registry = new RegistryCollector();
      registry.schedule(server, jobs, registries::add, tags::add, names);
      new RecipeCollector().schedule(server, jobs, recipes::add);
      total = jobs.size();
      work = jobs.iterator();
      if (names.isEmpty()) diagnostics.add("Client localization unavailable; names use game API fallback");
      progress.accept("Collecting " + total + " registry, tag and recipe records");
    }

    private RuntimeData.Snapshot snapshot() {
      final long partial = recipes.stream().filter(recipe -> recipe.status() != RuntimeData.Support.SUPPORTED).count();
      if (mods.stream().anyMatch(mod -> mod.id().equals("gtceu"))) {
        final var machines = registries.stream().filter(row -> row.kind() == RuntimeData.Kind.RECIPE_TYPE
            && "GTCEU".equals(row.metadata().get("gt.registry"))).toList();
        final long limits = machines.stream().filter(row -> "OBSERVED".equals(row.metadata().get("gt.capabilityStatus"))).count();
        final long fluids = registries.stream().filter(row -> row.kind() == RuntimeData.Kind.FLUID
            && row.id().startsWith("gtceu:") && row.metadata().containsKey("textureHashes")).count();
        diagnostics.add("GTCEu capture: " + limits + "/" + machines.size()
            + " machine types with observed capacities; " + fluids + " fluids with active client sprite hashes."
            + (limits == 0 ? " Machine capabilities unavailable." : "")
            + (fluids == 0 ? " Client fluid preview data unavailable." : ""));
      }
      diagnostics.add("Collected " + registries.size() + " registry records, " + tags.size() + " tags and "
          + recipes.size() + " recipes (" + partial + " without a verified editor projection)");
      final var env = new RuntimeData.Environment(session, gameDirectory(), "1.21.1", "NEOFORGE",
          loaderVersion(), CompanionIdentity.version(), generation, Instant.now().toString());
      return new RuntimeData.Snapshot(2, UUID.randomUUID().toString(), true, env, registries, tags, recipes, mods, diagnostics);
    }
  }
}
