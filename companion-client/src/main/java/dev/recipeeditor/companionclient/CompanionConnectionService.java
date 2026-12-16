package dev.recipeeditor.companionclient;

import com.google.gson.JsonObject;
import dev.recipeeditor.companionprotocol.*;
import dev.recipeeditor.companionprotocol.RuntimeData.*;
import dev.recipeeditor.core.importing.ModpackDefinition;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * All socket I/O runs on one worker. Cancellation closes the socket to release blocked reads.
 */
public final class CompanionConnectionService implements AutoCloseable, ItemPreviewClient {
  private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("companion-client", 0).factory());
  private final List<Consumer<CompanionConnectionStatus>> listeners = new CopyOnWriteArrayList<>();
  private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("companion-heartbeat", 0).factory());
  private final java.util.concurrent.atomic.AtomicBoolean heartbeatPending = new java.util.concurrent.atomic.AtomicBoolean();
  private final ProtocolCodec codec = new ProtocolCodec();
  private volatile Socket socket;
  private volatile CompanionConnectionStatus status = CompanionConnectionStatus.DISCONNECTED;
  private volatile boolean cancelled;
  private volatile SessionCredentials credentials;
  private volatile Path previewInstance;
  private String companionVersion = "";
  private boolean materialsSupported;
  private volatile boolean gregTechRefreshSupported;
  private volatile boolean previewsSupported;
  private volatile String previewContext = "";
  private volatile String rendererState = "UNKNOWN", lastPreviewError = "";
  private volatile String clientLanguage = "";
  private volatile Set<String> capabilityIds = Set.of();
  private volatile Map<String, String> connectionEnvironment = Map.of();
  private volatile int connectionProtocol;
  private volatile boolean snapshotReady;
  private volatile ValidationBasis validationBasis;

  private record ValidationBasis(Socket socket, Environment environment, String snapshotId) {}
  private final java.util.concurrent.atomic.AtomicLong previewRequested = new java.util.concurrent.atomic.AtomicLong(), previewSent = new java.util.concurrent.atomic.AtomicLong(), previewTransferred = new java.util.concurrent.atomic.AtomicLong(), previewFailed = new java.util.concurrent.atomic.AtomicLong();

  public String previewStatistics() {
    return "requested=" + previewRequested.get() + ", sent=" + previewSent.get() + ", PNG transferred=" + previewTransferred.get() + ", failed=" + previewFailed.get();
  }

  private final Semaphore previewSlots = new Semaphore(8);
  private final Set<CompletableFuture<List<ItemPreviewResponse>>> previewFutures = ConcurrentHashMap.newKeySet();
  private final long syncKeepaliveNanos;
  private final long viewerIdleNanos;
  private final List<CompanionRuntimeProfile> runtimeProfiles;
  private final Set<String> pendingKeepalives = new HashSet<>();

  public CompanionConnectionService() {
    this(java.time.Duration.ofSeconds(30));
  }

  public CompanionConnectionService(final List<CompanionRuntimeProfile> runtimeProfiles) {
    this(java.time.Duration.ofSeconds(30), runtimeProfiles);
  }

  CompanionConnectionService(final java.time.Duration keepaliveInterval) {
    this(keepaliveInterval, CompanionRuntimeProfile.supported());
  }

  private CompanionConnectionService(final java.time.Duration keepaliveInterval, final List<CompanionRuntimeProfile> runtimeProfiles) {
    this(keepaliveInterval, runtimeProfiles, java.time.Duration.ofMinutes(2));
  }

  CompanionConnectionService(final java.time.Duration keepaliveInterval, final List<CompanionRuntimeProfile> runtimeProfiles,
                             final java.time.Duration viewerIdleTimeout) {
    viewerIdleNanos = viewerIdleTimeout.toNanos();
    if (viewerIdleNanos <= 0) throw new IllegalArgumentException("Positive viewer idle timeout required");
    this.runtimeProfiles = List.copyOf(runtimeProfiles);
    syncKeepaliveNanos = keepaliveInterval.toNanos();
    if (syncKeepaliveNanos <= 0) throw new IllegalArgumentException("Positive keepalive interval required");
    heartbeat.scheduleWithFixedDelay(this::scheduleHeartbeat, 5, 5, TimeUnit.SECONDS);
  }

  private void scheduleHeartbeat() {
    if (status != CompanionConnectionStatus.CONNECTED || !heartbeatPending.compareAndSet(false, true)) return;
    try {
      worker.execute(this::sendHeartbeat);
    } catch (RejectedExecutionException ended) {
      heartbeatPending.set(false);
    }
  }

  private void sendHeartbeat() {
    final long revision = connectionRevision.get();
    try {
      if (status == CompanionConnectionStatus.CONNECTED) request(MessageType.PING, new JsonObject(), MessageType.PONG);
    } catch (Exception lost) {
      if (connectionRevision.get() == revision) {
        logger.warn("Companion heartbeat lost: session={} reason={}", previewSessionId(), lost.getClass().getSimpleName());
        closeSocket();
        state(cancelled ? CompanionConnectionStatus.DISCONNECTED : CompanionConnectionStatus.ERROR);
      }
    } finally {
      heartbeatPending.set(false);
    }
  }

  public CompanionConnectionStatus status() {
    return status;
  }

  public String companionVersion() {
    return companionVersion;
  }

  public int protocolVersion() {
    return connectionProtocol;
  }

  public String companionBuild() {
    return connectionEnvironment.getOrDefault("companionBuild", "");
  }

  public void addListener(final Consumer<CompanionConnectionStatus> listener) {
    listeners.add(listener);
  }

  public void removeListener(final Consumer<CompanionConnectionStatus> listener) {
    listeners.remove(listener);
  }

  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(CompanionConnectionService.class);

  private void state(final CompanionConnectionStatus value) {
    final var previous = status;
    status = value;
    if (previous != value) logger.info("Desktop Companion connection {} → {}", previous, value);
    listeners.forEach(listener -> listener.accept(value));
  }

  public CompletableFuture<Void> connect(final Path sessionFile) {
    return connect(sessionFile, null);
  }

  private final java.util.concurrent.atomic.AtomicLong connectionRevision = new java.util.concurrent.atomic.AtomicLong();

  public CompletableFuture<Void> connect(final Path sessionFile, final Path expectedInstance) {
    return connect(sessionFile, expectedInstance, null);
  }

  public CompletableFuture<Void> connectToProject(final Path sessionFile, final ModpackDefinition project) {
    return connect(sessionFile, project.gameDirectory(), project);
  }

  private CompletableFuture<Void> connect(final Path sessionFile, final Path expectedInstance, final ModpackDefinition project) {
    final long revision = connectionRevision.incrementAndGet();
    return CompletableFuture.runAsync(() -> {
      try {
        final var file = sessionFile.toRealPath();
        final var instance = file.endsWith(Path.of("config", "mre_companion", "session.json")) ? file.getParent().getParent().getParent() : null;
        if (expectedInstance != null && !expectedInstance.toRealPath().equals(instance))
          throw new IOException("Companion session file does not belong to the selected Minecraft instance");
        open(SessionCredentials.load(file), instance, revision, project);
      } catch (Exception failure) {
        failConnection(revision, failure);
      }
    }, worker);
  }

  public CompletableFuture<Void> connect(final SessionCredentials session) {
    final long revision = connectionRevision.incrementAndGet();
    return CompletableFuture.runAsync(() -> {
      try {
        open(session, null, revision, null);
      } catch (Exception failure) {
        failConnection(revision, failure);
      }
    }, worker);
  }

  private synchronized void failConnection(final long revision, final Exception failure) {
    verifyConnectionRevision(revision);
    previewInstance = null;
    cancelled = false;
    fail(failure);
  }

  private void verifyConnectionRevision(final long revision) {
    if (connectionRevision.get() != revision) throw new CancellationException("Companion connection superseded");
  }

  private synchronized Socket beginConnection(final SessionCredentials session, final Path instance, final long revision) {
    verifyConnectionRevision(revision);
    closeSocket();
    pendingKeepalives.clear();
    cancelled = false;
    credentials = Objects.requireNonNull(session);
    previewInstance = instance;
    final var connected = new Socket();
    socket = connected;
    state(CompanionConnectionStatus.CONNECTING);
    return connected;
  }

  private void open(final SessionCredentials session, final Path instance, final long revision, final ModpackDefinition project) throws IOException {
    final var connected = beginConnection(session, instance, revision);
    connected.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), session.port()), 3000);
    connected.setSoTimeout(5000);
    final String nonce = SessionCredentials.nonce();
    final var hello = new JsonObject();
    hello.addProperty("clientNonce", nonce);
    final var challenge = request(MessageType.HANDSHAKE, hello, MessageType.HANDSHAKE_RESPONSE);
    final String server = ProtocolCodec.required(challenge, "serverNonce");
    if (!session.sessionId().equals(ProtocolCodec.required(challenge, "sessionId")) || !session.matches(session.proof("server", nonce, server), ProtocolCodec.required(challenge, "proof")))
      throw new ProtocolException("Companion server authentication failed");
    final var auth = new JsonObject();
    auth.addProperty("proof", session.proof("client", nonce, server));
    final var response = request(MessageType.HANDSHAKE, auth, MessageType.HANDSHAKE_RESPONSE);
    if (!response.has("authenticated") || !response.get("authenticated").getAsBoolean())
      throw new ProtocolException("Authentication rejected");
    if (project != null) verifyProject(response, project, instance);
    connected.setSoTimeout(15000);
    completeHandshake(session, revision, response);
  }

  private void verifyProject(final JsonObject response, final ModpackDefinition project, final Path instance) throws IOException {
    final var environment = response.getAsJsonObject("environment");
    if (environment == null || !environment.has("minecraftVersion")) {
      if (project.minecraftVersion().value().equals("1.20.1") && project.loader().type().name().equals("FORGE")) return;
      throw new ProtocolException("Companion did not provide a Minecraft runtime identity");
    }
    final String version = ProtocolCodec.required(environment, "minecraftVersion");
    final String loader = environment.has("loader") ? ProtocolCodec.required(environment, "loader")
        : version.equals("1.20.1") ? "FORGE" : "UNKNOWN";
    if (!version.equals(project.minecraftVersion().value()) || !loader.equals(project.loader().type().name())) {
      throw new ProtocolException("Companion is " + version + " / " + loader + ", project is "
          + project.minecraftVersion().value() + " / " + project.loader().type().name());
    }
    final String loaderVersion = ProtocolCodec.required(environment, "loaderVersion");
    if (!loaderVersion.equals(project.loader().version()))
      throw new ProtocolException("Companion loader version " + loaderVersion + " differs from project " + project.loader().version());
    if (environment.has("sourceInstance") && !Path.of(ProtocolCodec.required(environment, "sourceInstance")).toRealPath().equals(instance)) {
      throw new ProtocolException("Companion reports a different Minecraft instance");
    }
  }

  private synchronized void completeHandshake(final SessionCredentials session, final long revision, final JsonObject response) throws ProtocolException {
    verifyConnectionRevision(revision);
    capabilityIds = Set.of();
    connectionEnvironment = Map.of();
    connectionProtocol = session.protocolVersion();
    previewsSupported = false;
    materialsSupported = false;
    gregTechRefreshSupported = false;
    rendererState = "UNKNOWN";
    snapshotReady = false;
    lastPreviewError = "";
    previewContext = "";
    clientLanguage = "";
    companionVersion = ProtocolCodec.required(response, "companionVersion");
    updateCapabilities(response);
    logger.info("Companion handshake complete: version {}, protocol {}, capabilities {}", companionVersion, connectionProtocol, capabilityIds);
    connected();
  }

  public boolean itemPreviewsAvailable() {
    return status == CompanionConnectionStatus.CONNECTED && socket != null && previewsSupported
        && ("READY".equals(rendererState) || "UNKNOWN".equals(rendererState));
  }

  private void updateCapabilities(final JsonObject payload) {
    final var previous = capabilityIds;
    final String oldState = rendererState, oldContext = previewContext, oldLanguage = clientLanguage;
    final boolean previousSnapshot = snapshotReady;
    final var oldEnvironment = connectionEnvironment;
    if (payload.has("capabilities")) {
      final var ids = new TreeSet<String>();
      payload.getAsJsonArray("capabilities").forEach(id -> ids.add(id.getAsString()));
      capabilityIds = Set.copyOf(ids);
      previewsSupported = ids.contains("item-previews-v1");
      materialsSupported = ids.contains("materials-v1");
      gregTechRefreshSupported = ids.contains("gtceu-refresh-v1");
    }
    if (payload.has("rendererState")) rendererState = payload.get("rendererState").getAsString();
    if (payload.has("clientLanguage")) clientLanguage = payload.get("clientLanguage").getAsString();
    if (payload.has("previewContext")) previewContext = payload.get("previewContext").getAsString();
    if (payload.has("snapshotReady")) snapshotReady = payload.get("snapshotReady").getAsBoolean();
    if (payload.has("protocolVersion")) connectionProtocol = payload.get("protocolVersion").getAsInt();
    if (payload.has("environment")) {
      final var entries = new TreeMap<String, String>();
      payload.getAsJsonObject("environment").entrySet().forEach(e -> entries.put(e.getKey(), e.getValue().getAsString()));
      connectionEnvironment = Map.copyOf(entries);
    }
    if (status == CompanionConnectionStatus.CONNECTED && (!previous.equals(capabilityIds) || !oldState.equals(rendererState)
        || !oldContext.equals(previewContext) || !oldLanguage.equals(clientLanguage) || previousSnapshot != snapshotReady || !oldEnvironment.equals(connectionEnvironment)))
      state(status);
  }

  public boolean itemLocalizationAvailable() {
    return itemPreviewsAvailable() && capabilityIds.contains("item-localization-v1");
  }

  public String clientLanguage() {
    return clientLanguage;
  }

  public String capabilitySummary() {
    if (status != CompanionConnectionStatus.CONNECTED && status != CompanionConnectionStatus.SYNCHRONIZING)
      return "Companion: " + status;
    return "Companion " + companionVersion + " · Protocol " + connectionProtocol + " · Authenticated\nMinecraft " + connectionEnvironment.getOrDefault("minecraftVersion", "UNKNOWN")
        + " · " + connectionEnvironment.getOrDefault("loader", "FORGE") + " " + connectionEnvironment.getOrDefault("loaderVersion", "UNKNOWN") + " · " + connectionEnvironment.getOrDefault("physicalDistribution", "UNKNOWN")
        + " / " + connectionEnvironment.getOrDefault("sessionType", "UNKNOWN") + "\nBuild SHA-256: " + connectionEnvironment.getOrDefault("companionBuild", "UNKNOWN") + " · Git: " + connectionEnvironment.getOrDefault("gitRevision", "UNKNOWN")
        + "\nRegistry/recipes: " + (snapshotReady ? "READY" : "Awaiting local world or server status") + " · Renderer: " + rendererState
        + "\nCapabilities: " + new TreeSet<>(capabilityIds)
        + (capabilityIds.contains(dev.recipeeditor.companionprotocol.RecipeViewSlots.CAPABILITY)
            ? "\nRecipe viewers: " + connectionEnvironment.getOrDefault("recipeViewSources", "UNKNOWN") : "")
        + (lastPreviewError.isBlank() ? "" : "\nLast preview error: " + lastPreviewError);
  }

  public CompletableFuture<Void> refreshCapabilities() {
    return CompletableFuture.runAsync(() -> {
      if (status != CompanionConnectionStatus.CONNECTED) return;
      try {
        request(MessageType.PING, new JsonObject(), MessageType.PONG);
      } catch (IOException failure) {
        fail(failure);
      }
    }, worker);
  }

  public String previewContext() {
    return previewContext;
  }

  public String previewSessionId() {
    final var current = credentials;
    return current == null ? "none" : current.sessionId();
  }

  /**
   * One attempt against the already authenticated localhost session, never a fresh session file.
   */
  public CompletableFuture<Boolean> reconnectPreviewSession(final String sessionId) {
    final var previous = credentials;
    final var instance = previewInstance;
    final long revision = connectionRevision.get();
    if (status != CompanionConnectionStatus.ERROR || cancelled || previous == null || !previous.sessionId().equals(sessionId))
      return CompletableFuture.completedFuture(false);
    return CompletableFuture.supplyAsync(() -> {
      if (connectionRevision.get() != revision || status != CompanionConnectionStatus.ERROR || cancelled) return false;
      try {
        open(previous, instance, revision, null);
        return true;
      } catch (CancellationException superseded) {
        return false;
      } catch (IOException failure) {
        if (connectionRevision.get() == revision) {
          closeSocket();
          logger.debug("Companion reconnect unavailable: session={} reason={}", sessionId, failure.getClass().getSimpleName());
          state(CompanionConnectionStatus.ERROR);
        }
        return false;
      }
    }, worker);
  }

  public boolean matchesPreviewSession(final String sessionId) {
    final var current = credentials;
    return itemPreviewsAvailable() && current != null && current.sessionId().equals(sessionId);
  }

  public boolean matchesPreviewInstance(final Path instance) {
    return itemPreviewsAvailable() && instance.equals(previewInstance);
  }

  @Override
  public String previewUnavailableReason() {
    if (status == CompanionConnectionStatus.CONNECTED)
      return itemPreviewsAvailable() ? "CLIENT_CONNECTED; item-previews-v1 available" : switch (rendererState) {
        case "DEDICATED_SERVER" -> "DEDICATED_SERVER: use the physical Minecraft client for images";
        case "RESOURCE_INITIALIZATION_PENDING", "CLIENT_MODULE_PENDING", "RESOURCE_RELOAD_IN_PROGRESS",
             "INITIALIZATION_FAILED", "CLOSED", "NATIVE_MEMORY_EXHAUSTED", "VERTEX_BUFFER_UNAVAILABLE" -> rendererState;
        default ->
            "CLIENT_PREVIEW_CAPABILITY_MISSING: Companion " + companionVersion + " (protocol " + connectionProtocol + ") did not advertise item-previews-v1";
      };
    if (status == CompanionConnectionStatus.SYNCHRONIZING)
      return "CLIENT_SYNCHRONIZING: previews resume after synchronization";
    return "CLIENT_" + status + ": connect the running Minecraft client session in Runtime; a saved snapshot is not a live renderer";
  }

  public CompletableFuture<List<ItemPreviewResponse>> itemPreviews(final List<ItemPreviewRequest> items) {
    final var requests = List.copyOf(items);
    if (requests.isEmpty() || requests.size() > 4)
      return CompletableFuture.failedFuture(new IllegalArgumentException("Batch limit: 1..4"));
    if (!capabilityIds.contains("item-preview-components-v1") && requests.stream().anyMatch(row -> row.variant().equals("components"))) {
      final var available = requests.stream().filter(row -> !row.variant().equals("components")).toList();
      final var pending = available.isEmpty() ? CompletableFuture.completedFuture(List.<ItemPreviewResponse>of()) : itemPreviews(available);
      return pending.thenApply(results -> {
        final var responses = results.iterator();
        return requests.stream().map(row -> row.variant().equals("components")
            ? ItemPreviewResponse.error(row, previewContext(), "ITEMSTACK_VARIANT_UNAVAILABLE") : responses.next()).toList();
      });
    }
    previewRequested.addAndGet(requests.size());
    if (!itemPreviewsAvailable())
      return CompletableFuture.failedFuture(new PreviewBatchException(PreviewBatchException.Kind.CLIENT_UNAVAILABLE, previewUnavailableReason()));
    if (!previewSlots.tryAcquire())
      return CompletableFuture.failedFuture(new PreviewBatchException(PreviewBatchException.Kind.RENDERER_UNAVAILABLE, "Preview queue full"));
    final long revision = connectionRevision.get();
    final var result = new CompletableFuture<List<ItemPreviewResponse>>();
    previewFutures.add(result);
    result.whenComplete((value, error) -> {
      previewFutures.remove(result);
      if (error != null) previewFailed.addAndGet(requests.size());
    });
    try {
      worker.execute(() -> {
        try {
          if (result.isDone()) return;
          verifyConnectionRevision(revision);
          final var connected = socket;
          if (!itemPreviewsAvailable() || connected == null)
            throw new PreviewBatchException(PreviewBatchException.Kind.CLIENT_UNAVAILABLE, previewUnavailableReason());
          final var payload = new JsonObject();
          payload.add("items", ProtocolCodec.GSON.toJsonTree(requests));
          connected.setSoTimeout(6000);
          final var response = request(MessageType.ITEM_PREVIEW_REQUEST, payload, MessageType.ITEM_PREVIEW_RESPONSE);
          if (!response.keySet().equals(Set.of("items")) || !response.get("items").isJsonArray() || response.getAsJsonArray("items").size() != requests.size())
            throw new ProtocolException("Invalid preview batch response");
          final var rows = new ArrayList<ItemPreviewResponse>();
          int index = 0;
          for (final var item : response.getAsJsonArray("items")) {
            final var row = ProtocolCodec.GSON.fromJson(item, ItemPreviewResponse.class);
            if (!row.request().equals(requests.get(index++))) throw new ProtocolException("Preview identity mismatch");
            rows.add(row);
            if (row.status().equals("READY")) {
              previewContext = row.context();
              previewTransferred.incrementAndGet();
            } else {
              lastPreviewError = row.diagnostic();
              previewFailed.incrementAndGet();
            }
          }
          result.complete(List.copyOf(rows));
        } catch (CancellationException ended) {
          result.completeExceptionally(ended);
        } catch (PreviewBatchException unavailable) {
          lastPreviewError = unavailable.getMessage();
          result.completeExceptionally(unavailable);
        } catch (Exception failure) {
          final var kind = failure instanceof SocketTimeoutException ? PreviewBatchException.Kind.TIMEOUT
              : failure instanceof IOException && !(failure instanceof ProtocolException) ? PreviewBatchException.Kind.CONNECTION_LOST
              : PreviewBatchException.Kind.PROTOCOL;
          final String detail = kind + " during preview batch (" + failure.getClass().getSimpleName() + ")";
          lastPreviewError = detail;
          logger.warn("Companion preview transport stopped: {}", detail);
          if (connectionRevision.get() == revision) {
            closeSocket();
            state(cancelled ? CompanionConnectionStatus.DISCONNECTED : CompanionConnectionStatus.ERROR);
          }
          result.completeExceptionally(new PreviewBatchException(kind, detail, failure));
        } finally {
          previewSlots.release();
          final var connected = socket;
          if (connected != null) try {
            connected.setSoTimeout(15000);
          } catch (IOException ignored) {
          }
        }
      });
    } catch (RejectedExecutionException ended) {
      previewSlots.release();
      result.completeExceptionally(ended);
    }
    return result.orTimeout(8, TimeUnit.SECONDS);
  }

  public boolean recipeValidationAvailable() {
    return status == CompanionConnectionStatus.CONNECTED && capabilityIds.contains("recipe-validation-v1");
  }

  public boolean recipeValidationAvailable(final Snapshot snapshot) {
    return recipeValidationAvailable() && matchingValidationBasis(snapshot) != null;
  }

  private ValidationBasis matchingValidationBasis(final Snapshot snapshot) {
    final var basis = validationBasis;
    if (snapshot == null || basis == null || basis.socket() != socket) return null;
    final var environment = snapshot.environment();
    return basis.environment().sessionId().equals(environment.sessionId())
        && basis.environment().generation() == environment.generation() ? basis : null;
  }

  public CompletableFuture<String> validateRecipe(final Snapshot snapshot, final String id, final String json) {
    final long revision = connectionRevision.get();
    return CompletableFuture.supplyAsync(() -> {
      if (revision != connectionRevision.get() || !recipeValidationAvailable())
        return "Connect and synchronize with a Companion that supports recipe validation";
      final var basis = matchingValidationBasis(snapshot);
      if (basis == null) return "Connect and synchronize the current world before validating recipes";
      try {
        if (!Path.of(snapshot.environment().sourceInstance()).toRealPath().equals(previewInstance))
          return "The connected instance differs from the project snapshot";
        final var payload = new JsonObject();
        payload.addProperty("generation", snapshot.environment().generation());
        payload.addProperty("snapshotId", basis.snapshotId());
        payload.addProperty("id", id);
        payload.add("recipe", com.google.gson.JsonParser.parseString(json).getAsJsonObject());
        final var response = request(MessageType.VALIDATE_RECIPE, payload, MessageType.RECIPE_VALIDATION);
        return response.get("valid").getAsBoolean() ? "" : response.get("diagnostic").getAsString();
      } catch (IOException failed) {
        fail(failed);
        throw new AssertionError("unreachable");
      }
    }, worker);
  }

  public CompletableFuture<Snapshot> synchronize(final Consumer<String> progress) {
    return synchronizeBase(progress).thenCompose(base -> base.viewerCollectionPending() && canRetryViewer(base)
        ? synchronizeViewer(base, progress) : CompletableFuture.completedFuture(base));
  }

  public CompletableFuture<Snapshot> synchronizeBase(final Consumer<String> progress) {
    return CompletableFuture.supplyAsync(() -> {
      final long started = System.nanoTime();
      try {
        if (status != CompanionConnectionStatus.CONNECTED) throw new IOException("Connect before synchronization");
        cancelled = false;
        state(CompanionConnectionStatus.SYNCHRONIZING);
        logger.info("Runtime snapshot collection started");
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(300);
        final var registries = dataset(MessageType.GET_REGISTRIES, MessageType.REGISTRY_DATA, Registry.class, progress, deadline, 256L * 1024 * 1024);
        final var tags = dataset(MessageType.GET_TAGS, MessageType.TAG_DATA, Tag.class, progress, deadline, 256L * 1024 * 1024 - registries.completion().get("bytes").getAsLong());
        final var recipes = dataset(MessageType.GET_RECIPES, MessageType.RECIPE_DATA, Recipe.class, progress, deadline, 256L * 1024 * 1024 - registries.completion().get("bytes").getAsLong() - tags.completion().get("bytes").getAsLong());
        final var mods = dataset(MessageType.GET_MOD_LIST, MessageType.MOD_LIST_DATA, Mod.class, progress, deadline, 256L * 1024 * 1024 - registries.completion().get("bytes").getAsLong() - tags.completion().get("bytes").getAsLong() - recipes.completion().get("bytes").getAsLong());
        final var materials = materialsSupported ? dataset(MessageType.GET_MATERIALS, MessageType.MATERIAL_DATA, Material.class, progress, deadline, 256L * 1024 * 1024 - registries.completion().get("bytes").getAsLong() - tags.completion().get("bytes").getAsLong() - recipes.completion().get("bytes").getAsLong() - mods.completion().get("bytes").getAsLong()) : null;
        final var base = registries.completion();
        for (final var other : List.of(tags.completion(), recipes.completion(), mods.completion()))
          if (!other.get("snapshotId").equals(base.get("snapshotId")) || !other.get("environment").equals(base.get("environment")))
            throw new ProtocolException("Environment changed during synchronization");
        final var environment = ProtocolCodec.GSON.fromJson(base.get("environment"), Environment.class);
        if (materials != null && (!materials.completion().get("snapshotId").equals(base.get("snapshotId")) || !materials.completion().get("environment").equals(base.get("environment"))))
          throw new ProtocolException("Material environment changed during synchronization");
        if (!environment.sessionId().equals(credentials.sessionId())
            || runtimeProfiles.stream().noneMatch(profile -> profile.matches(environment)))
          throw new ProtocolException("Unsupported or mismatched runtime environment");
        final var diagnostics = new ArrayList<String>();
        base.getAsJsonArray("diagnostics").forEach(d -> diagnostics.add(d.getAsString()));
        logger.info("Base runtime datasets received in {} ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        final var ping = request(MessageType.PING, new JsonObject(), MessageType.PONG);
        if (!ping.get("ready").getAsBoolean() || ping.get("generation").getAsLong() != environment.generation())
          throw new ProtocolException("Runtime reloaded during synchronization");
        if (!materialsSupported) diagnostics.add("This Companion does not provide a specialized material catalog");
        final var baseSnapshot = new Snapshot(materialsSupported ? 2 : 1, ProtocolCodec.required(base, "snapshotId"), true, environment,
            registries.records(), tags.records(), recipes.records(), mods.records(), diagnostics, materials == null ? List.of() : materials.records());
        final var result = viewerReady() || capabilityIds.contains(RecipeViewSlots.AVAILABILITY_CAPABILITY)
            ? baseSnapshot.withViewerCollection(baseSnapshot.recipes(), List.of(), Snapshot.VIEWER_PENDING)
            : baseSnapshot;
        logger.info("Runtime snapshot collected: {} registry records, {} tags, {} recipes, {} mods, {} materials in {} ms",
            result.registries().size(), result.tags().size(), result.recipes().size(), result.mods().size(), result.materials().size(),
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        validationBasis = new ValidationBasis(socket, environment, result.snapshotId());
        connected();
        return result;
      } catch (Exception failure) {
        fail(failure);
        throw new AssertionError("unreachable");
      } finally {
        if (status == CompanionConnectionStatus.SYNCHRONIZING) {
          closeSocket();
          state(cancelled ? CompanionConnectionStatus.DISCONNECTED : CompanionConnectionStatus.ERROR);
        }
      }
    }, worker);
  }

  public boolean viewerReady() {
    return capabilityIds.contains(RecipeViewSlots.STAGED_CAPABILITY);
  }

  public String viewerStatus() {
    if (status != CompanionConnectionStatus.CONNECTED && status != CompanionConnectionStatus.SYNCHRONIZING) return "";
    if (viewerReady()) return "Recipe viewer ready: " + connectionEnvironment.getOrDefault("recipeViewSources", "");
    return capabilityIds.contains(RecipeViewSlots.AVAILABILITY_CAPABILITY) ? "Waiting for recipe viewer" : "";
  }

  public boolean viewerDiscoveryAvailable() {
    return (status == CompanionConnectionStatus.CONNECTED || status == CompanionConnectionStatus.SYNCHRONIZING)
        && (capabilityIds.contains(RecipeViewSlots.AVAILABILITY_CAPABILITY) || viewerReady());
  }

  public boolean canRetryViewer(final Snapshot base) {
    final var current = credentials;
    return current != null && current.sessionId().equals(base.environment().sessionId())
        && viewerReady()
        && (status == CompanionConnectionStatus.CONNECTED || status == CompanionConnectionStatus.ERROR && !cancelled);
  }

  public CompletableFuture<Snapshot> synchronizeViewer(final Snapshot base, final Consumer<String> progress) {
    final var connection = status == CompanionConnectionStatus.ERROR
        ? reconnectPreviewSession(base.environment().sessionId()) : CompletableFuture.completedFuture(true);
    return connection.thenCompose(reconnected -> CompletableFuture.supplyAsync(() -> {
      if (!reconnected || status != CompanionConnectionStatus.CONNECTED || !canRetryViewer(base))
        return base.withViewerCollection(base.recipes(), List.of(), "Connect to the same Minecraft session to retry recipe viewers");
      state(CompanionConnectionStatus.SYNCHRONIZING);
      final var diagnostics = new ArrayList<String>();
      var verifiedRecipes = base.recipes();
      try {
        verifiedRecipes = collectRecipeViews(base, progress, diagnostics);
        final var ping = request(MessageType.PING, new JsonObject(), MessageType.PONG);
        if (!ping.get("ready").getAsBoolean() || ping.get("generation").getAsLong() != base.environment().generation())
          throw new ProtocolException("Runtime reloaded during recipe viewer collection");
        validationBasis = new ValidationBasis(socket, base.environment(), base.snapshotId());
        connected();
        final String incomplete = diagnostics.stream().filter(CompanionConnectionService::viewerOmissionSummary)
            .map(note -> note.replace(RecipeViewSlots.CAPABILITY + " ", ""))
            .collect(java.util.stream.Collectors.joining("; "));
        return base.withViewerCollection(verifiedRecipes, diagnostics,
            incomplete.isEmpty() ? "" : "Recipe viewer returned incomplete data: " + incomplete);
      } catch (IOException | RuntimeException failure) {
        if (cancelled || failure instanceof CancellationException)
          throw new CompletionException(new CancellationException("Recipe viewer collection cancelled"));
        logger.warn("Recipe viewer failed; base snapshot retained", failure);
        closeSocket();
        state(CompanionConnectionStatus.ERROR);
        final String reason = failure instanceof SocketTimeoutException ? "Recipe viewer collection timed out"
            : "Recipe viewer collection failed: " + failure.getMessage();
        return base.withViewerCollection(verifiedRecipes, diagnostics, reason);
      }
    }, worker));
  }

  private static boolean viewerOmissionSummary(final String note) {
    return note.startsWith(RecipeViewSlots.CAPABILITY + " ")
        && (note.contains(" viewer unavailable during collection = ") || note.contains(" size limit = ")
            || note.contains(" slots unavailable = "));
  }

  private List<Recipe> collectRecipeViews(final Snapshot base, final Consumer<String> progress,
                                          final List<String> diagnostics) throws IOException {
    final long started = System.nanoTime();
    final var recipes = base.recipes();
    final var options = new JsonObject();
    if (capabilityIds.contains(RecipeViewSlots.RETRY_CAPABILITY)) options.addProperty("snapshotId", base.snapshotId());
    if (capabilityIds.contains(dev.recipeeditor.companionprotocol.CompactRecipeView.CAPABILITY))
      options.addProperty(dev.recipeeditor.companionprotocol.CompactRecipeView.OPTION, true);
    final var activity = new dev.recipeeditor.companionprotocol.ViewerProgress();
    final long[] lastProgress = {started};
    final long[] firstChunk = {0};
    final var omissions = new ArrayList<String>();
    final var knownIds = new java.util.HashSet<String>();
    for (final var recipe : recipes) knownIds.add(recipe.id());
    final var byId = new HashMap<String, ViewerRows>();
    final var views = dataset(MessageType.GET_RECIPE_VIEW_SLOTS, MessageType.RECIPE_VIEW_DATA, RecipeViewSlots.class,
        stage -> {
          if (activity.advances(stage)) lastProgress[0] = System.nanoTime();
          progress.accept(stage);
        }, () -> System.nanoTime() - lastProgress[0] > viewerIdleNanos, ProtocolCodec.MAX_DATASET_BYTES, options,
        () -> {
          lastProgress[0] = System.nanoTime();
          if (firstChunk[0] == 0) firstChunk[0] = lastProgress[0];
        }, payload -> {
          if (payload.has("viewerOmissions")) {
            payload.getAsJsonArray("viewerOmissions").forEach(entry -> omissions.add(entry.getAsString()));
            lastProgress[0] = System.nanoTime();
          }
        }, row -> {
          if (knownIds.contains(row.recipeId())) byId.computeIfAbsent(row.recipeId(), ignored -> new ViewerRows()).add(row);
        });
    final long received = System.nanoTime();
    if (!ProtocolCodec.required(views.completion(), "snapshotId").equals(base.snapshotId())
        || !ProtocolCodec.GSON.toJsonTree(base.environment()).equals(views.completion().get("environment")))
      throw new ProtocolException("Recipe viewer snapshot changed; collect all runtime data again");
    if (views.completion().has("viewerOmissions")
        && views.completion().get("viewerOmissions").getAsInt() != omissions.size())
      throw new ProtocolException("Incomplete recipe viewer omission list");
    views.completion().getAsJsonArray("diagnostics").forEach(d -> diagnostics.add(d.getAsString()));
    final boolean incomplete = !omissions.isEmpty() || diagnostics.stream().anyMatch(CompanionConnectionService::viewerOmissionSummary);
    if (!omissions.isEmpty() && diagnostics.stream().noneMatch(CompanionConnectionService::viewerOmissionSummary))
      diagnostics.add(RecipeViewSlots.CAPABILITY + " slots unavailable = " + omissions.size());
    omissions.forEach(note -> diagnostics.add(RecipeViewSlots.OMISSION_PREFIX + note));
    progress.accept("Attaching verified recipe viewer slots");
    final int linked = byId.size();
    final var merged = new ArrayList<Recipe>(recipes.size());
    for (final var recipe : recipes) {
      if (cancelled) throw new InterruptedIOException("Synchronization cancelled");
      final var rows = byId.remove(recipe.id());
      if (rows == null && (incomplete || !recipe.hasProperty(RecipeViewSlots.CAPABILITY))) {
        merged.add(recipe);
        continue;
      }
      merged.add(recipe.withViewerRows(rows));
    }
    final long transferStarted = firstChunk[0] == 0 ? received : firstChunk[0];
    logger.info("Recipe viewer dataset: {} rows for {} recipes, time to first chunk={} ms, transfer and decode={} ms, payload decode={} ms, Desktop merge={} ms, bytes={}",
        views.completion().get("count").getAsInt(), linked, TimeUnit.NANOSECONDS.toMillis(transferStarted - started),
        TimeUnit.NANOSECONDS.toMillis(received - transferStarted),
        TimeUnit.NANOSECONDS.toMillis(views.decodeNanos()), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - received),
        views.completion().get("bytes").getAsLong());
    return merged;
  }

  public boolean gregTechRefreshAvailable() {
    return status == CompanionConnectionStatus.CONNECTED && gregTechRefreshSupported;
  }

  public CompletableFuture<Snapshot> refreshGregTech(final Snapshot base, final Consumer<String> progress) {
    return CompletableFuture.supplyAsync(() -> {
      if (!gregTechRefreshAvailable())
        throw new CompletionException(new IOException("Connect an updated Companion for GTCEu refresh"));
      final long started = System.nanoTime();
      try {
        cancelled = false;
        state(CompanionConnectionStatus.SYNCHRONIZING);
        logger.info("GTCEu runtime refresh started");
        final var data = dataset(MessageType.GET_GTCEU, MessageType.GTCEU_DATA, GregTechRow.class, progress,
            System.nanoTime() + TimeUnit.SECONDS.toNanos(300), 256L * 1024 * 1024);
        final var meta = data.completion();
        final var environment = ProtocolCodec.GSON.fromJson(meta.get("environment"), Environment.class);
        if (!environment.sessionId().equals(credentials.sessionId()) || runtimeProfiles.stream().noneMatch(profile -> profile.matches(environment)))
          throw new ProtocolException("Unsupported or mismatched GTCEu runtime environment");
        final var ping = request(MessageType.PING, new JsonObject(), MessageType.PONG);
        if (!ping.get("ready").getAsBoolean() || ping.get("generation").getAsLong() != environment.generation())
          throw new ProtocolException("Runtime reloaded during GTCEu refresh");
        final var diagnostics = new ArrayList<String>();
        meta.getAsJsonArray("diagnostics").forEach(message -> diagnostics.add(message.getAsString()));
        final String id = ProtocolCodec.required(meta, "snapshotId");
        final var refresh = new GregTechSnapshotRefresh();
        final Snapshot merged;
        if (base == null) {
          if (!meta.has("mods"))
            throw new ProtocolException("Updated Companion required to refresh GTCEu without a compatible base snapshot");
          final var mods = new ArrayList<Mod>();
          meta.getAsJsonArray("mods").forEach(row -> mods.add(ProtocolCodec.GSON.fromJson(row, Mod.class)));
          merged = refresh.standalone(id, environment, data.records(), diagnostics, mods);
        } else merged = refresh.merge(base, id, environment, data.records(), diagnostics);
        logger.info("GTCEu runtime refresh completed: {} evidence records, {} diagnostics in {} ms", data.records().size(),
            diagnostics.size(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        connected();
        return merged;
      } catch (Exception failure) {
        fail(failure);
        throw new AssertionError("unreachable");
      }
    }, worker);
  }

  private <T> RecordTransfer.Received<T> dataset(final MessageType request, final MessageType response, final Class<T> type,
      final Consumer<String> progress, final long deadline, final long byteBudget) throws IOException {
    final var options = new JsonObject();
    if (request == MessageType.GET_REGISTRIES && gregTechRefreshSupported)
      options.addProperty("includeGregTechMachines", true);
    if ((request == MessageType.GET_REGISTRIES || request == MessageType.GET_TAGS)
        && capabilityIds.contains(RuntimeData.CHEMICAL_REGISTRY)) options.addProperty(RuntimeData.INCLUDE_CHEMICALS, true);
    return dataset(request, response, type, progress, deadline, byteBudget, options);
  }

  private <T> RecordTransfer.Received<T> dataset(final MessageType request, final MessageType response, final Class<T> type,
      final Consumer<String> progress, final long deadline, final long byteBudget, final JsonObject options) throws IOException {
    return dataset(request, response, type, progress, () -> System.nanoTime() > deadline, byteBudget, options,
        () -> {}, ignored -> {}, null);
  }

  private <T> RecordTransfer.Received<T> dataset(final MessageType request, final MessageType response, final Class<T> type,
      final Consumer<String> progress, final java.util.function.BooleanSupplier expired, final long byteBudget,
      final JsonObject options, final Runnable chunkReceived, final Consumer<JsonObject> progressData,
      final Consumer<T> records) throws IOException {
    if (cancelled) throw new InterruptedIOException("Synchronization cancelled");
    progress.accept("Receiving " + request.name());
    final String id = UUID.randomUUID().toString();
    logger.debug("Runtime request {} awaiting {}", request, response);
    codec.write(socket.getOutputStream(), new ProtocolMessage(request, id, options));
    final long[] lastKeepalive = {System.nanoTime()};
    final RecordTransfer.Receiver receiver = () -> {
      if (cancelled || expired.getAsBoolean())
        throw new SocketTimeoutException("Synchronization deadline exceeded");
      if (System.nanoTime() - lastKeepalive[0] >= syncKeepaliveNanos && pendingKeepalives.isEmpty()) {
        final String ping = UUID.randomUUID().toString();
        pendingKeepalives.add(ping);
        lastKeepalive[0] = System.nanoTime();
        codec.write(socket.getOutputStream(), new ProtocolMessage(MessageType.PING, ping, new JsonObject()));
      }
      final var message = readMessage();
      if (message.messageType() == response && message.requestId().equals(id)) chunkReceived.run();
      return message;
    };
    final Consumer<JsonObject> updates = p -> {
      progressData.accept(p);
      final String stage = p.has("stage") ? p.get("stage").getAsString() : "Synchronizing";
      if (request == MessageType.GET_RECIPE_VIEW_SLOTS && p.has("viewerFps")) {
        final long eta = p.has("viewerEtaSeconds") ? p.get("viewerEtaSeconds").getAsLong() : -1;
        progress.accept(new dev.recipeeditor.companionprotocol.ViewerProgress.Update(stage,
            p.get("viewerFps").getAsInt(), eta).encode());
      } else {
        progress.accept(stage);
      }
    };
    final var transfer = new RecordTransfer(byteBudget);
    return records == null ? transfer.receive(receiver, id, response, type, updates)
        : transfer.receive(receiver, id, response, type, updates, records);
  }

  private JsonObject request(final MessageType type, final JsonObject payload, final MessageType expected) throws IOException {
    final var connection = socket;
    if (connection == null) throw new EOFException("Companion connection closed");
    final String id = UUID.randomUUID().toString();
    codec.write(connection.getOutputStream(), new ProtocolMessage(type, id, payload));
    if (type == MessageType.ITEM_PREVIEW_REQUEST) {
      final int count = payload.getAsJsonArray("items").size();
      previewSent.addAndGet(count);
      logger.debug("Companion preview request sent: request={} session={} count={}", id, previewSessionId(), count);
    }
    final var response = readMessage(connection);
    if (type == MessageType.ITEM_PREVIEW_REQUEST)
      logger.debug("Companion preview response received: request={} session={} type={}", id, previewSessionId(), response.messageType());
    if (type == MessageType.ITEM_PREVIEW_REQUEST && response.requestId().equals(id) && (response.messageType() == MessageType.ITEM_PREVIEW_ERROR || response.messageType() == MessageType.ERROR)) {
      final String code = response.payload().has("code") ? response.payload().get("code").getAsString() : "PREVIEW_UNAVAILABLE";
      final var kind = switch (code) {
        case "INVALID_PREVIEW" -> PreviewBatchException.Kind.PROTOCOL;
        case "PREVIEW_TIMEOUT" -> PreviewBatchException.Kind.TIMEOUT;
        default -> PreviewBatchException.Kind.RENDERER_UNAVAILABLE;
      };
      throw new PreviewBatchException(kind, code);
    }
    if (!response.requestId().equals(id) || response.messageType() != expected)
      throw new ProtocolException("Unexpected response to " + type);
    if (type == MessageType.PING) updateCapabilities(response.payload());
    return response.payload();
  }

  private ProtocolMessage readMessage() throws IOException {
    final var connection = socket;
    if (connection == null) throw new EOFException("Companion connection closed");
    return readMessage(connection);
  }

  private ProtocolMessage readMessage(final Socket connection) throws IOException {
    while (true) {
      final var message = codec.read(connection.getInputStream());
      if (!pendingKeepalives.remove(message.requestId())) return message;
      if (message.messageType() != MessageType.PONG || !message.payload().has("ready") || !message.payload().get("ready").getAsBoolean())
        throw new ProtocolException("Runtime stopped during synchronization keepalive");
    }
  }

  private synchronized void connected() {
    if (cancelled || socket == null || socket.isClosed()) throw new CancellationException("Connection cancelled");
    state(CompanionConnectionStatus.CONNECTED);
  }

  private void fail(final Exception failure) {
    if (!cancelled) logger.warn("Desktop Companion request failed ({})", failure.getClass().getSimpleName());
    closeSocket();
    state(cancelled ? CompanionConnectionStatus.DISCONNECTED : CompanionConnectionStatus.ERROR);
    throw new CompletionException(cancelled ? new CancellationException("Synchronization cancelled") : failure);
  }

  public synchronized void disconnect() {
    connectionRevision.incrementAndGet();
    cancelled = true;
    closeSocket();
    previewInstance = null;
    previewFutures.forEach(f -> f.completeExceptionally(new CancellationException("Preview connection closed")));
    previewFutures.clear();
    state(CompanionConnectionStatus.DISCONNECTED);
  }

  public void cancelSynchronization() {
    disconnect();
  }

  private void closeSocket() {
    final var current = socket;
    socket = null;
    validationBasis = null;
    if (current != null) try {
      current.close();
    } catch (IOException ignored) {
    }
  }

  @Override
  public void close() {
    disconnect();
    heartbeat.shutdownNow();
    worker.shutdownNow();
  }
}
