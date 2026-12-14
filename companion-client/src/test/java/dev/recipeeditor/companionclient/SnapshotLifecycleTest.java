package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.RuntimeData.Snapshot;
import dev.recipeeditor.companionprotocol.RuntimeData.ViewerRows;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Tag("integration")
final class SnapshotLifecycleTest {
  @TempDir
  Path root;

  @Test
  void distinguishesMissingStaleCurrentAndCorruptAndRequiresConsentForStale() throws Exception {
    final var pack = SnapshotFingerprintTest.pack(root);
    final var store = new SqliteSnapshotStore(root.resolve("cache"));
    final var lifecycle = new SnapshotLifecycle(store);
    final var previous = ModpackFingerprint.calculate(pack);
    assertEquals(SnapshotStatus.NOT_AVAILABLE, lifecycle.inspect(previous, previous).status());
    final var snapshot = new RuntimeFixtures().snapshot(root, "session", 1);
    lifecycle.publish(pack, previous, snapshot);
    assertEquals(SnapshotStatus.AVAILABLE, lifecycle.inspect(previous, previous).status());
    Files.writeString(root.resolve("server.properties"), "example=changed");
    final var current = ModpackFingerprint.calculate(pack);
    assertEquals(SnapshotStatus.STALE, lifecycle.inspect(current, previous).status());
    assertEquals(SnapshotStatus.STALE,
        new SnapshotLifecycle(new SqliteSnapshotStore(root.resolve("cache"))).inspect(pack, current).status());
    assertThrows(IOException.class, () -> lifecycle.open(current, previous, false));
    assertEquals(snapshot, lifecycle.open(current, previous, true).orElseThrow());
    assertThrows(IOException.class, () -> lifecycle.publish(pack, previous, snapshot));
    assertEquals(snapshot, store.loadLatest(previous).orElseThrow());
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + store.database(previous));
         var statement = db.createStatement()) {
      statement.executeUpdate("DELETE FROM recipes");
    }
    assertEquals(SnapshotStatus.CORRUPTED, lifecycle.inspect(current, previous).status());
  }

  @Test
  void viewerPublicationUpdatesOnlyTheCurrentGenerationAndRollsBackOnFailure() throws Exception {
    final var fingerprint = ModpackFingerprint.calculate(SnapshotFingerprintTest.pack(root));
    final var store = new SqliteSnapshotStore(root.resolve("cache"));
    final var base = new RuntimeFixtures().snapshot(root, "session", 1);
    final var recipe = base.recipes().getFirst();
    final var rows = new ViewerRows();
    rows.add(new RecipeViewSlots(RecipeViewSlots.Source.jei, "minecraft:smelting", recipe.id(), List.of()));
    final var withViewer = base.withViewerCollection(List.of(recipe.withViewerRows(rows)), List.of("viewer note"), "");
    store.save(fingerprint, base);
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + store.database(fingerprint));
         var statement = db.createStatement()) {
      statement.executeUpdate("""
          CREATE TRIGGER reject_viewer BEFORE INSERT ON recipe_view_rows
          BEGIN SELECT RAISE(ABORT, 'synthetic viewer failure'); END
          """);
      assertThrows(IOException.class, () -> store.saveViewer(fingerprint, base, withViewer));
      assertEquals(base, store.loadLatest(fingerprint).orElseThrow());
      statement.executeUpdate("DROP TRIGGER reject_viewer");
    }
    store.saveViewer(fingerprint, base, withViewer);
    assertEquals(withViewer, store.loadLatest(fingerprint).orElseThrow());
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + store.database(fingerprint));
         var statement = db.createStatement(); var result = statement.executeQuery("SELECT COUNT(*) FROM snapshots")) {
      result.next();
      assertEquals(1, result.getInt(1));
    }
    final var newer = new RuntimeFixtures().snapshot(root, "session", 2);
    store.save(fingerprint, newer);
    assertThrows(IOException.class, () -> store.saveViewer(fingerprint, base, withViewer));
    assertEquals(newer, store.loadLatest(fingerprint).orElseThrow());
  }

  @Test
  void identicalBaseRowsShareCompressedPayloadsAcrossGenerations() throws Exception {
    final var fingerprint = ModpackFingerprint.calculate(SnapshotFingerprintTest.pack(root));
    final var store = new SqliteSnapshotStore(root.resolve("cache"));
    store.save(fingerprint, new RuntimeFixtures().snapshot(root, "session", 1));
    final var next = new RuntimeFixtures().snapshot(root, "session", 2);
    store.save(fingerprint, next);
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + store.database(fingerprint));
         var statement = db.createStatement(); var result = statement.executeQuery("SELECT COUNT(*), COUNT(DISTINCT payload) FROM recipes")) {
      result.next();
      assertEquals(2, result.getInt(1));
      assertEquals(1, result.getInt(2));
    }
    assertEquals(next, store.loadLatest(fingerprint).orElseThrow());
  }

  @Test
  void failedWriteAndPartialSnapshotPreserveTheLastCompleteGeneration() throws Exception {
    final var fingerprint = ModpackFingerprint.calculate(SnapshotFingerprintTest.pack(root));
    final var store = new SqliteSnapshotStore(root.resolve("cache"));
    final var snapshot = new RuntimeFixtures().snapshot(root, "session", 1);
    store.save(fingerprint, snapshot);
    final var partial = new Snapshot(1, "partial", false, snapshot.environment(), snapshot.registries(),
        snapshot.tags(), snapshot.recipes(), snapshot.mods(), snapshot.diagnostics());
    assertThrows(IOException.class, () -> store.save(fingerprint, partial));
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + store.database(fingerprint));
         var statement = db.createStatement()) {
      statement.executeUpdate("""
          CREATE TRIGGER reject_recipes BEFORE INSERT ON recipes
          BEGIN SELECT RAISE(ABORT, 'synthetic write failure'); END
          """);
    }
    assertThrows(IOException.class, () -> store.save(fingerprint, new RuntimeFixtures().snapshot(root, "session", 2)));
    assertEquals(snapshot, store.loadLatest(fingerprint).orElseThrow());
  }
}
