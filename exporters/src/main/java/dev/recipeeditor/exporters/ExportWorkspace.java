package dev.recipeeditor.exporters;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record ExportWorkspace(List<ExportProfile> profiles, List<ExportManifest> manifests, String selectedProfileId,
                              Map<String, String> dismissedRevisions) {
  public ExportWorkspace {
    profiles = List.copyOf(profiles);
    manifests = List.copyOf(manifests);
    dismissedRevisions = Map.copyOf(dismissedRevisions);
  }

  public ExportWorkspace(final List<ExportProfile> profiles, final List<ExportManifest> manifests,
                         final String selectedProfileId) {
    this(profiles, manifests, selectedProfileId, Map.of());
  }

  public boolean dismissed(final dev.recipeeditor.recipeengine.editor.RecipeChange change) {
    return ExportManifest.revision(change).equals(dismissedRevisions.get(change.id().toString()));
  }

  public ExportWorkspace(final List<ExportProfile> profiles, final List<ExportManifest> manifests) {
    this(profiles, manifests, "");
  }

  public ExportWorkspace() {
    this(List.of(), List.of(), "");
  }

  public Set<Path> verifiedJsonSources(final Path game) {
    final var result = new HashSet<Path>();
    for (final var manifest : manifests)
      for (final var entry : manifest.fileHashes().entrySet()) {
        if (!entry.getKey().endsWith(".json")) continue;
        try {
          final var root = manifest.targetDirectory().toAbsolutePath().normalize();
          final var candidate = root.resolve(entry.getKey()).normalize();
          if (!candidate.startsWith(game.toAbsolutePath().normalize())) continue;
          final var file = ExportPaths.inside(root, entry.getKey());
          if (java.nio.file.Files.isRegularFile(file) && file.toRealPath().equals(file) && ExportPaths.hash(file).equals(entry.getValue()))
            result.add(file);
        } catch (java.io.IOException | IllegalArgumentException unavailable) {
          // An unverified file remains an ordinary competing source.
        }
      }
    return Set.copyOf(result);
  }

  public boolean recognizesExportedUpdate(final String recipeId, final String raw) {
    final String revision = ExportManifest.revision("UPDATE", raw);
    return manifests.stream().flatMap(manifest -> manifest.revisions().values().stream())
        .anyMatch(members -> revision.equals(members.get(recipeId)));
  }

  public boolean verifiesInstalledRevision(final Path game, final String recipeId, final String operation, final String raw) {
    final String revision = ExportManifest.revision(operation, raw);
    final var instance = game.toAbsolutePath().normalize();
    for (final var manifest : manifests) {
      final var root = manifest.targetDirectory().toAbsolutePath().normalize();
      for (final var entry : manifest.revisions().entrySet()) {
        if (!revision.equals(entry.getValue().get(recipeId))) continue;
        try {
          final var target = ExportPaths.inside(root, entry.getKey());
          if (target.startsWith(instance) && ExportPaths.hash(target).equals(manifest.fileHashes().get(entry.getKey())))
            return true;
        } catch (java.io.IOException | IllegalArgumentException unavailable) {
          // An absent or manually changed export cannot establish provenance.
        }
      }
    }
    return false;
  }

  public boolean verifiesGregTech753Observation(final Path game, final String recipeId, final String raw) {
    final var instance = game.toAbsolutePath().normalize();
    final String observed = ExportManifest.runtimeRevision(raw);
    final var legacy = new LegacyGregTechScript();
    for (final var manifest : manifests) {
      final var root = manifest.targetDirectory().toAbsolutePath().normalize();
      for (final var file : manifest.revisions().entrySet()) {
        final String path = file.getKey();
        if (!path.startsWith("kubejs/server_scripts/") || !path.endsWith(".js") || !file.getValue().containsKey(recipeId)) continue;
        try {
          final var target = ExportPaths.inside(root, path);
          if (!target.startsWith(instance)) continue;
          final var recorded = manifest.runtimeRevisions().getOrDefault(path, Map.of()).getOrDefault(recipeId, List.of());
          if (recorded.contains(observed) && ExportPaths.hash(target).equals(manifest.fileHashes().get(path))) return true;
          if (recorded.isEmpty()) {
            final String payload = legacy.verifiedPayloads(target, manifest, path).get(recipeId);
            if (payload != null && (observed.equals(legacy.runtimeRevision753(payload))
                || observed.equals(ExportManifest.runtimeRevision(payload)))) return true;
          }
        } catch (java.io.IOException | IllegalArgumentException unavailable) {
          // Unverified files leave source conflict protection in effect.
        }
      }
    }
    return false;
  }

  public java.util.Map<String, String> verifiedSnapshotBase(final Path game) {
    final var root = game.toAbsolutePath().normalize();
    final var scripts = new java.util.TreeMap<String, String>();
    for (final var manifest : manifests) {
      if (!root.equals(manifest.targetDirectory().toAbsolutePath().normalize())) continue;
      for (final var entry : manifest.snapshotBaseHashes().entrySet()) {
        try {
          final var path = ExportPaths.inside(root, entry.getKey());
          if (ExportPaths.hash(path).equals(manifest.fileHashes().get(entry.getKey())))
            scripts.put(entry.getKey(), entry.getValue());
        } catch (java.io.IOException | IllegalArgumentException unavailable) {
          // Retain the real hash for any unverified input.
        }
      }
    }
    return java.util.Map.copyOf(scripts);
  }
}
