package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.companionprotocol.RuntimeData.*;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Function;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Stores complete runtime generations. Viewer evidence can be attached to the latest generation
 * in one commit while readers continue to see the previously published snapshot.
 */
public final class SqliteSnapshotStore {
  private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(SqliteSnapshotStore.class);
  private static final int APPLICATION_ID = 0x4d524553; // MRES
  private static final int SCHEMA_VERSION = 2;
  private static final long MIB = 1024L * 1024;
  private static final Map<String, Long> TABLE_LIMITS = Map.of(
      "registry", 96 * MIB, "tags", 64 * MIB, "recipes", 256 * MIB,
      "mods", 16 * MIB, "materials", 32 * MIB, "recipe_types", 32 * MIB,
      "recipe_view_rows", 192 * MIB);
  public static final int DEFAULT_GENERATIONS = 2;
  private static final List<String> DATASETS = List.of("registry", "tags", "recipes", "mods", "materials");
  private static final com.google.gson.Gson JSON = ProtocolCodec.GSON.newBuilder().serializeNulls().create();
  private static final com.google.gson.Gson BASE_JSON = JSON.newBuilder().registerTypeAdapterFactory(new SortedMaps()).create();
  private final Path cache;
  private final BooleanSupplier keepMigrationBackup;
  private final Consumer<String> cacheNotice;
  private final java.util.function.IntSupplier retainedGenerations;

  public SqliteSnapshotStore(final Path cache) {
    this(cache, () -> false, ignored -> {});
  }

  public SqliteSnapshotStore(final Path cache, final BooleanSupplier keepMigrationBackup, final Consumer<String> cacheNotice) {
    this(cache, keepMigrationBackup, () -> DEFAULT_GENERATIONS, cacheNotice);
  }

  public SqliteSnapshotStore(final Path cache, final BooleanSupplier keepMigrationBackup,
                             final java.util.function.IntSupplier retainedGenerations, final Consumer<String> cacheNotice) {
    this.cache = cache.toAbsolutePath().normalize();
    this.keepMigrationBackup = Objects.requireNonNull(keepMigrationBackup);
    this.cacheNotice = Objects.requireNonNull(cacheNotice);
    this.retainedGenerations = Objects.requireNonNull(retainedGenerations);
  }

  public Path database(final ModpackFingerprint fingerprint) {
    return cache.resolve(fingerprint.value()).resolve("snapshot.db");
  }

  /**
   * Origin is only a hint for finding stale candidates when the content identity no longer matches.
   */
  Optional<ModpackFingerprint> previousFor(final Path origin) throws IOException {
    if (Files.notExists(cache)) return Optional.empty();
    ModpackFingerprint previous = null;
    String latest = "";
    try (var entries = Files.newDirectoryStream(cache)) {
      for (final Path entry : entries) {
        final String name = entry.getFileName().toString();
        if (!name.matches("[0-9a-f]{64}")) continue;
        final var candidate = new ModpackFingerprint(name);
        final var environment = latestEnvironment(candidate);
        if (environment.isEmpty()) continue;
        final var evidence = environment.orElseThrow();
        if (isOrigin(origin, evidence.sourceInstance())
            && evidence.collectedAt().compareTo(latest) > 0) {
          previous = candidate;
          latest = evidence.collectedAt();
        }
      }
    }
    return Optional.ofNullable(previous);
  }

  private boolean isOrigin(final Path origin, final String recorded) {
    try {
      return origin.equals(Path.of(recorded).toRealPath());
    } catch (IOException | InvalidPathException unavailable) {
      return false;
    }
  }

  private Optional<Environment> latestEnvironment(final ModpackFingerprint fingerprint) {
    final Path file = database(fingerprint);
    try {
      checkPath(file);
      if (!Files.isRegularFile(file)) return Optional.empty();
      try (var connection = connect(file, true); var statement = connection.createStatement()) {
        if (pragma(connection, "application_id") != APPLICATION_ID
            || !supportedSchema(pragma(connection, "user_version"))) return Optional.empty();
        try (var result = statement.executeQuery("SELECT environment FROM snapshots ORDER BY generation DESC LIMIT 1")) {
          return result.next()
              ? Optional.of(decode(result.getString(1), Environment.class, ProtocolCodec.MAX_FRAME_BYTES))
              : Optional.empty();
        }
      }
    } catch (SQLException | IOException | RuntimeException invalidCandidate) {
      return Optional.empty();
    }
  }

  public void save(final ModpackFingerprint fingerprint, final Snapshot snapshot) throws IOException {
    save(fingerprint, snapshot, null);
  }

  /** Adds viewer evidence to the exact base generation already published by Collect All. */
  public void saveViewer(final ModpackFingerprint fingerprint, final Snapshot base, final Snapshot snapshot) throws IOException {
    if (!base.snapshotId().equals(snapshot.snapshotId()) || !base.environment().equals(snapshot.environment())
        || base.recipes().size() != snapshot.recipes().size()) throw new IOException("Viewer evidence does not match the saved base");
    save(fingerprint, snapshot, base);
  }

  private void save(final ModpackFingerprint fingerprint, final Snapshot snapshot, final Snapshot base) throws IOException {
    if (!snapshot.complete()) throw new IOException("Cannot publish a partial runtime snapshot");
    final Path file = database(fingerprint);
    checkPath(file);
    Files.createDirectories(file.getParent());
    final long started = System.nanoTime();
    final var budget = new Budget();
    final boolean keepBackup = keepMigrationBackup.getAsBoolean();
    Path backup = null;
    long generation;
    String synchronous;
    long opened, written, committed;
    try (var connection = connect(file, false)) {
      final int existingVersion = pragma(connection, "user_version");
      if (pragma(connection, "application_id") != 0 || existingVersion != 0) verifySchema(connection);
      else {
        verifyEmptyDatabase(connection);
        try (var statement = connection.createStatement()) {
          statement.execute("PRAGMA page_size=8192");
        }
      }
      try (var statement = connection.createStatement(); var mode = statement.executeQuery("PRAGMA journal_mode=WAL")) {
        if (!mode.next() || !"wal".equalsIgnoreCase(mode.getString(1))) throw new IOException("Could not enable SQLite WAL");
      }
      synchronous = existingVersion < SCHEMA_VERSION ? "FULL" : "NORMAL";
      try (var statement = connection.createStatement()) {
        statement.execute("PRAGMA synchronous=" + synchronous);
      }
      opened = System.nanoTime();
      connection.setAutoCommit(false);
      try {
        if (pragma(connection, "user_version") == 1) backup = backUpSchemaOne(file);
        initialize(connection);
        verifySchema(connection);
        try (var statement = connection.createStatement()) {
          statement.executeUpdate("""
              CREATE TABLE IF NOT EXISTS snapshot_payloads (
                digest BLOB PRIMARY KEY, payload BLOB NOT NULL
              ) WITHOUT ROWID
              """);
          statement.executeUpdate("PRAGMA user_version = " + SCHEMA_VERSION);
          statement.executeUpdate("""
              CREATE TABLE IF NOT EXISTS recipe_types (
                generation INTEGER NOT NULL REFERENCES snapshots(generation),
                ordinal INTEGER NOT NULL, resource_key TEXT NOT NULL, payload TEXT NOT NULL,
                PRIMARY KEY (generation, ordinal), UNIQUE (generation, resource_key)
              ) WITHOUT ROWID
              """);
          statement.executeUpdate("""
              CREATE TABLE IF NOT EXISTS recipe_view_rows (
                generation INTEGER NOT NULL, ordinal INTEGER NOT NULL, payload BLOB,
                PRIMARY KEY (generation, ordinal),
                FOREIGN KEY (generation, ordinal) REFERENCES recipes(generation, ordinal) ON DELETE CASCADE
              ) WITHOUT ROWID
              """);
        }
        if (base == null) {
          generation = insertMetadata(connection, fingerprint, snapshot);
          try (var payloads = new PayloadWriter(connection, budget)) {
            writeRows(connection, "registry", generation, snapshot.registries(), row -> row.kind() + ":" + row.id(), budget, payloads);
            writeRows(connection, "tags", generation, snapshot.tags(), row -> row.kind() + ":" + row.id(), budget, payloads);
            writeRows(connection, "recipes", generation, snapshot.recipes(), Recipe::id, budget, payloads);
            writeRows(connection, "mods", generation, snapshot.mods(), Mod::id, budget, payloads);
            writeRows(connection, "materials", generation, snapshot.materials(), Material::id, budget, payloads);
          }
          writeViewerRows(connection, generation, null, snapshot, budget);
        } else {
          generation = updateViewerRows(connection, fingerprint, base, snapshot, budget);
        }
        writeRows(connection, "recipe_types", generation, new RecipeTypeRegistry().discover(snapshot),
            RecipeTypeRegistry.Descriptor::type, budget, null);
        written = System.nanoTime();
        connection.commit();
        committed = System.nanoTime();
      } catch (SQLException | IOException | RuntimeException failure) {
        try {
          connection.rollback();
        } catch (SQLException rollback) {
          failure.addSuppressed(rollback);
        }
        throw failure;
      }
    } catch (SQLException | IOException | RuntimeException failure) {
      if (backup != null) notice("Cache upgrade did not finish. Schema 1 backup kept at " + backup);
      if (failure instanceof IOException io) throw io;
      throw new IOException("Could not save runtime snapshot database", failure);
    }
    final long connectionClosed = System.nanoTime();
    if (backup != null) finishMigration(file, backup, generation, snapshot.snapshotId(), keepBackup);
    final long cleanupStarted = System.nanoTime();
    if (base == null) {
      try (var maintenance = connect(file, false)) {
        maintenance.setAutoCommit(false);
        prune(maintenance, fingerprint);
        maintenance.commit();
      } catch (SQLException failure) {
        LOG.warn("Snapshot committed, but generation cleanup failed: {}", file, failure);
        notice("Snapshot saved. Previous generations could not be cleaned up. Use Optimize cache to retry.");
      }
    }
    final long cleanupFinished = System.nanoTime();
    expireBackups(file);
    LOG.info("SQLite runtime save: stage={} journal=WAL synchronous={} transactions=1 rows={} batches={} payloadBytes={} compressedBaseBytes={} reusedPayloads={} compressedViewerBytes={} dbBytes={} openMs={} writeMs={} commitMs={} closeMs={} existingPayloads={} digestIndexMs={} generationCleanupMs={}",
        base == null ? "base" : "viewer", synchronous, budget.rows, budget.batches, budget.total, budget.compressed, budget.reused, budget.stored, Files.size(file),
        millis(opened - started), millis(written - opened), millis(committed - written), millis(connectionClosed - committed),
        budget.existingPayloads, budget.digestIndexMillis, millis(cleanupFinished - cleanupStarted));
  }

  private Path backUpSchemaOne(final Path file) throws IOException, SQLException {
    requireSpace(file, 2);
    notice("Backing up the schema 1 runtime cache before upgrade…");
    final String stamp = java.time.format.DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss")
        .withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
    final Path temporary = Files.createTempFile(file.getParent(), "snapshot.schema1-" + stamp + "-", ".partial");
    final Path backup = temporary.resolveSibling(temporary.getFileName().toString().replaceFirst("\\.partial$", ".backup.db"));
    try {
      // The writer already holds the IMMEDIATE transaction, before changing any pages.
      // A separate reader copies the last committed state, including pages still in WAL.
      try (var reader = connect(file, true); var copy = reader.prepareStatement("VACUUM INTO ?")) {
        copy.setString(1, temporary.toString());
        copy.execute();
      }
      try (var copied = connect(temporary, true)) {
        verify(copied);
        if (pragma(copied, "user_version") != 1) throw new IOException("Expected a schema 1 backup");
      }
      try (var fileChannel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
        fileChannel.force(true);
      }
      Files.move(temporary, backup, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException | SQLException failure) {
      notice("Schema 1 backup could not be created. The cache upgrade was stopped.");
      throw failure;
    } finally {
      Files.deleteIfExists(temporary);
    }
    notice("Schema 1 backup created at " + backup);
    return backup;
  }

  private void finishMigration(final Path file, final Path backup, final long generation, final String snapshotId,
                               final boolean keepBackup) {
    try (var reader = connect(file, true);
         var row = reader.prepareStatement("SELECT 1 FROM snapshots WHERE generation = ? AND snapshot_id = ?")) {
      verify(reader);
      row.setLong(1, generation);
      row.setString(2, snapshotId);
      try (var published = row.executeQuery()) {
        if (!published.next() || pragma(reader, "user_version") != SCHEMA_VERSION)
          throw new IOException("Could not verify the committed schema 2 generation");
      }
    } catch (SQLException | IOException failure) {
      LOG.warn("Could not verify cache upgrade; backup retained: {}", backup, failure);
      notice("Cache upgrade verification failed. Schema 1 backup kept at " + backup);
      return;
    }
    try {
      final var key = new ModpackFingerprint(file.getParent().getFileName().toString());
      if (!loadLatest(key).map(Snapshot::snapshotId).orElse("").equals(snapshotId))
        throw new IOException("Could not reopen the verified runtime generation");
      final var verified = backup.resolveSibling(backup.getFileName().toString().replace(".backup.db", ".verified.backup.db"));
      Files.setLastModifiedTime(backup, java.nio.file.attribute.FileTime.from(java.time.Instant.now()));
      Files.move(backup, verified, StandardCopyOption.ATOMIC_MOVE);
      notice("Cache upgraded to schema 2 and verified. Backup retained "
          + (keepBackup ? "indefinitely" : "for 7 days") + " at " + verified);
    } catch (IOException failure) {
      LOG.warn("Could not confirm cache backup retention {}", backup, failure);
      notice("Cache backup retained pending successful verification at " + backup);
    }
  }

  private void expireBackups(final Path file) {
    if (keepMigrationBackup.getAsBoolean()) return;
    final var cutoff = java.time.Instant.now().minus(java.time.Duration.ofDays(7));
    try (var files = Files.newDirectoryStream(file.getParent(), "snapshot.schema1-*.verified.backup.db")) {
      for (final var backup : files) {
        if (Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS)
            && Files.getLastModifiedTime(backup, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff)) {
          Files.deleteIfExists(backup);
          notice("Removed expired verified runtime cache backup " + backup.getFileName());
        }
      }
    } catch (IOException failure) {
      LOG.warn("Could not expire verified runtime cache backups: {}", file, failure);
    }
  }

  private void requireSpace(final Path file, final int copies) throws IOException {
    final var wal = file.resolveSibling(file.getFileName() + "-wal");
    final long cacheBytes = Files.size(file) + (Files.exists(wal) ? Files.size(wal) : 0);
    final long required = copies * cacheBytes + 16 * MIB;
    if (Files.getFileStore(file).getUsableSpace() < required)
      throw new IOException("Runtime cache maintenance needs at least " + required + " free bytes on the cache volume");
  }

  private void notice(final String message) {
    LOG.info(message);
    try {
      cacheNotice.accept(message);
    } catch (RuntimeException failure) {
      LOG.debug("Could not show runtime cache notice", failure);
    }
  }

  public record Space(long databaseBytes, long reclaimableBytes) {}

  public Space space(final ModpackFingerprint fingerprint) throws IOException {
    final Path file = database(fingerprint);
    checkPath(file);
    try (var reader = connect(file, true)) {
      reader.setAutoCommit(false);
      verifySchema(reader);
      final long pageSize = pragma(reader, "page_size");
      return new Space(pageSize * pragma(reader, "page_count"), pageSize * pragma(reader, "freelist_count"));
    } catch (SQLException failure) {
      throw new IOException("Could not estimate runtime cache space", failure);
    }
  }

  private void prune(final Connection connection, final ModpackFingerprint fingerprint) throws SQLException {
    final int keep = Math.clamp(retainedGenerations.getAsInt(), 1, 10);
    final String obsolete = "SELECT generation FROM snapshots WHERE fingerprint = ? ORDER BY generation DESC LIMIT -1 OFFSET ?";
    try (var query = connection.prepareStatement(obsolete)) {
      query.setString(1, fingerprint.value());
      query.setInt(2, keep);
      try (var rows = query.executeQuery()) {
        if (!rows.next()) return;
      }
    }
    final var tables = new ArrayList<>(DATASETS);
    tables.addAll(List.of("recipe_view_rows", "recipe_types", "snapshots"));
    for (final String table : tables) {
      try (var delete = connection.prepareStatement("DELETE FROM " + table + " WHERE generation IN (" + obsolete + ")")) {
        delete.setString(1, fingerprint.value());
        delete.setInt(2, keep);
        delete.executeUpdate();
      }
    }
    deleteUnusedPayloads(connection);
  }

  private void deleteUnusedPayloads(final Connection connection) throws SQLException {
    final String references = DATASETS.stream().map(table -> "SELECT payload FROM " + table + " WHERE typeof(payload) = 'blob'")
        .collect(java.util.stream.Collectors.joining(" UNION ALL "));
    try (var command = connection.createStatement()) {
      command.executeUpdate("DELETE FROM snapshot_payloads WHERE digest NOT IN (" + references + ")");
    }
  }

  /** On-demand conversion of legacy payloads followed by compaction. */
  public void optimize(final ModpackFingerprint fingerprint) throws IOException {
    final Path file = database(fingerprint);
    checkPath(file);
    if (!Files.isRegularFile(file)) throw new IOException("The runtime cache no longer exists.");
    requireSpace(file, 3);
    notice("Optimizing runtime cache…");
    Path backup = null;
    long generation = 0;
    String snapshotId = null;
    try (var connection = connect(file, false); var command = connection.createStatement()) {
      verify(connection);
      connection.setAutoCommit(false);
      try {
        if (pragma(connection, "user_version") == 1) {
          backup = backUpSchemaOne(file);
          command.executeUpdate("CREATE TABLE IF NOT EXISTS snapshot_payloads (digest BLOB PRIMARY KEY, payload BLOB NOT NULL) WITHOUT ROWID");
          command.executeUpdate("CREATE TABLE IF NOT EXISTS recipe_types (generation INTEGER NOT NULL REFERENCES snapshots(generation), ordinal INTEGER NOT NULL, resource_key TEXT NOT NULL, payload TEXT NOT NULL, PRIMARY KEY (generation, ordinal), UNIQUE (generation, resource_key)) WITHOUT ROWID");
          command.executeUpdate("CREATE TABLE IF NOT EXISTS recipe_view_rows (generation INTEGER NOT NULL, ordinal INTEGER NOT NULL, payload BLOB, PRIMARY KEY (generation, ordinal), FOREIGN KEY (generation, ordinal) REFERENCES recipes(generation, ordinal) ON DELETE CASCADE) WITHOUT ROWID");
          command.executeUpdate("PRAGMA user_version = " + SCHEMA_VERSION);
          try (var rows = command.executeQuery("SELECT generation, snapshot_id FROM snapshots ORDER BY generation DESC LIMIT 1")) {
            if (!rows.next()) throw new IOException("No runtime generation to verify");
            generation = rows.getLong(1);
            snapshotId = rows.getString(2);
          }
        }
        prune(connection, fingerprint);
        try (var payloads = new PayloadWriter(connection, new Budget())) {
          for (final String table : DATASETS) recode(connection, table, payloads);
        }
        deleteUnusedPayloads(connection);
        connection.commit();
      } catch (IOException | SQLException | RuntimeException failure) {
        connection.rollback();
        throw failure;
      }
      connection.setAutoCommit(true);
      command.execute("VACUUM");
      command.execute("PRAGMA wal_checkpoint(TRUNCATE)");
      notice("Checking optimized runtime cache…");
      verify(connection);
    } catch (SQLException failure) {
      throw new IOException("Could not optimize runtime cache", failure);
    }
    if (backup != null) finishMigration(file, backup, generation, snapshotId, keepMigrationBackup.getAsBoolean());
    expireBackups(file);
  }

  private void recode(final Connection connection, final String table, final PayloadWriter payloads) throws SQLException, IOException {
    notice("Compressing legacy " + table + " rows…");
    try (var select = connection.prepareStatement("SELECT generation, ordinal, payload FROM " + table
        + " WHERE (generation, ordinal) > (?, ?) AND typeof(payload) = 'text' ORDER BY generation, ordinal LIMIT 128");
         var update = connection.prepareStatement("UPDATE " + table + " SET payload = ? WHERE generation = ? AND ordinal = ?")) {
      long generation = Long.MIN_VALUE;
      int ordinal = -1;
      while (true) {
        select.setLong(1, generation);
        select.setInt(2, ordinal);
        int count = 0;
        try (var rows = select.executeQuery()) {
          while (rows.next()) {
            final byte[] raw = rows.getString(3).getBytes(StandardCharsets.UTF_8);
            if (raw.length > ProtocolCodec.MAX_RECORD_BYTES) throw new IOException("Oversized legacy payload in " + table);
            update.setBytes(1, payloads.reference(raw));
            generation = rows.getLong(1);
            ordinal = rows.getInt(2);
            update.setLong(2, generation);
            update.setInt(3, ordinal);
            update.addBatch();
            count++;
          }
        }
        if (count == 0) return;
        update.executeBatch();
      }
    }
  }

  private static long millis(final long nanos) {
    return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(nanos);
  }

  private long updateViewerRows(final Connection connection, final ModpackFingerprint fingerprint, final Snapshot base,
                                final Snapshot snapshot, final Budget budget) throws SQLException, IOException {
    final long generation;
    try (var statement = connection.prepareStatement("""
        UPDATE snapshots SET diagnostics = ?
        WHERE generation = (SELECT MAX(generation) FROM snapshots)
          AND fingerprint = ? AND snapshot_id = ? AND environment = ? AND recipe_count = ?
        RETURNING generation
        """)) {
      statement.setString(1, boundedMetadata(snapshot.diagnostics(), ProtocolCodec.MAX_RECORD_BYTES));
      statement.setString(2, fingerprint.value());
      statement.setString(3, base.snapshotId());
      statement.setString(4, boundedMetadata(base.environment(), ProtocolCodec.MAX_FRAME_BYTES));
      statement.setInt(5, base.recipes().size());
      try (var result = statement.executeQuery()) {
        if (!result.next()) throw new IOException("Base runtime generation changed before viewer publication");
        generation = result.getLong(1);
      }
    }
    writeViewerRows(connection, generation, base, snapshot, budget);
    try (var statement = connection.prepareStatement("DELETE FROM recipe_types WHERE generation = ?")) {
      statement.setLong(1, generation);
      statement.executeUpdate();
    }
    return generation;
  }

  private void writeViewerRows(final Connection connection, final long generation, final Snapshot base,
                               final Snapshot snapshot, final Budget budget) throws SQLException, IOException {
    final var compressor = new java.util.zip.Deflater(java.util.zip.Deflater.BEST_SPEED);
    final var bytes = new java.io.ByteArrayOutputStream();
    try (var statement = connection.prepareStatement("""
        INSERT INTO recipe_view_rows (generation, ordinal, payload) VALUES (?, ?, ?)
        ON CONFLICT (generation, ordinal) DO UPDATE SET payload = excluded.payload
        """)) {
      int pending = 0;
      for (int i = 0; i < snapshot.recipes().size(); i++) {
        final var previous = base == null ? null : base.recipes().get(i);
        final var recipe = snapshot.recipes().get(i);
        if (previous == recipe) continue;
        if (previous != null && !previous.id().equals(recipe.id())) throw new IOException("Viewer recipe order changed");
        final String json = recipe.viewerRowsJson();
        if (base == null && json == null) continue;
        statement.setLong(1, generation);
        statement.setInt(2, i);
        if (json == null) statement.setNull(3, java.sql.Types.BLOB);
        else {
          final byte[] raw = json.getBytes(StandardCharsets.UTF_8);
          budget.add("recipe_view_rows", raw.length);
          bytes.reset();
          compressor.reset();
          try (var out = new java.util.zip.DeflaterOutputStream(bytes, compressor)) {
            out.write(raw);
          }
          budget.stored += bytes.size();
          statement.setBytes(3, bytes.toByteArray());
        }
        statement.addBatch();
        if (++pending == 256) {
          executeBatch(statement, budget);
          pending = 0;
        }
      }
      if (pending > 0) executeBatch(statement, budget);
    } finally {
      compressor.end();
    }
  }

  /**
   * Older generations and portable bundles derive the same catalog from their original evidence.
   */
  public List<RecipeTypeRegistry.Descriptor> recipeTypes(final ModpackFingerprint fingerprint, final Snapshot snapshot)
      throws IOException {
    final Path file = database(fingerprint);
    checkPath(file);
    if (Files.notExists(file)) return new RecipeTypeRegistry().discover(snapshot);
    try (var connection = connect(file, true)) {
      verifySchema(connection);
      final var rows = new ArrayList<RecipeTypeRegistry.Descriptor>();
      try (var statement = connection.prepareStatement("""
          SELECT rt.payload FROM recipe_types rt
          JOIN snapshots s ON s.generation = rt.generation
          WHERE rt.generation = (SELECT MAX(generation) FROM snapshots WHERE fingerprint = ? AND snapshot_id = ?)
          ORDER BY rt.ordinal
          """)) {
        statement.setString(1, fingerprint.value());
        statement.setString(2, snapshot.snapshotId());
        try (var result = statement.executeQuery()) {
          final var budget = new Budget();
          while (result.next()) {
            final byte[] json = result.getString(1).getBytes(StandardCharsets.UTF_8);
            budget.add("recipe_types", json.length);
            rows.add(decode(json, RecipeTypeRegistry.Descriptor.class, ProtocolCodec.MAX_RECORD_BYTES));
          }
        }
      }
      if (!rows.isEmpty()) return List.copyOf(rows);
    } catch (SQLException failure) {
      if (!Objects.toString(failure.getMessage(), "").contains("no such table: recipe_types")) {
        throw new IOException("Could not read persisted recipe types", failure);
      }
    } catch (RuntimeException invalid) {
      throw new IOException("Invalid persisted recipe type descriptor", invalid);
    }
    return new RecipeTypeRegistry().discover(snapshot);
  }

  public Optional<Snapshot> loadLatest(final ModpackFingerprint fingerprint) throws IOException {
    final Path file = database(fingerprint);
    checkPath(file);
    if (Files.notExists(file)) return Optional.empty();
    try (var connection = connect(file, true)) {
      connection.setAutoCommit(false);
      verify(connection);
      try (var statement = connection.createStatement();
           var result = statement.executeQuery("SELECT * FROM snapshots ORDER BY generation DESC LIMIT 1")) {
        if (!result.next()) return Optional.empty();
        if (!fingerprint.value().equals(result.getString("fingerprint"))) {
          throw new IOException("Snapshot fingerprint does not match its storage directory");
        }
        final long generation = result.getLong("generation");
        final var budget = new Budget();
        return Optional.of(new Snapshot(result.getInt("dto_schema"), result.getString("snapshot_id"), true,
            decode(result.getString("environment"), Environment.class, ProtocolCodec.MAX_FRAME_BYTES),
            readRows(connection, "registry", generation, Registry.class, 200_000, result.getInt("registry_count"), budget),
            readRows(connection, "tags", generation, Tag.class, 100_000, result.getInt("tag_count"), budget),
            readRecipes(connection, generation, result.getInt("recipe_count"), budget),
            readRows(connection, "mods", generation, Mod.class, 4096, result.getInt("mod_count"), budget),
            List.of(decode(result.getString("diagnostics"), String[].class, ProtocolCodec.MAX_RECORD_BYTES)),
            readRows(connection, "materials", generation, Material.class, 20_000, result.getInt("material_count"), budget)));
      }
    } catch (SQLException | RuntimeException failure) {
      throw new IOException("Could not read runtime snapshot database", failure);
    }
  }

  private List<Recipe> readRecipes(final Connection connection, final long generation, final int count,
                                   final Budget budget) throws SQLException, IOException {
    final var recipes = readRows(connection, "recipes", generation, Recipe.class, 200_000, count, budget);
    try (var statement = connection.createStatement(); var table = statement.executeQuery(
        "SELECT 1 FROM sqlite_schema WHERE type = 'table' AND name = 'recipe_view_rows'")) {
      if (!table.next()) return recipes;
    }
    try (var statement = connection.prepareStatement("SELECT ordinal, payload, length(payload) FROM recipe_view_rows WHERE generation = ? ORDER BY ordinal")) {
      statement.setLong(1, generation);
      try (var rows = statement.executeQuery()) {
        while (rows.next()) {
          final int ordinal = rows.getInt(1);
          if (ordinal < 0 || ordinal >= recipes.size()) throw new IOException("Invalid viewer row ordinal");
          if (rows.getLong(3) > ProtocolCodec.MAX_RECORD_BYTES + 65536L)
            throw new IOException("Oversized compressed viewer row");
          final byte[] packed = rows.getBytes(2);
          byte[] json = null;
          if (packed != null) {
            try (var in = new java.util.zip.InflaterInputStream(new java.io.ByteArrayInputStream(packed))) {
              json = in.readNBytes(ProtocolCodec.MAX_RECORD_BYTES + 1);
            }
            budget.add("recipe_view_rows", json.length);
          }
          recipes.set(ordinal, recipes.get(ordinal).withStoredViewerRows(json));
        }
      }
    }
    return recipes;
  }

  private Connection connect(final Path file, final boolean readOnly) throws SQLException {
    final var options = new Properties();
    options.setProperty("foreign_keys", "true");
    options.setProperty("busy_timeout", "5000");
    if (!readOnly) options.setProperty("transaction_mode", "IMMEDIATE");
    return DriverManager.getConnection("jdbc:sqlite:" + file.toUri() + (readOnly ? "?mode=ro" : "?mode=rwc"), options);
  }

  private void initialize(final Connection connection) throws SQLException, IOException {
    if (pragma(connection, "application_id") != 0 || pragma(connection, "user_version") != 0) return;
    verifyEmptyDatabase(connection);
    try (var statement = connection.createStatement()) {
      statement.executeUpdate("""
          CREATE TABLE snapshots (
            generation INTEGER PRIMARY KEY, fingerprint TEXT NOT NULL,
            snapshot_id TEXT NOT NULL, dto_schema INTEGER NOT NULL,
            environment TEXT NOT NULL, diagnostics TEXT NOT NULL,
            registry_count INTEGER NOT NULL, tag_count INTEGER NOT NULL, recipe_count INTEGER NOT NULL,
            mod_count INTEGER NOT NULL, material_count INTEGER NOT NULL
          )
          """);
      for (final String dataset : DATASETS) {
        statement.executeUpdate("""
            CREATE TABLE %s (
              generation INTEGER NOT NULL REFERENCES snapshots(generation),
              ordinal INTEGER NOT NULL, resource_key TEXT NOT NULL, payload TEXT NOT NULL,
              PRIMARY KEY (generation, ordinal), UNIQUE (generation, resource_key)
            ) WITHOUT ROWID
            """.formatted(dataset));
      }
      statement.executeUpdate("PRAGMA application_id = " + APPLICATION_ID);
      statement.executeUpdate("PRAGMA user_version = " + SCHEMA_VERSION);
    }
  }

  private void verifyEmptyDatabase(final Connection connection) throws SQLException, IOException {
    try (var statement = connection.createStatement(); var tables = statement.executeQuery("SELECT 1 FROM sqlite_schema LIMIT 1")) {
      if (tables.next()) throw new IncompatibleSchema("Unrecognized SQLite database");
    }
  }

  private void verify(final Connection connection) throws SQLException, IOException {
    verifySchema(connection);
    try (var statement = connection.createStatement(); var result = statement.executeQuery("PRAGMA quick_check(1)")) {
      if (!result.next() || !"ok".equals(result.getString(1))) throw new IOException("SQLite integrity check failed");
    }
  }

  private void verifySchema(final Connection connection) throws SQLException, IOException {
    if (pragma(connection, "application_id") != APPLICATION_ID)
      throw new IncompatibleSchema("This SQLite file is not a runtime cache.");
    final int version = pragma(connection, "user_version");
    if (!supportedSchema(version))
      throw new IncompatibleSchema("Runtime cache schema " + version + " is incompatible with this application (supports 1–"
          + SCHEMA_VERSION + "). Open it with a compatible version or choose a different cache directory.");
  }

  private static boolean supportedSchema(final int version) {
    return version == 1 || version == SCHEMA_VERSION;
  }

  private int pragma(final Connection connection, final String name) throws SQLException {
    try (var statement = connection.createStatement(); var result = statement.executeQuery("PRAGMA " + name)) {
      if (!result.next()) throw new SQLException("Missing SQLite pragma " + name);
      return result.getInt(1);
    }
  }

  private long insertMetadata(final Connection connection, final ModpackFingerprint fingerprint,
                              final Snapshot snapshot) throws SQLException, IOException {
    try (var statement = connection.prepareStatement("""
        INSERT INTO snapshots (fingerprint, snapshot_id, dto_schema, environment, diagnostics,
            registry_count, tag_count, recipe_count, mod_count, material_count)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING generation
        """)) {
      statement.setString(1, fingerprint.value());
      statement.setString(2, snapshot.snapshotId());
      statement.setInt(3, snapshot.schemaVersion());
      statement.setString(4, boundedMetadata(snapshot.environment(), ProtocolCodec.MAX_FRAME_BYTES));
      statement.setString(5, boundedMetadata(snapshot.diagnostics(), ProtocolCodec.MAX_RECORD_BYTES));
      statement.setInt(6, snapshot.registries().size());
      statement.setInt(7, snapshot.tags().size());
      statement.setInt(8, snapshot.recipes().size());
      statement.setInt(9, snapshot.mods().size());
      statement.setInt(10, snapshot.materials().size());
      try (var result = statement.executeQuery()) {
        if (!result.next()) throw new SQLException("Missing new snapshot generation");
        return result.getLong(1);
      }
    }
  }

  private String boundedMetadata(final Object metadata, final int maxBytes) throws IOException {
    final String json = JSON.toJson(metadata);
    if (json.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
      throw new IOException("Snapshot metadata exceeds byte limit");
    }
    return json;
  }

  private <T> void writeRows(final Connection connection, final String table, final long generation,
                             final List<T> rows, final Function<T, String> key, final Budget budget, final PayloadWriter payloads)
      throws SQLException, IOException {
    try (var statement = connection.prepareStatement("INSERT INTO " + table + " VALUES (?, ?, ?, ?)")) {
      for (int index = 0; index < rows.size(); index++) {
        final T row = rows.get(index);
        final Object serialized = payloads != null && row instanceof Recipe recipe && recipe.hasProperty(
            dev.recipeeditor.companionprotocol.RecipeViewSlots.CAPABILITY) ? recipe.withStoredViewerRows(null) : row;
        final String json = (payloads == null ? JSON : BASE_JSON).toJson(serialized);
        final byte[] raw = json.getBytes(StandardCharsets.UTF_8);
        budget.add(table, raw.length);
        statement.setLong(1, generation);
        statement.setInt(2, index);
        statement.setString(3, key.apply(row));
        if (payloads == null) statement.setString(4, json);
        else statement.setBytes(4, payloads.reference(raw));
        statement.addBatch();
        if ((index + 1) % 256 == 0) executeBatch(statement, budget);
      }
      if (rows.size() % 256 != 0) executeBatch(statement, budget);
    }
  }

  private static void executeBatch(final java.sql.PreparedStatement statement, final Budget budget) throws SQLException, IOException {
    final int[] changes = statement.executeBatch();
    for (final int count : changes) {
      if (count != 1 && count != java.sql.Statement.SUCCESS_NO_INFO)
        throw new IOException("Unexpected SQLite row count while publishing snapshot");
    }
    budget.rows += changes.length;
    budget.batches++;
  }

  private <T> List<T> readRows(final Connection connection, final String table, final long generation,
                               final Class<T> type, final int limit, final int expectedCount, final Budget budget) throws SQLException, IOException {
    if (expectedCount < 0 || expectedCount > limit) throw new IOException("Invalid row count in " + table);
    final var rows = new ArrayList<T>(expectedCount);
    final boolean references = pragma(connection, "user_version") >= SCHEMA_VERSION;
    final var digest = references ? payloadDigest() : null;
    final String sql = references
        ? "SELECT r.ordinal, r.payload, p.payload, typeof(r.payload), length(CAST(r.payload AS BLOB)), length(p.payload) FROM " + table
            + " r LEFT JOIN snapshot_payloads p ON p.digest = r.payload WHERE r.generation = ? ORDER BY r.ordinal"
        : "SELECT ordinal, payload, length(CAST(payload AS BLOB)) FROM " + table + " WHERE generation = ? ORDER BY ordinal";
    try (var statement = connection.prepareStatement(sql)) {
      statement.setLong(1, generation);
      try (var result = statement.executeQuery()) {
        while (result.next()) {
          if (rows.size() >= expectedCount || result.getInt(1) != rows.size()) {
            throw new IOException("Invalid record sequence in " + table);
          }
          final byte[] json;
          if (result.getLong(references ? 5 : 3) > ProtocolCodec.MAX_RECORD_BYTES)
            throw new IOException("Oversized snapshot record in " + table);
          if (references && "blob".equals(result.getString(4))) {
            if (result.getLong(6) > ProtocolCodec.MAX_RECORD_BYTES + 65536L)
              throw new IOException("Oversized compressed snapshot record in " + table);
            final var packed = result.getBytes(3);
            if (packed == null) throw new IOException("Missing shared runtime payload in " + table);
            try (var in = new java.util.zip.InflaterInputStream(new java.io.ByteArrayInputStream(packed))) {
              json = in.readNBytes(ProtocolCodec.MAX_RECORD_BYTES + 1);
            }
          } else json = result.getString(2).getBytes(StandardCharsets.UTF_8);
          budget.add(table, json.length);
          if (references && "blob".equals(result.getString(4)) && !Arrays.equals(result.getBytes(2), digest.digest(json)))
            throw new IOException("Shared runtime payload checksum mismatch in " + table);
          rows.add(decode(json, type, ProtocolCodec.MAX_RECORD_BYTES));
        }
      }
    }
    if (rows.size() != expectedCount) throw new IOException("Missing rows in " + table);
    return rows;
  }

  private <T> T decode(final String json, final Class<T> type, final int limit) throws IOException {
    return decode(json.getBytes(StandardCharsets.UTF_8), type, limit);
  }

  private <T> T decode(final byte[] bytes, final Class<T> type, final int limit) throws IOException {
    if (bytes.length > limit) throw new IOException("Snapshot payload exceeds byte limit");
    return Objects.requireNonNull(JSON.fromJson(ProtocolCodec.parse(bytes), type));
  }

  private void checkPath(final Path file) throws IOException {
    for (Path path = file; path != null; path = path.getParent()) {
      if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)
          && (Files.isSymbolicLink(path) || !path.toRealPath().equals(path))) {
        throw new IOException("Redirected snapshot database path: " + path);
      }
    }
  }

  private static final class Budget {
    private long total;
    private long stored;
    private long compressed, reused;
    private int rows, batches;
    private int existingPayloads;
    private long digestIndexMillis;

    private final Map<String, Long> decoded = new HashMap<>();

    void add(final String table, final int bytes) throws IOException {
      total += bytes;
      final long used = decoded.merge(table, (long) bytes, Long::sum);
      if (bytes > ProtocolCodec.MAX_RECORD_BYTES || used > TABLE_LIMITS.get(table))
        throw new IOException("Snapshot byte limit exceeded in " + table + " (" + used + " bytes)");
    }
  }

  private static final class PayloadWriter implements AutoCloseable {
    private final java.sql.PreparedStatement insert;
    private final Set<java.nio.ByteBuffer> hashes = new HashSet<>();
    private final java.security.MessageDigest digest;
    private final java.util.zip.Deflater compressor;
    private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    private final byte[] buffer = new byte[8192];
    private final Budget budget;
    private int pending;

    PayloadWriter(final Connection connection, final Budget budget) throws SQLException {
      this.budget = budget;
      digest = payloadDigest();
      final long started = System.nanoTime();
      try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT digest FROM snapshot_payloads")) {
        while (rows.next()) hashes.add(java.nio.ByteBuffer.wrap(rows.getBytes(1)));
      }
      budget.existingPayloads = hashes.size();
      budget.digestIndexMillis = millis(System.nanoTime() - started);
      insert = connection.prepareStatement("INSERT INTO snapshot_payloads VALUES (?, ?)");
      compressor = new java.util.zip.Deflater(java.util.zip.Deflater.BEST_SPEED);
    }

    byte[] reference(final byte[] raw) throws SQLException, IOException {
      final byte[] key = digest.digest(raw);
      if (hashes.add(java.nio.ByteBuffer.wrap(key))) {
        bytes.reset();
        compressor.reset();
        compressor.setInput(raw);
        compressor.finish();
        while (!compressor.finished()) {
          bytes.write(buffer, 0, compressor.deflate(buffer));
        }
        budget.compressed += bytes.size();
        insert.setBytes(1, key);
        insert.setBytes(2, bytes.toByteArray());
        insert.addBatch();
        if (++pending == 256) flush();
      } else budget.reused++;
      return key;
    }

    private void flush() throws SQLException {
      insert.executeBatch();
      pending = 0;
    }

    @Override
    public void close() throws SQLException {
      try (insert) {
        if (pending != 0) flush();
      } finally {
        compressor.end();
      }
    }
  }

  private static java.security.MessageDigest payloadDigest() {
    try {
      return java.security.MessageDigest.getInstance("SHA-256");
    } catch (java.security.NoSuchAlgorithmException impossible) {
      throw new AssertionError(impossible);
    }
  }

  /** Stabilizes content hashes when immutable maps have different iteration orders across JVMs. */
  private static final class SortedMaps implements com.google.gson.TypeAdapterFactory {
    @Override
    public <T> com.google.gson.TypeAdapter<T> create(final com.google.gson.Gson gson,
        final com.google.gson.reflect.TypeToken<T> type) {
      if (!Map.class.isAssignableFrom(type.getRawType())) return null;
      final var delegate = gson.getDelegateAdapter(this, type);
      return new com.google.gson.TypeAdapter<T>() {
        @Override
        public void write(final com.google.gson.stream.JsonWriter writer, final T value) throws IOException {
          if (value instanceof Map<?, ?> map && map.size() > 1 && map.keySet().stream().allMatch(String.class::isInstance)) {
            final var sorted = new TreeMap<String, Object>();
            map.forEach((key, entry) -> sorted.put((String) key, entry));
            @SuppressWarnings("unchecked") final T ordered = (T) sorted;
            delegate.write(writer, ordered);
          } else delegate.write(writer, value);
        }

        @Override
        public T read(final com.google.gson.stream.JsonReader reader) throws IOException {
          return delegate.read(reader);
        }
      };
    }
  }

  public static final class IncompatibleSchema extends IOException {
    IncompatibleSchema(final String message) {
      super(message);
    }
  }
}
