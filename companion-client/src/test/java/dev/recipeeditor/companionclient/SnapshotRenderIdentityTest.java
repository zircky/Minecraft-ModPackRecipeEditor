package dev.recipeeditor.companionclient;

import dev.recipeeditor.core.importing.*;
import dev.recipeeditor.companionprotocol.RuntimeData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

final class SnapshotRenderIdentityTest {
  @TempDir Path root;

  @Test
  void addingClientModsWithoutRegistryOrSharedAssetsKeepsRenderEvidence() throws Exception {
    final var fixture = new RuntimeFixtures().snapshot(root, "test", 1);
    final var before = SnapshotFingerprintTest.pack(root);
    final var fingerprintBefore = ModpackFingerprint.calculate(before);
    final var renderBefore = SnapshotRenderIdentity.calculate(before, fixture);
    final var mods = new ArrayList<ModScanResult>();
    for (final var id : List.of("sodium", "lithium", "modernfix")) mods.add(archive(id, "assets/" + id + "/lang/en_us.json"));
    final var added = new ModpackDefinition(root, root, before.structure(), before.minecraftVersion(), before.loader(), mods);
    assertNotEquals(fingerprintBefore, ModpackFingerprint.calculate(added));
    assertEquals(renderBefore, SnapshotRenderIdentity.calculate(added, fixture));
    final var changedRecipes = new RuntimeData.Snapshot(fixture.schemaVersion(), fixture.snapshotId(), true,
        fixture.environment(), fixture.registries(), List.of(), List.of(), fixture.mods(), fixture.diagnostics(), fixture.materials());
    assertEquals(renderBefore, SnapshotRenderIdentity.calculate(added, changedRecipes));

    archive("sodium", "assets/minecraft/textures/item/iron_ingot.png");
    assertNotEquals(renderBefore, SnapshotRenderIdentity.calculate(added, fixture));
    archive("sodium", "assets/sodium/lang/en_us.json");
    Files.writeString(root.resolve("options.txt"), "resourcePacks:[\"client-pack\"]");
    assertNotEquals(renderBefore, SnapshotRenderIdentity.calculate(added, fixture));
  }

  private ModScanResult archive(final String id, final String file) throws Exception {
    final Path mods = Files.createDirectories(root.resolve("mods"));
    final Path archive = mods.resolve(id + ".jar");
    try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
      zip.putNextEntry(new ZipEntry(file));
      zip.write(new byte[]{1, 2, 3});
    }
    final var metadata = new ModMetadata(id, id, "1", "Fixture", List.of(), List.of(), ModLoaderType.FORGE, "test", "");
    final var mod = new ModDefinition(metadata, archive, ScanStatus.OK, List.of());
    return new ModScanResult(archive, List.of(mod), ScanStatus.OK, List.of());
  }
}
