package dev.recipeeditor.integrations;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.ResourceJsonReader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ModdedRecipeSchemaTest {
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"1.20.1,FORGE,15.4.12,item,1", "1.21.1,NEOFORGE,19.2.20,id,2"})
  void authorsChargerWithTheInstalledStackFormat(final String minecraft,
      final dev.recipeeditor.core.importing.ModLoaderType loader, final String version, final String stackKey, final int count)
      throws Exception {
    final var context = new dev.recipeeditor.integrations.api.IntegrationContext(minecraft, loader,
        java.util.Map.of("ae2", version), java.util.Map.of());
    final var schema = ModdedRecipeSchema.available(context).stream().filter(ModdedRecipeSchema::charger).findFirst().orElseThrow();
    final var draft = schema.emptyDraft().orElseThrow();
    final var ingredient = schema.replaceInput(draft, 0, """
        [{"item":"ae2:certus_quartz_crystal"},{"tag":"test:charger_inputs"}]
        """);
    assertTrue(ModdedRecipeSchema.find(ModdedRecipeSchema.CHARGER, ingredient, context).isEmpty());
    final var id = dev.recipeeditor.core.ResourceLocation.parse("ae2:charged_certus_quartz_crystal");
    final var raw = schema.replaceOutput(ingredient, id, count);
    assertEquals(schema, ModdedRecipeSchema.find(ModdedRecipeSchema.CHARGER, raw, context).orElseThrow());
    final var json = new dev.recipeeditor.registry.ResourceJsonReader().read(raw);
    assertEquals(2, json.path("ingredient").size());
    assertEquals(id.toString(), json.path("result").path(stackKey).asText());
    assertEquals(count, json.path("result").path("count").asInt(1));
  }

  @Test
  void authorsTheExactUpgradeItemAndBlockFieldsWithoutLosingOtherData() throws Exception {
    final var context = new dev.recipeeditor.integrations.api.IntegrationContext("1.21.1",
        dev.recipeeditor.core.importing.ModLoaderType.NEOFORGE, java.util.Map.of("ae2", "19.2.20"), java.util.Map.of());
    final var schema = ModdedRecipeSchema.available(context).stream().filter(ModdedRecipeSchema::craftingUnitTransform)
        .findFirst().orElseThrow();
    final var item = dev.recipeeditor.core.ResourceLocation.parse("ae2:cell_component_16k");
    final var block = dev.recipeeditor.core.ResourceLocation.parse("ae2:16k_crafting_storage");
    final var draft = schema.emptyDraft().orElseThrow().replace("}", ",\"extension\":true}");
    final var ingredient = schema.replaceCraftingUnitPart(draft, ModdedRecipeSchema.UPGRADE_ITEM, item);
    assertTrue(ModdedRecipeSchema.find(ModdedRecipeSchema.CRAFTING_UNIT_TRANSFORM, ingredient, context).isEmpty());
    final var raw = schema.replaceCraftingUnitPart(ingredient, ModdedRecipeSchema.UPGRADED_BLOCK, block);
    final var format = new Minecraft1211Integration();
    final var source = new dev.recipeeditor.recipeengine.RecipeSource(dev.recipeeditor.registry.SourceType.LOCAL_RESOURCE,
        java.util.List.of(), java.nio.file.Path.of("project.json"), "changes", "Test");
    final var validator = new dev.recipeeditor.recipeengine.editor.RecipeValidator(format.parsers(),
        new dev.recipeeditor.registry.RegistryIndex(java.util.List.of()), format.layout());
    final var parsed = validator.validate("test:16k_crafting_storage", raw, source);
    assertTrue(parsed.valid(), parsed.issues().toString());
    assertEquals(java.util.List.of(new dev.recipeeditor.recipeengine.IngredientDefinition.Item(item)), parsed.recipe().inputs());
    final var output = assertInstanceOf(dev.recipeeditor.recipeengine.RecipeOutput.Capability.class, parsed.recipe().outputs().getFirst());
    assertEquals("block", output.capability());
    assertTrue(new dev.recipeeditor.registry.ResourceJsonReader().read(raw).path("extension").asBoolean());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"1.20.1, FORGE, 15.4.12, item", "1.21.1, NEOFORGE, 19.2.20, id"})
  void createsAnInscriberRecipeFromAnEmptyDraft(final String minecraft, final dev.recipeeditor.core.importing.ModLoaderType loader,
                                             final String version, final String resultKey) throws Exception {
    final var context = new dev.recipeeditor.integrations.api.IntegrationContext(minecraft, loader,
        java.util.Map.of("ae2", version), java.util.Map.of());
    final var schema = ModdedRecipeSchema.available(context).stream().filter(ModdedRecipeSchema::inscriber).findFirst().orElseThrow();
    final var validator = new dev.recipeeditor.recipeengine.editor.RecipeValidator(new ProjectRecipeParsers().parsers(),
        new dev.recipeeditor.registry.RegistryIndex(java.util.List.of()));
    final var source = new dev.recipeeditor.recipeengine.RecipeSource(dev.recipeeditor.registry.SourceType.LOCAL_RESOURCE,
        java.util.List.of(), java.nio.file.Path.of("project.json"), "", "Project draft");
    final String id = "example:inscriber/test";
    String raw = schema.emptyDraft().orElseThrow();
    final var draft = validator.validate(id, raw, source);
    assertFalse(draft.valid());
    assertEquals(schema, ModdedRecipeSchema.editable(draft.recipe(), context).orElseThrow());
    assertEquals(java.util.Set.of("top", "middle", "bottom", "result"),
        draft.recipe().layout().machine().orElseThrow().groups().stream()
            .map(dev.recipeeditor.recipeengine.RecipeMachineLayout.Group::label).collect(java.util.stream.Collectors.toSet()));
    raw = schema.replaceInscriberInput(raw, "middle", "{\"tag\":\"c:ingots/gold\"}");
    raw = schema.replaceInscriberInput(raw, "top", "{\"item\":\"ae2:logic_processor_press\"}");
    raw = schema.replaceMode(raw, "press");
    assertFalse(validator.validate(id, raw, source).valid());
    raw = schema.replaceOutput(raw, dev.recipeeditor.core.ResourceLocation.parse("ae2:printed_logic_processor"), 2);
    final var finished = validator.validate(id, raw, source);
    assertTrue(finished.valid(), finished.issues().toString());
    final var json = new dev.recipeeditor.registry.ResourceJsonReader().read(raw);
    assertEquals("press", json.path("mode").asText());
    assertEquals("ae2:printed_logic_processor", json.at("/result/" + resultKey).asText());
    assertEquals(2, json.at("/result/count").asInt());
    assertTrue(validator.validate(id, schema.replaceInscriberInput(raw, "top", null), source).valid());
    assertFalse(validator.validate(id, schema.replaceInscriberInput(raw, "middle", null), source).valid());
  }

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
