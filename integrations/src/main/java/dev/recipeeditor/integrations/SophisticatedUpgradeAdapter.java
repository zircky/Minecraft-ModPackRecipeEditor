package dev.recipeeditor.integrations;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.api.*;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.*;
import dev.recipeeditor.recipeengine.editor.RecipeFormService;
import dev.recipeeditor.recipeengine.editor.VanillaStackFormat;

import java.util.*;

final class SophisticatedUpgradeAdapter implements ModdedRecipeAdapter {
  private final ResourceLocation type = ResourceLocation.parse("sophisticatedcore:upgrade_next_tier");
  private final RecipeFormService forms = new RecipeFormService();
  private final RecipeParser shaped = new ShapedRecipeParser(VanillaStackFormat.COMPONENT_STACK);

  @Override
  public Map<ResourceLocation, ModdedRecipeType> types() {
    return Map.of(type, new ModdedRecipeType(type, Map.of("en_us", "Upgrade to Next Tier", "ru_ru", "Улучшение до следующего уровня"),
        Map.of("en_us", "Crafting Table", "ru_ru", "Верстак")));
  }

  @Override
  public RecipeParseResult parse(final RecipeParseContext context) {
    return shaped.parse(context);
  }

  @Override
  public RecipeMachineLayout layout(final RecipeDefinition recipe) {
    final var grid = forms.grid(recipe.rawJson());
    final var slots = new ArrayList<Slot>(9);
    final var positions = new ArrayList<Position>(10);
    for (int i = 0; i < grid.size(); i++) {
      slots.add(new Slot(SlotKind.ITEM, "Crafting ingredient", grid.get(i), i, "", ""));
      positions.add(new Position("Inputs", i, i % 3, i / 3));
    }
    positions.add(new Position("Result", 0, 4, 1));
    final var groups = List.of(new Group("Inputs", Direction.INPUT, slots),
        new Group("Result", Direction.OUTPUT, List.of(new Slot(SlotKind.ITEM, "Upgraded item",
            forms.fields(recipe.rawJson()).get("result"), 0, "", ""))));
    final var properties = new LinkedHashMap<String, String>();
    recipe.properties().forEach(property -> properties.put(property.name(), property.rawValue()));
    return new RecipeMachineLayout(Style.LINEAR, groups, properties, Optional.empty(),
        Optional.of(new Geometry(positions, 3, 1, "Sophisticated Core shaped upgrade serializer")), Map.of(), Map.of());
  }

  @Override
  public RecipeTypeCapabilities capabilities(final RecipeDefinition recipe) {
    return new RecipeTypeCapabilities(recipe.outputs().isEmpty() ? Set.of()
        : Set.of(RecipeTypeCapabilities.Feature.CAN_VIEW), "The upgrade serializer carries previous stack data during crafting");
  }
}
