package dev.recipeeditor.modpackparser;

import dev.recipeeditor.core.importing.ImportDiagnostic;
import dev.recipeeditor.core.importing.ModLoaderType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

final class ModLoaderDetectorTest {
  @TempDir
  Path root;

  @ParameterizedTest
  @CsvSource({"forge,FORGE", "neoforge,NEOFORGE", "fabric,FABRIC", "quilt,QUILT",
      "fabric-loader,FABRIC", "quilt-loader,QUILT"})
  void detectsManifestLoaders(final String id, final ModLoaderType type) throws Exception {
    TestFixtures.write(root, "manifest.json", "{\"minecraft\":{\"modLoaders\":[{\"id\":\"" + id + "-1.2.3\"}]}}");
    final var loader = new ModLoaderDetector().detect(TestFixtures.evidence(root), new ArrayList<>());
    assertEquals(type, loader.type());
    assertEquals("1.2.3", loader.version());
    assertFalse(loader.sources().isEmpty());
  }

  @Test
  void unknownEvenWithFabricMod() throws Exception {
    TestFixtures.jar(root, "mods/mod.jar", java.util.Map.of("fabric.mod.json", TestFixtures.fabric()));
    assertEquals(ModLoaderType.UNKNOWN, new ModLoaderDetector().detect(TestFixtures.evidence(root), new ArrayList<>()).type());
  }

  @Test
  void vanillaRequiresExplicitComponents() throws Exception {
    TestFixtures.write(root, "mmc-pack.json", "{\"components\":[{\"uid\":\"net.minecraft\",\"version\":\"1.20.1\"}]}");
    assertEquals(ModLoaderType.VANILLA, new ModLoaderDetector().detect(TestFixtures.evidence(root), new ArrayList<>()).type());
  }

  @Test
  void conflictingLoaders() throws Exception {
    TestFixtures.write(root, "manifest.json", "{\"minecraft\":{\"modLoaders\":[{\"id\":\"forge-47\"},{\"id\":\"fabric-1\"}]}}");
    final var diagnostics = new ArrayList<ImportDiagnostic>();
    assertEquals(ModLoaderType.UNKNOWN, new ModLoaderDetector().detect(TestFixtures.evidence(root), diagnostics).type());
    assertFalse(diagnostics.isEmpty());
  }

  @Test
  void separatesMinecraftAndForgeVersionsInInheritedVanillaProfile() throws Exception {
    TestFixtures.write(root, "version.json", """
        {"inheritsFrom":"1.12.2","libraries":[{"name":"net.minecraftforge:forge:1.12.2-14.23.5.2860-1.12.2"}]}
        """);
    final var evidence = TestFixtures.evidence(root);
    final var loader = new ModLoaderDetector().detect(evidence, new ArrayList<>());
    assertEquals("1.12.2", new MinecraftVersionDetector().detect(evidence, new ArrayList<>()).value());
    assertEquals(ModLoaderType.FORGE, loader.type());
    assertEquals("14.23.5.2860", loader.version());
  }

  @Test
  void readsNeoForgeVersionFromModrinthDependencies() throws Exception {
    TestFixtures.write(root, "modrinth.index.json", """
        {"game":"minecraft","dependencies":{"minecraft":"1.21.1","neoforge":"21.1.172"}}
        """);
    final var loader = new ModLoaderDetector().detect(TestFixtures.evidence(root), new ArrayList<>());
    assertEquals(ModLoaderType.NEOFORGE, loader.type());
    assertEquals("21.1.172", loader.version());
  }
}
