package dev.recipeeditor.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeOutput;
import dev.recipeeditor.recipeengine.RecipeParseContext;
import dev.recipeeditor.recipeengine.editor.VanillaStackFormat;

import java.util.Set;

public final class StonecuttingRecipeParser extends AbstractVanillaRecipeParser {
  public StonecuttingRecipeParser() {
    this(VanillaStackFormat.LEGACY_STACK);
  }

  public StonecuttingRecipeParser(final VanillaStackFormat schema) {
    super(schema, Set.of("stonecutting"), schema.componentStack() ? Set.of("ingredient", "result") : Set.of("ingredient", "result", "count"));
  }

  @Override
  protected void parseBody(final JsonNode json, final Draft draft, final RecipeParseContext context) {
    draft.inputs.add(ingredient(json.path("ingredient"), draft));
    if (schema.componentStack()) {
      draft.outputs.add(output(json.path("result"), false, false, draft));
      return;
    }
    if (!json.path("result").isTextual())
      throw new IllegalArgumentException("1.20.1 stonecutting result must be a string");
    draft.outputs.add(new RecipeOutput.Fixed(ResourceLocation.parse(json.path("result").asText()), positiveInteger(json.path("count"), "count"), false, json.path("result").toString()));
  }
}
