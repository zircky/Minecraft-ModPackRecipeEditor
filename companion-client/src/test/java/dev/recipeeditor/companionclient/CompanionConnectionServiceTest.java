package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.companionprotocol.SessionCredentials;
import dev.recipeeditor.companionserver.ReadOnlyCompanionServer;
import dev.recipeeditor.companionserver.SnapshotProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@org.junit.jupiter.api.Tag("integration")
final class CompanionConnectionServiceTest {
  @TempDir
  Path source;

  @Test
  void sessionFileFromAnotherInstanceIsRejectedBeforeAuthentication() throws Exception {
    final var expected = java.nio.file.Files.createDirectory(source.resolve("selected"));
    final var foreign = source.resolve("other/config/mre_companion/session.json");
    new SessionCredentials(1, "127.0.0.1", 1, SessionCredentials.nonce(), "foreign").save(foreign);
    try (final var client = new CompanionConnectionService()) {
      final var failure = assertThrows(ExecutionException.class, () -> client.connect(foreign, expected).get(5, TimeUnit.SECONDS));
      assertTrue(failure.getCause().toString().contains("does not belong to the selected Minecraft instance"));
    }
  }

  @Test
  void negotiatesNeoForgeAndPreservesModernPayloadWithoutAdvertisingForgeFeatures() throws Exception {
    final var output = com.google.gson.JsonParser.parseString("""
        {"type":"minecraft:crafting_shapeless","ingredients":[{"tag":"minecraft:planks"}],
         "result":{"id":"minecraft:diamond_pickaxe","count":1,"components":{"minecraft:damage":7}}}
        """).getAsJsonObject();
    final var recipe = new RuntimeData.Recipe("example:pickaxe", "minecraft:crafting", "minecraft:crafting_shapeless",
        "ShapelessRecipe", "vanilla-1.21.1", RuntimeData.Support.SUPPORTED,
        new com.google.gson.JsonObject(), "UNKNOWN", java.util.List.of());
    final var state = recipe.properties();
    state.add("codecPayload", output);
    final var observed = new RuntimeData.Recipe(recipe.id(), recipe.type(), recipe.serializer(), recipe.runtimeClass(),
        recipe.adapter(), recipe.status(), state, recipe.sourceInformation(), recipe.diagnostics());
    final var captures = new java.util.concurrent.atomic.AtomicInteger();
    final var provider = new SnapshotProvider() {
      public long generation() {
        return 1;
      }

      public boolean ready() {
        return true;
      }

      public java.util.Map<String, String> connectionMetadata() {
        return java.util.Map.of("minecraftVersion", "1.21.1", "loader", "NEOFORGE", "loaderVersion", "21.1.268",
            "sourceInstance", source.toString());
      }

      public java.util.List<String> datasetCapabilities() {
        return java.util.List.of("recipes-v1", "tags-v1", "recipe-validation-v1");
      }

      @Override
      public CompletableFuture<String> validateRecipe(final long generation, final String id, final com.google.gson.JsonObject draft) {
        assertEquals(1L, generation);
        assertEquals("example:copy", id);
        return CompletableFuture.completedFuture(output.equals(draft) ? "" : "Invalid serializer payload");
      }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String session, final java.util.function.BooleanSupplier cancel,
                                                             final java.util.function.Consumer<String> progress) {
        final var env = new RuntimeData.Environment(session, source.toString(), "1.21.1", "NEOFORGE", "21.1.268", "0.1.0", 1,
            java.time.Instant.now().toString());
        return CompletableFuture.completedFuture(new RuntimeData.Snapshot(1, "sample-" + captures.incrementAndGet(), true, env,
            java.util.List.of(), java.util.List.of(), java.util.List.of(observed), java.util.List.of(), java.util.List.of()));
      }
    };
    final var file = source.resolve("config/mre_companion/session.json");
    try (var server = new ReadOnlyCompanionServer(provider); var client = new CompanionConnectionService()) {
      server.credentials().save(file);
      server.start();
      final var wrong = project("1.20.1", dev.recipeeditor.core.importing.ModLoaderType.FORGE, "47.4.10");
      final var failure = assertThrows(ExecutionException.class, () -> client.connectToProject(file, wrong).get(5, TimeUnit.SECONDS));
      assertTrue(failure.getCause().getMessage().contains("project is 1.20.1"));
      final var modern = project("1.21.1", dev.recipeeditor.core.importing.ModLoaderType.NEOFORGE, "21.1.268");
      client.connectToProject(file, modern).get(5, TimeUnit.SECONDS);
      assertFalse(client.itemPreviewsAvailable());
      assertFalse(client.gregTechRefreshAvailable());
      final var snapshot = client.synchronize(ignored -> {
      }).get(5, TimeUnit.SECONDS);
      assertTrue(client.recipeValidationAvailable(snapshot));
      assertEquals("", client.validateRecipe(snapshot, "example:copy", output.toString()).get(5, TimeUnit.SECONDS));
      assertEquals("Invalid serializer payload", client.validateRecipe(snapshot, "example:copy", "{}").get(5, TimeUnit.SECONDS));
      assertTrue(client.validateRecipe(snapshot, "bad id", output.toString()).get(5, TimeUnit.SECONDS).contains("namespaced"));
      final var store = new RuntimeSnapshotService();
      final var target = source.resolve("modern.mresnapshot");
      store.save(target, snapshot);
      client.disconnect();
      final var loaded = store.load(target);
      assertEquals(output, com.google.gson.JsonParser.parseString(new VanillaRuntimeDraft().copy(loaded.recipes().getFirst())));
      client.connectToProject(file, modern).get(5, TimeUnit.SECONDS);
      assertFalse(client.recipeValidationAvailable(loaded));
      assertTrue(client.validateRecipe(loaded, "example:copy", output.toString()).get(5, TimeUnit.SECONDS)
          .startsWith("Connect and synchronize"));
      final var readback = client.synchronizeBase(ignored -> {}).get(5, TimeUnit.SECONDS);
      assertNotEquals(loaded.snapshotId(), readback.snapshotId());
      assertTrue(client.recipeValidationAvailable(loaded));
      assertEquals("", client.validateRecipe(loaded, "example:copy", output.toString()).get(5, TimeUnit.SECONDS));
    }
  }

  private dev.recipeeditor.core.importing.ModpackDefinition project(final String version,
                                                                    final dev.recipeeditor.core.importing.ModLoaderType loader, final String loaderVersion) {
    return new dev.recipeeditor.core.importing.ModpackDefinition(source, source, "test",
        new dev.recipeeditor.core.importing.MinecraftVersion(version, java.util.List.of()),
        new dev.recipeeditor.core.importing.ModLoaderDefinition(loader, loaderVersion, java.util.List.of()), java.util.List.of());
  }

  private SnapshotProvider provider() {
    return new SnapshotProvider() {
      public long generation() {
        return 1;
      }

      public boolean ready() {
        return true;
      }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String session, final java.util.function.BooleanSupplier cancelled, final java.util.function.Consumer<String> progress) {
        return CompletableFuture.completedFuture(new RuntimeFixtures().snapshot(source, session, 1));
      }
    };
  }

  @Test
  void authenticatesSynchronizesAndReconnectsOverActualTcp() throws Exception {
    try (final var server = new ReadOnlyCompanionServer(provider()); final var client = new CompanionConnectionService()) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      assertEquals(CompanionConnectionStatus.CONNECTED, client.status());
      final var data = client.synchronize(x -> {
      }).get(5, TimeUnit.SECONDS);
      assertEquals(1, data.recipes().size());
      assertTrue(data.complete());
      client.disconnect();
      assertEquals(CompanionConnectionStatus.DISCONNECTED, client.status());
      Thread.sleep(100);
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      assertTrue(client.synchronize(x -> {
      }).get(5, TimeUnit.SECONDS).complete());
    }
  }

  @Test
  void wrongTokenFailsMutualAuthenticationWithoutSharingToken() throws Exception {
    try (final var server = new ReadOnlyCompanionServer(provider()); final var client = new CompanionConnectionService()) {
      server.start();
      final var c = server.credentials();
      assertThrows(ExecutionException.class, () -> client.connect(new SessionCredentials(1, c.host(), c.port(), SessionCredentials.nonce(), c.sessionId())).get(5, TimeUnit.SECONDS));
      assertEquals(CompanionConnectionStatus.ERROR, client.status());
    }
  }

  @Test
  void connectionLossFailsRequestAndLeavesNoCompleteSnapshot() throws Exception {
    final var server = new ReadOnlyCompanionServer(provider());
    try (final var client = new CompanionConnectionService()) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      server.close();
      assertThrows(ExecutionException.class, () -> client.synchronize(x -> {
      }).get(5, TimeUnit.SECONDS));
      assertEquals(CompanionConnectionStatus.ERROR, client.status());
    } finally {
      server.close();
    }
  }

  @Test
  void collectsRecipeViewsAfterBaseDatasetsAndCancelsTheSeparateStage() throws Exception {
    final var entered = new CountDownLatch(1);
    final var blocked = new CompletableFuture<SnapshotProvider.RecipeViews>();
    final var started = new java.util.concurrent.atomic.AtomicInteger();
    final var provider = new SnapshotProvider() {
      public long generation() { return 1; }
      public boolean ready() { return true; }
      public java.util.List<String> datasetCapabilities() { return java.util.List.of(RecipeViewSlots.STAGED_CAPABILITY); }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String session, final java.util.function.BooleanSupplier cancel,
                                                             final java.util.function.Consumer<String> progress) {
        return CompletableFuture.completedFuture(new RuntimeFixtures().snapshot(source, session, 1));
      }

      public CompletableFuture<RecipeViews> captureRecipeViews(final RuntimeData.Snapshot snapshot,
          final java.util.function.BooleanSupplier cancelled, final java.util.function.Consumer<String> progress) {
        if (started.incrementAndGet() > 1) {
          entered.countDown();
          return blocked;
        }
        final var recipe = snapshot.recipes().getFirst();
        assertFalse(recipe.properties().has(RecipeViewSlots.CAPABILITY));
        final var row = new RecipeViewSlots(RecipeViewSlots.Source.emi, "sample:category", recipe.id(),
            java.util.List.of(RecipeViewSlots.Slot.of(RecipeViewSlots.Role.OUTPUT, RecipeViewSlots.Kind.ITEM,
                java.util.List.of(new RecipeViewSlots.Variant("minecraft:stone", 1, false)))));
        return CompletableFuture.completedFuture(new RecipeViews(java.util.List.of(row), java.util.List.of("viewer finished",
            "recipe-view-slots-v1 jei no Recipe ID in example:display = 4",
            "recipe-view-slots-v1 jei no normalized slots = 2")));
      }
    };
    try (final var server = new ReadOnlyCompanionServer(provider); final var client = new CompanionConnectionService()) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      final var stages = new java.util.ArrayList<String>();
      final var data = client.synchronize(stages::add).get(5, TimeUnit.SECONDS);
      assertTrue(stages.indexOf("Receiving GET_RECIPE_VIEW_SLOTS") > stages.indexOf("Receiving GET_RECIPES"));
      assertEquals(1, data.recipes().getFirst().properties().getAsJsonArray(RecipeViewSlots.CAPABILITY).size());
      assertTrue(data.diagnostics().contains("viewer finished"));
      assertTrue(data.viewerCollectionFailure().isEmpty());
      final var next = client.synchronize(ignored -> {});
      assertTrue(entered.await(3, TimeUnit.SECONDS));
      client.cancelSynchronization();
      assertThrows(ExecutionException.class, () -> next.get(3, TimeUnit.SECONDS));
      assertThrows(CancellationException.class, () -> blocked.get(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void viewerRetainsLargeObservationsAndReportsExactOmissionsAcrossBatches() throws Exception {
    final var variants = java.util.stream.IntStream.range(0, 256).mapToObj(index ->
        new RecipeViewSlots.Variant("sample:" + "long_path_".repeat(12) + index, 1, false)).toList();
    final var slot = RecipeViewSlots.Slot.of(RecipeViewSlots.Role.INPUT, RecipeViewSlots.Kind.ITEM, variants);
    final var omissions = java.util.stream.IntStream.range(0, 35)
        .mapToObj(index -> "jei | sample:category | sample:omitted_" + index + " | example omission").toList();
    final var provider = new SnapshotProvider() {
      public long generation() { return 1; }
      public boolean ready() { return true; }
      public java.util.List<String> datasetCapabilities() { return java.util.List.of(RecipeViewSlots.STAGED_CAPABILITY); }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String session,
          final java.util.function.BooleanSupplier cancel, final java.util.function.Consumer<String> progress) {
        return CompletableFuture.completedFuture(new RuntimeFixtures().snapshot(source, session, 1));
      }

      public CompletableFuture<RecipeViews> captureRecipeViews(final RuntimeData.Snapshot data,
          final java.util.function.BooleanSupplier cancel, final java.util.function.Consumer<String> progress) {
        final var row = new RecipeViewSlots(RecipeViewSlots.Source.jei, "sample:category",
            data.recipes().getFirst().id(), java.util.List.of(slot, slot, slot));
        assertTrue(ProtocolCodec.GSON.toJson(row).length() > 64 * 1024);
        return CompletableFuture.completedFuture(new RecipeViews(java.util.List.of(row), java.util.List.of(), omissions));
      }
    };
    try (final var server = new ReadOnlyCompanionServer(provider); final var client = new CompanionConnectionService()) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      final var snapshot = client.synchronize(ignored -> {}).get(5, TimeUnit.SECONDS);
      final var row = ProtocolCodec.GSON.fromJson(snapshot.recipes().getFirst().properties()
          .getAsJsonArray(RecipeViewSlots.CAPABILITY).get(0), RecipeViewSlots.class);
      assertEquals(java.util.List.of(slot, slot, slot), row.slots());
      assertTrue(snapshot.viewerCollectionFailure().isPresent());
      assertEquals(omissions.stream().map(note -> RecipeViewSlots.OMISSION_PREFIX + note).toList(),
          snapshot.diagnostics().stream().filter(note -> note.startsWith(RecipeViewSlots.OMISSION_PREFIX)).toList());
      final var collected = snapshot.withViewerCollection(snapshot.recipes(), java.util.List.of(), "");
      assertTrue(collected.viewerCollectionFailure().isEmpty());
      assertTrue(collected.diagnostics().stream().noneMatch(note -> note.startsWith(RecipeViewSlots.OMISSION_PREFIX)));
    }
  }

  @Test
  void viewerKeepsReceivingWhileTheProcessedCountAdvances() throws Exception {
    final var provider = new SnapshotProvider() {
      public long generation() { return 1; }
      public boolean ready() { return true; }
      public java.util.List<String> datasetCapabilities() { return java.util.List.of(RecipeViewSlots.STAGED_CAPABILITY); }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String session,
          final java.util.function.BooleanSupplier cancel, final java.util.function.Consumer<String> progress) {
        return CompletableFuture.completedFuture(new RuntimeFixtures().snapshot(source, session, 1));
      }

      public CompletableFuture<RecipeViews> captureRecipeViews(final RuntimeData.Snapshot data,
          final java.util.function.BooleanSupplier cancel, final java.util.function.Consumer<String> progress) {
        final var result = new CompletableFuture<RecipeViews>();
        for (int step = 1; step <= 8; step++) {
          final int count = step;
          CompletableFuture.delayedExecutor(step * 300L, TimeUnit.MILLISECONDS)
              .execute(() -> progress.accept(new dev.recipeeditor.companionprotocol.ViewerProgress.Update(
                  "jei recipe viewer slots: " + count + " / 8", 4, 8 - count).encode()));
        }
        CompletableFuture.delayedExecutor(2600, TimeUnit.MILLISECONDS)
            .execute(() -> result.complete(new RecipeViews(java.util.List.of(), java.util.List.of("viewer finished"))));
        return result;
      }
    };
    try (final var server = new ReadOnlyCompanionServer(provider);
         final var client = new CompanionConnectionService(java.time.Duration.ofSeconds(30),
             CompanionRuntimeProfile.supported(), java.time.Duration.ofMillis(1200))) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      final var stages = new java.util.ArrayList<String>();
      final var snapshot = client.synchronize(stages::add).get(7, TimeUnit.SECONDS);
      assertTrue(snapshot.viewerCollectionFailure().isEmpty());
      assertTrue(snapshot.diagnostics().contains("viewer finished"));
      assertTrue(stages.stream().map(dev.recipeeditor.companionprotocol.ViewerProgress.Update::parse)
          .anyMatch(update -> update.fps() == 4 && update.secondsRemaining() > 0));
    }
  }

  @Test
  void viewerTimeoutPreservesSavedBaseAndCanRetryWithoutRecapturing() throws Exception {
    final var entered = new CountDownLatch(1);
    final var attempts = new java.util.concurrent.atomic.AtomicInteger();
    final var captures = new java.util.concurrent.atomic.AtomicInteger();
    final var stalled = new CompletableFuture<SnapshotProvider.RecipeViews>();
    final var store = new SqliteSnapshotStore(source.resolve("cache"));
    final var fingerprint = new ModpackFingerprint("a".repeat(64));
    final var provider = new SnapshotProvider() {
      public long generation() { return 1; }
      public boolean ready() { return true; }
      public java.util.List<String> datasetCapabilities() { return java.util.List.of(RecipeViewSlots.STAGED_CAPABILITY); }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String session,
          final java.util.function.BooleanSupplier cancel, final java.util.function.Consumer<String> progress) {
        captures.incrementAndGet();
        return CompletableFuture.completedFuture(new RuntimeFixtures().snapshot(source, session, 1));
      }

      public CompletableFuture<RecipeViews> captureRecipeViews(final RuntimeData.Snapshot data,
          final java.util.function.BooleanSupplier cancel, final java.util.function.Consumer<String> progress) {
        if (attempts.incrementAndGet() == 1) {
          entered.countDown();
          return stalled;
        }
        return CompletableFuture.completedFuture(new RecipeViews(java.util.List.of(), java.util.List.of("viewer retried")));
      }
    };
    try (final var server = new ReadOnlyCompanionServer(provider);
         final var client = new CompanionConnectionService(java.time.Duration.ofSeconds(30),
             CompanionRuntimeProfile.supported(), java.time.Duration.ofMillis(500))) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      final var base = client.synchronizeBase(ignored -> {}).get(5, TimeUnit.SECONDS);
      store.save(fingerprint, base);
      assertEquals(0, attempts.get());
      final var viewer = client.synchronizeViewer(base, ignored -> {});
      assertTrue(entered.await(3, TimeUnit.SECONDS));
      assertEquals(base.snapshotId(), store.loadLatest(fingerprint).orElseThrow().snapshotId());
      assertTrue(store.loadLatest(fingerprint).orElseThrow().viewerCollectionFailure().isPresent());
      final var partial = viewer.get(5, TimeUnit.SECONDS);
      store.save(fingerprint, partial);
      final var saved = store.loadLatest(fingerprint).orElseThrow();
      assertTrue(saved.complete());
      assertEquals(base.recipes(), saved.recipes());
      assertEquals("Recipe viewer collection timed out", saved.viewerCollectionFailure().orElseThrow());
      assertThrows(CancellationException.class, () -> stalled.get(3, TimeUnit.SECONDS));

      final var retried = client.synchronizeViewer(saved, ignored -> {}).get(5, TimeUnit.SECONDS);
      assertTrue(retried.viewerCollectionFailure().isEmpty());
      assertTrue(retried.diagnostics().contains("viewer retried"));
      assertEquals(1, captures.get());
      assertEquals(2, attempts.get());
    }
  }

  @Test
  void heartbeatEnablesViewerAfterHandshakeWithoutRecapturingBase() throws Exception {
    final var viewerReady = new java.util.concurrent.atomic.AtomicBoolean();
    final var captures = new java.util.concurrent.atomic.AtomicInteger();
    final var provider = new SnapshotProvider() {
      public long generation() { return 1; }
      public boolean ready() { return true; }
      public java.util.List<String> datasetCapabilities() {
        return viewerReady.get()
            ? java.util.List.of(RecipeViewSlots.AVAILABILITY_CAPABILITY, RecipeViewSlots.STAGED_CAPABILITY)
            : java.util.List.of(RecipeViewSlots.AVAILABILITY_CAPABILITY);
      }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String session,
          final java.util.function.BooleanSupplier cancel, final java.util.function.Consumer<String> progress) {
        captures.incrementAndGet();
        return CompletableFuture.completedFuture(new RuntimeFixtures().snapshot(source, session, 1));
      }

      public CompletableFuture<RecipeViews> captureRecipeViews(final RuntimeData.Snapshot data,
          final java.util.function.BooleanSupplier cancel, final java.util.function.Consumer<String> progress) {
        final var row = new RecipeViewSlots(RecipeViewSlots.Source.jei, "test:category", data.recipes().getFirst().id(),
            java.util.List.of(RecipeViewSlots.Slot.of(RecipeViewSlots.Role.OUTPUT, RecipeViewSlots.Kind.ITEM,
                java.util.List.of(new RecipeViewSlots.Variant("minecraft:stone", 1, false)))));
        return CompletableFuture.completedFuture(new RecipeViews(java.util.List.of(row), java.util.List.of()));
      }
    };
    try (final var server = new ReadOnlyCompanionServer(provider); final var client = new CompanionConnectionService()) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      assertEquals("Waiting for recipe viewer", client.viewerStatus());
      final var base = client.synchronize(ignored -> {}).get(5, TimeUnit.SECONDS);
      assertTrue(base.viewerCollectionPending());
      assertFalse(client.canRetryViewer(base));
      final var discovered = new CompletableFuture<Void>();
      client.addListener(status -> {
        if (status == CompanionConnectionStatus.CONNECTED && client.canRetryViewer(base)) discovered.complete(null);
      });
      viewerReady.set(true);
      discovered.get(8, TimeUnit.SECONDS);
      assertTrue(client.viewerStatus().startsWith("Recipe viewer ready"));
      final var result = client.synchronizeViewer(base, ignored -> {}).get(5, TimeUnit.SECONDS);
      assertTrue(result.viewerCollectionFailure().isEmpty());
      assertTrue(result.recipes().getFirst().hasProperty(RecipeViewSlots.CAPABILITY));
      assertEquals(1, captures.get());
    }
  }

  @Test
  void cancellationReleasesBlockedCollection() throws Exception {
    final var entered = new CountDownLatch(1);
    final var capture = new CompletableFuture<RuntimeData.Snapshot>();
    final var provider = new SnapshotProvider() {
      public long generation() {
        return 1;
      }

      public boolean ready() {
        return true;
      }

      public CompletableFuture<RuntimeData.Snapshot> capture(String session, java.util.function.BooleanSupplier cancelled, java.util.function.Consumer<String> p) {
        entered.countDown();
        return capture;
      }
    };
    try (final var server = new ReadOnlyCompanionServer(provider); final var client = new CompanionConnectionService()) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      final var future = client.synchronize(x -> {
      });
      assertTrue(entered.await(3, TimeUnit.SECONDS));
      client.cancelSynchronization();
      assertThrows(ExecutionException.class, () -> future.get(3, TimeUnit.SECONDS));
      assertEquals(CompanionConnectionStatus.DISCONNECTED, client.status());
    }
  }

  @Test
  void unknownProtocolAndStalledHandshakeAreRejected() throws Exception {
    try (final var listener = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")); final var client = new CompanionConnectionService()) {
      final var task = CompletableFuture.runAsync(() -> {
        try (final var socket = listener.accept()) {
          new ProtocolCodec().read(socket.getInputStream());
          final var out = new java.io.DataOutputStream(socket.getOutputStream());
          final byte[] bad = "{\"protocolVersion\":2,\"messageType\":\"HANDSHAKE_RESPONSE\",\"requestId\":\"x\",\"payload\":{}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
          out.writeInt(bad.length);
          out.write(bad);
        } catch (java.io.IOException failure) {
          throw new CompletionException(failure);
        }
      });
      assertThrows(ExecutionException.class, () -> client.connect(new SessionCredentials(1, "127.0.0.1", listener.getLocalPort(), SessionCredentials.nonce(), "test")).get(8, TimeUnit.SECONDS));
      task.get(5, TimeUnit.SECONDS);
    }
  }

  @Test
  void keepaliveProtectsSlowCollectionAndDoesNotMixPongWithDatasetFrames() throws Exception {
    final var slow = new SnapshotProvider() {
      public long generation() {
        return 1;
      }

      public boolean ready() {
        return true;
      }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String session, final java.util.function.BooleanSupplier cancelled, final java.util.function.Consumer<String> progress) {
        return CompletableFuture.supplyAsync(() -> new RuntimeFixtures().snapshot(source, session, 1), CompletableFuture.delayedExecutor(3500, TimeUnit.MILLISECONDS));
      }
    };
    try (final var server = new ReadOnlyCompanionServer(slow, 2000); final var client = new CompanionConnectionService(java.time.Duration.ofMillis(100))) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      final var result = client.synchronize(p -> {
      }).get(9, TimeUnit.SECONDS);
      assertTrue(result.complete());
      assertEquals(1, result.recipes().size());
      assertEquals(CompanionConnectionStatus.CONNECTED, client.status());
    }
  }
}
