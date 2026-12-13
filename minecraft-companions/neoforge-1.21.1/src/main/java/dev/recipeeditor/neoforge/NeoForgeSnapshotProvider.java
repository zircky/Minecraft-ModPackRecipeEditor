package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.CompanionIdentity;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;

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
    ids.add(RuntimeData.ITEM_STACK_LIMITS);
    if (FMLEnvironment.dist.isClient() && (ModList.get().isLoaded("jei") || ModList.get().isLoaded("emi")))
      ids.add(RecipeViewSlots.AVAILABILITY_CAPABILITY);
    if (!ClientRuntimeBridge.viewerSources().isEmpty()) ids.addAll(List.of(RecipeViewSlots.CAPABILITY, RecipeViewSlots.STAGED_CAPABILITY));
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
    final var result = new CompletableFuture<RuntimeData.Snapshot>();
    progress.accept("Collecting localized registry presentation");
    ClientRuntimeBridge.names().completeOnTimeout(Map.of(), 45, TimeUnit.SECONDS).whenComplete((names, error) -> current.execute(() -> {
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
    return result;
  }

  @Override
  public CompletableFuture<RecipeViews> captureRecipeViews(final RuntimeData.Snapshot snapshot, final BooleanSupplier cancelled,
                                                            final Consumer<String> progress) {
    final var current = server;
    final var expected = snapshot.environment().generation();
    if (current == null || expected != generation)
      return CompletableFuture.failedFuture(new IllegalStateException("Recipe viewer snapshot is stale"));
    final var ids = snapshot.recipes().stream().map(RuntimeData.Recipe::id).collect(java.util.stream.Collectors.toSet());
    final var started = System.nanoTime();
    final var query = new RecipeViewerCapture.Query(ids, RecipeViewerCapture.MAX_VIEW_BYTES,
        () -> cancelled.getAsBoolean() || server != current || generation != expected, progress);
    return ClientRuntimeBridge.viewerSlots(query).thenApplyAsync(views -> {
      if (query.cancelled().getAsBoolean()) throw new CancellationException();
      final var diagnostics = new ArrayList<>(views.diagnostics());
      diagnostics.add("Recipe viewer stage: " + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) + " ms");
      return new RecipeViews(views.recipes().values().stream().flatMap(Set::stream).toList(), diagnostics, views.omissions());
    });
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
      final long deadline = System.nanoTime() + 8_000_000L;
      final int before = job.completed;
      while (job.work.hasNext() && job.completed - before < 512 && System.nanoTime() < deadline) {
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
