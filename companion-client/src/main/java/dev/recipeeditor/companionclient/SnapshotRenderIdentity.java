package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.importing.ModpackDefinition;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.zip.ZipFile;

/** Content evidence for persistent inventory previews. The project fingerprint is deliberately independent. */
public final class SnapshotRenderIdentity {
  public static final String NOTE = "Inventory render inputs v2: ";
  private static final String LEGACY_NOTE = "Inventory render inputs v1: ";
  public static final String LEGACY_ALIAS = "Verified previous inventory render inputs: ";
  public static final String STALE_SCOPE = "Changed previous inventory render inputs: ";
  private static final Set<RuntimeData.Kind> RENDERED_KINDS = EnumSet.of(RuntimeData.Kind.ITEM, RuntimeData.Kind.BLOCK,
      RuntimeData.Kind.FLUID);
  private static final Set<String> RENDER_OPTIONS = Set.of("resourcePacks", "incompatibleResourcePacks", "lang",
      "graphicsMode", "glintSpeed", "glintStrength");

  private SnapshotRenderIdentity() {}

  public static Optional<String> from(final RuntimeData.Snapshot snapshot) {
    return note(snapshot, NOTE).or(() -> note(snapshot, LEGACY_NOTE));
  }

  private static Optional<String> note(final RuntimeData.Snapshot snapshot, final String prefix) {
    return snapshot.diagnostics().stream().filter(note -> note.startsWith(prefix)).map(note -> note.substring(prefix.length()))
        .filter(hash -> hash.matches("[a-f0-9]{64}")).findFirst();
  }

  public static Optional<String> verifiedLegacyAlias(final ModpackDefinition pack, final RuntimeData.Snapshot previous,
                                                       final String currentIdentity) throws IOException {
    if (note(previous, NOTE).filter(currentIdentity::equals).isPresent()) return note(previous, LEGACY_ALIAS);
    final var legacy = note(previous, LEGACY_NOTE);
    if (legacy.isEmpty() || !legacy.get().equals(calculate(pack, previous, true))) return Optional.empty();
    return currentIdentity.equals(calculate(pack, previous)) ? legacy : Optional.empty();
  }

  public static boolean isIdentityNote(final String note) {
    return note.startsWith(NOTE) || note.startsWith(LEGACY_NOTE) || note.startsWith(LEGACY_ALIAS) || note.startsWith(STALE_SCOPE);
  }

  public static String calculate(final ModpackDefinition pack, final RuntimeData.Snapshot snapshot) throws IOException {
    return calculate(pack, snapshot, false);
  }

  private static String calculate(final ModpackDefinition pack, final RuntimeData.Snapshot snapshot, final boolean legacy) throws IOException {
    final var digest = sha256();
    final var namespaces = new HashSet<>(Set.of("minecraft"));
    final var environment = snapshot.environment();
    add(digest, legacy ? LEGACY_NOTE : NOTE, environment.minecraftVersion(), environment.loader(), environment.loaderVersion(),
        legacy ? environment.companionVersion() : "");
    snapshot.registries().stream().filter(row -> legacy || RENDERED_KINDS.contains(row.kind()))
        .sorted(Comparator.comparing(RuntimeData.Registry::kind).thenComparing(RuntimeData.Registry::id))
        .forEach(row -> {
          add(digest, row.kind().name(), row.id(), row.runtimeClass());
          new TreeMap<>(row.metadata()).forEach((key, value) -> add(digest, key, value));
          new TreeMap<>(row.stateProperties()).forEach((key, value) -> add(digest, key, value.toString()));
          if (RENDERED_KINDS.contains(row.kind())) namespaces.add(dev.recipeeditor.core.ResourceLocation.parse(row.id()).namespace());
        });
    if (legacy) {
      snapshot.tags().stream().sorted(Comparator.comparing(RuntimeData.Tag::kind).thenComparing(RuntimeData.Tag::id))
          .forEach(row -> add(digest, row.kind().name(), row.id(), row.entries().stream().sorted().toList().toString()));
      snapshot.recipes().stream().sorted(Comparator.comparing(RuntimeData.Recipe::id)).forEach(row -> {
        final var codec = row.property("codecPayload");
        add(digest, row.id(), row.type(), row.serializer(), codec == null ? row.propertiesWithoutViewer().toString() : codec.toString());
      });
    }

    final var root = pack.gameDirectory().toRealPath();
    final var ownedArchives = new TreeMap<Path, List<String>>();
    for (final var jar : pack.jars()) {
      final var owners = ownedArchives.computeIfAbsent(jar.sourceJar(), ignored -> new ArrayList<>());
      jar.mods().forEach(mod -> owners.add(mod.metadata().id()));
    }
    for (final var archive : ownedArchives.entrySet()) {
      final var file = checked(archive.getKey());
      final boolean ownsResources = archive.getValue().stream().anyMatch(namespaces::contains);
      if (legacy && ownsResources) {
        add(digest, "recipe-or-item-owner", archive.getValue().stream().sorted().toList().toString(), ModpackFingerprint.hashFile(file));
        continue;
      }
      // A client-only mod can still override assets owned by a registered namespace.
      try (var zip = new ZipFile(file.toFile())) {
        final var assets = zip.stream().filter(entry -> !entry.isDirectory() && sharedAsset(entry.getName(), namespaces, !legacy && ownsResources))
            .sorted(Comparator.comparing(java.util.zip.ZipEntry::getName)).toList();
        for (final var asset : assets) {
          final var hash = sha256();
          try (var in = new DigestInputStream(zip.getInputStream(asset), hash)) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
          }
          add(digest, "override", file.getFileName().toString(), asset.getName(), HexFormat.of().formatHex(hash.digest()));
        }
      }
    }
    for (final String folder : List.of("resourcepacks", "shaderpacks", "kubejs/assets", "kubejs/client_scripts",
        "optionsshaders.txt")) hashFiles(digest, root, root.resolve(folder));
    final var options = root.resolve("options.txt");
    if (Files.exists(options, LinkOption.NOFOLLOW_LINKS)) {
      try (var lines = Files.lines(checked(options))) {
        lines.filter(line -> {
          final int separator = line.indexOf(':');
          return separator > 0 && RENDER_OPTIONS.contains(line.substring(0, separator));
        }).sorted().forEach(line -> add(digest, "option", line));
      }
    }
    final var config = root.resolve("config");
    if (Files.exists(config, LinkOption.NOFOLLOW_LINKS)) {
      try (var files = Files.list(checked(config))) {
        for (final var candidate : files.sorted().toList()) {
          final String name = candidate.getFileName().toString();
          if (namespaces.stream().anyMatch(namespace -> name.equals(namespace) || name.startsWith(namespace + "-")
              || name.startsWith(namespace + "."))) hashFiles(digest, root, candidate);
        }
      }
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static boolean sharedAsset(final String path, final Set<String> namespaces, final boolean ownsResources) {
    final String[] parts = path.split("/", 4);
    if (parts.length < 4 || !parts[0].equals("assets")) return false;
    return Set.of("atlases", "shaders").contains(parts[2]) || (ownsResources || namespaces.contains(parts[1]))
        && Set.of("models", "textures", "items", "blockstates", "particles", "optifine").contains(parts[2]);
  }

  private static void hashFiles(final MessageDigest digest, final Path root, final Path path) throws IOException {
    if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return;
    try (var paths = Files.walk(checked(path))) {
      for (final Path file : paths.sorted().toList()) {
        checked(file);
        if (Files.isRegularFile(file)) add(digest, root.relativize(file).toString(), ModpackFingerprint.hashFile(file));
      }
    }
  }

  private static Path checked(final Path path) throws IOException {
    if (!path.toRealPath().equals(path.toAbsolutePath().normalize()) || Files.isSymbolicLink(path))
      throw new IOException("Redirected preview input: " + path);
    return path;
  }

  private static void add(final MessageDigest digest, final String... values) {
    for (final String value : values) {
      final byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
      final int length = bytes.length;
      digest.update(new byte[]{(byte) (length >>> 24), (byte) (length >>> 16), (byte) (length >>> 8), (byte) length});
      digest.update(bytes);
    }
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException impossible) {
      throw new AssertionError(impossible);
    }
  }
}
