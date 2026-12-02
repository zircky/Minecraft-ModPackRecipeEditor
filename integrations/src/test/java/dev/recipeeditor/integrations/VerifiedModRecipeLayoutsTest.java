package dev.recipeeditor.integrations;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.api.RecipeTypeCapabilities.Feature;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.registry.SourceType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class VerifiedModRecipeLayoutsTest {
  @Test
  void dryingPreservesTheModSerializerAndItsFilterTime() {
    final var adapter = new TwilightDryingAdapter();
    final var context = context("minecraft:dead_bubble_coral", "twilightforest:drying", """
        {"type":"twilightforest:drying","filter_time":40,
         "input":{"item":"minecraft:bubble_coral"},"result":{"count":1,"id":"minecraft:dead_bubble_coral"}}
        """);
    final var recipe = adapter.parse(context).recipe();
    assertEquals(RecipeParseStatus.PARSED, recipe.status());
    assertEquals(context.rawJson(), recipe.rawJson());
    assertEquals("40", adapter.layout(recipe).properties().get("Drying time (ticks)"));
    assertTrue(new Minecraft1211Integration().parsers().stream().anyMatch(parser -> parser.supports(
        ResourceLocation.parse("twilightforest:drying"))));
    assertEquals(ResourceLocation.parse("minecraft:dead_bubble_coral"),
        assertInstanceOf(RecipeOutput.Fixed.class, recipe.outputs().getFirst()).id());
  }

  @Test
  void nextTierUpgradeRetainsItsCraftingGridAndNeoForgeConditions() {
    final var adapter = new SophisticatedUpgradeAdapter();
    final var context = context("sophisticatedbackpacks:advanced_refill_upgrade", "sophisticatedcore:upgrade_next_tier", """
        {"type":"sophisticatedcore:upgrade_next_tier","pattern":[" D ","GFG","RRR"],
         "key":{"D":{"tag":"c:gems/diamond"},"G":{"tag":"c:ingots/gold"},"R":{"tag":"c:dusts/redstone"},
                "F":{"item":"sophisticatedbackpacks:refill_upgrade"}},
         "result":{"count":1,"id":"sophisticatedbackpacks:advanced_refill_upgrade"},
         "neoforge:conditions":[{"type":"sophisticatedcore:item_enabled",
                                "itemRegistryName":"sophisticatedbackpacks:advanced_refill_upgrade"}]}
        """);
    final var recipe = adapter.parse(context).recipe();
    final var layout = adapter.layout(recipe);
    assertEquals(context.type(), recipe.type());
    assertEquals(context.rawJson(), recipe.rawJson());
    assertEquals(9, layout.groups().getFirst().slots().size());
    assertTrue(layout.groups().getFirst().slots().get(4).rawJson().contains("sophisticatedbackpacks:refill_upgrade"));
    assertTrue(layout.properties().get("neoforge:conditions").contains("sophisticatedcore:item_enabled"));
    assertTrue(adapter.capabilities(recipe).supports(Feature.CAN_VIEW));
    assertFalse(adapter.capabilities(recipe).supports(Feature.CAN_EDIT));
  }

  private RecipeParseContext context(final String id, final String type, final String json) {
    return new RecipeParseContext(ResourceLocation.parse(id), new RecipeTypeDefinition(type),
        new RecipeSource(SourceType.MOD_JAR, List.of(), Path.of("fixture.jar"), "recipe.json", "fixture"), json);
  }
}
