package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.RuntimeData.Snapshot;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
final class SnapshotSchemaMigrationTest {
  private static final ModpackFingerprint KEY = new ModpackFingerprint("a".repeat(64));

  @TempDir
  Path root;

  @Test
  void loadsSchemaOneWithoutRewritingAndReopensMixedRows() throws Exception {
    final var messages = new ArrayList<String>();
    final var store = fixture(true, messages);
    final var file = store.database(KEY);
    final var before = Files.readAllBytes(file);
    final var original = store.loadLatest(KEY).orElseThrow();
    assertEquals(2, original.recipes().size());
    assertTrue(original.recipes().stream().allMatch(recipe -> recipe.hasProperty(RecipeViewSlots.CAPABILITY)));
    assertEquals(1, original.tags().size());
    assertEquals(1, original.registries().size());
    assertFalse(store.recipeTypes(KEY, original).isEmpty());
    assertArrayEquals(before, Files.readAllBytes(file));
    assertEquals(1, number(file, "PRAGMA user_version"));
    assertTrue(backups(file).isEmpty());

    final var next = successor(original);
    store.save(KEY, next);
    assertEquals(2, number(file, "PRAGMA user_version"));
    final var backup = backups(file).getFirst();
    assertEquals(1, number(backup, "PRAGMA user_version"));
    assertTrue(messages.stream().anyMatch(note -> note.contains("verified") && note.contains(backup.toString())));
    assertEquals(2, number(file, "SELECT count(*) FROM recipes WHERE typeof(payload) = 'text'"));
    assertEquals(2, number(file, "SELECT count(*) FROM recipes WHERE typeof(payload) = 'blob'"));
    assertEquals(next, new SqliteSnapshotStore(root).loadLatest(KEY).orElseThrow());

    execute(file, """
        UPDATE recipes SET payload = (SELECT payload FROM recipes WHERE generation = 1 AND ordinal = 0)
        WHERE generation = 2 AND ordinal = 0
        """);
    assertEquals(next, new SqliteSnapshotStore(root).loadLatest(KEY).orElseThrow());
  }

  @Test
  void backsUpCommittedWalPagesAndKeepsBackupWhenMigrationFails() throws Exception {
    final var messages = new ArrayList<String>();
    final var store = fixture(false, messages);
    final var file = store.database(KEY);
    try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file.toUri());
         var statement = connection.createStatement()) {
      statement.execute("PRAGMA journal_mode = WAL");
      statement.execute("PRAGMA wal_autocheckpoint = 0");
      statement.execute("UPDATE snapshots SET diagnostics = json_array('committed in WAL')");
      statement.execute("""
          CREATE TRIGGER interrupt_second_recipe BEFORE INSERT ON recipes WHEN NEW.ordinal = 1
          BEGIN SELECT RAISE(ABORT, 'fixture migration failure'); END
          """);
      final var prior = store.loadLatest(KEY).orElseThrow();
      assertEquals(List.of("committed in WAL"), prior.diagnostics());
      assertThrows(java.io.IOException.class, () -> store.save(KEY, successor(prior)));
      assertEquals(1, number(file, "PRAGMA user_version"));
      assertEquals(prior, store.loadLatest(KEY).orElseThrow());
      final var backup = backups(file).getFirst();
      assertEquals(1, number(backup, "PRAGMA user_version"));
      assertEquals(1, number(backup, "SELECT count(*) FROM snapshots WHERE diagnostics = json_array('committed in WAL')"));
      assertTrue(messages.stream().anyMatch(note -> note.contains("did not finish") && note.contains(backup.toString())));
      statement.execute("DROP TRIGGER interrupt_second_recipe");
      store.save(KEY, successor(prior));
      assertEquals(2, number(file, "PRAGMA user_version"));
      final var verified = backups(file).stream().filter(path -> path.toString().endsWith(".verified.backup.db"))
          .findFirst().orElseThrow();
      assertTrue(messages.stream().anyMatch(note -> note.contains("retained for 7 days")));
      Files.setLastModifiedTime(verified, java.nio.file.attribute.FileTime.from(java.time.Instant.now().minus(java.time.Duration.ofDays(8))));
      store.save(KEY, successor(prior));
      assertEquals(List.of(backup), backups(file));
    }
  }

  @Test
  void compactsOnlyWhenRequestedAndReencodesLegacyRows() throws Exception {
    final var store = fixture(true, new ArrayList<>());
    final var file = store.database(KEY);
    final var original = store.loadLatest(KEY).orElseThrow();
    execute(file, """
        CREATE TABLE disposable_test_data (payload);
        """);
    execute(file, "INSERT INTO disposable_test_data VALUES (zeroblob(262144))");
    execute(file, "DROP TABLE disposable_test_data");
    final var space = store.space(KEY);
    assertTrue(space.reclaimableBytes() >= 262144);
    assertTrue(store.space(KEY).reclaimableBytes() > 0);
    store.optimize(KEY);
    assertEquals(0, store.space(KEY).reclaimableBytes());
    assertTrue(store.space(KEY).databaseBytes() < space.databaseBytes());
    assertEquals(2, number(file, "PRAGMA user_version"));
    assertEquals(0, number(file, "SELECT count(*) FROM recipes WHERE typeof(payload) = 'text'"));
    assertEquals(1, number(backups(file).getFirst(), "PRAGMA user_version"));
    assertEquals(original, store.loadLatest(KEY).orElseThrow());
  }

  @Test
  void rejectsAnUnknownVersionBeforeAnyWrite() throws Exception {
    final var store = fixture(true, new ArrayList<>());
    final var file = store.database(KEY);
    final var candidate = successor(store.loadLatest(KEY).orElseThrow());
    execute(file, "PRAGMA user_version = 99");
    final var before = Files.readAllBytes(file);
    final var failure = assertThrows(SqliteSnapshotStore.IncompatibleSchema.class, () -> store.save(KEY, candidate));
    assertTrue(failure.getMessage().contains("schema 99"));
    assertThrows(SqliteSnapshotStore.IncompatibleSchema.class, () -> store.loadLatest(KEY));
    assertArrayEquals(before, Files.readAllBytes(file));
    assertTrue(backups(file).isEmpty());
  }

  private SqliteSnapshotStore fixture(final boolean keepBackup, final List<String> messages) throws Exception {
    final var store = new SqliteSnapshotStore(root, () -> keepBackup, messages::add);
    final var file = store.database(KEY);
    Files.createDirectories(file.getParent());
    // Generated by SqliteSnapshotStore from 3d97111c, before it supported schema 2.
    try (var encoded = getClass().getResourceAsStream("runtime-schema-1.db.gz");
         var original = new GZIPInputStream(java.util.Objects.requireNonNull(encoded))) {
      Files.copy(original, file);
    }
    return store;
  }

  private Snapshot successor(final Snapshot old) {
    return new Snapshot(old.schemaVersion(), "post-migration", true, old.environment(), old.registries(),
        old.tags(), old.recipes(), old.mods(), old.diagnostics(), old.materials());
  }

  private List<Path> backups(final Path file) throws Exception {
    try (var files = Files.list(file.getParent())) {
      return files.filter(path -> path.getFileName().toString().endsWith(".backup.db")).toList();
    }
  }

  private int number(final Path file, final String sql) throws Exception {
    try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file.toUri() + "?mode=ro");
         var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
      assertTrue(result.next());
      return result.getInt(1);
    }
  }

  private void execute(final Path file, final String sql) throws Exception {
    try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file.toUri());
         var statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }
}
