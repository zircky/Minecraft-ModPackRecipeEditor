package dev.recipeeditor.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Windows user data locations, independent of the install directory and working directory.
 */
public record ApplicationDirectories(Path roaming, Path local, Path legacy, Path cache) {
  public ApplicationDirectories {
    roaming = absolute(roaming);
    local = absolute(local);
    legacy = absolute(legacy);
    cache = absolute(cache);
  }

  public ApplicationDirectories(final Path roaming, final Path local, final Path legacy) {
    this(roaming, local, legacy, local.resolve("cache"));
  }

  public static ApplicationDirectories current() {
    return resolve(System.getenv(), Path.of(System.getProperty("user.home"))).withCachePreference();
  }

  ApplicationDirectories withCachePreference() {
    try {
      if (Files.isRegularFile(cachePreference())) {
        final byte[] value;
        try (var in = Files.newInputStream(cachePreference())) {
          value = in.readNBytes(32769);
        }
        if (value.length > 32768) throw new IOException("Cache folder preference exceeds size limit");
        final var custom = Path.of(new String(value, java.nio.charset.StandardCharsets.UTF_8));
        return new ApplicationDirectories(roaming, local, legacy, custom);
      }
    } catch (IOException | IllegalArgumentException unavailable) {
      System.err.println("Could not read the cache folder preference: " + unavailable.getMessage());
    }
    return this;
  }

  public static ApplicationDirectories resolve(final Map<String, String> environment, final Path home) {
    final var userHome = absolute(home);
    final String override = environment.getOrDefault("MRE_DATA_HOME", "");
    if (!override.isBlank()) {
      final var base = absolute(Path.of(override));
      return new ApplicationDirectories(base.resolve("roaming"), base.resolve("local"),
          userHome.resolve(".minecraft-recipe-editor"));
    }
    return new ApplicationDirectories(
        environmentPath(environment, "APPDATA", userHome.resolve("AppData/Roaming")).resolve("MinecraftRecipeEditor"),
        environmentPath(environment, "LOCALAPPDATA", userHome.resolve("AppData/Local")).resolve("MinecraftRecipeEditor"),
        userHome.resolve(".minecraft-recipe-editor"));
  }

  public Path settings() {
    return roaming.resolve("settings.json");
  }

  public Path profiles() {
    return roaming.resolve("profiles");
  }

  public Path uiState() {
    return roaming.resolve("ui-state.json");
  }

  private Path cachePreference() {
    return roaming.resolve("cache-location.txt");
  }

  /** Used on the next launch; existing cache files stay in their original directory. */
  public void saveCacheLocation(final Path directory) throws IOException {
    if (directory == null) {
      Files.deleteIfExists(cachePreference());
      return;
    }
    final Path destination = absolute(directory);
    if (!Files.isDirectory(destination) || !Files.isWritable(destination))
      throw new IOException("Choose an existing writable cache folder");
    Files.createDirectories(roaming);
    final Path temporary = Files.createTempFile(roaming, "cache-location-", ".tmp");
    try {
      Files.writeString(temporary, destination.toString());
      Files.move(temporary, cachePreference(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
          java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  public Path logs() {
    return local.resolve("logs");
  }

  public Path snapshots() {
    return local.resolve("snapshots");
  }

  public Path temporary() {
    return local.resolve("temp");
  }

  public void create() throws IOException {
    createRuntimeDirectories();
    Files.createDirectories(logs());
  }

  public void createRuntimeDirectories() throws IOException {
    for (final var path : List.of(roaming, profiles(), cache(), snapshots(), temporary())) {
      Files.createDirectories(path);
    }
  }

  private static Path environmentPath(final Map<String, String> environment, final String name, final Path fallback) {
    final String value = environment.getOrDefault(name, "");
    return value.isBlank() ? fallback : absolute(Path.of(value));
  }

  private static Path absolute(final Path path) {
    Objects.requireNonNull(path);
    if (!path.isAbsolute()) throw new IllegalArgumentException("Application data paths must be absolute");
    return path.normalize();
  }
}
