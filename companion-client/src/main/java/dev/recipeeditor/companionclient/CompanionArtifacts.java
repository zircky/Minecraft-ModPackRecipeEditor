package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.core.importing.ModpackDefinition;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Selects a bundled mod for the imported project and validates it again before installation.
 */
public final class CompanionArtifacts {
  public record Artifact(String companionVersion, Path jar, String sha256) {
  }

  public Optional<Artifact> discover(final ModpackDefinition project) throws IOException {
    final var location = CompanionArtifacts.class.getProtectionDomain().getCodeSource();
    if (location != null && "file".equals(location.getLocation().getProtocol())) {
      final var app = Path.of(java.net.URI.create(location.getLocation().toExternalForm())).getParent();
      for (final var parent : List.of(app, app.getParent() == null ? app : app.getParent())) {
        final var bundled = parent.resolve("companions");
        if (Files.isRegularFile(bundled.resolve("companion-manifest.json"))) return select(bundled, project);
      }
    }
    for (Path parent = Path.of("").toAbsolutePath(); parent != null; parent = parent.getParent()) {
      final var staged = parent.resolve("build/distributions/companion");
      if (Files.isRegularFile(staged.resolve("companion-manifest.json"))) return select(staged, project);
    }
    return Optional.empty();
  }

  public Optional<Artifact> select(final Path bundle, final ModpackDefinition pack) throws IOException {
    final var root = bundle.toRealPath();
    final var manifest = root.resolve("companion-manifest.json");
    try (var input = Files.newInputStream(manifest)) {
      final var bytes = input.readNBytes(128 * 1024 + 1);
      if (bytes.length > 128 * 1024) throw new IOException("Companion manifest size limit");
      final var data = ProtocolCodec.parse(bytes).getAsJsonObject();
      if (data.get("schemaVersion").getAsInt() != 1) throw new IOException("Unsupported Companion manifest");
      Artifact selected = null;
      for (final var item : data.getAsJsonArray("companions")) {
        final var row = item.getAsJsonObject();
        final var minecraft = ProtocolCodec.required(row, "minecraftVersion");
        final var loader = ProtocolCodec.required(row, "loader");
        if (!minecraft.equals(pack.minecraftVersion().value()) || !loader.equals(pack.loader().type().name())
            || !pack.loader().version().startsWith(ProtocolCodec.required(row, "loaderVersionPrefix"))
            || row.get("protocolVersion").getAsInt() != 1) continue;
        if (loader.equals("NEOFORGE") && !supportsNeoForgeBuild(pack.loader().version())) continue;
        final var filename = Path.of(ProtocolCodec.required(row, "artifact"));
        final var expectedDirectory = Path.of(loader.toLowerCase(Locale.ROOT), minecraft);
        if (!expectedDirectory.equals(filename.getParent()) || !filename.getFileName().toString().matches("[a-zA-Z0-9_.-]+\\.jar"))
          throw new IOException("Invalid Companion artifact path");
        final var jar = root.resolve(filename).toRealPath();
        if (!jar.equals(root.resolve(filename))) throw new IOException("Companion path redirection rejected");
        final var hash = ProtocolCodec.required(row, "sha256");
        if (!hash.equals(sha256(jar))) throw new IOException("Companion checksum mismatch");
        if (selected != null) throw new IOException("Multiple Companion artifacts match this project");
        selected = new Artifact(ProtocolCodec.required(row, "companionVersion"), jar, hash);
        new CompanionInstallation().verifyArtifact(pack, selected);
      }
      return Optional.ofNullable(selected);
    } catch (RuntimeException invalid) {
      throw new IOException("Invalid Companion manifest", invalid);
    }
  }

  private boolean supportsNeoForgeBuild(final String version) {
    return version.matches("21\\.1\\.[0-9]{1,5}") && Integer.parseInt(version.substring("21.1.".length())) >= 268;
  }

  /**
   * An existing installation remains available under a non-loadable name if replacement succeeds.
   */
  public synchronized Path install(final ModpackDefinition pack, final Artifact artifact) throws IOException {
    return install(pack, artifact, false);
  }

  public synchronized Path install(final ModpackDefinition pack, final Artifact artifact, final boolean replaceIncompatible)
      throws IOException {
    final var target = pack.gameDirectory().resolve("mods").toAbsolutePath().normalize();
    final var game = target.getParent();
    if (!Files.isDirectory(game) || !game.equals(game.toRealPath())) throw new IOException("Unsafe project directory");
    final var lockPath = game.resolve(".mre-companion-install.lock");
    try (var channel = java.nio.channels.FileChannel.open(lockPath, java.nio.file.StandardOpenOption.CREATE,
        java.nio.file.StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
         var lock = channel.tryLock()) {
      if (lock == null) throw new IOException("Another Companion installation is in progress");
      return installLocked(pack, artifact, target, game, replaceIncompatible);
    } catch (java.nio.channels.OverlappingFileLockException busy) {
      throw new IOException("Another Companion installation is in progress", busy);
    }
  }

  private Path installLocked(final ModpackDefinition pack, final Artifact artifact, final Path target, final Path game,
                             final boolean replaceIncompatible)
      throws IOException {
    if (!artifact.sha256().equals(sha256(artifact.jar()))) throw new IOException("Companion checksum mismatch");
    final var detector = new CompanionInstallation();
    detector.verifyArtifact(pack, artifact);
    final var detected = detector.inspect(pack, artifact);
    if (!detected.writable() && !(replaceIncompatible && detected.canReplace()))
      throw new IOException("Companion installation not allowed: " + detected.state());
    Files.createDirectories(target);
    if (!Files.isDirectory(target) || !target.toRealPath().equals(target))
      throw new IOException("Project mods folder is unavailable");
    final var installed = detected.entries().stream().filter(row -> !row.disabled()).map(CompanionInstallation.Installed::path)
        .findFirst().orElse(null);
    if (installed != null && (!target.equals(installed.getParent()) || !installed.toRealPath().equals(installed)))
      throw new IOException("Unsafe installed Companion path");
    final var output = target.resolve(artifact.jar().getFileName());
    if (Files.exists(output, LinkOption.NOFOLLOW_LINKS) && !output.equals(installed))
      throw new IOException("Companion target already exists. Re-import the project before installing again.");
    final var temp = Files.createTempFile(target, ".mre-companion-", ".tmp");
    Path backup = null;
    boolean published = false;
    try {
      Files.copy(artifact.jar(), temp, StandardCopyOption.REPLACE_EXISTING);
      if (!artifact.sha256().equals(sha256(temp))) throw new IOException("Companion checksum mismatch");
      if (installed != null) {
        if (artifact.sha256().equals(sha256(installed))) return installed;
        final var backups = game.resolve(".mre-companion-backups");
        Files.createDirectories(backups);
        if (!backups.equals(backups.toRealPath())) throw new IOException("Unsafe Companion backup directory");
        backup = backups.resolve(installed.getFileName() + "." + UUID.randomUUID() + ".disabled");
        Files.move(installed, backup);
      }
      Files.move(temp, output);
      published = true;
      if (detector.inspect(pack, artifact).state() != CompanionInstallation.State.UP_TO_DATE)
        throw new IOException("Installed Companion could not be verified");
      return output;
    } catch (IOException failure) {
      if (published) try {
        Files.delete(output);
      } catch (IOException rollback) {
        failure.addSuppressed(rollback);
      }
      if (backup != null && Files.exists(backup)) {
        try {
          Files.move(backup, installed);
        } catch (IOException rollback) {
          failure.addSuppressed(rollback);
        }
      }
      throw failure;
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  private String sha256(final Path path) throws IOException {
    if (!Files.isRegularFile(path) || Files.size(path) > 64L * 1024 * 1024)
      throw new IOException("Invalid Companion JAR");
    try {
      final var digest = MessageDigest.getInstance("SHA-256");
      try (var input = new DigestInputStream(Files.newInputStream(path), digest)) {
        input.transferTo(java.io.OutputStream.nullOutputStream());
      }
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IOException(unavailable);
    }
  }
}
