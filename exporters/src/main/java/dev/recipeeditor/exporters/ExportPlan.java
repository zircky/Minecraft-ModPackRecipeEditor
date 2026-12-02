package dev.recipeeditor.exporters;

import java.util.*;

public record ExportPlan(ExportRequest request, List<PlannedRecipe> recipes, Map<String, String> files,
                         Map<String, String> expectedHashes, Set<String> obsoleteFiles,
                         List<ExportDiagnostic> diagnostics) {
  public ExportPlan {
    recipes = List.copyOf(recipes);
    files = Collections.unmodifiableMap(new TreeMap<>(files));
    expectedHashes = Map.copyOf(expectedHashes);
    obsoleteFiles = Set.copyOf(obsoleteFiles);
    diagnostics = List.copyOf(diagnostics);
  }

  public boolean empty() {
    return request.selectedIds().isEmpty() && request.unchangedCopies().isEmpty();
  }

  public boolean valid() {
    return previewable() && diagnostics.stream().noneMatch(d -> d.level() == ExportDiagnostic.Level.ERROR);
  }

  public boolean previewable() {
    return !empty() && diagnostics.stream().noneMatch(d -> d.level() == ExportDiagnostic.Level.ERROR
        && (d.code() != ExportDiagnostic.Code.SOURCE_DIRECTORY_CONSENT_REQUIRED || request.context().stagingKubeJs()))
        && recipes.stream().allMatch(r -> r.capability().supported() && r.resolvedFormat().isPresent() && !r.targetFiles().isEmpty());
  }

  void verifyArtifactFormats() throws java.io.IOException {
    final var formats = EnumSet.noneOf(ExportFormat.class);
    final var recipeFiles = new HashSet<String>();
    for (final var row : recipes) {
      final var requested = request.requestedFormat(row.change().id());
      final var resolved = row.resolvedFormat().orElse(ExportFormat.AUTO);
      if (row.requestedFormat() != requested || resolved == ExportFormat.AUTO
          || requested != ExportFormat.AUTO && requested != resolved)
        throw new java.io.IOException("Export format mismatch for " + row.change().id() + ": requested " + requested + ", resolved " + resolved);
      final var concrete = ExportArtifacts.concreteFormat(row);
      if (resolved != ExportFormat.KUBEJS && resolved != concrete)
        throw new java.io.IOException("Export adapter mismatch for " + row.change().id() + ": " + row.exportMode());
      formats.add(concrete);
      for (final var path : row.targetFiles()) {
        if (!files.containsKey(path) || ExportArtifacts.pathFormat(path) != concrete)
          throw new java.io.IOException("Unexpected recipe artifact for " + concrete + ": " + path);
        recipeFiles.add(path);
      }
    }
    for (final var path : files.keySet())
      if (!recipeFiles.contains(path) && !(formats.contains(ExportFormat.DATAPACK)
          && (path.equals("pack.mcmeta") || path.endsWith("/pack.mcmeta"))))
        throw new java.io.IOException("Unexpected export artifact: " + path);
    for (final var path : obsoleteFiles)
      if (!formats.contains(ExportArtifacts.pathFormat(path)))
        throw new java.io.IOException("Previous artifact belongs to a different export format: " + path);
  }

  public long newFileCount() {
    return files.keySet().stream().filter(path -> "".equals(expectedHashes.get(path))).count();
  }

  public long unchangedFileCount() {
    return files.entrySet().stream().filter(e -> ExportText.hash(e.getValue()).equals(expectedHashes.get(e.getKey()))).count();
  }

  public long updatedFileCount() {
    return files.keySet().stream().filter(path -> !expectedHashes.getOrDefault(path, "").isEmpty()).count() - unchangedFileCount();
  }
}
