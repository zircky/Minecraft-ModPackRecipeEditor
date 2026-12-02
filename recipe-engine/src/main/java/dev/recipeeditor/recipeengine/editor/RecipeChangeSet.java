package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.core.ResourceLocation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable project snapshot, separate from unsaved form state.
 */
public record RecipeChangeSet(Map<ResourceLocation, RecipeChange> changes) {
  public RecipeChangeSet {
    changes = Collections.unmodifiableMap(new LinkedHashMap<>(changes));
    changes.forEach((id, change) -> {
      if (!id.equals(change.id())) throw new IllegalArgumentException("Change key mismatch");
    });
  }

  public RecipeChangeSet() {
    this(Map.of());
  }
}
