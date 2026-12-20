package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeDefinition;

import java.util.*;
import java.util.stream.Stream;

/**
 * One source projection. Type buckets reference the same immutable recipe definitions.
 */
final class PreparedRecipeRows {
  private final Map<ResourceLocation, List<RecipeDefinition>> rows = new LinkedHashMap<>();
  private final Map<String, Map<ResourceLocation, ArrayList<RecipeDefinition>>> byType = new TreeMap<>();

  private final Map<Boolean, RecipeFilterIndex> filters = new HashMap<>();

  RecipeFilterIndex filters(boolean hideDeleted, java.util.function.Supplier<RecipeFilterIndex> build) {
    return filters.computeIfAbsent(hideDeleted, ignored -> build.get());
  }

  PreparedRecipeRows(final List<RecipeDefinition> initial) {
    for (final var recipe : initial) {
      dev.recipeeditor.core.io.SafeFiles.checkCancelled();
      rows.computeIfAbsent(recipe.id(), ignored -> new ArrayList<>()).add(recipe);
      index(recipe);
    }
  }

  private void index(final RecipeDefinition recipe) {
    byType.computeIfAbsent(recipe.type().displayId(), ignored -> new LinkedHashMap<>())
        .computeIfAbsent(recipe.id(), ignored -> new ArrayList<>()).add(recipe);
  }

  List<RecipeDefinition> replace(final ResourceLocation id, final List<RecipeDefinition> next) {
    filters.clear();
    final var old = rows.remove(id);
    if (old != null) for (final var recipe : old) {
      final String type = recipe.type().displayId();
      final var bucket = byType.get(type);
      if (bucket != null) {
        bucket.remove(id);
        if (bucket.isEmpty()) byType.remove(type);
      }
    }
    if (!next.isEmpty()) {
      rows.put(id, next);
      next.forEach(this::index);
    }
    return old == null ? List.of() : old;
  }

  Stream<RecipeDefinition> candidates(final String type, final Set<ResourceLocation> scope) {
    final Map<ResourceLocation, ? extends List<RecipeDefinition>> candidates = type.isEmpty() ? rows : byType.getOrDefault(type, Map.of());
    return candidates.entrySet().stream().filter(entry -> scope == null || scope.contains(entry.getKey()))
        .flatMap(entry -> entry.getValue().stream());
  }

  List<String> types() {
    return List.copyOf(byType.keySet());
  }

  List<RecipeDefinition> find(final ResourceLocation id) {
    return rows.getOrDefault(id, List.of());
  }
}
