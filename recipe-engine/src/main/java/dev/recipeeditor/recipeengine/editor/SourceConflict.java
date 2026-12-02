package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.core.ResourceLocation;

import java.util.List;

public record SourceConflict(ResourceLocation recipeId, String message, RecipeChange savedChange,
                             List<OriginalRecipeReference> currentSources, Kind kind) {
  public enum Kind {SOURCE_CHANGED, SOURCE_MISSING, AMBIGUOUS_SOURCE, LEGACY_SOURCE_REFERENCE, RUNTIME_MISMATCH, LINKED_CHANGE, ID_COLLISION}

  public SourceConflict(final ResourceLocation id, final String message, final RecipeChange saved, final List<OriginalRecipeReference> sources) {
    this(id, message, saved, sources, Kind.SOURCE_CHANGED);
  }

  public SourceConflict {
    currentSources = List.copyOf(currentSources);
  }
}
