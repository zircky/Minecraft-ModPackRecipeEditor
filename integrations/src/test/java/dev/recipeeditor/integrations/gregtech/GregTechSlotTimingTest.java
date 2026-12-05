package dev.recipeeditor.integrations.gregtech;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class GregTechSlotTimingTest {
  private final GregTechSlotEditing slots = new GregTechSlotEditing();
  private final GregTechRecipeMapper json = new GregTechRecipeMapper();

  @Test
  void preservesComplexContentAndOtherCapabilitiesWhenMovingInBothDirections() {
    final String original = """
        {"inputs":{"item":[{"content":{"type":"forge:nbt","item":"minecraft:stick","nbt":"{value:1}"},
          "chance":4000,"maxChance":10000,"tierChanceBoost":2,"extension":{"keep":true}}]},
         "tickInputs":{"eu":[{"content":16}]}}
        """;
    final var moved = json.object(slots.moveTiming(original, "inputs", "item", 0, 2, null, false));
    assertTrue(moved.path("inputs").isMissingNode());
    assertEquals(json.object(original).at("/inputs/item"), moved.at("/tickInputs/item"));
    assertEquals(16, moved.at("/tickInputs/eu/0/content").asInt());
    assertEquals(json.object(original), json.object(slots.moveTiming(moved.toString(), "tickInputs", "item", 0, 2, null, false)));
  }

  @Test
  void rejectsCapacityOverflowAndDifferentChanceLogic() {
    final String raw = """
        {"outputs":{"gtceu:item":[{"content":{"ingredient":{"item":"minecraft:iron_ingot"},"count":3},"chance":5000}]},
         "tickOutputs":{"gtceu:item":[{"content":{"ingredient":{"item":"minecraft:stick"},"count":1}}]},
         "outputChanceLogics":{"gtceu:item":"gtceu:or"},"tickOutputChanceLogics":{"gtceu:item":"gtceu:and"}}
        """;
    assertThrows(IllegalArgumentException.class, () -> slots.moveTiming(raw, "outputs", "item", 0, 3, 1, true));
    assertThrows(IllegalArgumentException.class, () -> slots.moveTiming(raw, "outputs", "item", 0, 3, 2, true));
  }
}
