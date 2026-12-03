package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.*;
import dev.recipeeditor.recipeengine.RecipeMachineLayout;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static dev.recipeeditor.ui.GregTechMachineSlots.Category.*;
import static org.junit.jupiter.api.Assertions.*;

final class GregTechMachineSlotsTest {
  @Test
  void emptyCellsUseIndependentCapacitiesAndDenseCodecArrays() {
    final var capacities = new GregTechMachineSlots();
    final var machine = machine(Map.of("inputs.item", 9, "inputs.fluid", 3, "outputs.item", 0, "outputs.fluid", 2));
    final var mapper = new GregTechRecipeMapper();
    final var editing = new GregTechSlotEditing();
    String raw = """
        {"type":"gtceu:fixture","duration":360,"data":{"ebf_temp":3900},
         "inputs":{"item":[{"content":{"type":"gtceu:circuit","configuration":4}},{"content":{"item":"test:ore"}}]},
         "outputs":{"fluid":[{"content":{"amount":144,"value":{"fluid":"test:bronze"}}}]}}
        """;
    final var emptyModel = new RecipeLayoutModel("gtceu:fixture", RecipeLayoutProvider.Kind.PROCESSING, List.of(),
        RecipeSlotContent.parse(""), false, Map.of(), Optional.of(new RecipeMachineLayout(Style.BATCH, List.of(), Map.of(), Optional.empty())));
    final var groups = capacities.apply(emptyModel, machine).machine().orElseThrow().groups();
    assertEquals(Map.of("Item inputs", 9, "Fluid inputs", 3, "Fluid outputs", 2),
        groups.stream().collect(java.util.stream.Collectors.toMap(Group::label, group -> group.slots().size())));
    assertEquals(2, capacities.editIndex(ITEM_INPUT, machine, mapper.object(raw), 8).orElseThrow());
    assertEquals(0, capacities.editIndex(FLUID_INPUT, machine, mapper.object(raw), 2).orElseThrow());
    assertEquals(1, capacities.editIndex(FLUID_OUTPUT, machine, mapper.object(raw), 1).orElseThrow());
    assertTrue(capacities.editIndex(ITEM_OUTPUT, machine, mapper.object(raw), 0).isEmpty());
    for (int i = 2; i < 9; i++) {
      raw = editing.replace(raw, "inputs", "item", capacities.editIndex(ITEM_INPUT, machine, mapper.object(raw), 8).orElseThrow(),
          9, "{\"item\":\"test:ore\"}", i);
    }
    raw = editing.replace(raw, "inputs", "fluid", 0, 3, "{\"fluid\":\"test:water\"}", 1000);
    var parsed = mapper.object(raw);
    assertEquals(9, ITEM_INPUT.entries(parsed).size());
    assertEquals(1, FLUID_INPUT.entries(parsed).size());
    assertEquals(4, ITEM_INPUT.entries(parsed).get(0).at("/content/configuration").intValue());
    assertEquals(3900, parsed.at("/data/ebf_temp").intValue());
    assertTrue(capacities.editIndex(ITEM_INPUT, machine, parsed, 9).isEmpty());
    assertTrue(capacities.violations(machine, parsed).isEmpty());
    assertEquals(List.of("Item inputs capacity exceeded. Used: 9, maximum: 8"),
        capacities.violations(machine(Map.of("inputs.item", 8)), parsed));
    parsed = mapper.object(editing.remove(raw, "inputs", "item", 2));
    assertEquals(8, capacities.editIndex(ITEM_INPUT, machine, parsed, 8).orElseThrow());
    assertTrue(capacities.editIndex(ITEM_INPUT, machine(Map.of()), parsed, 8).isEmpty());
  }

  private GregTechMachineCatalog.Machine machine(final Map<String, Integer> limits) {
    return new GregTechMachineCatalog.Machine(ResourceLocation.parse("addon:fixture"), "Fixture", "addon", "7.5.3", limits);
  }
}
