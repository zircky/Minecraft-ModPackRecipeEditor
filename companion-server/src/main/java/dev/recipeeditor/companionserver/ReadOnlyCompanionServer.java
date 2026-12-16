package dev.recipeeditor.companionserver;

import com.google.gson.JsonObject;
import dev.recipeeditor.companionprotocol.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Fixed read-only command set, one authenticated session and bounded worker queues.
 */
public final class ReadOnlyCompanionServer implements AutoCloseable {
  private static final System.Logger LOGGER = System.getLogger(ReadOnlyCompanionServer.class.getName());
  private final SnapshotProvider provider;
  private final ItemPreviewProvider previews;
  private final ServerSocket listener;
  private final SessionCredentials credentials;
  private final ExecutorService acceptor = Executors.newSingleThreadExecutor(daemon("mre-accept"));
  private final ExecutorService reader = Executors.newSingleThreadExecutor(daemon("mre-read"));
  private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), daemon("mre-send"));
  private final AtomicReference<RuntimeData.Snapshot> latestBase = new AtomicReference<>();
  private final AtomicReference<Socket> active = new AtomicReference<>();
  private volatile boolean closed;
  private final int readTimeoutMillis;

  public ReadOnlyCompanionServer(final SnapshotProvider provider) throws IOException {
    this(provider, 360000);
  }

  public ReadOnlyCompanionServer(final SnapshotProvider provider, final int readTimeoutMillis) throws IOException {
    this(provider, readTimeoutMillis, ItemPreviewProvider.unavailable());
  }

  public ReadOnlyCompanionServer(final SnapshotProvider provider, final ItemPreviewProvider previews) throws IOException {
    this(provider, 360000, previews);
  }

  private ReadOnlyCompanionServer(final SnapshotProvider provider, final int readTimeoutMillis, final ItemPreviewProvider previews) throws IOException {
    this.previews = Objects.requireNonNull(previews);
    if (readTimeoutMillis < 1) throw new IllegalArgumentException("Positive read timeout required");
    this.readTimeoutMillis = readTimeoutMillis;
    this.provider = Objects.requireNonNull(provider);
    listener = new ServerSocket();
    listener.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 1);
    credentials = new SessionCredentials(1, "127.0.0.1", listener.getLocalPort(), SessionCredentials.nonce(), UUID.randomUUID().toString());
  }

  public SessionCredentials credentials() {
    return credentials;
  }

  public void start() {
    acceptor.submit(() -> {
      while (!closed) try {
        final var socket = listener.accept();
        if (!active.compareAndSet(null, socket)) {
          socket.close();
          continue;
        }
        reader.submit(() -> serve(socket));
      } catch (IOException ended) {
        if (!closed) close();
      }
    });
  }

  private void serve(final Socket socket) {
    final var cancelled = new AtomicBoolean();
    final var inFlight = new AtomicReference<String>();
    final var snapshot = new AtomicReference<RuntimeData.Snapshot>();
    final var pending = new AtomicReference<CompletableFuture<?>>();
    try (socket) {
      socket.setSoTimeout(5000);
      final var codec = new ProtocolCodec();
      final var input = socket.getInputStream();
      final var output = socket.getOutputStream();
      authenticate(codec, input, output);
      socket.setSoTimeout(readTimeoutMillis);
      while (!closed && !cancelled.get()) {
        final var request = codec.read(input);
        if (request.messageType() == MessageType.CANCEL || request.messageType() == MessageType.DISCONNECT) {
          cancelled.set(true);
          break;
        }
        if (request.messageType() == MessageType.VALIDATE_RECIPE) {
          final var result = new JsonObject();
          try {
            if (!provider.datasetCapabilities().contains("recipe-validation-v1"))
              throw new IllegalStateException("Installed Companion does not offer recipe validation");
            if (inFlight.get() != null)
              throw new IllegalStateException("Another runtime operation is in progress");
            final var payload = request.payload();
            final var draft = payload.getAsJsonObject("recipe");
            if (draft == null || draft.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65536)
              throw new IllegalArgumentException("Expected a recipe JSON object of at most 64 KiB");
            final var current = snapshot.get();
            if (current == null || current.environment().generation() != payload.get("generation").getAsLong()
                || !current.snapshotId().equals(payload.get("snapshotId").getAsString()))
              throw new IllegalStateException("Synchronize the current world before validating recipes");
            final String id = ProtocolCodec.required(payload, "id");
            if (id.length() > 512 || !id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
              throw new IllegalArgumentException("Expected a namespaced recipe ID");
            final var validation = provider.validateRecipe(current.environment().generation(), id, draft);
            final String diagnostic = validation.orTimeout(2, TimeUnit.SECONDS).join();
            result.addProperty("valid", diagnostic.isEmpty());
            result.addProperty("diagnostic", diagnostic);
          } catch (RuntimeException failed) {
            result.addProperty("valid", false);
            result.addProperty("diagnostic", safeMessage(failed));
          }
          codec.write(output, new ProtocolMessage(MessageType.RECIPE_VALIDATION, request.requestId(), result));
          continue;
        }
        if (request.messageType() == MessageType.ITEM_PREVIEW_REQUEST) {
          if (!previews.available()) {
            error(codec, output, request, previews.rendererState(), "Client renderer unavailable");
            continue;
          }
          if (!inFlight.compareAndSet(null, request.requestId())) {
            error(codec, output, request, "BUSY", "Another request is active");
            continue;
          }
          try {
            if (!request.payload().keySet().equals(Set.of("items")) || !request.payload().get("items").isJsonArray())
              throw new IllegalArgumentException("Expected items batch");
            final var items = request.payload().getAsJsonArray("items");
            if (items.isEmpty() || items.size() > 4) throw new IllegalArgumentException("Batch limit: 1..4");
            final var rows = new ArrayList<ItemPreviewRequest>();
            for (final var item : items) {
              if (!item.isJsonObject() || !item.getAsJsonObject().keySet().equals(Set.of("resourceId", "size", "variant", "nbt")))
                throw new IllegalArgumentException("Invalid item preview fields");
              final var object = item.getAsJsonObject();
              for (final String field : List.of("resourceId", "variant", "nbt"))
                if (!object.get(field).isJsonPrimitive() || !object.getAsJsonPrimitive(field).isString())
                  throw new IllegalArgumentException("Expected preview string field");
              if (!object.get("size").isJsonPrimitive() || !object.getAsJsonPrimitive("size").isNumber() || !object.get("size").getAsString().matches("16|32|64|128"))
                throw new IllegalArgumentException("Expected bounded integer size");
              rows.add(ProtocolCodec.GSON.fromJson(item, ItemPreviewRequest.class));
            }
            worker.execute(() -> {
              CompletableFuture<List<ItemPreviewResponse>> future = null;
              try {
                LOGGER.log(System.Logger.Level.DEBUG, "Preview request received: request={0}, session={1}, count={2}", request.requestId(), credentials.sessionId(), rows.size());
                final var available = previews.componentVariants() ? List.copyOf(rows)
                    : rows.stream().filter(row -> !row.variant().equals("components")).toList();
                future = available.isEmpty() ? CompletableFuture.completedFuture(List.of())
                    : previews.capture(available, cancelled::get);
                final var captured = future.get(5, TimeUnit.SECONDS);
                if (captured.size() != available.size()) throw new ProtocolException("Incomplete preview response");
                final var images = captured.iterator();
                final var result = rows.stream().map(row -> !available.contains(row)
                    ? ItemPreviewResponse.error(row, previews.context(), "ITEMSTACK_VARIANT_UNAVAILABLE")
                    : images.next()).toList();
                if (cancelled.get()) return;
                if (result.size() != rows.size()) throw new ProtocolException("Incomplete preview response");
                for (int i = 0; i < rows.size(); i++)
                  if (!rows.get(i).equals(result.get(i).request()))
                    throw new ProtocolException("Preview source mismatch");
                final var payload = new JsonObject();
                payload.add("items", ProtocolCodec.GSON.toJsonTree(result));
                inFlight.compareAndSet(request.requestId(), null);
                codec.write(output, new ProtocolMessage(MessageType.ITEM_PREVIEW_RESPONSE, request.requestId(), payload));
                LOGGER.log(System.Logger.Level.DEBUG, "Preview response sent: request={0}, session={1}, ready={2}", request.requestId(), credentials.sessionId(), result.stream().filter(row -> row.status().equals("READY")).count());
              } catch (Exception failure) {
                if (future != null) future.cancel(false);
                final String code = failure instanceof TimeoutException ? "PREVIEW_TIMEOUT"
                    : failure instanceof ProtocolException ? "INVALID_PREVIEW" : "PREVIEW_FAILED";
                LOGGER.log(System.Logger.Level.DEBUG, "Preview batch stopped: request={0}, session={1}, code={2}", request.requestId(), credentials.sessionId(), code);
                inFlight.compareAndSet(request.requestId(), null);
                try {
                  final var payload = new JsonObject();
                  payload.addProperty("code", code);
                  payload.addProperty("message", safeMessage(failure));
                  codec.write(output, new ProtocolMessage(MessageType.ITEM_PREVIEW_ERROR, request.requestId(), payload));
                } catch (IOException gone) {
                  cancelled.set(true);
                }
              } finally {
                inFlight.compareAndSet(request.requestId(), null);
              }
            });
          } catch (RuntimeException invalid) {
            inFlight.compareAndSet(request.requestId(), null);
            error(codec, output, request, "INVALID_PREVIEW", safeMessage(invalid));
          }
          continue;
        }
        final boolean includeMachines = request.messageType() == MessageType.GET_REGISTRIES
            && new com.google.gson.JsonPrimitive(true).equals(request.payload().get("includeGregTechMachines"));
        final boolean includeChemicals = (request.messageType() == MessageType.GET_REGISTRIES || request.messageType() == MessageType.GET_TAGS)
            && new com.google.gson.JsonPrimitive(true).equals(request.payload().get(RuntimeData.INCLUDE_CHEMICALS));
        final boolean verifyViewerBase = request.messageType() == MessageType.GET_RECIPE_VIEW_SLOTS
            && request.payload().get("snapshotId") instanceof com.google.gson.JsonPrimitive id && id.isString();
        final boolean compactViewer = request.messageType() == MessageType.GET_RECIPE_VIEW_SLOTS
            && new com.google.gson.JsonPrimitive(true).equals(request.payload().get(CompactRecipeView.OPTION));
        final int knownOptions = (verifyViewerBase ? 1 : 0) + (compactViewer ? 1 : 0)
            + (includeMachines ? 1 : 0) + (includeChemicals ? 1 : 0);
        if (request.payload().size() != knownOptions) {
          error(codec, output, request, "INVALID_REQUEST", "Unsupported request options");
          continue;
        }
        if (request.messageType() == MessageType.PING) {
          final var p = capabilities();
          p.addProperty("generation", provider.generation());
          p.addProperty("ready", provider.ready());
          codec.write(output, new ProtocolMessage(MessageType.PONG, request.requestId(), p));
          continue;
        }
        if (!Set.of(MessageType.GET_REGISTRIES, MessageType.GET_TAGS, MessageType.GET_RECIPES, MessageType.GET_MOD_LIST, MessageType.GET_MATERIALS, MessageType.GET_GTCEU, MessageType.GET_RECIPE_VIEW_SLOTS).contains(request.messageType())) {
          error(codec, output, request, "UNSUPPORTED_REQUEST", "Command is not available");
          continue;
        }
        if (!inFlight.compareAndSet(null, request.requestId())) {
          error(codec, output, request, "BUSY", "One synchronization request at a time");
          continue;
        }
        worker.execute(() -> {
          try {
            final boolean scoped = request.messageType() == MessageType.GET_GTCEU;
            RuntimeData.Snapshot data = snapshot.get();
            if (request.messageType() == MessageType.GET_REGISTRIES || scoped) {
              final var collectingStage = new AtomicReference<String>("Collecting on the server thread");
              final var capture = scoped ? provider.captureGregTech(credentials.sessionId(), cancelled::get, collectingStage::set)
                  : provider.capture(credentials.sessionId(), cancelled::get, collectingStage::set);
              final var captured = awaitCollection(capture, pending, cancelled, collectingStage, codec, output, request);
              pending.set(null);
              if (!captured.complete()) throw new IOException("Collector returned partial snapshot");
              data = captured;
              if (!scoped) {
                snapshot.set(captured);
                final var capabilities = provider.datasetCapabilities();
                latestBase.set(capabilities.contains(RecipeViewSlots.STAGED_CAPABILITY)
                    || capabilities.contains(RecipeViewSlots.AVAILABILITY_CAPABILITY) ? captured : null);
              }
            } else if (data == null && verifyViewerBase) {
              data = latestBase.get();
            }
            if (verifyViewerBase && (data == null || !data.snapshotId().equals(ProtocolCodec.required(request.payload(), "snapshotId"))))
              throw new IOException("The base snapshot is no longer available; collect all runtime data again");
            if (data == null) throw new IOException("Request registries first");
            if (!provider.ready() || provider.generation() != data.environment().generation())
              throw new IOException("Snapshot is stale after reload/world change; synchronize again");
            final var meta = new JsonObject();
            meta.add("environment", ProtocolCodec.GSON.toJsonTree(data.environment()));
            meta.add("diagnostics", ProtocolCodec.GSON.toJsonTree(data.diagnostics()));
            if (scoped) meta.add("mods", ProtocolCodec.GSON.toJsonTree(data.mods()));
            final Iterable<?> rows;
            final MessageType response;
            switch (request.messageType()) {
              case GET_REGISTRIES -> {
                rows = data.registries().stream().filter(row -> includeMachines || row.kind() != RuntimeData.Kind.GTCEU_MACHINE)
                    .filter(row -> includeChemicals || row.kind() != RuntimeData.Kind.CHEMICAL).toList();
                response = MessageType.REGISTRY_DATA;
              }
              case GET_TAGS -> {
                rows = includeChemicals ? data.tags() : data.tags().stream().filter(row -> row.kind() != RuntimeData.Kind.CHEMICAL).toList();
                response = MessageType.TAG_DATA;
              }
              case GET_RECIPES -> {
                rows = data.recipes();
                response = MessageType.RECIPE_DATA;
              }
              case GET_MOD_LIST -> {
                rows = data.mods();
                response = MessageType.MOD_LIST_DATA;
              }
              case GET_MATERIALS -> {
                rows = data.materials();
                response = MessageType.MATERIAL_DATA;
              }
              case GET_RECIPE_VIEW_SLOTS -> {
                snapshot.set(data);
                final var stage = new AtomicReference<String>("Waiting for recipe viewers");
                final var capture = provider.captureRecipeViews(data, cancelled::get, stage::set);
                final var views = awaitCollection(capture, pending, cancelled, stage, codec, output, request);
                pending.set(null);
                rows = views.rows();
                meta.add("diagnostics", ProtocolCodec.GSON.toJsonTree(views.diagnostics()));
                meta.addProperty("viewerOmissions", views.omissions().size());
                for (int offset = 0; offset < views.omissions().size(); offset += 16) {
                  if (cancelled.get()) throw new java.io.InterruptedIOException("Viewer collection cancelled");
                  final var batch = new JsonObject();
                  batch.addProperty("stage", "Receiving recipe viewer omissions (" + offset + ")");
                  batch.add("viewerOmissions", ProtocolCodec.GSON.toJsonTree(
                      views.omissions().subList(offset, Math.min(offset + 16, views.omissions().size()))));
                  codec.write(output, new ProtocolMessage(MessageType.SYNC_PROGRESS, request.requestId(), batch));
                }
                response = MessageType.RECIPE_VIEW_DATA;
              }
              case GET_GTCEU -> {
                rows = java.util.stream.Stream.concat(
                    data.registries().stream().map(row -> new RuntimeData.GregTechRow(row, null)),
                    data.recipes().stream().map(row -> new RuntimeData.GregTechRow(null, row))).toList();
                response = MessageType.GTCEU_DATA;
              }
              default -> throw new IOException("Unsupported request");
            }
            final long generation = data.environment().generation();
            new RecordTransfer().send(message -> {
              if (message.messageType() == MessageType.SYNC_COMPLETED)
                inFlight.compareAndSet(request.requestId(), null);
              codec.write(output, message);
            }, request.requestId(), response, data.snapshotId(), rows, meta,
                () -> cancelled.get() || !provider.ready() || provider.generation() != generation, compactViewer);
          } catch (Exception failure) {
            try {
              error(codec, output, request, "SYNC_FAILED", safeMessage(failure));
            } catch (IOException gone) {
              cancelled.set(true);
            }
          } finally {
            inFlight.compareAndSet(request.requestId(), null);
          }
        });
      }
    } catch (IOException | RuntimeException ended) {
      cancelled.set(true);
    } finally {
      cancelled.set(true);
      final var capture = pending.getAndSet(null);
      if (capture != null) capture.cancel(false);
      active.compareAndSet(socket, null);
    }
  }

  private <T> T awaitCollection(final CompletableFuture<T> capture, final AtomicReference<CompletableFuture<?>> pending,
                                final AtomicBoolean cancelled, final AtomicReference<String> stage, final ProtocolCodec codec,
                                final OutputStream output, final ProtocolMessage request) throws Exception {
    pending.set(capture);
    final boolean viewer = request.messageType() == MessageType.GET_RECIPE_VIEW_SLOTS;
    final long interval = TimeUnit.SECONDS.toNanos(viewer ? 90 : 300);
    final var activity = new dev.recipeeditor.companionprotocol.ViewerProgress();
    long deadline = System.nanoTime() + interval;
    while (!cancelled.get() && System.nanoTime() < deadline) {
      try {
        return capture.get(500, TimeUnit.MILLISECONDS);
      } catch (TimeoutException waiting) {
        final var progress = new JsonObject();
        final String current = stage.get();
        if (viewer && activity.advances(current)) deadline = System.nanoTime() + interval;
        final var update = viewer ? dev.recipeeditor.companionprotocol.ViewerProgress.Update.parse(current)
            : new dev.recipeeditor.companionprotocol.ViewerProgress.Update(current, -1, -1);
        progress.addProperty("stage", update.stage());
        if (update.fps() >= 0) progress.addProperty("viewerFps", update.fps());
        if (update.secondsRemaining() >= 0) progress.addProperty("viewerEtaSeconds", update.secondsRemaining());
        codec.write(output, new ProtocolMessage(MessageType.SYNC_PROGRESS, request.requestId(), progress));
      }
    }
    capture.cancel(false);
    throw new IOException("Collection cancelled/timed out");
  }

  private void authenticate(final ProtocolCodec codec, final InputStream input, final OutputStream output) throws IOException {
    final var hello = codec.read(input);
    if (hello.messageType() != MessageType.HANDSHAKE || !hello.payload().keySet().equals(Set.of("clientNonce")))
      throw new ProtocolException("Handshake required");
    final String client = ProtocolCodec.required(hello.payload(), "clientNonce"), server = SessionCredentials.nonce();
    final var challenge = new JsonObject();
    challenge.addProperty("serverNonce", server);
    challenge.addProperty("sessionId", credentials.sessionId());
    challenge.addProperty("proof", credentials.proof("server", client, server));
    codec.write(output, new ProtocolMessage(MessageType.HANDSHAKE_RESPONSE, hello.requestId(), challenge));
    final var auth = codec.read(input);
    if (auth.messageType() != MessageType.HANDSHAKE || !auth.payload().keySet().equals(Set.of("proof")) || !credentials.matches(credentials.proof("client", client, server), ProtocolCodec.required(auth.payload(), "proof")))
      throw new ProtocolException("Authentication failed");
    final var ok = capabilities();
    ok.addProperty("authenticated", true);
    ok.addProperty("companionVersion", CompanionIdentity.version());
    codec.write(output, new ProtocolMessage(MessageType.HANDSHAKE_RESPONSE, auth.requestId(), ok));
  }

  private JsonObject capabilities() {
    final var payload = new JsonObject();
    final var ids = new ArrayList<>(provider.datasetCapabilities());
    final String renderer = previews.rendererState();
    if (renderer.equals("READY")) {
      ids.add("item-previews-v1");
      if (previews.componentVariants()) ids.add("item-preview-components-v1");
      if (previews.localizedNames()) ids.add("item-localization-v1");
    }
    if (provider.supportsGregTechRefresh()) ids.add("gtceu-refresh-v1");
    if (ids.contains(RecipeViewSlots.STAGED_CAPABILITY)) {
      ids.add(RecipeViewSlots.RETRY_CAPABILITY);
      ids.add(CompactRecipeView.CAPABILITY);
    }
    payload.add("capabilities", ProtocolCodec.GSON.toJsonTree(ids));
    payload.add("environment", ProtocolCodec.GSON.toJsonTree(provider.connectionMetadata()));
    payload.addProperty("protocolVersion", credentials.protocolVersion());
    payload.addProperty("rendererState", renderer);
    payload.addProperty("clientLanguage", previews.clientLanguage());
    payload.addProperty("snapshotReady", provider.ready());
    payload.addProperty("previewContext", previews.context());
    return payload;
  }

  private void error(final ProtocolCodec codec, final OutputStream output, final ProtocolMessage request, final String code, final String message) throws IOException {
    final var payload = new JsonObject();
    payload.addProperty("code", code);
    payload.addProperty("message", message);
    codec.write(output, new ProtocolMessage(MessageType.ERROR, request.requestId(), payload));
  }

  private String safeMessage(final Throwable error) {
    Throwable cause = error;
    while (cause.getCause() != null) cause = cause.getCause();
    return cause.getClass().getSimpleName() + ": " + Objects.toString(cause.getMessage(), "Synchronization failed").replace(credentials.token(), "[redacted]");
  }

  private static ThreadFactory daemon(final String name) {
    return job -> {
      final var thread = new Thread(job, name);
      thread.setDaemon(true);
      return thread;
    };
  }

  @Override
  public void close() {
    closed = true;
    latestBase.set(null);
    try {
      listener.close();
    } catch (IOException ignored) {
    }
    final var socket = active.getAndSet(null);
    if (socket != null) try {
      socket.close();
    } catch (IOException ignored) {
    }
    acceptor.shutdownNow();
    reader.shutdownNow();
    worker.shutdownNow();
  }
}
