package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.RuntimeData.Snapshot;
import dev.recipeeditor.core.importing.ModpackDefinition;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class SnapshotLifecycle {
  public static final String PREVIOUS_PREVIEW_FINGERPRINT = "Verified legacy preview fingerprint: ";
  public static final class VerificationFailure extends IOException {
    private final String code;
    VerificationFailure(final String code, final String message) {
      super(message);
      this.code = code;
    }
    public String code() { return code; }
  }

  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(SnapshotLifecycle.class);
  private final CompanionInstallation installation = new CompanionInstallation();

  public record Inspection(SnapshotStatus status, String detail) {
  }

  private final SqliteSnapshotStore store;

  public SnapshotLifecycle(final SqliteSnapshotStore store) {
    this.store = store;
  }

  public Inspection inspect(final ModpackDefinition pack, final ModpackFingerprint current) throws IOException {
    final var exact = inspect(current, current);
    if (exact.status() != SnapshotStatus.NOT_AVAILABLE) return exact;
    final var candidate = store.previousFor(pack.gameDirectory().toRealPath());
    return candidate.map(previous -> inspect(current, previous)).orElse(exact);
  }

  public Inspection inspect(final ModpackFingerprint current, final ModpackFingerprint candidate) {
    try {
      final var saved = store.loadLatest(candidate);
      if (saved.isEmpty()) {
        return new Inspection(SnapshotStatus.NOT_AVAILABLE, "No saved snapshot. Connect Minecraft to collect one.");
      }
      if (!current.equals(candidate)) {
        return new Inspection(SnapshotStatus.STALE, "This snapshot was collected with a different modpack fingerprint.");
      }
      final var snapshot = saved.orElseThrow();
      if (snapshot.mods().stream().anyMatch(mod -> mod.id().equals("gtceu"))
          && snapshot.registries().stream().noneMatch(row -> "GTCEU".equals(row.metadata().get("gt.registry"))))
        return new Inspection(SnapshotStatus.STALE,
            "The cached GTCEu registry predates verified type discovery. Use it as legacy evidence or refresh with the updated Companion.");
      return new Inspection(SnapshotStatus.AVAILABLE, snapshot.viewerCollectionFailure()
          .map(reason -> "PARTIALLY_COLLECTED - " + reason).orElse("A verified snapshot is stored locally."));
    } catch (SqliteSnapshotStore.IncompatibleSchema failure) {
      return new Inspection(SnapshotStatus.INCOMPATIBLE, failure.getMessage());
    } catch (IOException failure) {
      return new Inspection(SnapshotStatus.CORRUPTED, failure.getMessage());
    }
  }

  public Optional<Snapshot> open(final ModpackFingerprint current, final ModpackFingerprint candidate,
                                 final boolean allowStale) throws IOException {
    if (!allowStale && !current.equals(candidate)) throw new IOException("Opening a stale snapshot requires consent");
    return store.loadLatest(candidate);
  }

  /** Candidate only. RecipeViewerHistory checks environment and recipe identity before using any observations. */
  public Optional<Snapshot> previousViewerEvidence(final ModpackDefinition pack) {
    try {
      final var candidate = store.previousFor(pack.gameDirectory().toRealPath());
      return candidate.isEmpty() ? Optional.empty() : store.loadLatest(candidate.orElseThrow());
    } catch (IOException | RuntimeException unavailable) {
      logger.debug("Previous recipe viewer evidence could not be opened", unavailable);
      return Optional.empty();
    }
  }

  public void retainLegacyBeforeCompanionUpdate(final ModpackDefinition pack) throws IOException {
    final var current = ModpackFingerprint.calculate(pack);
    final var legacy = ModpackFingerprint.legacy(pack, java.util.Map.of());
    if (current.equals(legacy) || !java.nio.file.Files.isRegularFile(store.database(legacy))
        || java.nio.file.Files.isRegularFile(store.database(current))) return;
    final var snapshot = store.loadLatest(legacy).orElse(null);
    if (snapshot == null) return;
    verifyEnvironment(pack, snapshot);
    final var diagnostics = new java.util.ArrayList<>(snapshot.diagnostics());
    diagnostics.removeIf(note -> note.startsWith(PREVIOUS_PREVIEW_FINGERPRINT));
    diagnostics.add(PREVIOUS_PREVIEW_FINGERPRINT + legacy.value());
    store.save(current, new Snapshot(snapshot.schemaVersion(), snapshot.snapshotId(), snapshot.complete(),
        snapshot.environment(), snapshot.registries(), snapshot.tags(), snapshot.recipes(), snapshot.mods(),
        diagnostics, snapshot.materials()));
  }

  public Path publish(final ModpackDefinition pack, final ModpackFingerprint before, final Snapshot snapshot)
      throws IOException {
    return publish(pack, before, snapshot, 1, "");
  }

  public Path publish(final ModpackDefinition pack, final ModpackFingerprint before, final Snapshot snapshot,
                      final int protocol, final String build) throws IOException {
    return publish(pack, before, snapshot, null, protocol, build);
  }

  public Path publishViewer(final ModpackDefinition pack, final ModpackFingerprint before, final Snapshot base,
                            final Snapshot snapshot, final int protocol, final String build) throws IOException {
    return publish(pack, before, snapshot, base, protocol, build);
  }

  private Path publish(final ModpackDefinition pack, final ModpackFingerprint before, final Snapshot snapshot,
                       final Snapshot base, final int protocol, final String build) throws IOException {
    verifyEnvironment(pack, snapshot);
    final var runtime = snapshot.mods().stream().filter(mod -> mod.id().equals("mre_companion")).findFirst();
    if (runtime.isPresent() || !build.isBlank() || pack.mods().stream().anyMatch(mod -> mod.metadata().id().equals("mre_companion")))
      verifyCompanion(pack, runtime.map(mod -> mod.version()).orElse(""), protocol, build);
    if (runtime.isPresent() && !runtime.orElseThrow().version().equals(snapshot.environment().companionVersion()))
      throw new VerificationFailure("COMPANION_METADATA_OUTDATED", "Snapshot Companion identities differ. Reconnect and collect again.");
    if (!before.equals(ModpackFingerprint.calculate(pack))) {
      throw new VerificationFailure("CONTENT_ENVIRONMENT_MISMATCH", "Modpack inputs changed during collection. Try again with the current installation.");
    }
    logger.info("Environment verification completed; snapshot schema {}", snapshot.schemaVersion());
    try {
      if (base == null) store.save(before, snapshot);
      else store.saveViewer(before, base, snapshot);
    } catch (SqliteSnapshotStore.IncompatibleSchema invalid) {
      throw invalid;
    } catch (IOException failure) {
      final var problem = new VerificationFailure("SNAPSHOT_PUBLICATION_FAILED", "Could not save the new Runtime Snapshot.");
      problem.initCause(failure);
      throw problem;
    }
    logger.info("Runtime snapshot published: {}", snapshot.snapshotId());
    return store.database(before);
  }

  public void verifyEnvironment(final ModpackDefinition pack, final Snapshot snapshot) throws IOException {
    final var environment = snapshot.environment();
    if (!Path.of(environment.sourceInstance()).toRealPath().equals(pack.gameDirectory().toRealPath())
        || !environment.minecraftVersion().equals(pack.minecraftVersion().value())
        || !environment.loader().equals(pack.loader().type().name())
        || !environment.loaderVersion().equals(pack.loader().version())) {
      throw new VerificationFailure("CONTENT_ENVIRONMENT_MISMATCH", "The runtime session belongs to a different Minecraft installation or loader.");
    }
    final var loadedMods = snapshot.mods().stream().collect(Collectors.toMap(mod -> mod.id(), Function.identity()));
    for (final var mod : pack.mods()) {
      final var metadata = mod.metadata();
      if (metadata.id().equals("mre_companion")) continue;
      final var loaded = loadedMods.get(metadata.id());
      final String version = metadata.version();
      if (loaded == null || (!version.equals("UNKNOWN") && !version.contains("${")
          && !version.equals(loaded.version()))) {
        throw new VerificationFailure("CONTENT_ENVIRONMENT_MISMATCH", "Runtime mod differs from imported metadata: " + metadata.id()
            + ". Re-index this project's current modpack.");
      }
    }
    final var gtHashes = snapshot.registries().stream().map(row -> row.metadata().get("gt.jarSha256"))
        .filter(java.util.Objects::nonNull).distinct().toList();
    if (!gtHashes.isEmpty()) {
      final var installed = pack.mods().stream().filter(mod -> mod.metadata().id().equals("gtceu")).toList();
      if (gtHashes.size() != 1 || installed.size() != 1 || !gtHashes.getFirst().equals(ModpackFingerprint.hashFile(installed.getFirst().sourceJar())))
        throw new VerificationFailure("CONTENT_ENVIRONMENT_MISMATCH", "Running GTCEu JAR checksum does not match the imported JAR.");
    }
  }

  public void verifyCompanion(final ModpackDefinition pack, final String runningVersion, final int protocol,
                              final String build) throws IOException {
    if (protocol != 1) throw new VerificationFailure("COMPANION_PROTOCOL_INCOMPATIBLE",
        "The connected Companion protocol is incompatible. Install a supported Companion and restart Minecraft.");
    final var imported = pack.mods().stream().filter(mod -> mod.metadata().id().equals("mre_companion"))
        .map(mod -> mod.metadata().version()).toList();
    final var candidates = installation.inspect(pack, null).entries().stream().filter(entry -> !entry.disabled()).toList();
    logger.debug("Companion imported={}, installed={}, runtime={}, protocol={}", imported,
        candidates.stream().map(CompanionInstallation.Installed::version).toList(), runningVersion, protocol);
    if (candidates.size() != 1 || !candidates.getFirst().compatible())
      throw new VerificationFailure("COMPANION_METADATA_OUTDATED", "Install exactly one compatible Companion in the current project's mods folder.");
    final var installed = candidates.getFirst();
    if (!installed.version().equals(runningVersion)
        || build.matches("[a-fA-F0-9]{64}") && !build.equalsIgnoreCase(ModpackFingerprint.hashFile(installed.path())))
      throw new VerificationFailure("COMPANION_RESTART_REQUIRED", "Restart Minecraft to load the installed Companion " + installed.version() + ".");
    if (!imported.equals(java.util.List.of(installed.version())))
      logger.info("Companion metadata synchronized with installed JAR: {} → {}", imported, installed.version());
  }
}
