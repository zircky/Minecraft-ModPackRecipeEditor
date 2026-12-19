package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

final class DynamicSlotProfileTest {
  private final InferredRecipeSlots inference = new InferredRecipeSlots();
  private final DynamicSlotProfile profile = new DynamicSlotProfile();
  private final RecipeTypePresentation config = RecipeTypePresentation.get("fixture:machine", "");

  private JsonObject observe(String json) {
    final var root = JsonParser.parseString(json).getAsJsonObject();
    profile.observe(root, inference.find(root));
    return root;
  }

  @Test void observedMaximumCreatesOnlyVirtualSlotsUntilSelection() {
    final var shortRow = observe("""
        {"results":[{"id":"test:a"}],"data":{"keep":true}}
        """);
    final var original = shortRow.deepCopy();
    observe("""
        {"results":[{"id":"test:a"},{"id":"test:b","chance":0.2},{"id":"test:c"}]}
        """);
    final var plus = profile.additions(shortRow, config, inference.find(shortRow));
    assertEquals(2, plus.size());
    assertEquals(original, shortRow);
    final var added = plus.getFirst().append(shortRow);
    assertEquals("/results/1", added.pointer());
    assertEquals(2, shortRow.getAsJsonArray("results").size());
    assertEquals(original, JsonParser.parseString(profile.remove(shortRow.toString(), added, config)));
    assertFalse(profile.removable(original, inference.find(original).getFirst(), config));
  }

  @Test void optionalFieldUsesTheObservedShape() {
    final var row = observe("""
        {"input":{"item":"test:a"}}
        """);
    observe("""
        {"input":{"item":"test:b"},"outputFluid":{"id":"test:steam","amount":250}}
        """);
    final var added = profile.additions(row, config, inference.find(row)).getFirst().append(row);
    assertEquals("/outputFluid", added.pointer());
    assertEquals(250, added.amount());
    assertTrue(profile.removable(row, added, config));
  }

  @Test void bottlingPromotesSingularAndDemotesWithoutKeepingBothKeys() {
    final var bottle = RecipeTypePresentation.get("immersiveengineering:bottling_machine", "");
    final var root = observe("""
        {"input":{"item":"test:base"},"results":[{"id":"test:one"}],"fluid":{"tag":"test:oil","amount":500}}
        """);
    observe("""
        {"inputs":[{"item":"test:a"},{"item":"test:b"}],"results":[{"id":"test:one"}],"fluid":{"tag":"test:oil","amount":500}}
        """);
    final var original = root.deepCopy();
    final var plus = profile.additions(root, bottle, inference.find(root));
    assertEquals(4, plus.size());
    final var added = plus.stream().filter(p -> p.group().equals("input")).findFirst().orElseThrow().append(root);
    assertFalse(root.has("input"));
    assertEquals(2, root.getAsJsonArray("inputs").size());
    assertEquals(original, JsonParser.parseString(profile.remove(root.toString(), added, bottle)));
  }

  @Test void opaqueReferenceDoesNotMakeRequiredInputOptional() {
    final var root = observe("""
        {"input":{"item":"test:base"}}
        """);
    observe("""
        {"input":{"type":"test:custom","data":1}}
        """);
    assertFalse(profile.removable(root, inference.find(root).getFirst(), config));
  }

  @Test void chanceConversionsAreExactAndBounded() {
    for (var pair : Map.of("fraction", "0.2", "gtDivide", "2000", "percent", "20").entrySet()) {
      final var chance = new SlotChance(List.of(), new BigDecimal(pair.getValue()), pair.getKey());
      assertEquals("20", chance.text());
      assertEquals("50", new SlotChance(List.of(), chance.encode("50"), pair.getKey()).text());
      for (var invalid : List.of("-1", "101", "nan", "1e3")) assertThrows(IllegalArgumentException.class, () -> chance.encode(invalid));
    }
    assertThrows(IllegalArgumentException.class, () -> new SlotChance(List.of(), BigDecimal.ONE, "gtDivide").encode("0.001"));
  }

  @Test void wrapperChanceChangesInPlaceAndContraryExampleDisablesInference() {
    final var row = observe("""
        {"ores":[{"output":{"id":"minecraft:clay"},"chance":0.2,"preserve":true}]}
        """);
    final var slot = inference.find(row).getFirst();
    final var chance = SlotChance.find(row, slot, profile.scale(config, row), true);
    assertEquals("20", chance.text());
    final var expected = row.deepCopy();
    expected.getAsJsonArray("ores").get(0).getAsJsonObject().addProperty("chance", 0.125);
    assertEquals(expected, JsonParser.parseString(chance.write(row.toString(), "12.5")));
    observe("""
        {"results":[{"id":"test:a","chance":120}]}
        """);
    assertNull(profile.scale(config, row));
    final var unknown = SlotChance.find(row, slot, null, true);
    assertFalse(unknown.known());
    assertEquals("0.2", unknown.text());
    assertThrows(IllegalArgumentException.class, () -> unknown.write(row.toString(), "25"));
  }
}
