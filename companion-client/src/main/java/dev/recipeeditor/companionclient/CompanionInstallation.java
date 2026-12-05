package dev.recipeeditor.companionclient;

import dev.recipeeditor.core.importing.ModMetadata;
import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.modpackparser.ModScanner;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.zip.ZipFile;

/** Read the active project's jars. Unchanged archives retain their last inspection. */
public final class CompanionInstallation {
  public enum State {NOT_INSTALLED, UP_TO_DATE, UPDATE_AVAILABLE, NEWER_VERSION_INSTALLED,
    INCOMPATIBLE, DUPLICATE_INSTALLATION, UNSUPPORTED_PLATFORM}

  public record Installed(Path path, String version, boolean disabled, String incompatibility, boolean exclusive) {
    public boolean compatible() { return incompatibility.isEmpty(); }
  }

  public record Status(State state, List<Installed> entries, boolean canReplace) {
    public Status { entries = List.copyOf(entries); }
    public Status(final State state, final List<Installed> entries) { this(state, entries, false); }
    public boolean writable() { return state == State.NOT_INSTALLED || state == State.UPDATE_AVAILABLE; }
  }

  private record Stamp(long size, java.nio.file.attribute.FileTime modified, Object fileKey) {}
  private record Evidence(Stamp stamp, List<ModMetadata> mods, String protocol) {}

  private final ModScanner scanner = new ModScanner();
  private final Map<Path, Evidence> cache = new HashMap<>();
  private Path currentDirectory;

  public synchronized Status inspect(final ModpackDefinition pack, final CompanionArtifacts.Artifact artifact) throws IOException {
    final Path mods = pack.gameDirectory().resolve("mods").toAbsolutePath().normalize();
    if (!mods.equals(currentDirectory)) {
      cache.clear();
      currentDirectory = mods;
    }
    final var entries = new ArrayList<Installed>();
    final var seen = new HashSet<Path>();
    if (Files.exists(mods, LinkOption.NOFOLLOW_LINKS)) {
      if (!mods.equals(mods.toRealPath()) || !Files.isDirectory(mods)) throw new IOException("Unsafe mods folder: " + mods);
      try (var files = Files.newDirectoryStream(mods)) {
        for (final Path file : files) {
          final String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
          final boolean disabled = name.endsWith(".jar.disabled");
          if ((!disabled && !name.endsWith(".jar")) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
          seen.add(file);
          final var data = evidence(mods, file);
          for (final var meta : data.mods()) entries.add(new Installed(file, meta.version(), disabled,
              incompatibility(pack, meta, data.protocol()), !Objects.equals(data.protocol(), "MULTI_MOD")));
        }
      }
    }
    cache.keySet().retainAll(seen);
    final var active = entries.stream().filter(row -> !row.disabled()).toList();
    if (active.size() > 1) return new Status(State.DUPLICATE_INSTALLATION, entries);
    if (active.size() == 1 && !active.getFirst().compatible()) {
      final var existing = active.getFirst();
      return new Status(State.INCOMPATIBLE, entries, artifact != null && existing.exclusive() && numeric(existing.version())
          && compare(existing.version(), artifact.companionVersion()) <= 0);
    }
    if (artifact == null) return new Status(State.UNSUPPORTED_PLATFORM, entries);
    if (active.isEmpty()) return new Status(State.NOT_INSTALLED, entries);
    final int version = compare(active.getFirst().version(), artifact.companionVersion());
    return new Status(version == 0 ? State.UP_TO_DATE : version < 0 ? State.UPDATE_AVAILABLE : State.NEWER_VERSION_INSTALLED, entries);
  }

  public void verifyArtifact(final ModpackDefinition pack, final CompanionArtifacts.Artifact artifact) throws IOException {
    final var details = evidence(artifact.jar().getParent(), artifact.jar());
    if (details.mods().size() != 1 || !details.mods().getFirst().version().equals(artifact.companionVersion())
        || !incompatibility(pack, details.mods().getFirst(), details.protocol()).isEmpty())
      throw new IOException("Companion JAR metadata does not match the project or catalog");
  }

  public synchronized ModpackDefinition synchronizeMetadata(final ModpackDefinition pack, final Status status) throws IOException {
    final var active = status.entries().stream().filter(row -> !row.disabled()).toList();
    if (active.size() > 1 || active.stream().anyMatch(row -> !row.compatible())) return pack;
    final var imported = pack.jars().stream().filter(jar -> !jar.mods().isEmpty()
        && jar.mods().stream().allMatch(mod -> mod.metadata().id().equals("mre_companion"))).toList();
    if (imported.size() == active.size() && (active.isEmpty() || imported.getFirst().mods().stream().anyMatch(mod ->
        mod.sourceJar().toAbsolutePath().normalize().equals(active.getFirst().path())
            && mod.metadata().version().equals(active.getFirst().version())))) return pack;
    final var jars = new ArrayList<>(pack.jars());
    jars.removeAll(imported);
    if (!active.isEmpty()) {
      final var path = active.getFirst().path();
      final var scanned = scanner.scan(path.getParent(), path, new ModScanner.ReadBudget(2 * 1024 * 1024));
      if (scanned.mods().size() != 1 || !scanned.mods().getFirst().metadata().id().equals("mre_companion")
          || !scanned.mods().getFirst().metadata().version().equals(active.getFirst().version()))
        throw new IOException("Companion changed while refreshing project metadata. Retry.");
      jars.add(scanned);
    }
    return new ModpackDefinition(pack.selectedDirectory(), pack.gameDirectory(), pack.structure(),
        pack.minecraftVersion(), pack.loader(), jars);
  }

  private Evidence evidence(final Path root, final Path file) throws IOException {
    final var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    final var stamp = new Stamp(attrs.size(), attrs.lastModifiedTime(), attrs.fileKey());
    final var previous = cache.get(file);
    if (previous != null && previous.stamp().equals(stamp)) return previous;
    final var scanned = scanner.scan(root, file, new ModScanner.ReadBudget(2 * 1024 * 1024));
    final var metadata = scanned.mods().stream()
        .map(mod -> mod.metadata()).filter(mod -> mod.id().equals("mre_companion")).distinct().toList();
    String protocol = "";
    if (!metadata.isEmpty()) {
      try (final var zip = new ZipFile(file.toFile())) {
        final var entry = zip.getEntry("dev/recipeeditor/companionprotocol/companion.properties");
        if (entry != null) try (final var input = zip.getInputStream(entry)) {
          final var properties = new Properties();
          final byte[] bytes = input.readNBytes(8193);
          if (bytes.length > 8192) throw new IOException("Invalid Companion identity size");
          properties.load(new java.io.ByteArrayInputStream(bytes));
          protocol = properties.getProperty("protocolVersion", "");
        }
      }
    }
    if (scanned.mods().size() != metadata.size()) protocol = "MULTI_MOD";
    final var result = new Evidence(stamp, metadata, protocol);
    cache.put(file, result);
    return result;
  }

  private String incompatibility(final ModpackDefinition pack, final ModMetadata metadata, final String protocol) {
    if (protocol.equals("MULTI_MOD")) return "Archive also declares other mod IDs";
    if (metadata.loaderCompatibility() != pack.loader().type()) return "JAR targets " + metadata.loaderCompatibility();
    if (!numeric(metadata.version())) return "Unrecognized Companion version";
    final String loader = pack.loader().type().name().toLowerCase(Locale.ROOT);
    if (!(protocol.equals("1") || protocol.isEmpty() && legacy(metadata.version(), loader))) return "Unrecognized Companion protocol";
    if (!dependency(metadata, "minecraft", pack.minecraftVersion().value())) return "Minecraft dependency does not match";
    if (!dependency(metadata, loader, pack.loader().version())) return "Loader dependency does not match";
    return "";
  }

  private boolean legacy(final String version, final String loader) {
    return loader.equals("forge") && compare(version, "0.1.4") <= 0
        || loader.equals("neoforge") && compare(version, "0.1.0") <= 0;
  }

  private boolean dependency(final ModMetadata metadata, final String id, final String version) {
    return metadata.dependencies().stream().filter(value -> value.targetId().equals(id))
        .filter(value -> value.kind() == dev.recipeeditor.core.importing.DependencyKind.REQUIRED)
        .map(value -> value.versionConstraint()).anyMatch(range -> includes(range, version));
  }

  private boolean includes(final String range, final String version) {
    if (!numeric(version) || range.length() < 3) return false;
    if (range.matches("\\[[0-9.]+\\]")) return numeric(range.substring(1, range.length() - 1))
        && compare(version, range.substring(1, range.length() - 1)) == 0;
    if (!range.matches("[\\[(][0-9.]*,[0-9.]*[)\\]]")) return false;
    final var bounds = range.substring(1, range.length() - 1).split(",", -1);
    return bound(version, bounds[0], range.startsWith("["), 1) && bound(version, bounds[1], range.endsWith("]"), -1);
  }

  private boolean bound(final String version, final String limit, final boolean inclusive, final int sign) {
    if (limit.isEmpty()) return true;
    if (!numeric(limit)) return false;
    final int order = compare(version, limit) * sign;
    return order > 0 || inclusive && order == 0;
  }

  private boolean numeric(final String version) { return version.matches("[0-9]{1,8}(?:\\.[0-9]{1,8}){0,4}"); }

  private int compare(final String first, final String second) {
    final var left = first.split("\\.");
    final var right = second.split("\\.");
    for (int i = 0; i < Math.max(left.length, right.length); i++) {
      final int order = Integer.compare(i < left.length ? Integer.parseInt(left[i]) : 0,
          i < right.length ? Integer.parseInt(right[i]) : 0);
      if (order != 0) return order;
    }
    return 0;
  }
}
