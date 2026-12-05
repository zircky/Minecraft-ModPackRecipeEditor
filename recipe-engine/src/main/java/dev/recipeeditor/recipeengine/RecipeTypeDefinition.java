package dev.recipeeditor.recipeengine;

import dev.recipeeditor.core.ResourceLocation;

import java.util.Optional;

public record RecipeTypeDefinition(String rawId) {
  public static final String STORAGE_CELL_DISASSEMBLY = "ae2:storage_cell_disassembly";

  public static boolean isRecipe(final String id) {
    return switch (id) {
      case "ae2:matter_cannon", "ae2:remove_item_upgrade", "ae2:facade", "ae2:add_item_upgrade" -> false;
      case null -> true;
      default -> true;
    };
  }

  public RecipeTypeDefinition {
    java.util.Objects.requireNonNull(rawId);
  }

  public String displayId() {
    return location().map(ResourceLocation::toString).orElse(rawId);
  }

  public Optional<ResourceLocation> location() {
    try {
      return Optional.of(ResourceLocation.parse(rawId));
    } catch (IllegalArgumentException error) {
      return Optional.empty();
    }
  }
}
