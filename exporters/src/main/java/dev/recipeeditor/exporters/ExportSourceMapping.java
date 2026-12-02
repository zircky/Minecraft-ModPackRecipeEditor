package dev.recipeeditor.exporters;

import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.RecipeProvenance;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.RecipeSourceResolver;
import dev.recipeeditor.recipeengine.editor.OriginalRecipeReference;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Shared by the planner and wizard: saved bases and derived-from locations are all retained.
 */
public final class ExportSourceMapping {
  public RecipeProvenance resolve(final RecipeChange change, final RecipeIndex index, final Path project) {
    return resolve(change, index, project, false);
  }

  public RecipeProvenance resolve(final RecipeChange change, final RecipeIndex index, final Path project, final boolean blocked) {
    final var bases = change.originals().stream().map(OriginalRecipeReference::source).toList();
    final var derived = new LinkedHashSet<RecipeSource>();
    index.findById(change.id()).forEach(recipe -> derived.add(recipe.source()));
    change.replacement().forEach(recipe -> derived.add(recipe.source()));
    return new RecipeSourceResolver().project(change.id(), bases, List.copyOf(derived), project, change.type() == RecipeChangeType.DELETE, blocked);
  }
}
