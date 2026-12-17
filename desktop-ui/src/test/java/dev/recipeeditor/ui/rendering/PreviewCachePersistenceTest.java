package dev.recipeeditor.ui.rendering;

import dev.recipeeditor.companionclient.CompanionConnectionService;
import dev.recipeeditor.companionclient.PreviewBatchException;
import dev.recipeeditor.companionprotocol.ItemPreviewRequest;
import dev.recipeeditor.companionprotocol.ItemPreviewResponse;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.companionserver.ItemPreviewProvider;
import dev.recipeeditor.companionserver.ReadOnlyCompanionServer;
import dev.recipeeditor.companionserver.SnapshotProvider;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
final class PreviewCachePersistenceTest {
  @TempDir
  Path directory;

  @Test
  void distinguishesEmptyCustomRenderingFromAnUnclassifiedEmptyRender() {
    assertEquals(PersistentItemPreviews.Status.UNSUPPORTED, PersistentItemPreviews.failureStatus("CUSTOM_ITEM_RENDERER_EMPTY"));
    assertEquals(PersistentItemPreviews.Status.FAILED, PersistentItemPreviews.failureStatus("EMPTY_ITEM_RENDER"));
  }

  @Test
  void classifiesArchivedEmptyEnderIoModelsWithoutReclassifyingOtherFailures() throws Exception {
    final var cache = new PersistentItemPreviews(directory);
    final var key = "enderio:clear_glass|default|hash|64";
    cache.write("scope", key, "session", 64, new byte[0], "EMPTY_ITEM_RENDER");
    final var entry = cache.read("scope", key, 64, "session");
    assertEquals(PersistentItemPreviews.Status.UNSUPPORTED, entry.status());
    assertEquals(PersistentItemPreviews.ENDER_IO_EMPTY_MODEL, entry.diagnostic());
    assertEquals(PersistentItemPreviews.Status.FAILED,
        cache.recordFailure("scope", "enderio:spawner|default|hash|64", "session", 64, "EMPTY_ITEM_RENDER").status());
  }

  @Test
  void persistsFluidTextureSamplesAndReopensThemWithoutReadingTheSprite() throws Exception {
    final var cache = Files.createDirectory(directory.resolve("previews"));
    final var texture = directory.resolve("sprite.png");
    Files.write(texture, png(64));
    final var source = new ResourceSource(SourceType.LOCAL_RESOURCE, List.of(), directory, "sprite.png", "fluid test");
    final var visual = new ResourceVisual(ResourceVisual.Status.TEXTURE_SAMPLE,
        List.of(new ResourceVisual.Layer(source, 0xffaabbcc)), "Captured fluid sprite");
    final var registrySource = new ResourceSource(SourceType.RUNTIME, List.of(), directory,
        "snapshot/test:molten", "test snapshot");
    final var fluid = new RegistryEntry(ResourceLocation.parse("test:molten"), ResourceKind.FLUID, "Molten", "",
        Map.of(), List.of(registrySource), List.of(source), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "test", visual, Map.of());
    final var index = new RegistryIndex(List.of(fluid));
    final var snapshot = new RuntimeData.Snapshot(2, "fluid", true, new RuntimeData.Environment("session",
        directory.toString(), "1.21.1", "NEOFORGE", "21.1.268", "0.2.0", 0, "2026-12-04"), List.of(),
        List.of(), List.of(), List.of(), List.of());
    byte[] expected;
    try (var provider = new InventoryPreviewProvider(cache)) {
      provider.bindSnapshot(index, snapshot, "fluid-fixture");
      final var image = provider.previewOffline(fluid, index, directory, 64, "").get(5, TimeUnit.SECONDS);
      assertEquals("PERSISTENT_FLUID_SPRITE", image.source());
      expected = image.png();
    }
    Files.delete(texture);
    try (var provider = new InventoryPreviewProvider(cache)) {
      provider.bindSnapshot(index, snapshot, "fluid-fixture");
      assertArrayEquals(expected, provider.previewOffline(fluid, index, directory, 64, "").get(5, TimeUnit.SECONDS).png());
    }
  }

  @Test
  void reusesVerifiedContentAndMarksPreviewsFromChangedAssetsStale() throws Exception {
    final var item = entry();
    final var index = new RegistryIndex(List.of(item));
    final var emptyHash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest());
    final byte[] image = png(64);
    final String previous = "a".repeat(64);
    final var key = item.id() + "|default|" + emptyHash + "|64";
    new PersistentItemPreviews(directory).write("inventory-content|" + previous + "|native-renderer-5", key, "test", 64, image, "");
    final var environment = new RuntimeData.Environment("test", directory.toString(), "1.21.1", "NEOFORGE", "21", "0.3.5", 1, "2026-12-16");
    try (var provider = new InventoryPreviewProvider(directory)) {
      final var verified = new RuntimeData.Snapshot(1, "verified", true, environment, List.of(), List.of(), List.of(), List.of(),
          List.of("Inventory render inputs v2: " + "b".repeat(64), "Verified previous inventory render inputs: " + previous));
      provider.bindSnapshot(index, verified, "with-optimizers");
      assertArrayEquals(image, provider.previewOffline(item, index, directory, 64, "").get(5, TimeUnit.SECONDS).png());
      final var changed = new RuntimeData.Snapshot(1, "changed", true, environment, List.of(), List.of(), List.of(), List.of(),
          List.of("Inventory render inputs v2: " + "c".repeat(64), "Changed previous inventory render inputs: " + previous));
      provider.bindSnapshot(index, changed, "with-replaced-texture");
      assertEquals(1, provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {}).stale());
    }
  }

  @Test
  void collectsMissingPreviewsAndReopensNativeAlphaOffline() throws Exception {
    final var captures = new java.util.concurrent.atomic.AtomicInteger();
    final var temporary = new java.util.concurrent.atomic.AtomicBoolean(true);
    final var bridge = new ItemPreviewProvider() {
      public boolean available() {
        return true;
      }

      public boolean localizedNames() {
        return true;
      }

      public String clientLanguage() {
        return "ru_ru";
      }

      public String context() {
        return "fixture-pack-context";
      }

      public CompletableFuture<List<ItemPreviewResponse>> capture(final List<ItemPreviewRequest> rows,
                                                                  final java.util.function.BooleanSupplier cancelled) {
        captures.addAndGet(rows.size());
        return CompletableFuture.completedFuture(rows.stream().map(row -> row.nbt().equals("{Damage:2}") && temporary.getAndSet(false)
            ? ItemPreviewResponse.error(row, context(), "PNG_ENCODER_BUSY") : new ItemPreviewResponse(row,
            "MINECRAFT_CLIENT_INVENTORY", "READY", context(), Base64.getEncoder().encodeToString(png(row.size())), "fixture",
            new ItemPreviewResponse.LocalizedName("ru_ru", "item.test.native", row.nbt().isEmpty() ? "Образец" : "Вариант"))).toList());
      }
    };
    final var snapshots = new SnapshotProvider() {
      public boolean ready() {
        return false;
      }

      public long generation() {
        return 0;
      }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String id, final java.util.function.BooleanSupplier cancel,
                                                             final java.util.function.Consumer<String> progress) {
        throw new UnsupportedOperationException();
      }
    };
    final var item = entry();
    final RuntimeData.Snapshot snapshot;
    try (final var server = new ReadOnlyCompanionServer(snapshots, bridge); final var client = new CompanionConnectionService();
         final var provider = new InventoryPreviewProvider(directory)) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      snapshot = new RuntimeData.Snapshot(2, "capture", true, new RuntimeData.Environment(server.credentials().sessionId(),
          directory.toString(), "1.20.1", "FORGE", "47", "0.1", 0, "2026-11-27"), List.of(), List.of(), List.of(), List.of(), List.of());
      final var index = new RegistryIndex(List.of(item));
      provider.client(client);
      provider.bindSnapshot(index, snapshot, "fixture");
      provider.recipeVariants(List.of(new ItemPreviewRequest(item.id().toString(), 64, "nbt", "{Damage:2}")));
      assertEquals("MINECRAFT_CLIENT_INVENTORY", provider.requestClientPreview(item.id().toString(), 128).get(5, TimeUnit.SECONDS).source());
      final var recovered = provider.collect(InventoryPreviewProvider.CollectionMode.MISSING, () -> false, () -> false, ignored -> {
      });
      assertEquals(2, recovered.cached());
      assertEquals(0, recovered.temporary());
      assertEquals(1, recovered.defaults());
      assertEquals(1, recovered.variants());
      assertEquals(2, recovered.breakdown().get("Registry Namespace / test").ready());
      assertEquals(2, provider.collect(InventoryPreviewProvider.CollectionMode.NAMES, () -> false, () -> false, ignored -> {
      }).cached());
      assertEquals(2, provider.collect(InventoryPreviewProvider.CollectionMode.MISSING, () -> false, () -> false, ignored -> {
      }).cached());
      assertEquals(3, captures.get());
      assertEquals("PERSISTENT_PREVIEW_CACHE", provider.preview(item, index, directory, 64).get(5, TimeUnit.SECONDS).source());
    }
    try (final var reopened = new InventoryPreviewProvider(directory)) {
      final var index = new RegistryIndex(List.of(item));
      final var nextSnapshot = new RuntimeData.Snapshot(2, "new-capture", true, new RuntimeData.Environment("new-session",
          directory.toString(), "1.20.1", "FORGE", "47", "0.1", 0, "2026-11-29"), List.of(), List.of(), List.of(), List.of(), List.of());
      reopened.bindSnapshot(index, nextSnapshot, "fixture");
      final var result = reopened.preview(item, index, directory, 128).get(5, TimeUnit.SECONDS);
      assertEquals("PERSISTENT_PREVIEW_CACHE", result.source());
      assertEquals("PERSISTENT_PREVIEW_CACHE", reopened.preview(item, index, directory, 64).get(5, TimeUnit.SECONDS).source());
      assertEquals(new ItemPreviewResponse.LocalizedName("ru_ru", "item.test.native", "Образец"), result.localizedName());
      final var decoded = ImageIO.read(new ByteArrayInputStream(result.png()));
      assertEquals(0, decoded.getRGB(0, 0) >>> 24);
      assertEquals(0xff12abcd, decoded.getRGB(31, 31));
      assertEquals("PERSISTENT_PREVIEW_CACHE", reopened.preview(item, index, directory, 64, "{Damage:2}").get(5, TimeUnit.SECONDS).source());
      assertEquals("Вариант", reopened.preview(item, index, directory, 64, "{Damage:2}").get(5, TimeUnit.SECONDS).localizedName().displayName());
      assertEquals("PLACEHOLDER", reopened.preview(item, index, directory, 64, "{Damage:1}").get(5, TimeUnit.SECONDS).source());
      reopened.bindSnapshot(index, nextSnapshot, "changed-pack");
      assertEquals("PLACEHOLDER", reopened.preview(item, index, directory, 64).get(5, TimeUnit.SECONDS).source());
    }
  }

  @Test
  void detectsCorruptionAndSeparatesPackContexts() throws Exception {
    final var store = new PersistentItemPreviews(directory);
    store.write("pack-a", "variant", "resources-a", 64, png(64), "");
    assertEquals(PersistentItemPreviews.Status.STALE, store.read("pack-a", "variant", 64, "resources-b").status());
    assertEquals(PersistentItemPreviews.Status.NOT_COLLECTED, store.read("pack-b", "variant", 64, null).status());
    final Path record;
    try (final var files = Files.walk(directory)) {
      record = files.filter(Files::isRegularFile).findFirst().orElseThrow();
    }
    Files.write(record, new byte[]{1, 2, 3});
    assertEquals(PersistentItemPreviews.Status.CORRUPTED, store.read("pack-a", "variant", 64, null).status());
    store.write("pack-a", "variant", "resources-a", 64, png(64), "");
    assertEquals(PersistentItemPreviews.Status.READY, store.read("pack-a", "variant", 64, null).status());
    assertEquals(PersistentItemPreviews.Status.READY,
        store.recordFailure("pack-a", "variant", "new-session", 64, "ITEM_RENDER_FAILED").status());
    assertEquals(PersistentItemPreviews.Status.READY, store.read("pack-a", "variant", 64, null).status());
  }

  @Test
  void transportLossKeepsCompletedBatchAndResumesOnlyMissingOnTheSameInstance() throws Exception {
    final var game = Files.createDirectory(directory.resolve("game"));
    final var sessionFile = game.resolve("config/mre_companion/session.json");
    final var cache = directory.resolve("cache");
    final var rows = java.util.stream.IntStream.range(0, 6).mapToObj(i -> new RegistryEntry(
        ResourceLocation.parse("test:item_" + i), ResourceKind.ITEM, "Item " + i, "", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture")).toList();
    final var index = new RegistryIndex(rows);
    final var requested = new CopyOnWriteArrayList<ItemPreviewRequest>();
    final var calls = new java.util.concurrent.atomic.AtomicInteger();
    final var firstServer = new java.util.concurrent.atomic.AtomicReference<ReadOnlyCompanionServer>();
    final var bridge = new ItemPreviewProvider() {
      public boolean available() {
        return true;
      }

      public String context() {
        return "running-test-client";
      }

      public CompletableFuture<List<ItemPreviewResponse>> capture(final List<ItemPreviewRequest> items,
                                                                  final java.util.function.BooleanSupplier cancelled) {
        final int call = calls.incrementAndGet();
        if (call == 2) {
          firstServer.get().close();
          return new CompletableFuture<>();
        }
        requested.addAll(items);
        return CompletableFuture.completedFuture(items.stream().map(item -> new ItemPreviewResponse(
            item, "MINECRAFT_CLIENT_INVENTORY", "READY", context(), Base64.getEncoder().encodeToString(png(item.size())), "fixture")).toList());
      }
    };
    final var snapshots = new SnapshotProvider() {
      public boolean ready() {
        return false;
      }

      public long generation() {
        return 0;
      }

      public CompletableFuture<RuntimeData.Snapshot> capture(final String id, final java.util.function.BooleanSupplier cancel,
                                                             final java.util.function.Consumer<String> progress) {
        throw new AssertionError("Preview resume must not collect recipes");
      }
    };
    final RuntimeData.Snapshot snapshot;
    try (final var server = new ReadOnlyCompanionServer(snapshots, bridge); final var client = new CompanionConnectionService();
         final var provider = new InventoryPreviewProvider(cache)) {
      firstServer.set(server);
      server.credentials().save(sessionFile);
      snapshot = new RuntimeData.Snapshot(2, "capture", true, new RuntimeData.Environment(server.credentials().sessionId(),
          game.toString(), "1.20.1", "FORGE", "47", "0.1", 0, "2026-11-29"), List.of(), List.of(), List.of(), List.of(), List.of());
      provider.client(client);
      provider.bindSnapshot(index, snapshot, "fixture");
      assertEquals(PreviewBatchException.Kind.CLIENT_UNAVAILABLE, assertThrows(PreviewBatchException.class,
          () -> provider.collect(InventoryPreviewProvider.CollectionMode.MISSING, () -> false, () -> false, ignored -> {
          })).kind());
      assertEquals(0, calls.get());
      server.start();
      client.connect(sessionFile, game).get(5, TimeUnit.SECONDS);
      assertTrue(provider.canCollect());
      provider.collect(InventoryPreviewProvider.CollectionMode.MISSING, () -> false, () -> true, ignored -> {
      });
      assertEquals(0, calls.get(), "Cancelled collection must not start a batch");
      // Binding another saved view of the same snapshot leaves the authenticated connection intact.
      provider.bindSnapshot(index, snapshot, "fixture");
      assertTrue(provider.canCollect());
      final var last = new java.util.concurrent.atomic.AtomicReference<InventoryPreviewProvider.CollectionProgress>();
      assertEquals(PreviewBatchException.Kind.CONNECTION_LOST, assertThrows(PreviewBatchException.class,
          () -> provider.collect(InventoryPreviewProvider.CollectionMode.MISSING, () -> false, () -> false, last::set)).kind());
      assertEquals(4, last.get().cached());
      assertEquals(2, last.get().missing());
      assertEquals(0, last.get().failed());

      try (final var restarted = new ReadOnlyCompanionServer(snapshots, bridge)) {
        restarted.start();
        final var foreign = Files.createDirectory(directory.resolve("foreign"));
        final var foreignFile = foreign.resolve("config/mre_companion/session.json");
        restarted.credentials().save(foreignFile);
        client.connect(foreignFile, foreign).get(5, TimeUnit.SECONDS);
        assertFalse(provider.canCollect());
        client.disconnect();
      }
      try (final var restarted = new ReadOnlyCompanionServer(snapshots, bridge)) {
        restarted.start();
        restarted.credentials().save(sessionFile);
        client.connect(sessionFile, game).get(5, TimeUnit.SECONDS);
        assertTrue(provider.canCollect());
        final var resumed = provider.collect(InventoryPreviewProvider.CollectionMode.MISSING, () -> false, () -> false, ignored -> {
        });
        assertEquals(6, resumed.cached());
        assertEquals(6, requested.stream().distinct().count());
        assertEquals(6, requested.size(), "Only missing previews should be requested after reconnecting");
      }
    }
    try (final var offline = new InventoryPreviewProvider(cache)) {
      offline.bindSnapshot(index, snapshot, "fixture");
      for (final var row : rows)
        assertEquals("PERSISTENT_PREVIEW_CACHE", offline.preview(row, index, game, 64).get(5, TimeUnit.SECONDS).source());
    }
  }

  @Test
  void legacyImagesSurviveMigrationAndAnotherSnapshotWithTheSameFingerprint() throws Exception {
    final var item = entry();
    final var index = new RegistryIndex(List.of(item));
    final var environment = new RuntimeData.Environment("old-session", directory.toString(), "1.20.1", "FORGE", "47", "0.1", 0, "2026-11-29");
    final var first = new RuntimeData.Snapshot(2, "old-capture", true, environment, List.of(), List.of(), List.of(), List.of(), List.of());
    final var second = new RuntimeData.Snapshot(2, "new-capture", true, environment, List.of(), List.of(), List.of(), List.of(), List.of());
    final var hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(new byte[0]));
    final var store = new PersistentItemPreviews(directory);
    store.write("1.20.1|pack|old-capture|native-renderer-1", item.id() + "|default|" + hash + "|64", "old-client:1", 64, png(64), "");
    try (final var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, first, "pack");
      assertEquals("PERSISTENT_PREVIEW_CACHE", provider.preview(item, index, directory, 64).get(5, TimeUnit.SECONDS).source());
    }
    try (final var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, second, "pack");
      assertEquals("PERSISTENT_PREVIEW_CACHE", provider.preview(item, index, directory, 64).get(5, TimeUnit.SECONDS).source());
    }
  }

  @Test
  void aPngHeaderWithACorrectRecordChecksumIsNotCoverage() throws Exception {
    final var store = new PersistentItemPreviews(directory);
    final byte[] headerOnly = Arrays.copyOf(png(64), 33);
    ItemPreviewResponse.validatePng(headerOnly, 64);
    assertThrows(IOException.class, () -> store.write("pack", "item", "context", 64, headerOnly, ""));
    assertEquals(PersistentItemPreviews.Status.NOT_COLLECTED, store.read("pack", "item", 64, null).status());
    final var empty = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB), "PNG", empty);
    assertThrows(IOException.class, () -> store.write("pack", "item", "context", 64, empty.toByteArray(), ""));
  }

  @Test
  void spriteSamplesCannotReplaceUnverifiedDynamicItemRendering() throws Exception {
    Files.write(directory.resolve("sprite.png"), png(64));
    final var source = new ResourceSource(SourceType.LOCAL_RESOURCE, List.of(), directory, "sprite.png", "fixture");
    final var visual = new ResourceVisual(ResourceVisual.Status.READY, List.of(new ResourceVisual.Layer(source, null)), "fixture sprite");
    final var side = previewEntry("test:pipe", "SAMPLE", visual);
    final var flat = previewEntry("test:plate", "LAYERS", visual);
    final var index = new RegistryIndex(List.of(side, flat));
    try (final var provider = new InventoryPreviewProvider(directory.resolve("cache"))) {
      assertEquals("PLACEHOLDER", provider.preview(side, index, directory, 64).get(5, TimeUnit.SECONDS).source());
      assertEquals("PLACEHOLDER", provider.preview(flat, index, directory, 64).get(5, TimeUnit.SECONDS).source());
    }
  }

  @Test
  void persistsFluidSpriteIndependentlyFromAStackWithTheSameId() throws Exception {
    final var item = entry();
    final var sprite = directory.resolve("fluid.png");
    Files.write(sprite, png(64));
    final var source = new ResourceSource(SourceType.LOCAL_RESOURCE, List.of(), directory, "fluid.png", "fixture");
    final var visual = new ResourceVisual(ResourceVisual.Status.READY, List.of(new ResourceVisual.Layer(source, null)), "verified fluid");
    final var runtime = new ResourceSource(SourceType.RUNTIME, List.of(), directory.resolve("snapshot.db"), "snapshot/capture/test:native", "fixture");
    final var fluid = new RegistryEntry(item.id(), ResourceKind.FLUID, "Fluid", "", Map.of(), List.of(runtime), List.of(source),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture", visual, Map.of());
    final var snapshot = new RuntimeData.Snapshot(2, "capture", true, new RuntimeData.Environment("offline",
        directory.toString(), "1.20.1", "FORGE", "47", "0.1", 0, "2026-11-29"), List.of(), List.of(), List.of(), List.of(), List.of());
    final var index = new RegistryIndex(List.of(item, fluid));
    try (final var collector = new InventoryPreviewProvider(directory.resolve("cache"))) {
      collector.bindSnapshot(index, snapshot, "pack");
      final var coverage = collector.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {
      });
      assertEquals(0, coverage.cached());
      assertEquals(1, coverage.fluidReady());
    }
    Files.delete(sprite);
    try (final var reopened = new InventoryPreviewProvider(directory.resolve("cache"))) {
      reopened.bindSnapshot(index, snapshot, "pack");
      assertEquals("PERSISTENT_FLUID_SPRITE", reopened.preview(fluid, index, directory, 128).get(5, TimeUnit.SECONDS).source());
      assertEquals("PLACEHOLDER", reopened.preview(item, index, directory, 64).get(5, TimeUnit.SECONDS).source());
    }
  }

  @Test
  void selectsVerifiedPreferredSizeAndFallsBackFromCorruption() throws Exception {
    final byte[] small = phase46Fixture("gtceu_aluminium_block_64.png");
    final byte[] large = phase46Fixture("gtceu_aluminium_block_128.png");
    final var item = entry();
    final var index = new RegistryIndex(List.of(item));
    final String scope = "1.21.1|pack|native-renderer-2";
    final var store = new PersistentItemPreviews(directory);
    store.write(scope, defaultKey(item, 64), "context", 64, small, "");
    store.write(scope, defaultKey(item, 128), "context", 128, large, "");
    assertThrows(IllegalArgumentException.class, () -> store.write(scope, defaultKey(item, 64), "context", 64, large, ""));
    try (var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, neoSnapshot(), "pack");
      assertArrayEquals(small, provider.previewOffline(item, index, directory, 48, "").get(5, TimeUnit.SECONDS).png());
      assertArrayEquals(large, provider.previewOffline(item, index, directory, 96, "").get(5, TimeUnit.SECONDS).png());
    }
    final var smallPath = Path.of(store.read(scope, defaultKey(item, 64), 64, null).diagnostic());
    Files.write(smallPath, new byte[] {0, 0, 0});
    try (var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, neoSnapshot(), "pack");
      assertArrayEquals(large, provider.previewOffline(item, index, directory, 48, "").get(5, TimeUnit.SECONDS).png());
      provider.bindSnapshot(index, neoSnapshot(), "different-pack");
      assertEquals(0, provider.previewOffline(item, index, directory, 96, "").get(5, TimeUnit.SECONDS).png().length);
    }
  }

  @Test
  void revisedRendererReusesTinyValidImagesAndOnlyReopensOldGuiFailures() throws Exception {
    final var cable = previewEntry("gtceu:aluminium_single_cable", "NONE", ResourceVisual.unavailable(
        ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, "fixture"));
    final var guiFailure = entry();
    final var emptyFrame = previewEntry("gtceu:aluminium_indicator", "NONE", ResourceVisual.unavailable(
        ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, "fixture"));
    final var index = new RegistryIndex(List.of(cable, guiFailure, emptyFrame));
    final byte[] original = phase46Fixture("gtceu_aluminium_single_cable_64.png");
    final var store = new PersistentItemPreviews(directory);
    final String oldScope = "1.21.1|pack|native-renderer-1";
    store.write(oldScope, defaultKey(cable, 64), "previous", 64, original, "");
    store.recordFailure(oldScope, defaultKey(guiFailure, 64), "previous", 64, "GUI_ITEM_RENDER_FAILED");
    store.recordFailure(oldScope, defaultKey(emptyFrame, 64), "previous", 64, "EMPTY_ITEM_RENDER");
    try (var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, neoSnapshot(), "pack");
      final var restored = provider.previewOffline(cable, index, directory, 64, "").get(5, TimeUnit.SECONDS);
      assertArrayEquals(original, restored.png());
      final var coverage = provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {});
      assertEquals(1, coverage.cached());
      assertEquals(1, coverage.missing());
      assertEquals(1, coverage.failed());
      assertEquals(PersistentItemPreviews.Status.FAILED, store.read(oldScope, defaultKey(guiFailure, 64), 64, null).status());
    }
  }

  @Test
  void tracksEmptyStacksSeparatelyAndShowsIndependentOwnershipAndNamespace() throws Exception {
    final var air = previewEntry("minecraft:air", "NONE", ResourceVisual.unavailable(ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, ""));
    final var empty = entry();
    final var owner = new ResourceSource(SourceType.MOD_JAR, List.of("physical"), directory, "model.json", "fixture");
    final var runtime = new ResourceSource(SourceType.RUNTIME, List.of(), directory, "snapshot/fixture/test:owned", "fixture");
    final var owned = new RegistryEntry(ResourceLocation.parse("test:owned"), ResourceKind.ITEM, "Owned", "",
        Map.of(), List.of(runtime, owner), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
    final var index = new RegistryIndex(List.of(air, empty, owned));
    final var store = new PersistentItemPreviews(directory);
    final String scope = "1.21.1|pack|native-renderer-2";
    store.recordFailure(scope, defaultKey(empty, 64), "client", 64, "EMPTY_DEFAULT_STACK");
    store.write(scope, defaultKey(owned, 64), "client", 64, png(64), "");
    try (var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, neoSnapshot(), "pack");
      final var coverage = provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {});
      assertEquals(2, coverage.notRenderable());
      assertEquals(1, coverage.cached());
      assertEquals(0, coverage.failed());
      assertEquals(0, coverage.unsupported());
      assertEquals(1, coverage.breakdown().get("Registry Namespace / test").total());
      assertEquals(1, coverage.breakdown().get("Physical Mod Owner / physical").total());
      assertTrue(provider.nonRenderableItem(index, empty.id()));
      assertTrue(provider.nonRenderableItem(index, air.id()));
      assertFalse(provider.nonRenderableItem(index, owned.id()));
    }
  }

  @Test
  void promotesAnExactPreviewAndReopensItUnderAnotherModpackFingerprint() throws Exception {
    final var item = entry();
    final var index = new RegistryIndex(List.of(item));
    final var snapshot = neoSnapshot();
    final String note = dev.recipeeditor.companionclient.SnapshotRenderIdentity.NOTE;
    final var original = snapshot.withViewerCollection(snapshot.recipes(), List.of(note + "a".repeat(64)), "");
    final var changed = snapshot.withViewerCollection(snapshot.recipes(), List.of(note + "b".repeat(64)), "");
    final var cache = new PersistentItemPreviews(directory);
    cache.write("1.21.1|before|native-renderer-2", defaultKey(item, 64), "fixture", 64, png(64), "");
    try (var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, original, "before");
      assertEquals(1, provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {}).cached());
    }
    try (var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, original, "after");
      final var report = provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {});
      assertEquals(1, report.cached());
      assertEquals(1, report.contentCached());
      provider.bindSnapshot(index, changed, "after");
      assertEquals(1, provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {}).missing());
      provider.bindSnapshot(index, changed, "before");
      assertEquals(1, provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {}).stale());
    }
  }

  @Test
  void batchRendererIgnoresOldCableFragmentsAndOldSurfaceRockFallbacksOnly() throws Exception {
    final var cable = new RegistryEntry(ResourceLocation.parse("gtceu:aluminium_hex_cable"), ResourceKind.ITEM,
        "Cable", "tag_prefix.gtceu.cable_gt_hex", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture",
        ResourceVisual.unavailable(ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, "fixture"),
        Map.of("runtimeClass", "com.gregtechceu.gtceu.api.item.MaterialPipeBlockItem"));
    final var rock = new RegistryEntry(ResourceLocation.parse("gtceu:aluminium_indicator"), ResourceKind.ITEM,
        "Rock", "block.gtceu.surface_rock", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture",
        ResourceVisual.unavailable(ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, "fixture"),
        Map.of("runtimeClass", "com.gregtechceu.gtceu.api.item.SurfaceRockBlockItem"));
    final var unaffected = entry();
    final var index = new RegistryIndex(List.of(cable, rock, unaffected));
    final byte[] oldCable = phase46Fixture("gtceu_aluminium_single_cable_64.png");
    final byte[] ordinary = phase46Fixture("gtceu_aluminium_block_64.png");
    final var store = new PersistentItemPreviews(directory);
    store.write("1.21.1|pack|native-renderer-1", defaultKey(cable, 64), "original", 64, oldCable, "");
    store.write("1.21.1|pack|native-renderer-3", defaultKey(rock, 64), "fallback", 64, png(64), "");
    store.write("1.21.1|pack|native-renderer-2", defaultKey(unaffected, 64), "original", 64, ordinary, "");
    final var environment = new RuntimeData.Environment("fixture", directory.toString(), "1.21.1", "NEOFORGE",
        "21.1.268", "0.2.3", 0, "2026-12-04");
    final var snapshot = new RuntimeData.Snapshot(2, "fixture", true, environment, List.of(), List.of(), List.of(), List.of(), List.of());
    try (var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, snapshot, "pack");
      final var coverage = provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {});
      assertEquals(2, coverage.missing());
      assertEquals(1, coverage.cached());
      assertArrayEquals(ordinary, provider.previewOffline(unaffected, index, directory, 64, "").get(5, TimeUnit.SECONDS).png());
      assertEquals(0, provider.previewOffline(cable, index, directory, 64, "").get(5, TimeUnit.SECONDS).png().length);
    }
    assertArrayEquals(oldCable, store.read("1.21.1|pack|native-renderer-1", defaultKey(cable, 64), 64, null).png());
  }

  @Test
  void newRendererReopensOnlySurfaceRockFailuresAndRetainsFoilPreviews() throws Exception {
    final var rock = new RegistryEntry(ResourceLocation.parse("gtceu:aluminium_indicator"), ResourceKind.ITEM,
        "Rock", "block.gtceu.surface_rock", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture",
        ResourceVisual.unavailable(ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, "fixture"),
        Map.of("runtimeClass", "com.gregtechceu.gtceu.api.item.SurfaceRockBlockItem"));
    final var missing = previewEntry("test:unrelated", "NONE",
          ResourceVisual.unavailable(ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, "fixture"));
    final var foil = entry();
    final var index = new RegistryIndex(List.of(rock, missing, foil));
    final var store = new PersistentItemPreviews(directory);
    final String original = "1.21.1|pack|native-renderer-1", old = "1.21.1|pack|native-renderer-2";
    store.recordFailure(original, defaultKey(rock, 64), "previous", 64, "EMPTY_ITEM_RENDER");
    store.recordFailure(old, defaultKey(rock, 128), "previous", 128, "EMPTY_ITEM_RENDER");
    store.recordFailure(old, defaultKey(missing, 64), "previous", 64, "EMPTY_ITEM_RENDER");
    store.write(old, defaultKey(foil, 64), "previous", 64, png(64), "");

    final var environment = new RuntimeData.Environment("fixture", directory.toString(), "1.21.1", "NEOFORGE",
        "21.1.268", "0.2.2", 0, "2026-12-04");
    final var snapshot = new RuntimeData.Snapshot(2, "fixture", true, environment, List.of(), List.of(), List.of(), List.of(), List.of());
    try (var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, snapshot, "pack");
      final var coverage = provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {});
      assertEquals(1, coverage.cached());
      assertEquals(1, coverage.missing());
      assertEquals(1, coverage.failed());
      assertArrayEquals(png(64), provider.previewOffline(foil, index, directory, 64, "").get(5, TimeUnit.SECONDS).png());
    }
  }

  @Test
  void restoresRgbOnlyCableFacesWithoutFillingBackgroundOrChangingTheirColor() throws Exception {
    final var raw = phase46Fixture("gtceu_aluminium_octal_cable_rgb_only.png");
    final var before = ImageIO.read(new ByteArrayInputStream(raw));
    final var after = ImageIO.read(new ByteArrayInputStream(OpaqueItemPreview.recoverCableRgb(raw)));
    int recovered = 0;
    for (int y = 0; y < before.getHeight(); y++) {
      for (int x = 0; x < before.getWidth(); x++) {
        final int pixel = before.getRGB(x, y);
        final boolean rgbOnly = (pixel >>> 24) == 0 && (pixel & 0xffffff) != 0;
        assertEquals(rgbOnly ? pixel | 0xff000000 : pixel, after.getRGB(x, y));
        if (rgbOnly) recovered++;
      }
    }
    assertEquals(1243, recovered);
  }

  @Test
  void opaqueTintRevisionRecapturesGtContainersButReusesSurfaceRockFromBatchRevision() throws Exception {
    final var crate = new RegistryEntry(ResourceLocation.parse("gtceu:aluminium_crate"), ResourceKind.ITEM,
        "Crate", "", Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture",
        ResourceVisual.unavailable(ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, "fixture"),
        Map.of("runtimeClass", "com.gregtechceu.gtceu.api.item.MetaMachineItem"));
    final var rock = new RegistryEntry(ResourceLocation.parse("gtceu:aluminium_indicator"), ResourceKind.ITEM,
        "Rock", "", Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture",
        ResourceVisual.unavailable(ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, "fixture"),
        Map.of("runtimeClass", "com.gregtechceu.gtceu.api.item.SurfaceRockBlockItem"));
    final var index = new RegistryIndex(List.of(crate, rock));
    final var store = new PersistentItemPreviews(directory);
    final String old = "1.21.1|pack|native-renderer-4";
    store.recordFailure(old, defaultKey(crate, 64), "batch", 64, "EMPTY_ITEM_RENDER");
    store.write(old, defaultKey(rock, 64), "batch", 64, png(64), "");
    final var environment = new RuntimeData.Environment("fixture", directory.toString(), "1.21.1", "NEOFORGE", "21.1.268", "0.2.4", 0, "2026-12-04");
    final var snapshot = new RuntimeData.Snapshot(2, "fixture", true, environment, List.of(), List.of(), List.of(), List.of(), List.of());
    try (var provider = new InventoryPreviewProvider(directory)) {
      provider.bindSnapshot(index, snapshot, "pack");
      final var coverage = provider.collect(InventoryPreviewProvider.CollectionMode.VALIDATE, () -> false, () -> false, ignored -> {});
      assertEquals(1, coverage.missing());
      assertEquals(1, coverage.cached());
      assertEquals(0, coverage.failed());
    }
  }

  private byte[] phase46Fixture(final String file) throws IOException {
    try (var stream = getClass().getResourceAsStream("/preview-phase46/" + file)) {
      assertNotNull(stream, file);
      return stream.readAllBytes();
    }
  }

  private String defaultKey(final RegistryEntry entry, final int size) {
    final String emptyHash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    return entry.id() + "|default|" + emptyHash + "|" + size;
  }

  private RuntimeData.Snapshot neoSnapshot() {
    final var environment = new RuntimeData.Environment("fixture", directory.toString(), "1.21.1", "NEOFORGE",
        "21.1.268", "0.2.1", 0, "2026-12-04");
    return new RuntimeData.Snapshot(2, "fixture", true, environment, List.of(), List.of(), List.of(), List.of(), List.of());
  }

  private RegistryEntry previewEntry(final String id, final String mode, final ResourceVisual visual) {
    return new RegistryEntry(ResourceLocation.parse(id), ResourceKind.ITEM, id, "", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture", visual, Map.of("previewMode", mode));
  }

  private RegistryEntry entry() {
    return new RegistryEntry(ResourceLocation.parse("test:native"), ResourceKind.ITEM, "Native", "", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
  }

  private byte[] png(final int size) {
    try {
      final var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
      image.setRGB(31, 31, 0xff12abcd);
      final var bytes = new ByteArrayOutputStream();
      ImageIO.write(image, "PNG", bytes);
      return bytes.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
