package dev.recipeeditor.recipeengine;

import dev.recipeeditor.core.ResourceLocation;

public interface RecipeParser {
  boolean supports(ResourceLocation recipeType);

  default boolean supports(final RecipeParseContext context) {
    return context.type().location().filter(this::supports).isPresent();
  }

  RecipeParseResult parse(RecipeParseContext context);
}
