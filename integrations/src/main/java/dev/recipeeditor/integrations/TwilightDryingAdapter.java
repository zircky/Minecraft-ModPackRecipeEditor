package dev.recipeeditor.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.api.*;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.*;
import dev.recipeeditor.recipeengine.editor.RecipeFormService;
import dev.recipeeditor.recipeengine.editor.VanillaStackFormat;

import java.util.*;

final class TwilightDryingAdapter implements ModdedRecipeAdapter {
  private final ResourceLocation type = ResourceLocation.parse("twilightforest:drying");
  private final RecipeFormService forms = new RecipeFormService();
  private final RecipeParser parser = new AbstractVanillaRecipeParser(VanillaStackFormat.COMPONENT_STACK,
      Set.of(), Set.of("input", "result", "filter_time")) {
    @Override
    protected void parseBody(final JsonNode json, final Draft draft, final RecipeParseContext context) {
      draft.inputs.add(ingredient(json.path("input"), draft));
      draft.outputs.add(output(json.path("result"), false, false, draft));
      positiveInteger(json.path("filter_time"), "Drying time");
    }
  };

  @Override
  public Map<ResourceLocation, ModdedRecipeType> types() {
    return Map.of(type, new ModdedRecipeType(type, Map.of("en_us", "Drying", "ru_ru", "Сушка"),
        Map.of("en_us", "Drying Rack", "ru_ru", "Сушилка")));
  }

  @Override
  public RecipeParseResult parse(final RecipeParseContext context) {
    return parser.parse(context);
  }

  @Override
  public RecipeMachineLayout layout(final RecipeDefinition recipe) {
    final var fields = forms.fields(recipe.rawJson());
    final var groups = List.of(
        new Group("Input", Direction.INPUT, List.of(new Slot(SlotKind.ITEM, "Input", fields.get("input")))),
        new Group("Result", Direction.OUTPUT, List.of(new Slot(SlotKind.ITEM, "Result", fields.get("result")))));
    final var properties = new LinkedHashMap<String, String>();
    properties.put("Drying time (ticks)", fields.get("filter_time"));
    fields.forEach((key, value) -> {
      if (!Set.of("type", "input", "result", "filter_time").contains(key)) properties.put(key, value);
    });
    return new RecipeMachineLayout(Style.LINEAR, groups, properties, Optional.empty());
  }

  @Override
  public RecipeTypeCapabilities capabilities(final RecipeDefinition recipe) {
    return new RecipeTypeCapabilities(recipe.outputs().isEmpty() ? Set.of()
        : Set.of(RecipeTypeCapabilities.Feature.CAN_VIEW), "Drying Rack serializer layout");
  }
}
