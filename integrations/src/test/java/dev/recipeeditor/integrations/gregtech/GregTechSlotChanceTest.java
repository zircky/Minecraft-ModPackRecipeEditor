package dev.recipeeditor.integrations.gregtech;

import com.fasterxml.jackson.databind.node.MissingNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class GregTechSlotChanceTest {
  private final GregTechRecipeMapper mapper = new GregTechRecipeMapper();
  private final GregTechSlotEditing slots = new GregTechSlotEditing();

  @Test
  void changesNestedNbtQuantityWithoutReplacingTheStackVariant() {
    final String raw = """
        {"type":"gtceu:macerator","inputs":{"item":[{"content":{"type":"gtceu:sized","count":1,
        "ingredient":{"type":"forge:nbt","item":"gtceu:turbine_rotor","count":1,
        "nbt":"{GT.PartStats:{Damage:8928,Material:\\"gtceu:iron\\"}}"}}}]}}
        """;
    final String pointer = "/inputs/item/0/content";
    final var original = mapper.object(raw).at(pointer);
    final var result = mapper.object(slots.replace(raw, "inputs", "item", 0, 1,
        "{\"item\":\"gtceu:turbine_rotor\"}", 3)).at(pointer);
    assertEquals(3, result.path("count").intValue());
    assertEquals(original.path("ingredient"), result.path("ingredient"));
    assertThrows(IllegalArgumentException.class, () -> slots.replace(raw, "inputs", "item", 0, 1,
        "{\"item\":\"minecraft:iron_ingot\"}", 3));
  }

  @Test
  void outputChanceRoundTripsAtExactScaleAndPreservesOtherOutputs() {
    final String raw = """
        {"type":"gtceu:autoclave","duration":12000,"outputs":{"item":[
            {"content":{"item":"gtceu:raw_crystal_chip"},"chance":2500,"tierChanceBoost":50,"other":"retained"},
            {"content":{"item":"minecraft:gold_ingot"},"chance":8500}]},"data":{"addon":"keep"}}
        """;
    final var original = mapper.object(raw);
    final var first = original.at("/outputs/item/0");
    final var chance = GregTechSlotChance.inspect("7.5.3", false, first).orElseThrow();
    assertEquals("25", chance.percent());
    final var updated = chance.change(GregTechSlotChance.Mode.CHANCED, "50", chance.boost());
    final var result = mapper.object(slots.replace(raw, "outputs", "item", 0, 2,
        "{\"item\":\"gtceu:raw_crystal_chip\"}", 1, updated));
    assertEquals(5000, result.at("/outputs/item/0/chance").intValue());
    assertEquals(50, result.at("/outputs/item/0/tierChanceBoost").intValue());
    assertEquals(first.path("other"), result.at("/outputs/item/0/other"));
    assertEquals(original.at("/outputs/item/1"), result.at("/outputs/item/1"));
    assertEquals(original.path("data"), result.path("data"));
    assertEquals(10000, updated.change(GregTechSlotChance.Mode.ALWAYS, "", 0).chance());
    assertThrows(IllegalArgumentException.class, () -> chance.change(GregTechSlotChance.Mode.NON_CONSUMABLE, "", 0));
  }

  @Test
  void precisionAndRoleConstraintsAreExplicit() {
    final var input = GregTechSlotChance.inspect("7.5.3", true, MissingNode.getInstance()).orElseThrow();
    assertEquals(0, input.change(GregTechSlotChance.Mode.NON_CONSUMABLE, "", 0).chance());
    assertEquals(2500, input.change(GregTechSlotChance.Mode.CHANCED, "25.00", 0).chance());
    assertEquals(1, input.change(GregTechSlotChance.Mode.CHANCED, "0.01", 0).chance());
    assertEquals(50, input.change(GregTechSlotChance.Mode.CHANCED, "0,5", 0).chance());
    assertThrows(IllegalArgumentException.class, () -> input.change(GregTechSlotChance.Mode.CHANCED, "0.001", 0));
    assertThrows(IllegalArgumentException.class, () -> input.change(GregTechSlotChance.Mode.CHANCED, "0", 0));
    assertTrue(GregTechSlotChance.inspect("9.0.0-SNAPSHOT", true, MissingNode.getInstance()).isEmpty());
    assertEquals(GregTechSlotChance.inspect("8.0.0-SNAPSHOT", true, MissingNode.getInstance()),
        GregTechSlotChance.inspect("8.0.0-SNAPSHOT+new", true, MissingNode.getInstance()));
    final var fraction = new GregTechSlotChance(true, 1, 3, 0);
    assertEquals(1, fraction.change(GregTechSlotChance.Mode.CHANCED, fraction.percent(), 3).chance());
  }

  @Test
  void singleFluidTagUsesItsExistingCodecShapeAndCanBecomeNonConsumable() {
    final String raw = """
        {"inputs":{"fluid":[{"content":{"amount":16,"value":[{"tag":"forge:europium"}]}}]}}
        """;
    final var before = mapper.object(raw).at("/inputs/fluid/0");
    assertTrue(slots.flat(before.path("content"), "fluid").contains("forge:europium"));
    final var chance = GregTechSlotChance.inspect("7.5.3", true, before).orElseThrow()
        .change(GregTechSlotChance.Mode.NON_CONSUMABLE, "", 0);
    final var edited = slots.replace(raw, "inputs", "fluid", 0, 1, "{\"tag\":\"forge:europium\"}", 16, chance);
    final var after = mapper.object(edited).at("/inputs/fluid/0");
    assertEquals(before.path("content"), after.path("content"));
    assertEquals(0, after.path("chance").intValue());
  }

  @Test
  void verifiedExporterPreservesChanceAndBoostInExistingSchemaMerge() {
    final String raw = """
        {"type":"gtceu:assembler","duration":60,"inputs":{"item":[{"content":{"item":"minecraft:stone"},"chance":0}]},
         "outputs":{"fluid":[{"content":{"amount":144,"value":{"fluid":"minecraft:water"}},"chance":2500,"tierChanceBoost":50}]}}
        """;
    final var id = dev.recipeeditor.core.ResourceLocation.parse("test:assembler/chance");
    final String script = new GregTechRecipeExporter().generate(mapper.map(id, raw, false), id.toString(), true);
    assertTrue(script.contains("event.recipes.gtceu.assembler"));
    assertTrue(script.contains("\\\"chance\\\":2500"));
    assertTrue(script.contains("\\\"tierChanceBoost\\\":50"));
  }
}
