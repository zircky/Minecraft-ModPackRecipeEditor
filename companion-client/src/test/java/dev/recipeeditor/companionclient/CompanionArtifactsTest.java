package dev.recipeeditor.companionclient;

import dev.recipeeditor.core.importing.MinecraftVersion;
import dev.recipeeditor.core.importing.ModLoaderDefinition;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.core.importing.ModpackDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class CompanionArtifactsTest {
  @TempDir
  Path root;

  @Test
  void selectsOnlyCompatibleArtifactAndRechecksBytesBeforeWriting() throws Exception {
    final var bundle = Files.createDirectory(root.resolve("bundle"));
    final var jar = Files.createDirectories(bundle.resolve("neoforge/1.21.1")).resolve("companion.jar");
    writeJar(jar, "0.1.0");
    final byte[] bytes = Files.readAllBytes(jar);
    final var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    Files.writeString(bundle.resolve("companion-manifest.json"), """
        {"schemaVersion":1,"companions":[{"minecraftVersion":"1.21.1","loader":"NEOFORGE",
          "loaderVersionPrefix":"21.1.","companionVersion":"0.1.0","protocolVersion":1,
          "javaVersion":21,"artifact":"neoforge/1.21.1/companion.jar","sha256":"%s"}]}
        """.formatted(hash));
    final var instance = Files.createDirectory(root.resolve("instance"));
    final var mods = instance.resolve("mods");
    final var service = new CompanionArtifacts();
    assertTrue(service.select(bundle, project(instance, ModLoaderType.FORGE, "47.4.10")).isEmpty());
    assertTrue(service.select(bundle, project(instance, ModLoaderType.NEOFORGE, "21.1.267")).isEmpty());
    final var pack = project(instance, ModLoaderType.NEOFORGE, "21.1.268");
    final var artifact = service.select(bundle, pack).orElseThrow();
    assertEquals("0.1.0", artifact.companionVersion());
    Files.write(jar, new byte[]{1});
    assertThrows(IOException.class, () -> service.install(pack, artifact));
    assertFalse(Files.exists(mods.resolve("companion.jar")));
    Files.write(jar, bytes);
    assertArrayEquals(bytes, Files.readAllBytes(service.install(pack, artifact)));
  }

  @Test
  void findsRenamedCompanionsAndUpdatesWithoutRemovingOtherMods() throws Exception {
    final var mods = Files.createDirectory(root.resolve("mods"));
    final var old = mods.resolve("renamed.jar");
    final var disabled = mods.resolve("archive.jar.disabled");
    writeJar(old, "0.1.0");
    writeJar(disabled, "0.1.0");
    final var replacement = root.resolve("new.jar");
    writeJar(replacement, "0.2.0");
    final var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(replacement)));
    final var artifact = new CompanionArtifacts.Artifact("0.2.0", replacement, hash);
    final var pack = project(root, ModLoaderType.NEOFORGE, "21.1.268");
    final var scanner = new CompanionInstallation();
    assertEquals(CompanionInstallation.State.UPDATE_AVAILABLE, scanner.inspect(pack, artifact).state());
    final var duplicate = mods.resolve("duplicate.jar");
    Files.copy(old, duplicate);
    assertEquals(CompanionInstallation.State.DUPLICATE_INSTALLATION, scanner.inspect(pack, artifact).state());
    assertThrows(IOException.class, () -> new CompanionArtifacts().install(pack, artifact));
    Files.delete(duplicate);
    new CompanionArtifacts().install(pack, artifact);
    assertEquals(CompanionInstallation.State.UP_TO_DATE, scanner.inspect(pack, artifact).state());
    assertTrue(Files.exists(disabled));
    assertFalse(Files.exists(old));
    try (var backups = Files.list(root.resolve(".mre-companion-backups"))) {
      assertEquals(1, backups.count());
    }
    assertEquals(CompanionInstallation.State.INCOMPATIBLE,
        scanner.inspect(project(root, ModLoaderType.FORGE, "47.4.10"), artifact).state());
    final var legacyArtifact = new CompanionArtifacts.Artifact("0.1.0", disabled, "");
    assertEquals(CompanionInstallation.State.NEWER_VERSION_INSTALLED, scanner.inspect(pack, legacyArtifact).state());
    assertThrows(IOException.class, () -> new CompanionArtifacts().install(pack, legacyArtifact));
  }

  @Test
  void publishesAfterInstallationAndUpdateButRejectsTheOldProcessAndContentChanges() throws Exception {
    final var pack = project(root, ModLoaderType.NEOFORGE, "21.1.268");
    final var detector = new CompanionInstallation();
    final var store = new SqliteSnapshotStore(root.resolve("cache"));
    final var lifecycle = new SnapshotLifecycle(store);
    final var before = ModpackFingerprint.calculate(pack);
    final var mods = Files.createDirectory(root.resolve("mods"));
    final var jar = mods.resolve("renamed.jar");
    writeJar(jar, "0.1.0");
    final var old = detector.synchronizeMetadata(pack, detector.inspect(pack, null));
    assertEquals("0.1.0", old.mods().getFirst().metadata().version());
    assertEquals(before, ModpackFingerprint.calculate(old));
    final var legacy = ModpackFingerprint.legacy(old, java.util.Map.of());
    assertNotEquals(before, legacy);
    final var oldSnapshot = snapshot("before", "0.1.0", "8");
    store.save(legacy, oldSnapshot);
    lifecycle.retainLegacyBeforeCompanionUpdate(old);
    assertTrue(store.loadLatest(before).orElseThrow().diagnostics()
        .contains(SnapshotLifecycle.PREVIOUS_PREVIEW_FINGERPRINT + legacy.value()));
    assertEquals(oldSnapshot, store.loadLatest(legacy).orElseThrow());
    lifecycle.publish(pack, before, oldSnapshot, 1, ModpackFingerprint.hashFile(jar));
    final String oldHash = ModpackFingerprint.hashFile(jar);
    writeJar(jar, "0.2.0");
    final var updated = detector.synchronizeMetadata(old, detector.inspect(old, null));
    assertEquals("0.2.0", updated.mods().getFirst().metadata().version());
    assertEquals(before, ModpackFingerprint.calculate(updated));
    assertEquals("COMPANION_RESTART_REQUIRED", assertThrows(SnapshotLifecycle.VerificationFailure.class,
        () -> lifecycle.publish(old, before, oldSnapshot, 1, oldHash)).code());
    final var current = snapshot("after", "0.2.0", "8");
    assertEquals("COMPANION_RESTART_REQUIRED", assertThrows(SnapshotLifecycle.VerificationFailure.class,
        () -> lifecycle.publish(old, before, current, 1, oldHash)).code());
    assertEquals("COMPANION_PROTOCOL_INCOMPATIBLE", assertThrows(SnapshotLifecycle.VerificationFailure.class,
        () -> lifecycle.publish(old, before, current, 2, "")).code());
    assertEquals(oldSnapshot, store.loadLatest(before).orElseThrow());
    lifecycle.publish(old, before, current, 1, ModpackFingerprint.hashFile(jar));
    assertEquals(current, store.loadLatest(before).orElseThrow());
    lifecycle.publish(updated, before, current, 1, ModpackFingerprint.hashFile(jar));
    final var other = Files.createDirectory(root.resolve("other"));
    assertTrue(detector.synchronizeMetadata(project(other, ModLoaderType.NEOFORGE, "21.1.268"),
        detector.inspect(project(other, ModLoaderType.NEOFORGE, "21.1.268"), null)).mods().isEmpty());
    assertEquals("CONTENT_ENVIRONMENT_MISMATCH", assertThrows(SnapshotLifecycle.VerificationFailure.class,
        () -> lifecycle.publish(updated, before, new dev.recipeeditor.companionprotocol.RuntimeData.Snapshot(
            1, "wrong", true, new dev.recipeeditor.companionprotocol.RuntimeData.Environment("local", other.toString(),
            "1.21.1", "NEOFORGE", "21.1.268", "0.2.0", 1, "2026-12-04"), List.of(), List.of(),
            List.of(), List.of(), List.of()), 1, "")).code());
  }

  private dev.recipeeditor.companionprotocol.RuntimeData.Snapshot snapshot(final String id, final String version,
                                                                           final String gt) {
    return new dev.recipeeditor.companionprotocol.RuntimeData.Snapshot(1, id, true,
        new dev.recipeeditor.companionprotocol.RuntimeData.Environment("local", root.toString(), "1.21.1",
            "NEOFORGE", "21.1.268", version, 1, "2026-12-04"), List.of(), List.of(), List.of(),
        List.of(new dev.recipeeditor.companionprotocol.RuntimeData.Mod("mre_companion", version, "Companion"),
            new dev.recipeeditor.companionprotocol.RuntimeData.Mod("gtceu", gt, "GregTech")), List.of());
  }

  private void writeJar(final Path path, final String version) throws IOException {
    final var entries = java.util.Map.of("META-INF/neoforge.mods.toml", """
        modLoader = "javafml"
        loaderVersion = "[4,)"
        license = "MIT"
        [[mods]]
        modId = "mre_companion"
        version = "%s"
        [[dependencies.mre_companion]]
        modId = "minecraft"
        type = "required"
        versionRange = "[1.21.1]"
        [[dependencies.mre_companion]]
        modId = "neoforge"
        type = "required"
        versionRange = "[21.1.268,21.2)"
        """.formatted(version), "dev/recipeeditor/companionprotocol/companion.properties", "protocolVersion=1");
    try (var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(path))) {
      for (final var entry : entries.entrySet()) {
        out.putNextEntry(new java.util.zip.ZipEntry(entry.getKey()));
        out.write(entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        out.closeEntry();
      }
    }
  }

  private ModpackDefinition project(final Path instance, final ModLoaderType loader, final String version) {
    return new ModpackDefinition(instance, instance, "test", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(loader, version, List.of()), List.of());
  }
}
