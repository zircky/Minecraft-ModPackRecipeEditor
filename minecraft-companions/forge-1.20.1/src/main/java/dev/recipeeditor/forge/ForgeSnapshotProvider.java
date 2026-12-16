package dev.recipeeditor.forge;

import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.companionserver.SnapshotProvider;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.*;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/**
 * Game API stays on the server thread; at most 128 records / 4ms per tick. DTOs cross threads only.
 */
public final class ForgeSnapshotProvider implements SnapshotProvider {
  private static final ResourceLocation GT_MACHINE_SERIALIZER = new ResourceLocation("gtceu", "machine");
  private volatile MinecraftServer server;
  private volatile long generation;
  private volatile String build = "UNKNOWN";

  void build(final String value) {
    build = value;
  }

  @Override
  public Map<String, String> connectionMetadata() {
    final boolean client = FMLEnvironment.dist.isClient();
    return Map.of("physicalDistribution", client ? "CLIENT" : "DEDICATED_SERVER", "sessionType",
        server == null ? (client ? "CLIENT_WITHOUT_LOCAL_WORLD" : "SERVER_STARTING") : (client ? "INTEGRATED_SERVER" : "DEDICATED_SERVER"),
        "minecraftVersion", "1.20.1", "loaderVersion", FMLLoader.versionInfo().forgeVersion(), "companionBuild", build,
        "gitRevision", dev.recipeeditor.companionprotocol.CompanionIdentity.gitRevision());
  }

  private CollectionJob active;

  @Override
  public List<String> datasetCapabilities() {
    final var capabilities = new ArrayList<>(SnapshotProvider.super.datasetCapabilities());
    capabilities.add("recipe-validation-v1");
    return List.copyOf(capabilities);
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
        final var key = ResourceLocation.tryParse(recipe.get("type").getAsString());
        if (key == null) {
          result.complete("Invalid recipe serializer ID");
          return;
        }
        final var serializer = ForgeRegistries.RECIPE_SERIALIZERS.getValue(key);
        if (serializer == null) {
          result.complete("Recipe serializer is not registered: " + key);
          return;
        }
        final var decoded = serializer.fromJson(new ResourceLocation(id), recipe);
        result.complete(decoded != null && (decoded.getSerializer() == serializer || matchesGregTechMachine(key, serializer, decoded))
            ? "" : "Serializer did not return its own recipe");
      } catch (RuntimeException | LinkageError failed) {
        result.complete(Objects.toString(failed.getMessage(), failed.getClass().getSimpleName()));
      }
    });
    return result;
  }

  private static boolean matchesGregTechMachine(final ResourceLocation key, final RecipeSerializer<?> serializer,
                                                final Recipe<?> decoded) {
    if (!key.getNamespace().equals("gtceu") || !key.equals(BuiltInRegistries.RECIPE_TYPE.getKey(decoded.getType()))) return false;
    // GT registers a serializer per machine ID; the decoded recipe reports the shared machine serializer.
    final var canonical = ForgeRegistries.RECIPE_SERIALIZERS.getValue(GT_MACHINE_SERIALIZER);
    return canonical != null && serializer.getClass() == canonical.getClass() && decoded.getSerializer() == canonical;
  }

  public void start(final MinecraftServer server) {
    this.server = server;
    generation++;
  }

  public void invalidate() {
    generation++;
    if (active != null) {
      active.future.completeExceptionally(new IllegalStateException("Datapacks/world changed during collection"));
      active = null;
    }
  }

  public void stop() {
    invalidate();
    server = null;
  }

  @Override
  public boolean ready() {
    return server != null;
  }

  @Override
  public long generation() {
    return generation;
  }

  @Override
  public boolean supportsGregTechRefresh() {
    return true;
  }

  @Override
  public CompletableFuture<RuntimeData.Snapshot> capture(final String sessionId, final BooleanSupplier cancelled, final Consumer<String> progress) {
    return capture(sessionId, cancelled, progress, false);
  }

  @Override
  public CompletableFuture<RuntimeData.Snapshot> captureGregTech(final String sessionId,
                                                                 final BooleanSupplier cancelled, final Consumer<String> progress) {
    return capture(sessionId, cancelled, progress, true);
  }

  private CompletableFuture<RuntimeData.Snapshot> capture(final String sessionId, final BooleanSupplier cancelled,
                                                          final Consumer<String> progress, final boolean gregTechOnly) {
    final var future = new CompletableFuture<RuntimeData.Snapshot>();
    final var current = server;
    if (current == null) {
      future.completeExceptionally(new IllegalStateException("Open a local world / start a server first; remote client RecipeManager is not authoritative"));
      return future;
    }
    final long expectedGeneration = generation;
    progress.accept(gregTechOnly ? "Collecting GTCEu registries and recipes" : "Collecting client texture/name metadata in bounded tick batches");
    final var presentationTask = gregTechOnly ? CompletableFuture.completedFuture(Map.<String, Map<String, String>>of()) : RuntimePresentation.capture();
    presentationTask.whenComplete((presentation, error) -> {
      if (error != null) {
        future.completeExceptionally(error);
        return;
      }
      current.execute(() -> {
        try {
          if (future.isDone() || cancelled.getAsBoolean()) return;
          if (active != null) throw new IllegalStateException("Collection busy");
          if (current != server || generation != expectedGeneration)
            throw new IllegalStateException("Server changed during presentation capture");
          active = new CollectionJob(current, generation, sessionId, cancelled, progress, future, presentation, gregTechOnly);
        } catch (RuntimeException | LinkageError failure) {
          future.completeExceptionally(failure);
        }
      });
    });
    return future;
  }

  public void tick() {
    final var job = active;
    if (job == null) return;
    try {
      if (job.future.isDone() || job.cancelled.getAsBoolean()) throw new CancellationException("Collection cancelled");
      if (job.generation != generation) throw new IllegalStateException("Runtime changed");
      final long deadline = System.nanoTime() + 4_000_000;
      int processed = 0;
      while (job.jobs.hasNext() && processed++ < 128 && System.nanoTime() < deadline) {
        job.jobs.next().run();
        job.completed++;
      }
      if (job.completed % 1024 < 128)
        job.progress.accept("Collected " + job.completed + " / " + job.total + " records");
      if (!job.jobs.hasNext()) {
        job.future.complete(job.snapshot());
        active = null;
      }
    } catch (RuntimeException | LinkageError failure) {
      job.future.completeExceptionally(failure);
      active = null;
    }
  }

  private static final class CollectionJob {
    private final long generation;
    private final String session;
    private final BooleanSupplier cancelled;
    private final Consumer<String> progress;
    private final CompletableFuture<RuntimeData.Snapshot> future;
    private final List<RuntimeData.Registry> registries = new ArrayList<>();
    private final List<RuntimeData.Tag> tags = new ArrayList<>();
    private final List<RuntimeData.Recipe> recipes = new ArrayList<>();
    private final List<RuntimeData.Mod> mods;
    private final List<String> diagnostics = new ArrayList<>();
    private final Iterator<Runnable> jobs;
    private final int total;
    private int completed;
    private final List<RuntimeData.Material> materials = new ArrayList<>();
    private final boolean gregTechOnly;

    private CollectionJob(final MinecraftServer server, final long generation, final String session, final BooleanSupplier cancelled, final Consumer<String> progress, final CompletableFuture<RuntimeData.Snapshot> future, final Map<String, Map<String, String>> presentation, final boolean gregTechOnly) {
      this.generation = generation;
      this.session = session;
      this.cancelled = cancelled;
      this.progress = progress;
      this.future = future;
      this.gregTechOnly = gregTechOnly;
      mods = ModList.get().getMods().stream().map(m -> new RuntimeData.Mod(m.getModId(), m.getVersion().toString(), m.getDisplayName())).toList();
      final var tasks = new ArrayList<Runnable>();
      if (gregTechOnly) {
        final var registry = new GregTechMachineMetadata().collect();
        if (registry.types().isEmpty()) throw new IllegalStateException("GTCEu recipe type registry unavailable");
        if (!registry.machineRegistryAvailable()) throw new IllegalStateException("GTCEu machine registry unavailable");
        registries.addAll(registry.types().values());
        registries.addAll(registry.machines());
      } else {
        tasks.addAll(new RuntimeRegistryScanner().jobs(registries::add, presentation));
        tasks.addAll(new RuntimeRegistryScanner().worldJobs(server, registries::add));
        tasks.addAll(new GregTechMaterialCollector().jobs(materials::add, diagnostics));
        tasks.addAll(new RuntimeTagCollector().jobs(server, tags::add));
        if (presentation.isEmpty())
          diagnostics.add("Client presentation unavailable: dedicated server/headless snapshot; runtime textures may be required");
      }
      tasks.addAll(new RuntimeRecipeScanner().jobs(server, recipes::add, diagnostics, gregTechOnly));
      if (tasks.size() > 500000) throw new IllegalStateException("Runtime collection record limit");
      total = tasks.size();
      jobs = tasks.iterator();
    }

    private RuntimeData.Snapshot snapshot() {
      if (gregTechOnly && recipes.stream().noneMatch(recipe -> {
        final var state = recipe.properties();
        return hasContents(state) || state.has("codecPayload") && hasContents(state.getAsJsonObject("codecPayload"))
            || state.has("visualPayload") && hasContents(state.getAsJsonObject("visualPayload"));
      }))
        throw new IllegalStateException("GTCEu extraction returned no recipe content; previous snapshot was retained");
      return new RuntimeData.Snapshot(2, UUID.randomUUID().toString(), true, new RuntimeData.Environment(session, FMLPaths.GAMEDIR.get().toAbsolutePath().normalize().toString(), "1.20.1", "FORGE", FMLLoader.versionInfo().forgeVersion(), dev.recipeeditor.companionprotocol.CompanionIdentity.version(), generation, java.time.Instant.now().toString()), registries, tags, recipes, mods, diagnostics, materials);
    }

    private boolean hasContents(final com.google.gson.JsonObject payload) {
      for (final String role : List.of("inputs", "outputs", "tickInputs", "tickOutputs")) {
        if (!payload.has(role) || !payload.get(role).isJsonObject()) continue;
        for (final var capability : payload.getAsJsonObject(role).entrySet()) {
          if (!capability.getValue().isJsonArray()) continue;
          for (final var slot : capability.getValue().getAsJsonArray())
            if (slot.isJsonObject() && slot.getAsJsonObject().has("content")) return true;
        }
      }
      return false;
    }
  }
}
