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
    final byte[] bytes = {80, 75, 3, 4};
    Files.write(jar, bytes);
    final var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    Files.writeString(bundle.resolve("companion-manifest.json"), """
        {"schemaVersion":1,"companions":[{"minecraftVersion":"1.21.1","loader":"NEOFORGE",
          "loaderVersionPrefix":"21.1.","companionVersion":"0.1.0","protocolVersion":1,
          "javaVersion":21,"artifact":"neoforge/1.21.1/companion.jar","sha256":"%s"}]}
        """.formatted(hash));
    final var instance = Files.createDirectory(root.resolve("instance"));
    final var mods = Files.createDirectory(instance.resolve("mods"));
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

  private ModpackDefinition project(final Path instance, final ModLoaderType loader, final String version) {
    return new ModpackDefinition(instance, instance, "test", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(loader, version, List.of()), List.of());
  }
}
