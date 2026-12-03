package dev.recipeeditor.ui;

import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class WorldRegistryIndexTest {
  private final RuntimeData.Environment environment = new RuntimeData.Environment("test", ".", "1.20.1",
      "FORGE", "47.4.28", "0.1.4", 1, "2026-12-03T00:00:00Z");

  @Test
  void runtimeWorldWinsOverStaticCandidatesAndRetainsResolvedTagMembers(@TempDir final Path cache) throws Exception {
    final var rows = List.of(row(RuntimeData.Kind.BIOME, "test:grove", "world-a"),
        row(RuntimeData.Kind.DIMENSION, "test:moon", "world-a"));
    final var tag = new RuntimeData.Tag(RuntimeData.Kind.BIOME, "test:groves", List.of("test:grove"));
    final var snapshot = new RuntimeData.Snapshot(2, "test-a", true, environment, rows, List.of(tag), List.of(), List.of(), List.of());
    final var decoded = dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.fromJson(
        dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(snapshot), RuntimeData.Snapshot.class);
    final var store = new dev.recipeeditor.companionclient.SqliteSnapshotStore(cache);
    final var fingerprint = new dev.recipeeditor.companionclient.ModpackFingerprint("e".repeat(64));
    store.save(fingerprint, decoded);
    final var offline = store.loadLatest(fingerprint).orElseThrow();
    final var index = WorldRegistryIndex.build(staticRegistry(), offline, "en_us");
    assertEquals(List.of("test:grove"), index.registries().get("biome").stream().map(WorldRegistryIndex.Entry::id).toList());
    assertEquals("test:moon", index.registries().get("dimension").getFirst().id());
    assertEquals(List.of("test:grove"), index.registries().get("biome_tag").getFirst().members().orElseThrow());
    assertTrue(index.evidence().contains("world-a"));
    assertTrue(WorldRegistryIndex.build(new RegistryIndex(List.of()), null, "en_us").registries().isEmpty());
    final var merged = new dev.recipeeditor.companionclient.RegistryMergeService().merge(staticRegistry(), decoded, Path.of("snapshot.json"));
    assertTrue(merged.runtimeTags().definitions().isEmpty());
  }

  @Test
  void legacySnapshotUsesOnlyStaticDefinitionsFromThisProject() {
    final var legacy = new RuntimeData.Snapshot(1, "legacy", true, environment, List.of(), List.of(), List.of(), List.of(), List.of());
    final var index = WorldRegistryIndex.build(staticRegistry(), legacy, "en_us");
    assertEquals("test:static_biome", index.registries().get("biome").getFirst().id());
    assertEquals("test:orbit", index.registries().get("dimension").getFirst().id());
    assertTrue(index.registries().get("biome_tag").getFirst().members().isEmpty());
    assertTrue(index.evidence().contains("incomplete"));
  }

  private RuntimeData.Registry row(final RuntimeData.Kind kind, final String id, final String world) {
    return new RuntimeData.Registry(kind, id, id, "Fixture", Map.of("world", world), Map.of());
  }

  private RegistryIndex staticRegistry() {
    return new RegistryIndex(List.of(), new ResourceScanResult(List.of(
        document("worldgen/biome/static_biome.json", "{}"), document("dimension/orbit.json", "{}"),
        document("tags/worldgen/biome/static_tag.json", "{\"values\":[\"#test:nested\"]}")), List.of(), List.of()));
  }

  private ResourceDocument document(final String path, final String json) {
    return new ResourceDocument(new ResourceSource(SourceType.DATAPACK, List.of(), Path.of("fixture.zip"),
        "data/test/" + path, "Fixture"), json);
  }
}
