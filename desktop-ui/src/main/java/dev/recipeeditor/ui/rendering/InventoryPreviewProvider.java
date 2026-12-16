package dev.recipeeditor.ui.rendering;

import dev.recipeeditor.companionclient.CompanionConnectionService;
import dev.recipeeditor.companionclient.ItemPreviewClient;
import dev.recipeeditor.companionclient.PreviewBatchException;
import dev.recipeeditor.companionprotocol.ItemPreviewRequest;
import dev.recipeeditor.companionprotocol.ItemPreviewResponse;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.*;
import dev.recipeeditor.registry.rendering.*;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyLongProperty;
import javafx.beans.property.ReadOnlyLongWrapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Application-scoped inventory pipeline shared by every item surface; all I/O and parsing is off FX.
 */
public final class InventoryPreviewProvider implements AutoCloseable {
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(InventoryPreviewProvider.class);

  private static final class Shared {
    private static final InventoryPreviewProvider INSTANCE = new InventoryPreviewProvider();
  }

  public static InventoryPreviewProvider shared() {
    return Shared.INSTANCE;
  }

  private record PendingKey(RegistryIndex registry, Path root, ResourceKind kind, ResourceLocation id, int size,
                            String variant, String nbt, long epoch, boolean allowClient) {
  }

  private static final class Pending {
    private final PendingKey key;
    private final CompletableFuture<ItemPreviewCache.Image> future = new CompletableFuture<>();
    private final AtomicInteger consumers = new AtomicInteger();
    private boolean running;

    private Pending(final PendingKey key) {
      this.key = key;
    }
  }

  private static final class Context {
    private final RegistryIndex registry;
    private final InventoryItemModelResolver models;
    private final String id = UUID.randomUUID().toString();
    private final List<Path> files;
    private final String original;
    private long checked;
    private boolean dirty;
    private BlockItemRelationships relationships;
    private final Map<Path, Boolean> verifiedChargeArchives = new HashMap<>();
    private final Map<ResourceLocation, GregTechMaterialPreview.Definition> dynamic = new HashMap<>();
    private final Map<ResourceLocation, String> materialKeys = new HashMap<>();
    private final LinkedHashMap<ResourceLocation, InventoryItemModel> parsed = new LinkedHashMap<>(32, 0.75f, true);

    private Context(final RegistryIndex index) {
      registry = index;
      index.materials().forEach(m -> {
        final String identity = digest(m.id() + m.metadata().toString());
        m.forms().forEach(f -> materialKeys.put(f.resourceId(), identity));
      });
      models = new InventoryItemModelResolver(index.assetCatalog());
      final var paths = new HashSet<Path>();
      index.assetCatalog().records().forEach(a -> {
        final var source = a.source();
        paths.add(Files.isDirectory(source.container()) ? source.container().resolve(source.internalPath()) : source.container());
      });
      files = paths.stream().sorted().toList();
      original = signature();
      checked = System.nanoTime();
    }

    private String signature() {
      final var text = new StringBuilder();
      for (final var path : files)
        try {
          text.append(path).append(':').append(Files.size(path)).append(':').append(Files.getLastModifiedTime(path)).append(';');
        } catch (IOException missing) {
          text.append(path).append(":MISSING;");
        }
      return digest(text.toString());
    }

    private boolean changed() {
      if (dirty) return false;
      final long now = System.nanoTime();
      if (now - checked < TimeUnit.SECONDS.toNanos(2)) return false;
      checked = now;
      if (!original.equals(signature())) {
        dirty = true;
        return true;
      }
      return false;
    }

    private InventoryItemModel model(final ResourceLocation item) {
      var result = parsed.get(item);
      if (result == null) {
        try {
          result = models.resolve(item);
        } catch (BlockModelException unavailable) {
          if (!materialKeys.containsKey(item)) throw unavailable;
          final var generated = new GregTechMaterialPreview(registry).resolve(item);
          dynamic.put(item, generated);
          result = generated.model();
        }
        parsed.put(item, result);
        while (parsed.size() > 128) {
          final var removed = parsed.pollFirstEntry();
          dynamic.remove(removed.getKey());
        }
      }
      return result;
    }

    private ResourceLocation item(final PendingKey key) {
      if (key.kind() == ResourceKind.ITEM) return key.id();
      if (relationships == null) relationships = new BlockItemRelationships(registry);
      final var items = relationships.items(key.id());
      if (items.size() != 1)
        throw new IllegalArgumentException("Technical Block has no unambiguous registered BlockItem; use Items catalog");
      return items.getFirst();
    }
  }

  private final ItemPreviewCache cache = new ItemPreviewCache(256, 8 * 1024 * 1024);
  private final PersistentItemPreviews disk;

  private static final String FIRST_NATIVE_REVISION = "native-renderer-1";
  private static final String FOIL_BUFFER_REVISION = "native-renderer-2";
  private static final String SURFACE_ROCK_REVISION = "native-renderer-3";
  private static final String BATCHED_GUI_REVISION = "native-renderer-4";
  private static final String OPAQUE_COVERAGE_REVISION = "native-renderer-5";
  private static final String SURFACE_ROCK_CLASS = "com.gregtechceu.gtceu.api.item.SurfaceRockBlockItem";
  private static final Set<String> EMPTY_MINECRAFT_ITEMS = Set.of("air", "cave_air", "void_air");

  private record SnapshotScope(RegistryIndex registry, String key, String verifiedContentKey, String staleContentKey, String installationKey, String previousKey, String foilKey, String rockKey, String batchKey, String legacyKey,
                               String revision, String loader, String sessionId, Path instance,
                               Set<ResourceLocation> emptyItems, java.util.concurrent.atomic.AtomicReference<Boolean> compatibleLegacy) {
  }

  private record CachedPreview(PersistentItemPreviews.Entry entry, int resolution) {
  }

  private record CollectionTarget(ItemPreviewRequest request, PersistentItemPreviews.Status state, boolean localized) {
  }

  private volatile SnapshotScope snapshot;
  private volatile List<ItemPreviewRequest> recipeVariants = List.of();
  private final TextureResourceService frames = new TextureResourceService();
  private final GregTechCircuitModel circuitModels = new GregTechCircuitModel();
  private final StaticInventoryRenderer renderer = new StaticInventoryRenderer();
  private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("inventory-preview-worker").factory());
  private final ThreadPoolExecutor decoder = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(64),
      Thread.ofVirtual().name("inventory-preview-decode", 0).factory());
  private final LinkedHashMap<PendingKey, Pending> pending = new LinkedHashMap<>();
  private final LinkedHashMap<RegistryIndex, Context> contexts = new LinkedHashMap<>(4, 0.75f, true);
  private final ReadOnlyLongWrapper revision = new ReadOnlyLongWrapper();
  private volatile ItemPreviewClient client;
  private final java.util.concurrent.atomic.AtomicLong epoch = new java.util.concurrent.atomic.AtomicLong();
  private dev.recipeeditor.companionclient.CompanionConnectionService observed;
  private final java.util.function.Consumer<dev.recipeeditor.companionclient.CompanionConnectionStatus> connectionListener = status -> connectionChanged();
  private volatile String liveContext = "offline";
  private volatile long refreshed = System.nanoTime();
  private boolean pumping, closed;

  public InventoryPreviewProvider() {
    this(dev.recipeeditor.core.ApplicationDirectories.current().cache().resolve("item-previews-v1"));
  }

  InventoryPreviewProvider(final Path directory) {
    disk = new PersistentItemPreviews(directory);
    worker.scheduleWithFixedDelay(this::poll, 2, 2, TimeUnit.SECONDS);
  }

  public void bindSnapshot(final RegistryIndex registry, final RuntimeData.Snapshot data, final String fingerprint) {
    bindSnapshot(registry, data, fingerprint, List.of());
  }

  public void bindSnapshot(final RegistryIndex registry, final RuntimeData.Snapshot data, final String fingerprint, final List<ItemPreviewRequest> variants) {
    recipeVariants = List.copyOf(variants);
    final var environment = data.environment();
    final String prefix = environment.minecraftVersion() + "|" + fingerprint + "|";
    final String revision = rendererRevision(environment.loader(), environment.companionVersion());
    final String installationKey = prefix + revision;
    final String key = dev.recipeeditor.companionclient.SnapshotRenderIdentity.from(data)
        .map(hash -> "inventory-content|" + hash + "|" + revision).orElse(installationKey);
    final String verifiedContentKey = contentNote(data, dev.recipeeditor.companionclient.SnapshotRenderIdentity.LEGACY_ALIAS, revision);
    final String staleContentKey = contentNote(data, dev.recipeeditor.companionclient.SnapshotRenderIdentity.STALE_SCOPE, revision);
    snapshot = new SnapshotScope(registry, key, verifiedContentKey, staleContentKey, installationKey, prefix + FIRST_NATIVE_REVISION, prefix + FOIL_BUFFER_REVISION,
        prefix + SURFACE_ROCK_REVISION, prefix + BATCHED_GUI_REVISION, prefix + data.previewScopeId() + "|" + FIRST_NATIVE_REVISION, revision, environment.loader(),
        environment.sessionId(), Path.of(environment.sourceInstance()).toAbsolutePath().normalize(),
        java.util.concurrent.ConcurrentHashMap.newKeySet(), new java.util.concurrent.atomic.AtomicReference<>());
    notifyViews();
  }

  private String contentNote(final RuntimeData.Snapshot data, final String prefix, final String revision) {
    return data.diagnostics().stream().filter(note -> note.startsWith(prefix))
        .map(note -> note.substring(prefix.length())).filter(hash -> hash.matches("[a-f0-9]{64}"))
        .map(hash -> "inventory-content|" + hash + "|" + revision).findFirst().orElse("");
  }

  private String rendererRevision(final String loader, final String version) {
    if (!"NEOFORGE".equals(loader)) return FIRST_NATIVE_REVISION;
    final var components = version.split("\\.", -1);
    if (components.length != 3 || !version.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))
      return FIRST_NATIVE_REVISION;
    final int major = Integer.parseInt(components[0]), minor = Integer.parseInt(components[1]), patch = Integer.parseInt(components[2]);
    if (major > 0 || minor > 2 || minor == 2 && patch >= 4) return OPAQUE_COVERAGE_REVISION;
    if (minor == 2 && patch == 3) return BATCHED_GUI_REVISION;
    if (minor == 2 && patch == 2) return SURFACE_ROCK_REVISION;
    return minor == 2 && patch == 1 ? FOIL_BUFFER_REVISION : FIRST_NATIVE_REVISION;
  }

  public boolean nonRenderableItem(final RegistryIndex registry, final ResourceLocation id) {
    if (knownEmptyItem(id)) return true;
    final var scope = snapshot;
    return scope != null && scope.registry() == registry && scope.emptyItems().contains(id);
  }

  private boolean knownEmptyItem(final ResourceLocation id) {
    return id.namespace().equals("minecraft") && EMPTY_MINECRAFT_ITEMS.contains(id.path());
  }

  public void recipeVariants(final List<ItemPreviewRequest> variants) {
    recipeVariants = List.copyOf(variants);
  }

  public void clearSnapshot() {
    snapshot = null;
    recipeVariants = List.of();
  }

  public boolean canCollect() {
    final var scope = snapshot;
    final var active = observed;
    return scope != null && active != null && matchingInstance(scope, active)
        && scope.revision().equals(rendererRevision(scope.loader(), active.companionVersion()));
  }

  private boolean matchingInstance(final SnapshotScope scope, final CompanionConnectionService active) {
    return active.matchesPreviewSession(scope.sessionId()) || active.matchesPreviewInstance(scope.instance());
  }

  public Optional<String> collectionBlocker() {
    final var active = observed;
    if (snapshot == null) return Optional.of("Open a compatible project snapshot to prepare the preview queue");
    if (active == null) return Optional.of("Connect the Minecraft client in Runtime");
    if (!active.itemPreviewsAvailable()) return Optional.of(active.previewUnavailableReason());
    final var scope = snapshot;
    if (scope == null || !matchingInstance(scope, active))
      return Optional.of("The connected Companion belongs to a different Minecraft instance");
    if (!canCollect()) return Optional.of("Collect All Runtime Data to bind the connected preview renderer");
    return Optional.empty();
  }

  public boolean canValidate() {
    return snapshot != null;
  }

  public Optional<String> collectionContext() {
    final var active = observed;
    return active != null && canCollect() ? Optional.of(active.previewContext()).filter(context -> !context.isBlank()) : Optional.empty();
  }

  private String diskKey(final ItemPreviewRequest request) {
    return String.join("|", request.resourceId(), request.variant(), digest(request.nbt()), Integer.toString(request.size()));
  }

  private CachedPreview readAvailable(final SnapshotScope scope, final ItemPreviewRequest request) {
    final var primary = readNative(scope, request);
    if (primary.status() == PersistentItemPreviews.Status.READY) return new CachedPreview(primary, request.size());
    if (primary.status() == PersistentItemPreviews.Status.NOT_RENDERABLE) return new CachedPreview(primary, request.size());
    final int alternateSize = request.size() == 64 ? 128 : 64;
    final var requestAtAlternateSize = new ItemPreviewRequest(request.resourceId(), alternateSize, request.variant(), request.nbt());
    final var alternate = readNative(scope, requestAtAlternateSize);
    return alternate.status() == PersistentItemPreviews.Status.READY || primary.status() == PersistentItemPreviews.Status.NOT_COLLECTED
        ? new CachedPreview(alternate, alternateSize) : new CachedPreview(primary, request.size());
  }

  private PersistentItemPreviews.Entry readNative(final SnapshotScope scope, final ItemPreviewRequest request) {
    final String key = diskKey(request);
    final var stable = disk.read(scope.key(), key, request.size(), null);
    if (stable.status() == PersistentItemPreviews.Status.READY
        || stable.status() == PersistentItemPreviews.Status.NOT_RENDERABLE) return stable;
    if (!scope.verifiedContentKey().isEmpty()) {
      final var verified = disk.read(scope.verifiedContentKey(), key, request.size(), null);
      if (verified.status() == PersistentItemPreviews.Status.READY) return verified;
      if (stable.status() == PersistentItemPreviews.Status.NOT_COLLECTED
          && verified.diagnostic().equals(PersistentItemPreviews.ENDER_IO_EMPTY_MODEL)) return verified;
    }
    if (!scope.staleContentKey().isEmpty() && disk.read(scope.staleContentKey(), key, request.size(), null).status()
        == PersistentItemPreviews.Status.READY)
      return new PersistentItemPreviews.Entry(PersistentItemPreviews.Status.STALE, null, "Render assets changed");
    if (!scope.key().equals(scope.installationKey())) {
      Boolean compatible = scope.compatibleLegacy().get();
      if (compatible == null) {
        synchronized (scope.compatibleLegacy()) {
          compatible = scope.compatibleLegacy().get();
          if (compatible == null) {
            compatible = disk.claimLegacyScope(scope.installationKey(), scope.key());
            scope.compatibleLegacy().set(compatible);
          }
        }
      }
      final var exact = disk.read(scope.installationKey(), key, request.size(), null);
      if (!compatible) {
        return exact.status() == PersistentItemPreviews.Status.READY
            ? new PersistentItemPreviews.Entry(PersistentItemPreviews.Status.STALE, null, "Render inputs changed") : stable;
      }
      if (exact.status() == PersistentItemPreviews.Status.READY) {
        try {
          disk.migrate(scope.key(), key, request.size(), exact);
        } catch (IOException failure) {
          logger.debug("Content preview promotion failed for {}", request.resourceId(), failure);
        }
        return exact;
      }
      if (exact.status() == PersistentItemPreviews.Status.NOT_RENDERABLE) return exact;
    }
    final boolean revised = !scope.installationKey().equals(scope.previousKey());
    final boolean opaque = scope.revision().equals(OPAQUE_COVERAGE_REVISION);
    if (opaque) {
      if (scope.registry().find(ResourceLocation.parse(request.resourceId())).stream()
          .anyMatch(OpaqueItemPreview::requiresOpaqueCoverage)) return stable;
      final var batch = disk.read(scope.batchKey(), key, request.size(), null);
      if (batch.status() == PersistentItemPreviews.Status.READY
          || stable.status() == PersistentItemPreviews.Status.NOT_COLLECTED
              && batch.status() != PersistentItemPreviews.Status.NOT_COLLECTED) return batch;
    }
    final boolean batched = opaque || scope.revision().equals(BATCHED_GUI_REVISION);
    if (batched && requiresBatchedGui(scope, request)) return stable;
    if (batched) {
      final var rock = disk.read(scope.rockKey(), key, request.size(), null);
      if (rock.status() == PersistentItemPreviews.Status.READY
          || stable.status() == PersistentItemPreviews.Status.NOT_COLLECTED
              && rock.status() != PersistentItemPreviews.Status.NOT_COLLECTED) return rock;
    }
    final boolean surfaceRevision = batched || scope.revision().equals(SURFACE_ROCK_REVISION);
    if (surfaceRevision) {
      final var foil = disk.read(scope.foilKey(), key, request.size(), null);
      if (foil.status() == PersistentItemPreviews.Status.READY) return foil;
      if (stable.status() == PersistentItemPreviews.Status.NOT_COLLECTED
          && foil.status() != PersistentItemPreviews.Status.NOT_COLLECTED
          && !retrySurfaceRock(scope, request, foil)) return foil;
    }
    if (revised) {
      final var previous = disk.read(scope.previousKey(), key, request.size(), null);
      if (previous.status() == PersistentItemPreviews.Status.READY) return previous;
      if (stable.status() == PersistentItemPreviews.Status.NOT_COLLECTED
          && previous.status() != PersistentItemPreviews.Status.NOT_COLLECTED
          && !previous.diagnostic().equals("GUI_ITEM_RENDER_FAILED")
          && !(surfaceRevision && retrySurfaceRock(scope, request, previous))) return previous;
    }
    final var legacy = disk.read(scope.legacyKey(), key, request.size(), null);
    if (legacy.status() != PersistentItemPreviews.Status.READY) return stable;
    if (!revised) {
      try {
        disk.migrate(scope.key(), key, request.size(), legacy);
      } catch (IOException failure) {
        logger.debug("Native preview migration failed for {}", request.resourceId(), failure);
      }
    }
    return legacy;
  }

  private boolean requiresBatchedGui(final SnapshotScope scope, final ItemPreviewRequest request) {
    return scope.registry().find(ResourceLocation.parse(request.resourceId())).stream().anyMatch(entry -> {
      if (entry.kind() != ResourceKind.ITEM || entry.confidence() != DiscoveryConfidence.CONFIRMED_BY_RUNTIME) return false;
      final String type = entry.metadata().get("runtimeClass");
      return request.variant().equals("default") && SURFACE_ROCK_CLASS.equals(type)
          || "com.gregtechceu.gtceu.api.item.MaterialPipeBlockItem".equals(type)
              && entry.localizationKey().startsWith("tag_prefix.gtceu.cable_gt_");
    });
  }

  private boolean retrySurfaceRock(final SnapshotScope scope, final ItemPreviewRequest request,
                                   final PersistentItemPreviews.Entry previous) {
    return request.variant().equals("default")
        && Set.of("EMPTY_ITEM_RENDER", "MISSING_BAKED_ITEM_MODEL").contains(previous.diagnostic())
        && scope.registry().find(ResourceLocation.parse(request.resourceId())).stream().anyMatch(entry ->
            entry.kind() == ResourceKind.ITEM && entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME
                && SURFACE_ROCK_CLASS.equals(entry.metadata().get("runtimeClass")));
  }

  private ItemPreviewRequest nativeRequest(final PendingKey key, final Context context) {
    return new ItemPreviewRequest(context.item(key).toString(), key.size(), key.variant(), key.nbt());
  }

  public ReadOnlyLongProperty revisionProperty() {
    return revision.getReadOnlyProperty();
  }

  public void client(final ItemPreviewClient value) {
    if (observed != null) observed.removeListener(connectionListener);
    client = value;
    observed = value instanceof dev.recipeeditor.companionclient.CompanionConnectionService service ? service : null;
    if (observed != null) observed.addListener(connectionListener);
    connectionChanged();
  }

  private void connectionChanged() {
    epoch.incrementAndGet();
    liveContext = runtimeContext();
    refreshed = System.nanoTime();
    cache.clearSession();
    notifyViews();
  }

  private String runtimeContext() {
    final var active = client;
    return active != null && active.itemPreviewsAvailable() ? active.previewContext() : "offline";
  }

  public String clientStatus() {
    final var active = client;
    return active == null ? "CLIENT_DISCONNECTED: connect the Minecraft client in Runtime" : active.previewUnavailableReason();
  }

  /**
   * Native-only diagnostic request, using the same connection/limits as catalog previews. No static success substitute.
   */
  public CompletableFuture<ItemPreviewCache.Image> requestClientPreview(final String id, final int size) {
    final var request = new ItemPreviewRequest(id, size);
    final var active = client;
    final long generation = epoch.get();
    if (active == null || !active.itemPreviewsAvailable())
      return CompletableFuture.completedFuture(missing(clientStatus()));
    final var cached = cache.get(nativeCacheKey(request, active.previewContext()));
    if (cached.isPresent()) {
      final var image = cached.get();
      return CompletableFuture.completedFuture(new ItemPreviewCache.Image(image.png(), image.source(), "CACHE_HIT: previously transferred native PNG; " + image.diagnostic(), image.localizedName()));
    }
    return active.itemPreviews(List.of(request)).thenApplyAsync(rows -> {
      if (active != client || generation != epoch.get()) return missing("CLIENT_CONTEXT_CHANGED");
      if (rows.size() != 1 || !rows.getFirst().request().equals(request))
        return missing("PREVIEW_RESPONSE_IDENTITY_MISMATCH");
      final var response = rows.getFirst();
      final var scope = snapshot;
      if (!response.status().equals("READY")) {
        if (scope != null && canCollect()) persistEmptyStack(scope, response);
        return missing("PREVIEW_FAILED: " + response.diagnostic());
      }
      String diagnostic = "PREVIEW_RENDERED -> PREVIEW_TRANSFERRED; " + response.diagnostic();
      try {
        if (scope != null && canCollect() && scope.registry().find(ResourceLocation.parse(id)).stream().anyMatch(entry -> entry.kind() == ResourceKind.ITEM)) {
          save(scope, response);
          diagnostic += "; PREVIEW_PERSISTED -> CACHE_READ_BACK";
        } else disk.validate(response.png(), size);
      } catch (IOException | IllegalArgumentException failure) {
        return missing("PREVIEW_VALIDATION_OR_CACHE_FAILED: " + message(failure));
      }
      final var image = new ItemPreviewCache.Image(response.png(), response.source(), diagnostic, response.localizedName());
      cache.put(nativeCacheKey(request, response.context()), image);
      return image;
    }).exceptionally(error -> missing("PREVIEW_FAILED: " + message(error)));
  }

  public void invalidate() {
    cache.clear();
    notifyViews();
  }

  public CompletableFuture<ItemPreviewCache.Image> preview(final RegistryEntry entry, final RegistryIndex index, final Path root, final int requestedSize, final String nbt) {
    return preview(entry, index, root, requestedSize, nbt, true);
  }

  public CompletableFuture<ItemPreviewCache.Image> previewOffline(final RegistryEntry entry, final RegistryIndex index, final Path root,
                                                                  final int requestedSize, final String nbt) {
    return preview(entry, index, root, requestedSize, nbt, false);
  }

  private CompletableFuture<ItemPreviewCache.Image> preview(final RegistryEntry entry, final RegistryIndex index, final Path root,
                                                            final int requestedSize, final String nbt, final boolean allowClient) {
    return preview(entry, index, root, requestedSize, nbt.isEmpty() ? "default" : "nbt", nbt, allowClient);
  }

  public CompletableFuture<ItemPreviewCache.Image> previewComponents(final RegistryEntry entry, final RegistryIndex index, final Path root,
                                                                     final int size, final String components, final boolean allowClient) {
    return preview(entry, index, root, size, "components", components, allowClient);
  }

  public CompletableFuture<ItemPreviewCache.Image> previewStack(final RegistryEntry entry, final RegistryIndex index,
        final Path root, final int size, final String nbt, final String components, final boolean allowClient) {
    if (components.isEmpty() && nbt.isEmpty()) return preview(entry, index, root, size, "", allowClient);
    final var exact = components.isEmpty() ? preview(entry, index, root, size, nbt, allowClient)
        : previewComponents(entry, index, root, size, components, allowClient);
    return exact.exceptionally(error -> missing(message(error))).thenCompose(image -> {
      if (image.png().length != 0) return CompletableFuture.completedFuture(image);
      return preview(entry, index, root, size, "", allowClient).thenApply(base ->
          base.png().length == 0 ? image : new ItemPreviewCache.Image(base.png(), "BASE_ITEM_FALLBACK",
              "Exact variant unavailable (" + image.diagnostic() + "); showing the base item"));
    });
  }

  private CompletableFuture<ItemPreviewCache.Image> preview(final RegistryEntry entry, final RegistryIndex index, final Path root,
                                                            final int requestedSize, final String variant, final String payload, final boolean allowClient) {
    if (entry.kind() == ResourceKind.ITEM && (knownEmptyItem(entry.id())
        || variant.equals("default") && nonRenderableItem(index, entry.id())))
      return CompletableFuture.completedFuture(missing("NOT_RENDERABLE: empty default item stack"));
    final int size = requestedSize <= 64 ? 64 : 128;
    final var key = new PendingKey(index, root.toAbsolutePath().normalize(), entry.kind(), entry.id(), size, variant, payload, epoch.get(), allowClient);
    synchronized (pending) {
      if (closed) return CompletableFuture.completedFuture(missing("Preview service closed"));
      Pending request = pending.get(key);
      if (request != null && request.future.isDone()) {
        pending.remove(key, request);
        request = null;
      }
      if (request == null) {
        if (pending.size() >= 128)
          return CompletableFuture.completedFuture(missing("Preview backpressure: queue full; select item to retry"));
        request = new Pending(key);
        pending.put(key, request);
      }
      final var chosen = request;
      chosen.consumers.incrementAndGet();
      final var consumer = new CompletableFuture<ItemPreviewCache.Image>();
      chosen.future.whenComplete((image, error) -> {
        if (error == null) consumer.complete(image);
        else consumer.completeExceptionally(error);
      });
      consumer.whenComplete((image, error) -> chosen.consumers.decrementAndGet());
      if (!pumping) {
        pumping = true;
        worker.execute(this::pump);
      }
      return consumer.orTimeout(12, TimeUnit.SECONDS);
    }
  }

  public CompletableFuture<javafx.scene.image.Image> decodePreview(final byte[] png, final int size, final RegistryEntry entry) {
    if (png.length == 0) return CompletableFuture.completedFuture(null);
    try {
      return CompletableFuture.supplyAsync(() -> {
        final byte[] display = OpaqueItemPreview.isCable(entry) ? OpaqueItemPreview.recoverCableRgb(png) : png;
        return new javafx.scene.image.Image(new ByteArrayInputStream(display), size, size, true, false);
      }, decoder);
    } catch (RejectedExecutionException overloaded) {
      return CompletableFuture.completedFuture(null);
    }
  }

  public CompletableFuture<ItemPreviewCache.Image> preview(final RegistryEntry entry, final RegistryIndex index, final Path root, final int size) {
    return preview(entry, index, root, size, "");
  }

  private void pump() {
    try {
      while (true) {
        final List<Pending> batch;
        synchronized (pending) {
          batch = pending.values().stream().filter(p -> !p.running).limit(4).toList();
          batch.forEach(p -> p.running = true);
          if (batch.isEmpty()) {
            pumping = false;
            return;
          }
        }
        process(batch);
        synchronized (pending) {
          batch.forEach(p -> pending.remove(p.key, p));
        }
      }
    } catch (Exception failure) {
      synchronized (pending) {
        pending.values().forEach(p -> p.future.complete(missing("Preview worker failed: " + failure.getClass().getSimpleName())));
        pending.clear();
        pumping = false;
      }
    }
  }

  private Context context(final RegistryIndex index) {
    Context result = contexts.get(index);
    if (result == null) {
      result = new Context(index);
      contexts.put(index, result);
      while (contexts.size() > 2) contexts.pollFirstEntry();
      frames.clear();
    }
    if (result.changed()) {
      cache.clear();
      frames.clear();
      notifyViews();
    }
    return result;
  }

  private ItemPreviewCache.Key nativeCacheKey(final ItemPreviewRequest request, final String context) {
    return new ItemPreviewCache.Key(request.resourceId(), ResourceKind.ITEM, request.variant(), digest(request.nbt()), "runtime", "native-client-session:" + context, request.size(), "inventory-renderer-1");
  }

  private ItemPreviewCache.Key cacheKey(final PendingKey key, final Context context, final String runtime) {
    return new ItemPreviewCache.Key(key.id().toString(), key.kind(), key.variant(), digest(key.nbt()), "static", context.id + ":" + context.original + ":" + context.materialKeys.getOrDefault(key.id(), "") + ":" + runtime, key.size(), "inventory-renderer-1");
  }

  private Optional<ItemPreviewCache.Key> capturedKey(final PendingKey key, final Context context) {
    final var sources = context.registry.find(key.id()).stream().filter(entry -> entry.kind() == key.kind())
        .flatMap(entry -> entry.sources().stream()).filter(source -> source.type() == SourceType.RUNTIME
            && source.internalPath().startsWith("snapshot/")).distinct().toList();
    if (sources.size() != 1) return Optional.empty();
    final var source = sources.getFirst();
    return Optional.of(new ItemPreviewCache.Key(key.id().toString(), key.kind(), key.variant(), digest(key.nbt()), "runtime",
        "snapshot-preview:" + source.container() + ":" + source.internalPath() + ":" + context.original, key.size(), "inventory-renderer-1"));
  }

  private void process(final List<Pending> batch) {
    final var runtime = new ArrayList<Pending>();
    final var requests = new ArrayList<ItemPreviewRequest>();
    final var active = client;
    for (final var item : batch) {
      if (item.consumers.get() == 0) {
        item.future.cancel(false);
        continue;
      }
      if (item.key.epoch() != epoch.get()) {
        item.future.complete(missing("CLIENT_CONTEXT_CHANGED"));
        continue;
      }
      try {
        final var context = context(item.key.registry());
        if (context.dirty) {
          item.future.complete(missing("Resource files changed; re-index before showing cached icons"));
          continue;
        }
        final var scope = snapshot;
        final boolean bound = scope != null && scope.registry() == item.key.registry();
        if (item.key.kind() == ResourceKind.FLUID) {
          final var entries = item.key.registry().find(item.key.id()).stream().filter(entry -> entry.kind() == ResourceKind.FLUID).toList();
          item.future.complete(entries.size() == 1 ? fluid(entries.getFirst(), item.key.root(), bound ? scope : null) : missing("Ambiguous fluid resource"));
          continue;
        }
        final boolean live = item.key.allowClient() && active != null && active.itemPreviewsAvailable() && (!bound || canCollect());
        final String token = live ? active.previewContext() : "offline";
        String cacheState = "";
        if (bound) {
          final var request = nativeRequest(item.key, context);
          final var memoryKey = persistentMemoryKey(scope, request, request.size());
          final var memory = cache.get(memoryKey);
          if (memory.isPresent()) {
            item.future.complete(memory.get());
            continue;
          }
          final var cachedPreview = readAvailable(scope, request);
          final var stored = cachedPreview.entry();
          if (stored.status() == PersistentItemPreviews.Status.READY) {
            final var preview = new ItemPreviewCache.Image(stored.png(), "PERSISTENT_PREVIEW_CACHE", "READY · "
                + cachedPreview.resolution() + " px · " + stored.diagnostic(), stored.localizedName());
            cache.put(memoryKey, preview);
            item.future.complete(preview);
            continue;
          }
          if (stored.status() == PersistentItemPreviews.Status.NOT_RENDERABLE) {
            rememberEmpty(scope, request);
            item.future.complete(missing("NOT_RENDERABLE: " + stored.diagnostic()));
            continue;
          }
          cacheState = " · " + stored.status() + " · " + stored.diagnostic();
        }
        if (token.equals("offline")) {
          final var captured = capturedKey(item.key, context).flatMap(cache::get);
          if (captured.isPresent()) {
            item.future.complete(captured.get());
            continue;
          }
        }
        final var cached = cache.get(cacheKey(item.key, context, token));
        if (cached.isPresent()) {
          item.future.complete(cached.get());
          continue;
        }
        if (live) {
          final var request = nativeRequest(item.key, context);
          runtime.add(item);
          requests.add(request);
        } else completeStatic(item, context, clientStatus() + cacheState);
      } catch (Exception failure) {
        item.future.complete(missing(message(failure)));
      }
    }
    if (runtime.isEmpty()) return;
    try {
      final var responses = active.itemPreviews(requests).get(7, TimeUnit.SECONDS);
      for (int i = 0; i < runtime.size(); i++) {
        final var item = runtime.get(i);
        final var response = responses.get(i);
        if (!response.request().equals(requests.get(i)))
          throw new IllegalArgumentException("Runtime preview identity mismatch");
        final var context = context(item.key.registry());
        if (active != client || item.key.epoch() != epoch.get() || context.dirty) {
          item.future.complete(missing("Preview context changed; retry after synchronization"));
          continue;
        }
        if (response.status().equals("READY")) {
          final var result = new ItemPreviewCache.Image(response.png(), response.source(), response.diagnostic(), response.localizedName());
          final var scope = snapshot;
          if (scope != null && scope.registry() == item.key.registry() && canCollect()) {
            try {
              save(scope, response);
            } catch (IOException | IllegalArgumentException failure) {
              completeStatic(item, context, "Native preview could not be persisted: " + message(failure));
              continue;
            }
          } else {
            try {
              disk.validate(response.png(), response.request().size());
            } catch (IOException | IllegalArgumentException failure) {
              completeStatic(item, context, "Invalid native preview: " + message(failure));
              continue;
            }
          }
          cache.put(cacheKey(item.key, context, response.context()), result);
          capturedKey(item.key, context).ifPresent(key -> cache.put(key, result));
          item.future.complete(result);
        } else {
          final var scope = snapshot;
          if (scope != null && scope.registry() == item.key.registry() && canCollect()) persistEmptyStack(scope, response);
          if (response.diagnostic().equals("EMPTY_DEFAULT_STACK")) item.future.complete(missing("NOT_RENDERABLE: empty item stack"));
          else completeStatic(item, context, response.diagnostic());
        }
      }
    } catch (Exception unavailable) {
      for (final var item : runtime)
        if (!item.future.isDone()) try {
          completeStatic(item, context(item.key.registry()), "Client preview failed: " + message(unavailable));
        } catch (Exception failure) {
          item.future.complete(missing(message(failure)));
        }
    }
  }

  private void save(final SnapshotScope scope, final ItemPreviewResponse response) throws IOException {
    final var request = response.request();
    final String key = diskKey(request);
    disk.writeVerified(scope.key(), key, response);
    cache.remove(persistentMemoryKey(scope, request, 64));
    cache.remove(persistentMemoryKey(scope, request, 128));
    logger.debug("Native preview persisted: {} variant {} at {} px, key {}",
        request.resourceId(), request.variant(), request.size(), key);
  }

  private ItemPreviewCache.Key persistentMemoryKey(final SnapshotScope scope, final ItemPreviewRequest request, final int size) {
    return new ItemPreviewCache.Key(request.resourceId(), ResourceKind.ITEM, request.variant(), digest(request.nbt()),
        "", "snapshot-preview:" + scope.key(), size, scope.revision());
  }

  public enum CollectionMode {MISSING, FAILED, INCOMPATIBLE, VALIDATE, NAMES}

  public record CollectionProgress(int registered, int defaults, int variants, int cached, int missing, int failed,
                                   int corrupted,
                                   int stale, int unsupported, int temporary, int localized, int processed,
                                   Map<String, Coverage> breakdown,
                                   int fluidTargets, int fluidReady, int notRenderable, int incompatible, int contentCached) {
  }

  public record Coverage(int total, int ready, int missing, int failed, int unsupported) {
    Coverage add(final PersistentItemPreviews.Status state, final int delta) {
      return new Coverage(total + delta, ready + (state == PersistentItemPreviews.Status.READY ? delta : 0),
          missing + (state == PersistentItemPreviews.Status.NOT_COLLECTED || state == PersistentItemPreviews.Status.STALE
              || state == PersistentItemPreviews.Status.CORRUPTED || state == PersistentItemPreviews.Status.TEMPORARILY_UNAVAILABLE ? delta : 0),
          failed + (state == PersistentItemPreviews.Status.FAILED ? delta : 0),
          unsupported + (state == PersistentItemPreviews.Status.UNSUPPORTED ? delta : 0));
    }
  }

  public CollectionProgress collect(final CollectionMode mode, final java.util.function.BooleanSupplier paused,
                                    final java.util.function.BooleanSupplier cancelled, final java.util.function.Consumer<CollectionProgress> progress) throws Exception {
    final long started = System.nanoTime();
    final String operation = UUID.randomUUID().toString();
    logger.info("Batch preview collection started: {} operation={}", mode, operation);
    try {
      final var result = collectBatch(mode, paused, cancelled, progress, operation);
      logger.info("Batch preview collection {}: {} of {} processed, {} cached, {} missing, {} failed, {} corrupted in {} ms",
          cancelled.getAsBoolean() ? "cancelled" : "finished", result.processed(), result.registered(), result.cached(),
          result.missing(), result.failed(), result.corrupted(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
      if (result.cached() < result.registered() - result.notRenderable())
        logger.info("Preview coverage pending: {} without compatible PNGs, {} stale, {} unsupported, {} temporarily unavailable",
            result.registered() - result.notRenderable() - result.cached(), result.stale(), result.unsupported(), result.temporary());
      return result;
    } catch (PreviewBatchException failure) {
      if (failure.canResume())
        logger.info("Preview collection paused: operation={} reason={}; disk checkpoint retained", operation, failure.getMessage());
      else logger.warn("Preview collection stopped: operation={} reason={}", operation, failure.getMessage(), failure);
      throw failure;
    } catch (InterruptedException | CancellationException ended) {
      logger.info("Preview collection interrupted: operation={}; disk checkpoint retained", operation);
      throw ended;
    } catch (Exception failure) {
      logger.warn("Batch preview collection failed", failure);
      throw failure;
    }
  }

  private CollectionProgress collectBatch(final CollectionMode mode, final java.util.function.BooleanSupplier paused,
                                          final java.util.function.BooleanSupplier cancelled, final java.util.function.Consumer<CollectionProgress> progress, final String operation) throws Exception {
    final var scope = snapshot;
    final var active = observed;
    final boolean validate = mode == CollectionMode.VALIDATE;
    if (!validate) {
      final var blocker = collectionBlocker();
      if (blocker.isPresent())
        throw new PreviewBatchException(PreviewBatchException.Kind.CLIENT_UNAVAILABLE, blocker.get());
    }
    if (scope == null) throw new IOException("Open a compatible project snapshot to validate previews");
    if (mode == CollectionMode.NAMES && !active.itemLocalizationAvailable())
      throw new PreviewBatchException(PreviewBatchException.Kind.RENDERER_UNAVAILABLE, "The active client has not advertised item localization");
    final String language = mode == CollectionMode.NAMES ? active.clientLanguage() : "";
    final String token = canCollect() ? active.previewContext() : null;
    final var registered = scope.registry().entries(ResourceKind.ITEM).stream()
        .filter(entry -> entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME).toList();
    final var defaults = registered.stream()
        .filter(entry -> !knownEmptyItem(entry.id()))
        .map(entry -> new ItemPreviewRequest(entry.id().toString(), 64)).distinct().toList();
    final var items = new LinkedHashSet<>(defaults);
    recipeVariants.stream().filter(variant -> !knownEmptyItem(ResourceLocation.parse(variant.resourceId())))
        .filter(variant -> scope.registry().find(ResourceLocation.parse(variant.resourceId())).stream()
            .anyMatch(entry -> entry.kind() == ResourceKind.ITEM && entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME))
        .distinct().forEach(items::add);
    final int excluded = registered.size() - defaults.size();
    final var coverage = new PreviewCoverage(scope.registry(), registered.size(), items.size() - defaults.size());
    registered.stream().filter(entry -> knownEmptyItem(entry.id())).forEach(entry ->
        coverage.record(new ItemPreviewRequest(entry.id().toString(), 64), PersistentItemPreviews.Status.NOT_RENDERABLE, false, 1));
    final var queue = new ArrayList<CollectionTarget>();
    for (final var item : items) {
      if (cancelled.getAsBoolean() || scope != snapshot) return coverage.report(0);
      final var cachedPreview = readAvailable(scope, item);
      final var stored = cachedPreview.entry();
      final var state = stored.status();
      if (!scope.key().equals(scope.installationKey())) {
        final var representation = new ItemPreviewRequest(item.resourceId(), cachedPreview.resolution(), item.variant(), item.nbt());
        final String representationKey = diskKey(representation);
        if (disk.belongsTo(stored, scope.key(), representationKey) || !scope.verifiedContentKey().isEmpty()
            && disk.belongsTo(stored, scope.verifiedContentKey(), representationKey)) coverage.contentCached();
      }
      if (state == PersistentItemPreviews.Status.NOT_RENDERABLE) rememberEmpty(scope, item);
      final boolean localized = stored.localizedName() != null;
      coverage.record(item, state, localized, 1);
      if (shouldCollect(mode, stored, language)) queue.add(new CollectionTarget(item, state, localized));
    }
    progress.accept(coverage.report(items.size() - queue.size() + excluded));
    logger.debug("Preview cache scan complete: {} candidates, {} queued, {} cached", items.size(), queue.size(), coverage.report(0).cached());
    long nextUpdate = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    long nextProgress = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
    int processed = items.size() - queue.size() + excluded;
    for (int offset = 0; offset < queue.size(); offset += 4) {
      while (paused.getAsBoolean() && !cancelled.getAsBoolean()) Thread.sleep(150);
      if (cancelled.getAsBoolean()) break;
      if (scope != snapshot) return coverage.report(processed);
      if (observed != active || !canCollect() || !Objects.equals(token, active.previewContext())) {
        progress.accept(coverage.report(processed));
        notifyViews();
        final var kind = active.status() == dev.recipeeditor.companionclient.CompanionConnectionStatus.ERROR
            ? PreviewBatchException.Kind.CONNECTION_LOST : PreviewBatchException.Kind.CLIENT_UNAVAILABLE;
        throw new PreviewBatchException(kind,
            collectionBlocker().orElse("Minecraft rendering context changed"));
      }
      final var targets = queue.subList(offset, Math.min(offset + 4, queue.size()));
      final var batch = targets.stream().map(CollectionTarget::request).toList();
      final int batchNumber = offset / 4 + 1;
      final long sending = System.nanoTime();
      logger.debug("Preview batch submitted: operation={} batch={} session={} requested={} connection={}",
          operation, batchNumber, active.previewSessionId(), batch.size(), active.status());
      final List<ItemPreviewResponse> rows;
      try {
        rows = collectBatchWithBackoff(active, batch, token, cancelled);
      } catch (PreviewBatchException stopped) {
        if (cancelled.getAsBoolean() || scope != snapshot) break;
        progress.accept(coverage.report(processed));
        notifyViews();
        logger.debug("Preview batch stopped: operation={} batch={} connection={} elapsedMs={} reason={}",
            operation, batchNumber, active.status(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sending), stopped.getMessage());
        throw stopped;
      }
      if (scope != snapshot) return coverage.report(processed);
      if (rows.size() != batch.size())
        throw new PreviewBatchException(PreviewBatchException.Kind.PROTOCOL, "Invalid preview batch size");
      for (int index = 0; index < rows.size(); index++) {
        final var row = rows.get(index);
        final var item = batch.get(index);
        if (!row.request().equals(item) || (!row.context().isBlank() && !Objects.equals(row.context(), token)))
          throw new PreviewBatchException(PreviewBatchException.Kind.PROTOCOL, "Preview batch identity mismatch or rendering context changed");
      }
      int saved = 0, failed = 0;
      String pausedReason = null;
      for (int index = 0; index < rows.size(); index++) {
        final var row = rows.get(index);
        final var item = row.request();
        final var target = targets.get(index);
        final var before = readAvailable(scope, item).entry();
        var after = before;
        try {
          if (row.status().equals("READY")) {
            save(scope, row);
            saved++;
            after = new PersistentItemPreviews.Entry(PersistentItemPreviews.Status.READY, null, "", row.localizedName());
          } else if (before.status() != PersistentItemPreviews.Status.READY) {
            after = disk.recordFailure(scope.key(), diskKey(item), token, item.size(), row.diagnostic());
            if (after.status() == PersistentItemPreviews.Status.NOT_RENDERABLE) rememberEmpty(scope, item);
            logger.debug("Preview request failed for {} variant {} (cache {}): {}",
                item.resourceId(), item.variant(), after.status(), row.diagnostic());
          }
          if (!row.status().equals("READY")) {
            failed++;
            if (Set.of("NATIVE_MEMORY_EXHAUSTED", "VERTEX_BUFFER_UNAVAILABLE", "RESOURCE_PACK_CHANGED").contains(row.diagnostic()))
              pausedReason = row.diagnostic();
          }
        } catch (IOException | IllegalArgumentException failure) {
          failed++;
          logger.debug("Preview cache write failed for {}", item.resourceId(), failure);
          if (before.status() != PersistentItemPreviews.Status.READY)
            after = new PersistentItemPreviews.Entry(PersistentItemPreviews.Status.TEMPORARILY_UNAVAILABLE, null, "CACHE_WRITE_FAILED");
        }
        coverage.record(item, target.state(), target.localized(), -1);
        coverage.record(item, after.status(), after.localizedName() != null, 1);
      }
      logger.debug("Preview batch persisted: operation={} batch={} session={} requested={} received={} persisted={} failed={} elapsedMs={} connection={}",
          operation, batchNumber, active.previewSessionId(), batch.size(), rows.size(), saved, failed, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sending), active.status());
      processed += batch.size();
      if (pausedReason != null && !cancelled.getAsBoolean()) {
        progress.accept(coverage.report(processed));
        notifyViews();
        throw new PreviewBatchException(PreviewBatchException.Kind.RENDERER_UNAVAILABLE, pausedReason);
      }
      if (System.nanoTime() >= nextProgress) {
        progress.accept(coverage.report(processed));
        nextProgress = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
      }
      if (System.nanoTime() >= nextUpdate) {
        logger.debug("Preview collection processed {} of {} candidates", processed, items.size());
        nextUpdate = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      }
      Thread.sleep(50);
    }
    if (!cancelled.getAsBoolean() && scope == snapshot) collectFluids(scope, coverage, cancelled, paused);
    final var result = coverage.report(processed);
    if (!validate) notifyViews();
    progress.accept(result);
    return result;
  }

  private List<ItemPreviewResponse> awaitBatch(final dev.recipeeditor.companionclient.CompanionConnectionService active,
                                               final List<ItemPreviewRequest> batch) throws PreviewBatchException, InterruptedException {
    final var request = active.itemPreviews(batch);
    try {
      return request.get(10, TimeUnit.SECONDS);
    } catch (ExecutionException failed) {
      final var cause = failed.getCause();
      if (cause instanceof PreviewBatchException typed) throw typed;
      if (cause instanceof TimeoutException)
        throw new PreviewBatchException(PreviewBatchException.Kind.TIMEOUT, "Preview request timed out", cause);
      if (cause instanceof CancellationException)
        throw new PreviewBatchException(PreviewBatchException.Kind.CONNECTION_LOST, "Companion connection closed", cause);
      throw new PreviewBatchException(PreviewBatchException.Kind.PROTOCOL, "Preview request failed", cause);
    } catch (TimeoutException timedOut) {
      request.cancel(false);
      throw new PreviewBatchException(PreviewBatchException.Kind.TIMEOUT, "Preview request timed out", timedOut);
    } catch (CancellationException closed) {
      throw new PreviewBatchException(PreviewBatchException.Kind.CONNECTION_LOST, "Companion connection closed", closed);
    } catch (InterruptedException interrupted) {
      request.cancel(false);
      throw interrupted;
    }
  }

  private void collectFluids(final SnapshotScope scope, final PreviewCoverage coverage,
                             final java.util.function.BooleanSupplier cancelled, final java.util.function.BooleanSupplier paused) throws InterruptedException {
    final var fluids = scope.registry().entries(ResourceKind.FLUID).stream()
        .filter(entry -> entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME).toList();
    coverage.fluidTargets(fluids.size());
    for (final var entry : fluids) {
      while (paused.getAsBoolean() && !cancelled.getAsBoolean() && scope == snapshot) Thread.sleep(100);
      if (cancelled.getAsBoolean() || scope != snapshot) break;
      if (fluid(entry, scope.instance(), scope).source().equals("PERSISTENT_FLUID_SPRITE")) coverage.fluidReady();
    }
    logger.debug("Fluid sprite scan completed: {} of {} ready", coverage.report(0).fluidReady(), fluids.size());
  }

  private List<ItemPreviewResponse> collectBatchWithBackoff(final CompanionConnectionService active,
      final List<ItemPreviewRequest> batch, final String context, final java.util.function.BooleanSupplier cancelled)
      throws Exception {
    final var rows = new ArrayList<>(awaitBatch(active, batch));
    for (final long delay : List.of(100L, 250L)) {
      if (rows.size() != batch.size() || cancelled.getAsBoolean() || !context.equals(active.previewContext())) break;
      final var indexes = new ArrayList<Integer>();
      for (int i = 0; i < batch.size(); i++) {
        final var row = rows.get(i);
        if (row.request().equals(batch.get(i)) && context.equals(row.context())
            && !row.status().equals("READY")
            && (row.diagnostic().equals("CLIENT_PREVIEW_QUEUE_FULL") || row.diagnostic().equals("PNG_ENCODER_BUSY"))) indexes.add(i);
      }
      if (indexes.isEmpty()) break;
      Thread.sleep(delay);
      if (cancelled.getAsBoolean() || observed != active || !context.equals(active.previewContext())) break;
      final var retries = awaitBatch(active, indexes.stream().map(batch::get).toList());
      if (retries.size() != indexes.size())
        throw new PreviewBatchException(PreviewBatchException.Kind.PROTOCOL, "Invalid preview retry batch size");
      for (int i = 0; i < indexes.size(); i++) rows.set(indexes.get(i), retries.get(i));
    }
    return rows;
  }

  private void persistEmptyStack(final SnapshotScope scope, final ItemPreviewResponse response) {
    if (!response.diagnostic().equals("EMPTY_DEFAULT_STACK")) return;
    final var request = response.request();
    if (scope.registry().find(ResourceLocation.parse(request.resourceId())).stream()
        .noneMatch(entry -> entry.kind() == ResourceKind.ITEM)) return;
    try {
      final var stored = disk.recordFailure(scope.key(), diskKey(request), response.context(), request.size(), response.diagnostic());
      if (stored.status() == PersistentItemPreviews.Status.NOT_RENDERABLE) rememberEmpty(scope, request);
    } catch (IOException failure) {
      logger.debug("Could not record empty stack {}", request.resourceId(), failure);
    }
  }

  private void rememberEmpty(final SnapshotScope scope, final ItemPreviewRequest request) {
    if (request.variant().equals("default")) scope.emptyItems().add(ResourceLocation.parse(request.resourceId()));
  }

  private boolean shouldCollect(final CollectionMode mode, final PersistentItemPreviews.Entry stored, final String language) {
    final var state = stored.status();
    if (state == PersistentItemPreviews.Status.NOT_RENDERABLE) return false;
    return switch (mode) {
      case MISSING ->
          state == PersistentItemPreviews.Status.NOT_COLLECTED || state == PersistentItemPreviews.Status.STALE
              || state == PersistentItemPreviews.Status.CORRUPTED || state == PersistentItemPreviews.Status.TEMPORARILY_UNAVAILABLE;
      case FAILED -> state == PersistentItemPreviews.Status.FAILED
          || stored.diagnostic().equals(PersistentItemPreviews.ENDER_IO_EMPTY_MODEL);
      case INCOMPATIBLE ->
          state == PersistentItemPreviews.Status.STALE || state == PersistentItemPreviews.Status.CORRUPTED
              || state == PersistentItemPreviews.Status.INCOMPATIBLE;
      case NAMES -> state != PersistentItemPreviews.Status.UNSUPPORTED && state != PersistentItemPreviews.Status.INCOMPATIBLE
          && (stored.localizedName() == null || !stored.localizedName().language().equals(language));
      case VALIDATE -> false;
    };
  }

  private void completeStatic(final Pending pending, final Context context, final String clientDiagnostic) {
    try {
      renderStatic(pending, context, clientDiagnostic);
    } catch (Exception unavailable) {
      final String diagnostic = clientDiagnostic + "; static model: " + message(unavailable);
      if (!pending.key.nbt().isEmpty()) {
        pending.future.complete(missing(diagnostic));
        return;
      }
      try {
        final var entries = context.registry.find(context.item(pending.key)).stream().filter(entry -> entry.kind() == ResourceKind.ITEM).toList();
        if (entries.size() == 1) {
          // The item model must establish generated layers. Runtime baked sprites can be a single face of a 3D model.
          final var id = entries.getFirst().id();
          final var generated = new ModelTextureResolver(context.registry.assetCatalog()).model(id.namespace() + ":item/" + id.path());
          if (generated.status() != ResourceVisual.Status.READY || !generated.explanation().equals("Generated item layers")) {
            pending.future.complete(missing(diagnostic + "; no verified flat item model"));
            return;
          }
          final var preview = frames.previewAsync(generated, pending.key.root()).get(5, TimeUnit.SECONDS);
          if (preview.png().length > 0 && pending.key.epoch() == epoch.get()) {
            final var result = new ItemPreviewCache.Image(preview.png(), "STATIC_TEXTURE", diagnostic + "; " + preview.explanation());
            cache.put(cacheKey(pending.key, context, "offline"), result);
            pending.future.complete(result);
            return;
          }
        }
        pending.future.complete(missing(diagnostic));
      } catch (Exception fallback) {
        pending.future.complete(missing(diagnostic + "; texture fallback: " + message(fallback)));
      }
    }
  }

  private void renderStatic(final Pending pending, final Context context, final String clientDiagnostic) throws Exception {
    if (pending.consumers.get() == 0) {
      pending.future.cancel(false);
      return;
    }
    final var itemId = context.item(pending.key);
    final var circuit = pending.key.variant().equals("components")
        ? circuitModels.resolveComponents(context.registry.assetCatalog(), itemId, pending.key.nbt())
        : circuitModels.resolve(context.registry.assetCatalog(), itemId, pending.key.nbt());
    if (circuit.isPresent()) {
      final var preview = frames.previewAsync(circuit.orElseThrow(), pending.key.root()).get(5, TimeUnit.SECONDS);
      if (preview.png().length == 0) throw new IOException(preview.explanation());
      if (pending.key.epoch() != epoch.get()) {
        pending.future.complete(missing("CLIENT_CONTEXT_CHANGED"));
        return;
      }
      final var result = new ItemPreviewCache.Image(preview.png(), "GTCEU_CIRCUIT_MODEL", "Exact programmed circuit model predicate; " + clientDiagnostic);
      cache.put(cacheKey(pending.key, context, "offline"), result);
      pending.future.complete(result);
      return;
    }
    if (!pending.key.nbt().isEmpty() && !chargePayload(itemId, pending.key.nbt())) {
      pending.future.complete(missing("Exact ItemStack requires Minecraft Client; " + clientDiagnostic));
      return;
    }
    final var model = context.model(itemId);
    final boolean equivalent = !pending.key.nbt().isEmpty() && verifiedChargeModel(context, model);
    if (!pending.key.nbt().isEmpty() && !equivalent) {
      pending.future.complete(missing("Exact ItemStack requires Minecraft Client; unverified model; " + clientDiagnostic));
      return;
    }
    final var entries = context.registry.find(itemId).stream().filter(e -> e.kind() == ResourceKind.ITEM).toList();
    final var loader = new InventoryModelTextures(frames);
    final var generated = context.dynamic.get(itemId);
    final var textures = generated == null ? loader.load(model, entries.size() == 1 ? entries.getFirst() : null, pending.key.root()) : loader.load(generated, entries.size() == 1 ? entries.getFirst() : null, pending.key.root());
    final boolean untinted = textures.tintUnknown();
    if (untinted && (equivalent || generated != null)) throw new IOException("TINT_UNKNOWN: verified geometry needs a Minecraft Client color");
    final String diagnostic = clientDiagnostic + "; actual item model; static GUI approximation"
        + (untinted ? "; client tint unavailable" : "") + (generated == null ? "" : "; GT8 material template: " + generated.identity());
    byte[] png;
    try {
      final var pixels = equivalent ? new ObjInventoryRenderer().renderGeometry(model, textures.images(), textures.tinted(), pending.key.size()) :
          renderer.render(model, textures.images(), textures.tinted(), pending.key.size()).get(5, TimeUnit.SECONDS);
      final var image = new BufferedImage(pixels.width(), pixels.height(), BufferedImage.TYPE_INT_ARGB);
      image.setRGB(0, 0, pixels.width(), pixels.height(), pixels.argb(), 0, pixels.width());
      final var output = new ByteArrayOutputStream();
      ImageIO.write(image, "PNG", output);
      png = output.toByteArray();
    } catch (Exception unavailable) {
      if (model.kind() != InventoryItemModel.Kind.GENERATED_2D || !model.gui().equals(GuiDisplayTransform.identity()))
        throw unavailable;
      final var result = new ItemPreviewCache.Image(textures.images().get(model.layers().layers().getFirst().source()), "STATIC_TEXTURE", "Generated 2D item texture; 3D snapshot unavailable: " + message(unavailable));
      pending.future.complete(result);
      return;
    }
    final var result = new ItemPreviewCache.Image(png, untinted ? "STATIC_UNTINTED_MODEL" : equivalent ? "VERIFIED_EQUIVALENT_MODEL" :
        model.kind() == InventoryItemModel.Kind.GENERATED_2D ? "STATIC_ITEM_MODEL_2D" : "STATIC_ITEM_MODEL_3D", diagnostic);
    if (pending.key.epoch() != epoch.get()) {
      pending.future.complete(missing("CLIENT_CONTEXT_CHANGED"));
      return;
    }
    // Static fallback must never mask a later native response under the native cache key.
    cache.put(cacheKey(pending.key, context, "offline"), result);
    pending.future.complete(result);
  }

  private boolean chargePayload(final ResourceLocation id, final String nbt) {
    if (!id.namespace().equals("bloodmagic") || !Set.of("shaped_charge", "shaped_charge_deep", "aug_shaped_charge").contains(id.path()))
      return false;
    final String start = "{anointment_holder:{anointments:[{", end = "}]}}";
    if (!nbt.startsWith(start) || !nbt.endsWith(end)) return false;
    final var values = new HashMap<String, String>();
    for (final String field : nbt.substring(start.length(), nbt.length() - end.length()).split(",", -1)) {
      final int colon = field.indexOf(':');
      if (colon < 1 || values.putIfAbsent(field.substring(0, colon), field.substring(colon + 1)) != null) return false;
    }
    return values.size() == 4 && "1".equals(values.get("damage")) && "1".equals(values.get("max_damage"))
        && values.getOrDefault("level", "").matches("[12]")
        && values.getOrDefault("key", "").matches("\"bloodmagic:(?:fortune|silk_touch|smelting|voiding)\"");
  }

  private boolean verifiedChargeModel(final Context context, final InventoryItemModel model) {
    final var sources = model.sources().stream().filter(source -> source.internalPath().startsWith("assets/bloodmagic/")).toList();
    return model.kind() == InventoryItemModel.Kind.GEOMETRY && sources.size() == 3 && sources.stream().allMatch(source ->
        context.verifiedChargeArchives.computeIfAbsent(source.container(), this::knownBloodMagicArchive));
  }

  private boolean knownBloodMagicArchive(final Path file) {
    try (final var input = Files.newInputStream(file)) {
      final var sha = MessageDigest.getInstance("SHA-256");
      final var buffer = new byte[65536];
      int count;
      while ((count = input.read(buffer)) != -1) sha.update(buffer, 0, count);
      return HexFormat.of().formatHex(sha.digest()).equals("8bf5750c4ff10b13f1cfc57efeadb321e11d52a882c3905006dfe3287c3bedf0");
    } catch (IOException | NoSuchAlgorithmException unavailable) {
      return false;
    }
  }

  private ItemPreviewCache.Image fluid(final RegistryEntry entry, final Path root, final SnapshotScope scope) {
    final String oldKey = "fluid|" + entry.id() + "|64";
    final boolean hasVisual = !entry.visual().layers().isEmpty();
    final String key = hasVisual ? oldKey + "|" + digest(entry.visual().layers().toString()) : oldKey;
    if (scope != null) {
      final var saved = disk.read(scope.previousKey(), key, 64, "fluid-asset-v1");
      final var compatible = saved.status() == PersistentItemPreviews.Status.READY ? saved
          : disk.read(scope.legacyKey(), key, 64, "fluid-asset-v1");
      if (compatible.status() == PersistentItemPreviews.Status.READY)
        return new ItemPreviewCache.Image(compatible.png(), "PERSISTENT_FLUID_SPRITE", "Verified fluid sprite · " + compatible.diagnostic());
    }
    final var found = frames.preview(entry.visual(), root);
    if (found.png().length == 0) return missing(found.explanation());
    if (scope != null && (found.status() == ResourceVisual.Status.READY
        || found.status() == ResourceVisual.Status.TEXTURE_SAMPLE)) {
      try {
        final byte[] png = fluidPng(found.png());
        disk.write(scope.previousKey(), key, "fluid-asset-v1", 64, png, found.explanation());
        return new ItemPreviewCache.Image(png, "PERSISTENT_FLUID_SPRITE", found.explanation());
      } catch (IOException | IllegalArgumentException failure) {
        logger.debug("Could not persist fluid sprite {}", entry.id(), failure);
      }
    }
    return new ItemPreviewCache.Image(found.png(), "STATIC_TEXTURE", found.explanation());
  }

  private byte[] fluidPng(final byte[] input) throws IOException {
    final var image = ImageIO.read(new ByteArrayInputStream(input));
    if (image == null) throw new IOException("Fluid sprite cannot be decoded");
    final var output = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
    final double ratio = 64.0 / Math.max(image.getWidth(), image.getHeight());
    final int width = Math.max(1, (int) Math.round(ratio * image.getWidth())), height = Math.max(1, (int) Math.round(ratio * image.getHeight()));
    final var graphics = output.createGraphics();
    try {
      graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
      graphics.drawImage(image, (64 - width) / 2, (64 - height) / 2, width, height, null);
    } finally {
      graphics.dispose();
    }
    final var png = new ByteArrayOutputStream();
    ImageIO.write(output, "PNG", png);
    return png.toByteArray();
  }

  private void poll() {
    if (closed) return;
    try {
      final var active = client;
      final String token = active != null && active.itemPreviewsAvailable() ? active.previewContext() : "offline";
      boolean runtimeChanged = !token.equals(liveContext);
      liveContext = token;
      if (active != null && active.itemPreviewsAvailable() && System.nanoTime() - refreshed > TimeUnit.SECONDS.toNanos(10)) {
        runtimeChanged = true;
        refreshed = System.nanoTime();
      }
      boolean filesChanged = false;
      for (final var context : contexts.values()) if (context.changed()) filesChanged = true;
      if (runtimeChanged) epoch.incrementAndGet();
      if (runtimeChanged || filesChanged) {
        if (filesChanged) cache.clear();
        else cache.clearSession();
        frames.clear();
        notifyViews();
      }
    } catch (Exception ignored) {
      cache.clear();
    }
  }

  private void notifyViews() {
    try {
      Platform.runLater(() -> revision.set(revision.get() + 1));
    } catch (IllegalStateException notStarted) {/* No mounted previews before FX startup. */}
  }

  private ItemPreviewCache.Image missing(final String message) {
    return new ItemPreviewCache.Image(new byte[0], "PLACEHOLDER", message);
  }

  private String message(final Throwable error) {
    Throwable cause = error;
    while (cause.getCause() != null) cause = cause.getCause();
    return cause.getClass().getSimpleName() + ": " + Objects.toString(cause.getMessage(), "Preview unavailable");
  }

  private static String digest(final String text) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  @Override
  public void close() {
    synchronized (pending) {
      closed = true;
      pending.values().forEach(p -> p.future.cancel(false));
      pending.clear();
    }
    if (observed != null) observed.removeListener(connectionListener);
    worker.shutdownNow();
    decoder.shutdownNow();
    frames.close();
    cache.clear();
  }
}
