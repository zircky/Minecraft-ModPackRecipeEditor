package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.registry.ResourceJsonReader;
import dev.recipeeditor.registry.SourceType;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

final class SourceReconciliation {
  static final String RUNTIME_ORIGINAL = "mre.runtime.originalSerializerJson";
  private final ResourceJsonReader json = new ResourceJsonReader();

  List<OriginalRecipeReference> reconcile(final RecipeChange change, final List<RecipeDefinition> bases) {
    if (change.originals().isEmpty() || bases.isEmpty()) return List.of();
    final var current = bases.stream().map(OriginalRecipeReference::from).toList();
    if (new HashSet<>(current).equals(new HashSet<>(change.originals()))) return current;
    final var consumed = new HashSet<OriginalRecipeReference>();
    if (runtimeEquivalent(change, bases, current)) return current;
    for (final var saved : change.originals()) {
      if (current.contains(saved)) {
        if (!consumed.add(saved)) return List.of();
        continue;
      }
      final var relocated = current.stream().filter(candidate -> sameResource(saved, candidate)).toList();
      if (relocated.size() != 1 || !consumed.add(relocated.getFirst())) return List.of();
    }
    for (int i = 0; i < current.size(); i++) {
      if (!consumed.contains(current.get(i)) && !installedCopy(change, bases.get(i))) return List.of();
    }
    return current;
  }

  private boolean runtimeEquivalent(final RecipeChange change, final List<RecipeDefinition> bases,
                                    final List<OriginalRecipeReference> current) {
    if (change.originals().size() != 1 || bases.size() != 1) return false;
    final var before = change.originals().getFirst();
    final var now = current.getFirst();
    final String raw = change.metadata().get(RUNTIME_ORIGINAL);
    if (!new RuntimeRecipeBase().matches(before.source()) || !before.source().equals(now.source())
        || raw == null || !before.contentHash().equals(OriginalRecipeReference.hash(raw))) return false;
    try {
      return json.read(raw).equals(json.read(bases.getFirst().rawJson()));
    } catch (java.io.IOException invalid) {
      return false;
    }
  }

  private boolean sameResource(final OriginalRecipeReference saved, final OriginalRecipeReference current) {
    final var before = saved.source();
    final var now = current.source();
    return (before.type() == SourceType.VANILLA_ASSET || before.type() == SourceType.MOD_JAR)
        && before.type() == now.type() && before.internalPath().equals(now.internalPath())
        && new HashSet<>(before.archiveModIds()).equals(new HashSet<>(now.archiveModIds()))
        && (before.type() != SourceType.MOD_JAR || !before.archiveModIds().isEmpty()
        || Objects.equals(before.archivePath().getFileName(), now.archivePath().getFileName()))
        && saved.contentHash().equals(current.contentHash());
  }

  private boolean installedCopy(final RecipeChange change, final RecipeDefinition base) {
    if (change.type() != RecipeChangeType.UPDATE || change.replacement().size() != 1
        || base.source().type() != SourceType.DATAPACK
        || change.originals().stream().noneMatch(ref -> ref.source().internalPath().equals(base.source().internalPath())))
      return false;
    try {
      return json.read(change.replacement().getFirst().rawJson()).equals(json.read(base.rawJson()));
    } catch (java.io.IOException invalid) {
      return false;
    }
  }
}
