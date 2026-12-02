package dev.recipeeditor.exporters;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.Locale;
import java.util.regex.Pattern;

final class ExportPaths {
  private static final Pattern DEVICE = Pattern.compile("CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]");
  private static final Pattern INVALID_WINDOWS_CHARACTER = Pattern.compile("[<>\"|?*\\x00-\\x1f]");
  private static final Pattern GENERATED = Pattern.compile("recipe_editor_([a-z0-9]{8,32})(?:_generated\\.(?:js|zs))?");
  private static final Pattern RECIPE_DATA = Pattern.compile("(?:.*/)?data/[a-z0-9_.-]+/recipes?/[a-z0-9/._-]+\\.json");

  private ExportPaths() {
  }

  static final class SourceConsentRequired extends IOException {
    SourceConsentRequired(final String message) {
      super(message);
    }
  }

  static String relative(final String value) {
    if (value.isBlank() || value.startsWith("/") || value.contains("\\") || value.contains(":"))
      throw new IllegalArgumentException("Unsafe output path: " + value);
    for (final String part : value.split("/", -1)) {
      final int dot = part.indexOf('.');
      final String device = (dot < 0 ? part : part.substring(0, dot)).stripTrailing().toUpperCase(Locale.ROOT);
      if (part.isEmpty() || part.equals(".") || part.equals("..") || part.length() > 200 || part.endsWith(".") || part.endsWith(" ")
          || INVALID_WINDOWS_CHARACTER.matcher(part).find() || DEVICE.matcher(device).matches())
        throw new IllegalArgumentException("Unsafe Windows output path: " + value);
    }
    return value;
  }

  static void managed(final String profileId, final String value) {
    relative(value);
    for (final String part : value.toLowerCase(Locale.ROOT).split("/")) {
      final var generated = GENERATED.matcher(part);
      if (generated.matches() && !generated.group(1).equals(profileId))
        throw new IllegalArgumentException("Target is reserved for another export profile: " + value);
    }
    if (!profileId.matches("[a-z0-9]{8,32}") || value.split("/")[0].toLowerCase(Locale.ROOT).startsWith(".recipe-editor")
        || !(value.endsWith(".js") || value.endsWith(".zs") || value.equals("pack.mcmeta")
        || value.endsWith("/pack.mcmeta") || RECIPE_DATA.matcher(value).matches()))
      throw new IllegalArgumentException("File is outside this profile's generated namespace: " + value);
  }

  static boolean legacyGeneratedPath(final String id, final String path) {
    return Arrays.asList(path.split("/")).contains("recipe_editor_" + id)
        || path.equals("kubejs/server_scripts/recipe_editor_" + id + "_generated.js");
  }

  static Path inside(final Path realRoot, final String relative) throws IOException {
    final var path = realRoot.resolve(relative(relative)).normalize();
    if (!path.startsWith(realRoot)) throw new IOException("Export target escapes selected directory: " + path);
    if (path.toString().length() > 259) throw new IOException("Export path exceeds 259 characters: " + path);
    Path current = realRoot;
    for (final var part : realRoot.relativize(path)) {
      current = current.resolve(part);
      if (Files.isSymbolicLink(current)) throw new IOException("Symbolic link in export path: " + current);
      if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
        if (!current.toRealPath().equals(current.toAbsolutePath().normalize()))
          throw new IOException("Junction/reparse redirection in export path: " + current);
        if (!current.equals(path) && !Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS))
          throw new IOException("Parent is not a directory: " + current);
      }
    }
    return path;
  }

  static Path root(final Path chosen) throws IOException {
    if (!chosen.isAbsolute()) throw new IOException("Choose an absolute export root");
    final var normalized = chosen.normalize();
    final var real = normalized.toRealPath();
    if (!real.equals(normalized) || Files.isSymbolicLink(normalized))
      throw new IOException("Export root resolves through a link or junction: " + chosen);
    if (!Files.isDirectory(real) || !Files.isWritable(real))
      throw new IOException("Output directory is not writable: " + chosen);
    return real;
  }

  static void requireSourceConsent(final ExportContext context, final Path root, final Collection<String> targets) throws IOException {
    if (context.allowSourceDirectory() && !context.stagingKubeJs()) return;
    final var selected = context.modpack().selectedDirectory().toRealPath();
    final var game = context.modpack().gameDirectory().toRealPath();
    final String message = context.stagingKubeJs() ? "KubeJS staging must stay outside the imported modpack" :
        "Direct export requires confirmation. Allow writing into the imported modpack for this export.";
    if (root.startsWith(selected) || root.startsWith(game)) throw new SourceConsentRequired(message);
    for (final String target : targets) {
      final var destination = inside(root, target);
      if (destination.startsWith(selected) || destination.startsWith(game))
        throw new SourceConsentRequired(message + ": " + destination);
    }
  }

  static String hash(final Path file) throws IOException {
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 48L * 1024 * 1024)
      throw new IOException("Output is not a bounded regular file: " + file);
    try (final var input = Files.newInputStream(file)) {
      return ExportText.hash(dev.recipeeditor.core.io.SafeFiles.read(input, 48 * 1024 * 1024));
    }
  }
}
