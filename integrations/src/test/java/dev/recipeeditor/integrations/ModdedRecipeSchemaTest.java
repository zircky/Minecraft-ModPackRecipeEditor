package dev.recipeeditor.integrations;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.ResourceJsonReader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ModdedRecipeSchemaTest {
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
