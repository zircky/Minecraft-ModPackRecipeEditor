package dev.recipeeditor.exporters;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public record ExportManifest(String profileId, Path targetDirectory, Set<ExportFormat> formats, String minecraftVersion,
                             Instant timestamp, Map<String, String> fileHashes, List<String> recipeIds, String status,
                             Map<String, Map<String, String>> revisions, Set<String> partialScripts,
                             Map<String, Map<String, List<String>>> runtimeRevisions, Map<String, String> snapshotBaseHashes) {
  public ExportManifest(final String profileId, final Path targetDirectory, final Set<ExportFormat> formats, final String minecraftVersion,
                        final Instant timestamp, final Map<String, String> fileHashes, final List<String> recipeIds, final String status,
                        final Map<String, Map<String, String>> revisions, final Set<String> partialScripts) {
    this(profileId, targetDirectory, formats, minecraftVersion, timestamp, fileHashes, recipeIds, status, revisions, partialScripts, Map.of(), Map.of());
  }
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
    final var receipts = new TreeMap<String, Map<String, List<String>>>();
    runtimeRevisions.forEach((path, members) -> {
      final var immutable = new TreeMap<String, List<String>>();
      members.forEach((id, values) -> immutable.put(id, List.copyOf(values)));
      receipts.put(path, Map.copyOf(immutable));
    });
    runtimeRevisions = Map.copyOf(receipts);
    snapshotBaseHashes = Map.copyOf(snapshotBaseHashes);
  }

  public static String revision(final dev.recipeeditor.recipeengine.editor.RecipeChange change) {
    return revision(change.type().name(), change.replacement().isEmpty() ? "" : change.replacement().getFirst().rawJson());
  }

  static String revision(final String operation, final String raw) {
    final var text = new ExportText();
    return ExportText.hash(operation + "\n" + (raw.isEmpty() ? "" : canonical(text.json(raw), text)));
  }

  static String runtimeRevision(final String raw) {
    final var root = new ExportText().json(raw);
    for (final String role : List.of("inputs", "outputs", "tickInputs", "tickOutputs")) {
      final var capabilities = root.path(role);
      for (final String kind : List.of("item", "fluid", "eu", "cwu")) {
        for (final var row : capabilities.path(kind))
          if (row instanceof com.fasterxml.jackson.databind.node.ObjectNode entry) normalizeGtContent(kind, entry);
      }
    }
    return revision("GTCEU_RUNTIME", root.toString());
  }

  private static void normalizeGtContent(final String kind, final com.fasterxml.jackson.databind.node.ObjectNode entry) {
    final var value = entry.path("content");
    removeDefault(entry, "chance", 10000);
    removeDefault(entry, "maxChance", 10000);
    removeDefault(entry, "tierChanceBoost", 0);
    if (kind.equals("item") && value.size() == 3 && value.path("type").asText().equals("gtceu:sized")
        && value.path("count").isIntegralNumber() && value.path("count").canConvertToInt()
        && value.path("count").intValue() == 1 && value.path("ingredient").isObject())
      entry.set("content", value.get("ingredient"));
    if (kind.equals("fluid") && value instanceof com.fasterxml.jackson.databind.node.ObjectNode fluid
        && fluid.path("value").isArray() && fluid.path("value").size() == 1 && fluid.path("value").get(0).isObject())
      fluid.set("value", fluid.path("value").get(0));
    if (kind.equals("eu") && value.size() == 2 && value.path("voltage").isIntegralNumber()
        && value.path("amperage").isIntegralNumber() && value.path("amperage").canConvertToInt() && value.path("amperage").intValue() == 1)
      entry.set("content", value.get("voltage"));
  }

  private static void removeDefault(final com.fasterxml.jackson.databind.node.ObjectNode entry, final String key, final int expected) {
    final var value = entry.path(key);
    if (value.isIntegralNumber() && value.canConvertToInt() && value.intValue() == expected) entry.remove(key);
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
