package dev.recipeeditor.ui;

import com.google.gson.*;
import dev.recipeeditor.core.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AstralRecipeViewTest {
  private static JsonObject object(String text) {
    return JsonParser.parseString(text).getAsJsonObject();
  }

  @Test void altarAndRelaysShareSymbolsButEditingOneCellNeverRewritesAnother() {
    var grid = object("""
        {"key":{"M":{"type":"item","ingredient":{"item":"test:marble"}}},
         "pattern":["M  ","   ","   "],"relay_pattern":["M    ","     ","     ","     ","     "],"unknown":17}
        """);
    var marble = grid.getAsJsonObject("key").getAsJsonObject("M");
    var fluid = object("""
        {"type":"fluid","ingredient":{"ingredient":{"fluid":"minecraft:water"},"amount":500}}
        """);
    AstralRecipeView.cell(grid, "pattern", 0, fluid);
    assertEquals("A  ", grid.getAsJsonArray("pattern").get(0).getAsString());
    assertEquals(marble, grid.getAsJsonObject("key").get("M"));
    AstralRecipeView.cell(grid, "relay_pattern", 24, fluid.deepCopy());
    assertEquals("    A", grid.getAsJsonArray("relay_pattern").get(4).getAsString());
    AstralRecipeView.cell(grid, "pattern", 0, null);
    assertEquals(fluid, grid.getAsJsonObject("key").get("A"));
    AstralRecipeView.cell(grid, "relay_pattern", 24, null);
    assertFalse(grid.getAsJsonObject("key").has("A"));
    assertEquals(17, grid.get("unknown").getAsInt());
    var before = grid.deepCopy();
    assertThrows(IllegalArgumentException.class, () -> AstralRecipeView.cell(grid, "relay_pattern", 12, marble));
    assertEquals(before, grid);
  }

  @Test void fluidAmountStaysOnTheWrapper() {
    var original = object("""
        {"amount":6,"ingredient":{"fluid":"minecraft:water","opaque":true},"metadata":42}
        """);
    var choice = new IngredientPicker.Selection(ResourceLocation.parse("minecraft:lava"), false, 12, "", null, null, null, false);
    assertEquals(object("""
        {"amount":12,"ingredient":{"fluid":"minecraft:lava","opaque":true},"metadata":42}
        """), AstralRecipeView.replace(original, true, false, choice));
    assertEquals(6, original.get("amount").getAsInt());
    assertEquals("minecraft:lava", AstralRecipeView.replace(new JsonPrimitive("minecraft:water"), true, false, choice).getAsString());
  }

  @Test void itemTagAndComponentData() {
    var choice = new IngredientPicker.Selection(ResourceLocation.parse("c:stones"), true, 3, "", null, null, null, false);
    assertEquals(object("""
        {"ingredient":{"tag":"c:stones"},"count":3}
        """), AstralRecipeView.replace(object("""
        {"ingredient":{"item":"minecraft:stone"},"count":2}
        """), false, false, choice));
    var result = object("""
        {"id":"test:a","count":1,"components":{"test:key":3}}
        """);
    var output = new IngredientPicker.Selection(ResourceLocation.parse("test:b"), false, 2, "", null, null, null, false);
    assertEquals(object("""
        {"id":"test:b","count":2,"components":{"test:key":3}}
        """), AstralRecipeView.replace(result, false, true, output));
  }
  @Test void reactionOddsDependOnAvailableAmountsInEitherOrder() {
    var sample = object("""
        {"reactant_a":{"ingredient":{"fluid":"minecraft:water"},"amount":6},
         "reactant_b":{"ingredient":{"fluid":"minecraft:lava"},"amount":6}}
        """);
    var reverse = object("""
        {"reactant_a":{"ingredient":{"fluid":"minecraft:lava"},"amount":100},
         "reactant_b":{"ingredient":{"fluid":"minecraft:water"},"amount":100}}
        """);
    assertTrue(AstralInteraction.matches(reverse, sample));
    assertFalse(AstralInteraction.matches(sample, reverse));
    assertEquals("10.00%", new AstralInteraction(9, true).percentage(1));
    assertEquals("66.67%", new AstralInteraction(3, true).percentage(6));
    assertEquals("98.00%", new AstralInteraction(1, true).percentage(49));
    assertEquals("100.00%", new AstralInteraction(0, true).percentage(1));
    assertEquals("—", new AstralInteraction(0, false).percentage(1));
  }

  @Test void chanceEditDoesNotInventFractionalWeights() {
    var odds = new AstralInteraction(3, true);
    assertEquals(3, odds.weight("50", 6));
    assertEquals(6, odds.weight("66,67", 3));
    assertThrows(IllegalArgumentException.class, () -> odds.weight("51", 6));
    assertThrows(IllegalArgumentException.class, () -> odds.weight("100", 6));
    assertThrows(IllegalArgumentException.class, () -> odds.weight("0", 6));
  }

  @Test void sizedFluidEditAndResultEditPreserveMetadata() {
    var fluid = object("""
        {"amount":6,"ingredient":{"fluid":"minecraft:water"}}
        """);
    var choice = new IngredientPicker.Selection(ResourceLocation.parse("minecraft:lava"), false, 100, "", null, null, null, false);
    assertEquals(object("""
        {"amount":100,"ingredient":{"fluid":"minecraft:lava"}}
        """), AstralRecipeView.replace(fluid, true, false, choice));
    assertEquals(6, fluid.get("amount").getAsInt());
  }
}
