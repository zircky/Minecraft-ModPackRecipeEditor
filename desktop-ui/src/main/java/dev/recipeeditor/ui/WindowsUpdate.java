package dev.recipeeditor.ui;

import dev.recipeeditor.companionclient.update.GitHubUpdates;
import dev.recipeeditor.companionclient.update.GitHubUpdates.Artifact;
import dev.recipeeditor.companionclient.update.GitHubUpdates.Kind;
import dev.recipeeditor.companionclient.update.SemanticVersion;
import dev.recipeeditor.core.ApplicationDirectories;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.Locale;

final class WindowsUpdate {
  private final Path executable = ProcessHandle.current().info().command().map(Path::of)
      .filter(path -> "MinecraftRecipeEditor.exe".equalsIgnoreCase(path.getFileName().toString())).orElse(null);
  private volatile boolean registered;

  void detectInstallation() {
    registered = false;
    if (executable == null || !System.getProperty("os.name", "").startsWith("Windows")) return;
    if (Files.isRegularFile(executable.getParent().resolve(".mre-portable"), LinkOption.NOFOLLOW_LINKS)) return;
    try {
      final var reg = Path.of(System.getenv("SystemRoot")).resolve("System32/reg.exe");
      final var process = new ProcessBuilder(reg.toString(), "query", "HKCU\\Software\\Zircky\\MinecraftRecipeEditor",
          "/v", "InstallDir", "/reg:64").redirectErrorStream(true).start();
      if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
        process.destroy();
        return;
      }
      if (process.exitValue() != 0) return;
      try (var reader = process.inputReader()) {
        registered = reader.lines().map(String::strip).filter(line -> line.startsWith("InstallDir"))
            .map(line -> line.split("\\s+REG_SZ\\s+", 2)).filter(parts -> parts.length == 2)
            .anyMatch(parts -> executable.getParent().equals(Path.of(parts[1]).toAbsolutePath().normalize()));
      }
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    } catch (IOException | IllegalArgumentException ignored) {}
  }

  List<Kind> kinds() {
    if (executable == null || !System.getProperty("os.name", "").startsWith("Windows")
        || !List.of("amd64", "x86_64").contains(System.getProperty("os.arch", "").toLowerCase(Locale.ROOT))) return List.of();
    return Files.isRegularFile(executable.getParent().resolve(".mre-portable"), LinkOption.NOFOLLOW_LINKS)
        ? List.of(Kind.PORTABLE) : registered ? List.of(Kind.MSI, Kind.EXE) : List.of();
  }

  boolean supports(final Artifact artifact, final String installed) {
    return kinds().contains(artifact.kind()) && (artifact.kind() == Kind.PORTABLE
        || new SemanticVersion(artifact.windowsVersion()).compareTo(new SemanticVersion(nativeVersion(installed))) > 0);
  }

  private String nativeVersion(final String installed) {
    try {
      final var file = executable.getParent().resolve("app/.mre-windows-version");
      if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) < 64) {
        final var version = Files.readString(file).strip();
        new SemanticVersion(version);
        return version;
      }
    } catch (IOException | IllegalArgumentException ignored) {}
    return installed.split("[-+]", 2)[0];
  }

  void handoff(final Artifact artifact, final Path downloaded, final String installed, final Path project)
      throws IOException, InterruptedException {
    if (!supports(artifact, installed) || !GitHubUpdates.verifies(downloaded, artifact)) throw new IOException("Update is no longer valid");
    final var directories = ApplicationDirectories.current();
    for (final var path : List.of(directories.roaming(), directories.local(), project == null ? directories.roaming() : project)) {
      final var canonical = Files.exists(path) ? path.toRealPath() : path.toAbsolutePath().normalize();
      final var root = executable.getParent().toRealPath();
      if (canonical.startsWith(root.resolve("app")) || canonical.startsWith(root.resolve("runtime")))
        throw new IOException("Move user data out of the application-owned app/runtime directories before installing");
    }
    final var shell = Path.of(System.getenv("SystemRoot")).resolve("System32/WindowsPowerShell/v1.0/powershell.exe");
    final var helper = downloaded.getParent().resolve("apply-windows-update.ps1");
    try (var resource = WindowsUpdate.class.getResourceAsStream("apply-windows-update.ps1")) {
      if (resource == null) throw new IOException("Bundled update helper is missing");
      Files.copy(resource, helper, StandardCopyOption.REPLACE_EXISTING);
    }
    final var ready = downloaded.getParent().resolve("updater.ready");
    Files.deleteIfExists(ready);
    final var process = new ProcessBuilder(shell.toString(), "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-ExecutionPolicy",
        "RemoteSigned", "-File", helper.toString(), "-Mode", artifact.kind().name(), "-ParentPid",
        Long.toString(ProcessHandle.current().pid()), "-Launcher", executable.toString(), "-Payload",
        downloaded.toString(), "-Sha256", artifact.sha256(), "-WindowsVersion", artifact.windowsVersion())
        .directory(downloaded.getParent().toFile()).redirectErrorStream(true)
        .redirectOutput(downloaded.getParent().resolve("update.log").toFile()).start();
    final long deadline = System.nanoTime() + java.time.Duration.ofSeconds(45).toNanos();
    while (process.isAlive() && System.nanoTime() < deadline) {
      if (Files.isRegularFile(ready, LinkOption.NOFOLLOW_LINKS)) return;
      Thread.sleep(100);
    }
    process.destroy();
    throw new IOException("The updater could not start. See " + downloaded.getParent().resolve("update.log"));
  }
}
