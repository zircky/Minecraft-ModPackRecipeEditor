package dev.recipeeditor.exporters;

import dev.recipeeditor.recipeengine.editor.OriginalRecipeReference;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import dev.recipeeditor.recipeengine.editor.RecipeLoadConditions;

final class ExportConditions {
  private ExportConditions() {}

  static boolean applies(final RecipeChange change, final ExportContext context) {
    return change.type() != RecipeChangeType.DELETE && (change.replacement().stream()
        .anyMatch(recipe -> RecipeLoadConditions.present(recipe.rawJson()))
        || context.originals().findById(change.id()).stream()
            .anyMatch(recipe -> RecipeLoadConditions.present(recipe.rawJson())));
  }

  static String json(final RecipeChange change, final ExportContext context) {
    final var replacement = change.replacement().getFirst().rawJson();
    if (change.type() == RecipeChangeType.CREATE) return replacement;
    final var originals = context.originals().findById(change.id()).stream()
        .filter(recipe -> change.originals().contains(OriginalRecipeReference.from(recipe))).toList();
    if (originals.size() == 1) return RecipeLoadConditions.preserve(originals.getFirst().rawJson(), replacement);
    if (applies(change, context)) throw new IllegalArgumentException("Resolve the original recipe source before exporting loader conditions");
    return replacement;
  }
}
