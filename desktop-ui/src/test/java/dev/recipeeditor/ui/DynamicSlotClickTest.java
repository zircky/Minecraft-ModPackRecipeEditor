package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.SlotKind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class DynamicSlotClickTest {
  @Test
  void lowRoleItemFluidAndChemicalReferencesCanBeChangedWithoutAProbe() {
    final var root = JsonParser.parseString("""
        {"type":"mekanism:chemical_infusing","input":{"item":"minecraft:amethyst_block"},
         "inputFluid":{"fluid":"minecraft:water","amount":10},
         "chemical_input":{"chemical":"mekanism:hydrogen","amount":1},
         "result":{"id":"minecraft:amethyst_shard","count":3},"processing_time":150}
        """).getAsJsonObject();
    final var slots = new InferredRecipeSlots().find(root);
    for (final var slot : slots) {
      assertTrue(slot.pickable(), slot.pointer());
      assertFalse(slot.editable(), slot.pointer());
      final String replacement = switch (slot.kind()) {
        case ITEM -> "minecraft:stone";
        case FLUID -> "minecraft:lava";
        case CHEMICAL -> "mekanism:oxygen";
        default -> throw new AssertionError(slot.kind());
      };
      final var next = JsonParser.parseString(slot.replace(root.toString(), ResourceLocation.parse(replacement), 2, false));
      final var after = new InferredRecipeSlots().find(next.getAsJsonObject()).stream()
          .filter(candidate -> candidate.pointer().equals(slot.pointer())).findFirst().orElseThrow();
      assertEquals(replacement, after.reference().toString());
      if (!slot.amountKey().isEmpty()) assertEquals(2, after.amount());
      assertEquals(root.get("processing_time"), next.getAsJsonObject().get("processing_time"));
    }
    assertEquals(4, slots.size());
    assertTrue(slots.stream().anyMatch(slot -> slot.kind() == SlotKind.CHEMICAL));
  }

  @Test
  void structuredSlotReplacementKeepsWrappersAndRejectsWrongShapes() {
    final var root = JsonParser.parseString("""
        {"type":"fixture:process","ingredients":[{"type":"neoforge:intersection","children":[{"tag":"c:ores"}]}],
         "result":{"Name":"minecraft:air"},"processing_time":150}
        """).getAsJsonObject();
    final var slots = new InferredRecipeSlots().find(root);
    assertEquals(2, slots.size());
    for (final var slot : slots) {
      assertFalse(slot.pickable());
      assertTrue(slot.structuredEditable());
      assertThrows(IllegalArgumentException.class, () -> slot.replaceStructured(root.toString(), JsonParser.parseString("[]")));
    }
    final var block = slots.stream().filter(slot -> slot.kind() == SlotKind.BLOCK).findFirst().orElseThrow();
    final var changed = JsonParser.parseString(block.replaceStructured(root.toString(),
        JsonParser.parseString("{\"Name\":\"minecraft:stone\"}"))).getAsJsonObject();
    assertEquals(root.get("ingredients"), changed.get("ingredients"));
    assertEquals(root.get("processing_time"), changed.get("processing_time"));
  }
}
