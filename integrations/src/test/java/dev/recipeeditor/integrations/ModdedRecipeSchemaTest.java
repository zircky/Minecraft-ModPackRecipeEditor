package dev.recipeeditor.integrations;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.ResourceJsonReader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ModdedRecipeSchemaTest {
  @Test
  void editsSingleInputAndPreservesConfirmedItemAndFluidOutputShapes() throws Exception {
    final var reader = new ResourceJsonReader();
    final String compressor = """
        {"type":"ad_astra:compressing","cookingtime":800,"energy":20,"ingredient":{"tag":"ad_astra:calorite_blocks"},
         "result":{"id":"ad_astra:calorite_plate","count":9},"extension":{"keep":true}}
        """;
    final var compress = ModdedRecipeSchema.find("ad_astra:compressing", compressor).orElseThrow();
    final var updated = reader.read(compress.replaceInput(compressor, 0, "{\"item\":\"minecraft:iron_block\"}"));
    assertEquals("minecraft:iron_block", updated.at("/ingredient/item").asText());
    assertTrue(updated.at("/extension/keep").asBoolean());
    assertEquals(9, updated.at("/result/count").asInt());

    final String freezing = """
        {"type":"ad_astra:cryo_freezing","cookingtime":120,"energy":40,"ingredient":{"item":"minecraft:blue_ice"},
         "result":{"fluid":"ad_astra:cryo_fuel","millibuckets":10}}
        """;
    final var cryo = ModdedRecipeSchema.find("ad_astra:cryo_freezing", freezing).orElseThrow();
    assertTrue(cryo.fluidOutput());
    assertEquals(20, reader.read(cryo.replaceOutput(freezing, ResourceLocation.parse("ad_astra:cryo_fuel"), 20))
        .at("/result/millibuckets").asInt());

    final String charging = """
        {"type":"ae2:charger","ingredient":{"item":"ae2:certus_quartz_crystal"},"result":{"item":"ae2:charged_certus_quartz_crystal"}}
        """;
    final var charger = ModdedRecipeSchema.find("ae2:charger", charging).orElseThrow();
    assertFalse(reader.read(charger.replaceOutput(charging, ResourceLocation.parse("ae2:charged_certus_quartz_crystal"), 1))
        .at("/result").has("count"));
    assertThrows(IllegalArgumentException.class, () -> charger.replaceOutput(charging, ResourceLocation.parse("ae2:charged_certus_quartz_crystal"), 2));
  }
  @Test
  void patchesOnlyConfirmedAlloyingPaths() throws Exception {
    final String json = """
        {"type":"ad_astra:alloying","cookingtime":100,"energy":20,
        "ingredients":[{"item":"minecraft:iron_ingot"},{"tag":"minecraft:coals"}],
        "result":{"id":"ad_astra:steel_ingot","count":1},"extension":{"value":[1,2,3]}}
        """;
    final var schema = ModdedRecipeSchema.find("ad_astra:alloying", json).orElseThrow();
    final var reader = new ResourceJsonReader();
    final var input = schema.replaceInput(json, 1, "{\"item\":\"minecraft:charcoal\"}");
    final var output = schema.replaceOutput(input, ResourceLocation.parse("ad_astra:steel_ingot"), 4);
    final var changed = reader.read(schema.replaceProperty(output, "energy", 24));
    final var original = reader.read(json);
    assertEquals(original.path("extension"), changed.path("extension"));
    assertEquals(original.at("/ingredients/0"), changed.at("/ingredients/0"));
    assertEquals("minecraft:charcoal", changed.at("/ingredients/1/item").asText());
    assertEquals(4, changed.at("/result/count").asInt());
    assertEquals(24, changed.path("energy").asInt());
    assertEquals(100, changed.path("cookingtime").asInt());
    assertThrows(IllegalArgumentException.class, () -> schema.replaceProperty(json, "extension", 42));
    assertTrue(ModdedRecipeSchema.find("unknown:alloying", json).isEmpty());
  }
}
