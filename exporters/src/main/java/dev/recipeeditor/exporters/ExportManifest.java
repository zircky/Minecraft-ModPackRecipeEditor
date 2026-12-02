package dev.recipeeditor.exporters;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public record ExportManifest(String profileId, Path targetDirectory, Set<ExportFormat> formats, String minecraftVersion,
                             Instant timestamp, Map<String, String> fileHashes, List<String> recipeIds, String status,
                             Map<String, Map<String, String>> revisions, Set<String> partialScripts) {
  public ExportManifest(final String profileId, final Path targetDirectory, final Set<ExportFormat> formats, final String minecraftVersion,
                        final Instant timestamp, final Map<String, String> fileHashes, final List<String> recipeIds, final String status) {
    this(profileId, targetDirectory, formats, minecraftVersion, timestamp, fileHashes, recipeIds, status, Map.of());
  }

  public ExportManifest(final String profileId, final Path targetDirectory, final Set<ExportFormat> formats, final String minecraftVersion,
                        final Instant timestamp, final Map<String, String> fileHashes, final List<String> recipeIds, final String status,
                        final Map<String, Map<String, String>> revisions) {
    this(profileId, targetDirectory, formats, minecraftVersion, timestamp, fileHashes, recipeIds, status, revisions, Set.of());
  }

  public ExportManifest {
    formats = Set.copyOf(formats);
    fileHashes = Map.copyOf(fileHashes);
    recipeIds = List.copyOf(recipeIds);
    final var snapshot = new TreeMap<String, Map<String, String>>();
    revisions.forEach((path, values) -> snapshot.put(path, Map.copyOf(values)));
    revisions = Map.copyOf(snapshot);
    partialScripts = Set.copyOf(partialScripts);
  }

  public static String revision(final dev.recipeeditor.recipeengine.editor.RecipeChange change) {
    return revision(change.type().name(), change.replacement().isEmpty() ? "" : change.replacement().getFirst().rawJson());
  }

  static String revision(final String operation, final String raw) {
    final var text = new ExportText();
    return ExportText.hash(operation + "\n" + (raw.isEmpty() ? "" : canonical(text.json(raw), text)));
  }

  private static String canonical(final com.fasterxml.jackson.databind.JsonNode value, final ExportText text) {
    if (value.isObject()) {
      final var fields = new TreeMap<String, String>();
      value.fields().forEachRemaining(entry -> fields.put(entry.getKey(), canonical(entry.getValue(), text)));
      return fields.entrySet().stream().map(entry -> text.quote(entry.getKey()) + ":" + entry.getValue())
          .collect(java.util.stream.Collectors.joining(",", "{", "}"));
    }
    if (value.isArray()) return java.util.stream.StreamSupport.stream(value.spliterator(), false)
        .map(entry -> canonical(entry, text)).collect(java.util.stream.Collectors.joining(",", "[", "]"));
    return value.toString();
  }
}
