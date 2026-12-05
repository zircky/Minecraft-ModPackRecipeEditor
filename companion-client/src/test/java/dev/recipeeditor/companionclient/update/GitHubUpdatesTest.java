package dev.recipeeditor.companionclient.update;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import dev.recipeeditor.core.importing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CancellationException;

import static dev.recipeeditor.companionclient.update.GitHubUpdates.*;
import static org.junit.jupiter.api.Assertions.*;

final class GitHubUpdatesTest {
  @TempDir Path root;

  @Test void semverOrdersNumericPrereleasesStableAndMetadata() {
    final var installed = new SemanticVersion("1.19.0-alpha");
    assertTrue(new SemanticVersion("1.20.0-alpha").compareTo(installed) > 0);
    assertTrue(new SemanticVersion("1.19.1-alpha").compareTo(installed) > 0);
    assertEquals(0, installed.compareTo(new SemanticVersion("1.19.0-alpha+build")));
    assertTrue(new SemanticVersion("1.20.0-alpha").compareTo(installed) > 0);
    assertTrue(new SemanticVersion("1.20.0").compareTo(new SemanticVersion("1.20.0-alpha")) > 0);
    assertTrue(new SemanticVersion("1.20.0-alpha.10").compareTo(new SemanticVersion("1.20.0-alpha.2")) > 0);
    assertThrows(IllegalArgumentException.class, () -> new SemanticVersion("1.20.0-alpha.01"));
  }

  @Test void selectsManifestAssetsFromTheRequestedChannelAndChecksCompatibility() throws Exception {
    try (final var server = new Releases()) {
      server.add("1.19.0", false, false);
      server.add("1.20.0-alpha", true, false);
      server.add("1.21.0", false, true);
      final var updates = server.client();
      assertEquals(List.of("1.19.0"), updates.releases(Channel.STABLE).stream().map(Release::version).toList());
      final var preview = updates.releases(Channel.PREVIEW);
      assertEquals(List.of("1.20.0-alpha", "1.19.0"), preview.stream().map(Release::version).toList());
      final var artifact = preview.getFirst().artifacts().getFirst();
      final var path = updates.download(artifact, root, new Transfer(), ignored -> {});
      assertTrue(GitHubUpdates.verifies(path, artifact));
      assertEquals("0.2.4", updates.companion(preview, pack("1.21.1", "21.1.268"), 1, Set.of("snapshot-v1")).orElseThrow().version());
      assertTrue(updates.companion(preview, pack("1.21.1", "21.1.267"), 1, Set.of("snapshot-v1")).isEmpty());
      assertTrue(updates.companion(preview, pack("1.20.1", "21.1.268"), 1, Set.of()).isEmpty());
      assertTrue(updates.companion(preview, pack("1.21.1", "21.1.268"), 2, Set.of()).isEmpty());
      assertTrue(updates.companion(preview, pack("1.21.1", "21.1.268"), 1, Set.of("missing")).isEmpty());
    }
  }

  @Test void rejectsCorruptMetadataCorruptFilesAndCancelsWithoutLeavingPartials() throws Exception {
    try (final var server = new Releases()) {
      server.add("1.20.0-alpha", true, false);
      final var updates = server.client();
      final var artifact = updates.releases(Channel.PREVIEW).getFirst().artifacts().getFirst();
      final var transfer = new Transfer();
      assertThrows(CancellationException.class, () -> updates.download(artifact, root, transfer, ignored -> transfer.cancel()));
      server.responses.put(artifact.url().getPath(), new byte[server.payload.length]);
      assertThrows(IOException.class, () -> updates.download(artifact, root, new Transfer(), ignored -> {}));
      try (var files = Files.list(root)) { assertEquals(0, files.count()); }
      server.responses.put(server.path("1.20.0-alpha", "update-manifest.json"), new byte[]{0});
      assertThrows(IOException.class, () -> updates.releases(Channel.PREVIEW));
      server.status = 429;
      assertTrue(assertThrows(IOException.class, () -> updates.releases(Channel.PREVIEW)).getMessage().contains("rate-limited"));
      server.status = 503;
      assertTrue(assertThrows(IOException.class, () -> updates.releases(Channel.PREVIEW)).getMessage().contains("503"));
    }
  }

  private ModpackDefinition pack(final String minecraft, final String loader) {
    return new ModpackDefinition(root, root, "test", new MinecraftVersion(minecraft, List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, loader, List.of()), List.of());
  }

  private static final class Releases implements AutoCloseable {
    private final Map<String, byte[]> responses = new java.util.concurrent.ConcurrentHashMap<>();
    private final JsonArray entries = new JsonArray();
    private final HttpServer server;
    private final URI origin;
    private final byte[] payload = "test asset".getBytes(StandardCharsets.UTF_8);
    private volatile int status = 200;

    Releases() throws IOException {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
      server.createContext("/", exchange -> {
        try (exchange) {
          final byte[] bytes = responses.get(exchange.getRequestURI().getPath());
          if (status != 200 || bytes == null) exchange.sendResponseHeaders(status == 200 ? 404 : status, -1);
          else {
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
          }
        }
      });
      server.start();
    }

    GitHubUpdates client() { return new GitHubUpdates(origin.resolve("/releases"), origin); }

    String path(final String tag, final String asset) {
      return "/zircky/Minecraft-ModPackRecipeEditor/releases/download/" + tag + "/" + asset;
    }

    void add(final String version, final boolean preview, final boolean draft) throws Exception {
      final var rendered = new JsonObject();
      rendered.addProperty("tag_name", version);
      rendered.addProperty("published_at", "2026-12-05T10:00:00Z");
      rendered.addProperty("prerelease", preview);
      rendered.addProperty("draft", draft);
      final var assets = new JsonArray();
      rendered.add("assets", assets);
      final var manifest = new JsonObject();
      manifest.addProperty("schemaVersion", 1);
      manifest.addProperty("version", version);
      manifest.addProperty("channel", preview ? "PREVIEW" : "STABLE");
      final var records = new JsonArray();
      final var portable = asset(version, "recipe-editor.zip", payload, assets);
      portable.addProperty("kind", "PORTABLE");
      portable.addProperty("platform", "windows-x64");
      portable.addProperty("windowsVersion", version.split("-")[0]);
      records.add(portable);
      final var companion = asset(version, "companion.jar", payload, assets);
      companion.addProperty("kind", "COMPANION");
      companion.addProperty("version", "0.2.4");
      companion.addProperty("minecraft", "1.21.1");
      companion.addProperty("loader", "NEOFORGE");
      companion.addProperty("loaderPrefix", "21.1.");
      companion.addProperty("loaderMinimum", "21.1.268");
      companion.addProperty("minProtocol", 1);
      companion.addProperty("maxProtocol", 1);
      companion.add("capabilities", JsonParser.parseString("[\"snapshot-v1\"]"));
      records.add(companion);
      manifest.add("artifacts", records);
      asset(version, "update-manifest.json", manifest.toString().getBytes(StandardCharsets.UTF_8), assets);
      entries.add(rendered);
      responses.put("/releases", entries.toString().getBytes(StandardCharsets.UTF_8));
    }

    private JsonObject asset(final String tag, final String name, final byte[] bytes, final JsonArray assets) throws Exception {
      final String path = path(tag, name), url = origin.resolve(path).toString();
      final String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
      final var metadata = new JsonObject();
      metadata.addProperty("name", name);
      metadata.addProperty("browser_download_url", url);
      metadata.addProperty("size", bytes.length);
      metadata.addProperty("digest", "sha256:" + hash);
      assets.add(metadata);
      responses.put(path, bytes);
      final var artifact = new JsonObject();
      artifact.addProperty("name", name);
      artifact.addProperty("url", url);
      artifact.addProperty("sha256", hash);
      artifact.addProperty("bytes", bytes.length);
      return artifact;
    }

    @Override public void close() { server.stop(0); }
  }
}
