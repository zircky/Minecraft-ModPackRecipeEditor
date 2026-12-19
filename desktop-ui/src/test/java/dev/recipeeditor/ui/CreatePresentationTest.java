package dev.recipeeditor.ui;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CreatePresentationTest {
  @Test void gridChangesOnlySelectedCellAndPrunesKeys() {
    var root = JsonParser.parseString("""
        {"pattern":["AABA","   A"], "key":{"A":{"item":"x:a"},"B":{"item":"x:b"}},"other":5}
        """).getAsJsonObject();
    CreateRecipeView.cell(root, 2, root.getAsJsonObject("key").get("A"));
    assertEquals("AAAA", root.getAsJsonArray("pattern").get(0).getAsString());
    assertFalse(root.getAsJsonObject("key").has("B"));
    CreateRecipeView.cell(root, 0, new JsonObject());
    assertEquals("BAAA", root.getAsJsonArray("pattern").get(0).getAsString());
    CreateRecipeView.cell(root, 0, null);
    assertEquals(" AAA", root.getAsJsonArray("pattern").get(0).getAsString());
    CreateRecipeView.resize(root, 1, 1);
    assertEquals("     ", root.getAsJsonArray("pattern").get(2).getAsString());
    CreateRecipeView.resize(root, -1, -1);
    assertThrows(IllegalArgumentException.class, () -> CreateRecipeView.resize(root, 0, 6));
    assertEquals(5, root.get("other").getAsInt());
  }

  @Test void exactThenLongestPrefixAndUserPriority() throws Exception {
    final var json = new com.fasterxml.jackson.databind.ObjectMapper();
    final var rules = RecipeTypePresentation.parse(json.readTree("""
        {"mod:*":{"chanceScale":"gtDivide"},"mod:cut*":{"chanceScale":"fraction"},"mod:cut":{"chanceScale":"percent"}}
        """), fail -> { throw new AssertionError(fail); });
    assertEquals("percent", RecipeTypePresentation.resolve(rules, Map.of(), "mod:cut", "").chanceScale());
    assertEquals("fraction", RecipeTypePresentation.resolve(rules, Map.of(), "mod:cutter", "").chanceScale());
    assertEquals("gtDivide", RecipeTypePresentation.resolve(rules, Map.of("mod:mill", rules.get("mod:cut")), "mod:mill", "").chanceScale());
    assertThrows(IllegalArgumentException.class, () -> RecipeTypePresentation.parse(json.readTree("""
        {"mod:*bad":{}}
        """), ignored -> {}));
  }

  @Test void scaleAndWeight() {
    assertEquals("create:mechanical_saw", CreateRecipeView.action("create:cutting")[1]);
    assertEquals("gtDivide", RecipeTypePresentation.get("gtceu:a", "").chanceScale());
    assertEquals("weight", RecipeTypePresentation.get("create:sequenced_assembly", "").chanceScale());
    var profile = new DynamicSlotProfile();
    var row = new JsonObject();
    row.addProperty("chance", 0);
    profile.observe(row, List.of());
    assertEquals("noData", profile.scale(RecipeTypePresentation.get("x:y",""), row));
    var results = JsonParser.parseString("""
        [{"chance":120},{"chance":29},{}]
        """).getAsJsonArray();
    assertEquals("80%", CreateRecipeView.percent(results.get(0).getAsJsonObject(), CreateRecipeView.total(results)));
    results.get(0).getAsJsonObject().addProperty("chance", 30);
    assertEquals("50%", CreateRecipeView.percent(results.get(0).getAsJsonObject(), CreateRecipeView.total(results)));
  }
}
