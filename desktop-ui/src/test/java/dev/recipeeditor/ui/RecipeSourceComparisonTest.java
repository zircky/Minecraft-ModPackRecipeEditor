package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.recipeengine.editor.RecipeLoadConditions;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RecipeSourceComparisonTest {
  private static String difference(String jar, String game) {
    return RecipeSourceComparison.difference(jar, JsonParser.parseString(game));
  }

  @Test
  void firstStepExpansionRequiresExactTransitionalItemAndIngredient() {
    String raw = """
        {"type":"create:sequenced_assembly","ingredient":{"tag":"c:plates/gold"},
         "transitional_item":{"id":"create:incomplete"},"loops":5,
         "sequence":[{"ingredients":[{"item":"create:incomplete"},{"item":"create:cogwheel"}]}]}
        """;
    String step = "{\"item\":\"create:incomplete\"}";
    String expanded = raw.replace(step, "[" + step + ",{\"tag\":\"c:plates/gold\"}]");
    assertEquals("", difference(raw, expanded));
    assertTrue(difference(raw, expanded.replace("5", "6")).contains("/loops"));
    assertFalse(difference(raw, expanded.replace("gold\"}]", "iron\"}]")).isEmpty());
    assertFalse(difference(raw, expanded.replace("cogwheel", "shaft")).isEmpty());
    assertFalse(difference(raw, expanded.replace("incomplete", "wrong")).isEmpty());
  }

  @Test
  void compoundsKeepAllAlternativesAndLoaderConditions() {
    String raw = """
        {"neoforge:conditions":[{"type":"neoforge:mod_loaded","modid":"immersiveengineering"}],
         "type":"create:crushing","ingredients":[{"type":"neoforge:compound",
          "ingredients":[{"item":"immersiveengineering:slag"}]}]}
        """;
    String game = """
        {"ingredients":[[{"item":"immersiveengineering:slag"}]],"type":"create:crushing"}
        """;
    assertEquals("", difference(raw, game));
    assertFalse(difference(raw, game.replace("slag", "coke")).isEmpty());
    assertFalse(difference(raw.replace("compound\",", "compound\",\"custom\":true,"), game).isEmpty());
    assertEquals("immersiveengineering", RecipeSourceComparison.missingMod(raw, Set.of("create")));
    assertEquals("", RecipeSourceComparison.missingMod(raw, Set.of("create", "immersiveengineering")));
    assertEquals("", RecipeSourceComparison.missingMod(raw, Set.of()));
    var restored = JsonParser.parseString(RecipeLoadConditions.preserve(raw, game.replace("slag", "coke"))).getAsJsonObject();
    assertEquals(JsonParser.parseString(raw).getAsJsonObject().get("neoforge:conditions"), restored.get("neoforge:conditions"));
    assertTrue(restored.get("ingredients").toString().contains("coke"));
  }

  @Test
  void defaultsAreRestrictedToKnownSerializerPaths() {
    String raw = """
        {"type":"mekanism:mek_data","result":{"id":"example:pump"}}
        """;
    String game = """
        {"category":"misc","result":{"count":1,"id":"example:pump"},"type":"mekanism:mek_data"}
        """;
    assertEquals("", difference(raw, game));
    assertTrue(difference(raw, game.replace("1", "2")).contains("/result/count"));
    assertFalse(difference(raw.replace("mek_data", "other"), game.replace("mek_data", "other")).isEmpty());
    assertFalse(difference(raw, game.replace("misc", "equipment")).isEmpty());
    assertTrue(difference(raw, game.replace("misc\",", "misc\",\"custom\":true,")).contains("/custom"));
    assertFalse(difference("{}", "{\"custom\":null}").isEmpty());
    assertFalse(difference("{\"x\":9007199254740992}", "{\"x\":9007199254740993}").isEmpty());
    String infusion = """
        {"type":"apothic_enchanting:infusion","requirements":{"arcana":0,"eterna":10}}
        """;
    String encoded = infusion.replace("\"arcana\":0,", "").replace("10", "10.0");
    assertEquals("", difference(infusion, encoded));
    assertFalse(difference(infusion.replace(":0", ":1"), encoded).isEmpty());
  }
}
