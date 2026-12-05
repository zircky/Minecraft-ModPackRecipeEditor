package dev.recipeeditor.companionclient.update;

import com.google.gson.JsonObject;
import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.core.importing.ModpackDefinition;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Reads only published assets attached to releases of the official repository. */
public final class GitHubUpdates {
  public enum Channel { STABLE, PREVIEW }
  public enum Kind { EXE, MSI, PORTABLE, COMPANION }
  public record Artifact(String name, Kind kind, URI url, String sha256, long bytes, String version,
                         String windowsVersion, String minecraft, String loader, String loaderPrefix, String loaderMinimum,
                         int minProtocol, int maxProtocol, Set<String> capabilities) {}
  public record Release(String version, Instant published, String notes, List<Artifact> artifacts) {}
  public record Progress(long received, long total, long bytesPerSecond) {}
  private record Asset(URI url, long bytes, String digest) {}

  private static final String REPOSITORY = "zircky/Minecraft-ModPackRecipeEditor";
  private static final int MAX_JSON = 4 * 1024 * 1024;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
      .followRedirects(HttpClient.Redirect.NEVER).build();
  private final URI api;
  private final URI testOrigin;

  public GitHubUpdates() {
    this(URI.create("https://api.github.com/repos/" + REPOSITORY + "/releases?per_page=100"), null);
  }

  GitHubUpdates(final URI api, final URI testOrigin) { this.api = api; this.testOrigin = testOrigin; }

  public List<Release> releases(final Channel channel) throws IOException, InterruptedException {
    final var results = new ArrayList<Release>();
    try {
      for (final var item : ProtocolCodec.parse(json(api)).getAsJsonArray()) {
        final var entry = item.getAsJsonObject();
        if (entry.get("draft").getAsBoolean() || channel == Channel.STABLE && entry.get("prerelease").getAsBoolean()) continue;
        final String tag = string(entry, "tag_name");
        final String version = tag.startsWith("v") ? tag.substring(1) : tag;
        final SemanticVersion semver;
        try { semver = new SemanticVersion(version); }
        catch (IllegalArgumentException invalid) { continue; }
        if (semver.preview() != entry.get("prerelease").getAsBoolean() || semver.preview() && channel == Channel.STABLE) continue;
        final var assets = new HashMap<String, Asset>();
        for (final var asset : entry.getAsJsonArray("assets")) {
          final var row = asset.getAsJsonObject();
          final String name = string(row, "name");
          final URI url = URI.create(string(row, "browser_download_url"));
          if (!releaseUrl(url, tag, name)) continue;
          if (assets.putIfAbsent(name, new Asset(url, row.get("size").getAsLong(), optional(row, "digest"))) != null)
            throw new IOException("Duplicate asset in GitHub release");
        }
        final var manifest = assets.get("update-manifest.json");
        if (manifest == null) continue;
        final byte[] data = json(manifest.url());
        if (manifest.bytes() != data.length || !("sha256:" + sha256(data)).equalsIgnoreCase(manifest.digest()))
          throw new IOException("GitHub manifest digest mismatch for " + tag);
        final var artifacts = manifest(data, version, assets);
        results.add(new Release(version, Instant.parse(string(entry, "published_at")), optional(entry, "body"), artifacts));
      }
    } catch (RuntimeException invalid) {
      throw new IOException("Invalid GitHub release information", invalid);
    }
    results.sort(Comparator.comparing((Release release) -> new SemanticVersion(release.version())).reversed());
    return List.copyOf(results);
  }

  private List<Artifact> manifest(final byte[] data, final String version, final Map<String, Asset> assets) throws IOException {
    final var doc = ProtocolCodec.parse(data).getAsJsonObject();
    if (doc.get("schemaVersion").getAsInt() != 1 || !version.equals(string(doc, "version"))
        || !(new SemanticVersion(version).preview() ? "PREVIEW" : "STABLE").equals(string(doc, "channel")))
      throw new IOException("Manifest version/channel does not match the release");
    final var names = new HashSet<String>();
    final var list = new ArrayList<Artifact>();
    for (final var entry : doc.getAsJsonArray("artifacts")) {
      final var row = entry.getAsJsonObject();
      final String name = string(row, "name"), hash = string(row, "sha256");
      final Kind kind = Kind.valueOf(string(row, "kind"));
      final String extension = switch (kind) {
        case EXE -> ".exe"; case MSI -> ".msi"; case PORTABLE -> ".zip"; case COMPANION -> ".jar";
      };
      final var asset = assets.get(name);
      final long bytes = row.get("bytes").getAsLong();
      if (!name.matches("[A-Za-z0-9_.+-]{1,180}") || !name.endsWith(extension) || !names.add(name)
          || !hash.matches("[0-9a-fA-F]{64}") || bytes < 1 || bytes > 2_000_000_000L || asset == null
          || asset.bytes() != bytes || !sameUrl(asset.url(), URI.create(string(row, "url")))
          || !("sha256:" + hash).equalsIgnoreCase(asset.digest()))
        throw new IOException("Manifest asset does not match GitHub metadata: " + name);
      if (kind == Kind.COMPANION) {
        final String companionVersion = string(row, "version");
        new SemanticVersion(companionVersion);
        final String minecraft = string(row, "minecraft"), loader = string(row, "loader"), prefix = string(row, "loaderPrefix");
        final String minimum = string(row, "loaderMinimum");
        new SemanticVersion(minimum);
        final int min = row.get("minProtocol").getAsInt(), max = row.get("maxProtocol").getAsInt();
        final var capabilities = new HashSet<String>();
        for (final var capability : row.getAsJsonArray("capabilities")) capabilities.add(capability.getAsString());
        if (prefix.isBlank() || min < 1 || max < min || !Set.of("FORGE", "NEOFORGE").contains(loader))
          throw new IOException("Bad Companion compatibility metadata");
        list.add(new Artifact(name, kind, asset.url(), hash, bytes, companionVersion, "", minecraft, loader, prefix, minimum,
            min, max, Set.copyOf(capabilities)));
      } else {
        final String windows = string(row, "windowsVersion");
        if (!"windows-x64".equals(string(row, "platform")) || !windows.matches("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,5}"))
          throw new IOException("Bad Windows compatibility metadata");
        new SemanticVersion(windows);
        list.add(new Artifact(name, kind, asset.url(), hash, bytes, version, windows, "", "", "", "", 0, 0, Set.of()));
      }
    }
    return List.copyOf(list);
  }

  public Optional<Artifact> companion(final List<Release> releases, final ModpackDefinition pack, final int protocol,
                                      final Set<String> required) {
    return releases.stream().flatMap(release -> release.artifacts().stream()).filter(a -> a.kind() == Kind.COMPANION
        && a.minecraft().equals(pack.minecraftVersion().value()) && a.loader().equals(pack.loader().type().name())
        && compatibleLoader(pack.loader().version(), a) && protocol >= a.minProtocol()
        && protocol <= a.maxProtocol() && a.capabilities().containsAll(required))
        .max(Comparator.comparing(a -> new SemanticVersion(a.version())));
  }

  private boolean compatibleLoader(final String version, final Artifact artifact) {
    if (!version.startsWith(artifact.loaderPrefix())) return false;
    try { return new SemanticVersion(version).compareTo(new SemanticVersion(artifact.loaderMinimum())) >= 0; }
    catch (IllegalArgumentException unrecognized) { return false; }
  }

  public Path download(final Artifact asset, final Path directory, final Transfer transfer, final Consumer<Progress> progress)
      throws IOException, InterruptedException {
    Files.createDirectories(directory);
    if (!asset.name().matches("[A-Za-z0-9_.+-]{1,180}") || Set.of(".", "..").contains(asset.name()))
      throw new IOException("Invalid download name");
    final var partial = Files.createTempFile(directory, "download-", ".part");
    final var target = directory.resolve(asset.name());
    final var digest = digest();
    final long start = System.nanoTime();
    try {
      receive(asset, partial, transfer, progress, digest, start);
      transfer.check();
      return Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(partial);
    }
  }

  private void receive(final Artifact asset, final Path partial, final Transfer transfer, final Consumer<Progress> progress,
                       final MessageDigest digest, final long start) throws IOException, InterruptedException {
    try (var input = get(asset.url()); var output = Files.newOutputStream(partial)) {
      transfer.attach(input);
      long bytes = 0;
      int count;
      final byte[] buffer = new byte[64 * 1024];
      while ((count = input.read(buffer)) != -1) {
        transfer.check();
        bytes += count;
        if (bytes > asset.bytes()) throw new IOException("Download exceeds the published size");
        output.write(buffer, 0, count);
        digest.update(buffer, 0, count);
        progress.accept(new Progress(bytes, asset.bytes(), (long) (bytes * 1e9 / Math.max(1, System.nanoTime() - start))));
      }
      transfer.check();
      if (bytes != asset.bytes() || !HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(asset.sha256()))
        throw new IOException("Downloaded artifact does not match its SHA-256 or size");
    } catch (IOException failure) {
      transfer.check();
      throw failure;
    } finally {
      transfer.detach();
    }
  }

  public static boolean verifies(final Path file, final Artifact artifact) throws IOException {
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) != artifact.bytes()) return false;
    final var digest = digest();
    try (var input = new DigestInputStream(Files.newInputStream(file), digest)) { input.transferTo(OutputStream.nullOutputStream()); }
    return HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(artifact.sha256());
  }

  private byte[] json(final URI url) throws IOException, InterruptedException {
    try (var input = get(url)) {
      final var data = input.readNBytes(MAX_JSON + 1);
      if (data.length > MAX_JSON) throw new IOException("Release response exceeds the size limit");
      return data;
    }
  }

  private InputStream get(final URI initial) throws IOException, InterruptedException {
    URI url = initial;
    for (int limit = 0; limit < 5; limit++) {
      if (!trusted(url)) throw new IOException("Untrusted GitHub download origin");
      final var response = http.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(60))
          .header("User-Agent", "MinecraftRecipeEditor-Updates").GET().build(), HttpResponse.BodyHandlers.ofInputStream());
      if (response.statusCode() == 200) return new IdleInput(response.body());
      response.body().close();
      if (Set.of(301, 302, 303, 307, 308).contains(response.statusCode())) {
        url = url.resolve(response.headers().firstValue("Location").orElseThrow(() -> new IOException("Invalid redirect")));
      } else if (response.statusCode() == 403 || response.statusCode() == 429) {
        throw new IOException("GitHub denied the request or rate-limited it. Try again later.");
      } else throw new IOException("GitHub returned HTTP " + response.statusCode());
    }
    throw new IOException("Too many download redirects");
  }

  private boolean releaseUrl(final URI uri, final String tag, final String name) {
    final String path = "/" + REPOSITORY + "/releases/download/" + tag + "/" + name;
    final URI origin = testOrigin == null ? URI.create("https://github.com") : testOrigin;
    return trusted(uri) && uri.getScheme().equals(origin.getScheme()) && uri.getAuthority().equals(origin.getAuthority())
        && path.equals(uri.getPath()) && uri.getQuery() == null && uri.getFragment() == null;
  }

  private boolean sameUrl(final URI expected, final URI actual) {
    return expected.getScheme().equals(actual.getScheme()) && expected.getAuthority().equals(actual.getAuthority())
        && expected.getPath().equals(actual.getPath()) && actual.getQuery() == null && actual.getFragment() == null;
  }

  private boolean trusted(final URI url) {
    if (url.getUserInfo() != null || url.getHost() == null) return false;
    if (testOrigin != null) return testOrigin.getScheme().equals(url.getScheme()) && testOrigin.getAuthority().equals(url.getAuthority());
    return "https".equals(url.getScheme()) && url.getPort() == -1 && Set.of("api.github.com", "github.com",
        "release-assets.githubusercontent.com", "objects.githubusercontent.com").contains(url.getHost());
  }

  private String string(final JsonObject row, final String key) { return ProtocolCodec.required(row, key); }
  private String optional(final JsonObject row, final String key) {
    return row.has(key) && !row.get(key).isJsonNull() ? row.get(key).getAsString() : "";
  }
  private String sha256(final byte[] data) { return HexFormat.of().formatHex(digest().digest(data)); }
  private static MessageDigest digest() {
    try { return MessageDigest.getInstance("SHA-256"); }
    catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
  }

  private static final class IdleInput extends FilterInputStream {
    private final AtomicLong lastRead = new AtomicLong(System.nanoTime());
    private final Thread watchdog;
    private volatile boolean expired;

    private IdleInput(final InputStream input) {
      super(input);
      watchdog = Thread.ofVirtual().start(() -> {
        try {
          while (System.nanoTime() - lastRead.get() < Duration.ofSeconds(60).toNanos()) Thread.sleep(5000);
          expired = true;
          input.close();
        } catch (IOException | InterruptedException ignored) {}
      });
    }

    @Override public int read(final byte[] bytes, final int offset, final int length) throws IOException {
      try {
        final int count = in.read(bytes, offset, length);
        if (expired) throw new IOException("Download stopped receiving data");
        if (count > 0) lastRead.set(System.nanoTime());
        return count;
      } catch (IOException failure) {
        if (expired) throw new IOException("Download stopped receiving data", failure);
        throw failure;
      }
    }

    @Override public void close() throws IOException {
      watchdog.interrupt();
      super.close();
    }
  }

  public static final class Transfer {
    private volatile boolean cancelled;
    private InputStream input;
    public synchronized void cancel() {
      cancelled = true;
      if (input != null) try { input.close(); } catch (IOException ignored) {}
    }
    private synchronized void attach(final InputStream input) { check(); this.input = input; }
    private synchronized void detach() { input = null; }
    private void check() {
      if (cancelled || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }
  }
}
