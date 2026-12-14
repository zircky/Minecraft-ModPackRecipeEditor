package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;

import dev.recipeeditor.companionprotocol.ItemPreviewRequest;
import dev.recipeeditor.recipeengine.IngredientDefinition;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeOutput;

import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class RecipePreviewVariants {
  List<ItemPreviewRequest> collect(final List<RecipeDefinition> recipes) {
    return collect(recipes, List.of());
  }

  List<ItemPreviewRequest> collect(final List<RecipeDefinition> recipes, final List<RecipeDefinition> observed) {
    final var result = new LinkedHashSet<ItemPreviewRequest>();
    final var visitedStacks = new HashSet<String>();
    collect(recipes, result, visitedStacks);
    collect(observed, result, visitedStacks);
    return List.copyOf(result);
  }

  private void collect(final List<RecipeDefinition> recipes, final Set<ItemPreviewRequest> result, final Set<String> visitedStacks) {
    for (final var recipe : recipes) {
      recipe.inputs().forEach(input -> ingredient(input, result, visitedStacks, 0));
      recipe.layout().slots().values().forEach(input -> ingredient(input, result, visitedStacks, 0));
      for (final var output : recipe.outputs()) {
        if (output instanceof RecipeOutput.Fixed fixed) add(fixed.rawDetails(), result, visitedStacks);
        if (output instanceof RecipeOutput.Capability capability && capability.capability().equals("item"))
          add(capability.rawDetails(), result, visitedStacks);
      }
      recipe.layout().machine().ifPresent(layout -> layout.groups().forEach(group -> group.slots().forEach(slot -> add(slot.rawJson(), result, visitedStacks))));
    }
  }

  private void ingredient(final IngredientDefinition input, final Set<ItemPreviewRequest> result,
                          final Set<String> visitedStacks, final int depth) {
    if (depth > 16) return;
    switch (input) {
      case IngredientDefinition.Alternatives alternatives ->
          alternatives.choices().forEach(child -> ingredient(child, result, visitedStacks, depth + 1));
      case IngredientDefinition.Sized sized -> {
        add(sized.rawJson(), result, visitedStacks);
        ingredient(sized.ingredient(), result, visitedStacks, depth + 1);
      }
      case IngredientDefinition.Custom custom -> add(custom.rawJson(), result, visitedStacks);
      case IngredientDefinition.Unknown unknown -> add(unknown.rawJson(), result, visitedStacks);
      default -> {
      }
    }
  }

  private void add(final String raw, final Set<ItemPreviewRequest> result, final Set<String> visitedStacks) {
    if ((!raw.contains("\"nbt") && !raw.contains("\"components")) || !visitedStacks.add(raw)) return;
    add(RecipeSlotContent.parseResult(raw), result);
  }

  private void add(final RecipeSlotContent slot, final Set<ItemPreviewRequest> result) {
    for (final var option : slot.alternatives()) add(option, result);
    if (slot.kind() != RecipeSlotContent.Kind.ITEM || (slot.nbt().isEmpty() && slot.components().isEmpty())) return;
    try {
      result.add(slot.components().isEmpty() ? new ItemPreviewRequest(slot.id().toString(), 64, "nbt", slot.nbt())
          : new ItemPreviewRequest(slot.id().toString(), 64, "components", slot.components()));
    } catch (IllegalArgumentException unsupported) { /* The original payload remains in the recipe. */ }
  }
}
