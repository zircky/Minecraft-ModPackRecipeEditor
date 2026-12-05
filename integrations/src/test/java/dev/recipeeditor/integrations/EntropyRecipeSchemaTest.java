package dev.recipeeditor.integrations;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.ResourceJsonReader;
import dev.recipeeditor.registry.SourceType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static dev.recipeeditor.integrations.EntropyRecipeSchema.Slot.*;
import static org.junit.jupiter.api.Assertions.*;

final class EntropyRecipeSchemaTest {
  @ParameterizedTest
  @CsvSource({"1.20.1, FORGE, 15.4.12, item", "1.21.1, NEOFORGE, 19.2.20, id"})
  void authorsBlockFluidAndDropSlotsUsingTheInstalledAe2Format(final String version, final ModLoaderType loader,
      final String ae2, final String itemKey) throws Exception {
    final var context = new IntegrationContext(version, loader, Map.of("ae2", ae2), Map.of());
    final var schema = ModdedRecipeSchema.available(context).stream().filter(ModdedRecipeSchema::entropy).findFirst().orElseThrow();
    final var format = new MinecraftCompatibilityRegistry().find(version).orElseThrow();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), Path.of("project.json"), "", "Draft");
    final String id = "test:entropy/state_change";

    String raw = schema.emptyDraft().orElseThrow();
    assertFalse(validator.validate(id, raw, source).valid());
    raw = schema.replaceEntropySlot(raw, INPUT_FLUID, 0, ResourceLocation.parse("minecraft:flowing_water"), 1);
    assertFalse(validator.validate(id, raw, source).valid());
    raw = schema.replaceEntropySlot(raw, OUTPUT_BLOCK, 0, ResourceLocation.parse("minecraft:air"), 1);
    assertTrue(ModdedRecipeSchema.find(EntropyRecipeSchema.TYPE, raw, context).isPresent());
    assertTrue(validator.validate(id, raw, source).valid());

    raw = schema.replaceMode(raw, "cool");
    raw = schema.replaceEntropySlot(raw, DROPS, 0, ResourceLocation.parse("minecraft:snowball"), 2);
    raw = schema.replaceEntropySlot(raw, DROPS, 1, ResourceLocation.parse("minecraft:ice"), 3);
    raw = schema.replaceEntropySlot(raw, DROPS, 0, null, 0);
    raw = schema.replaceEntropySlot(raw, OUTPUT_BLOCK, 0, null, 0);
    final var edited = validator.validate(id, raw, source);
    assertTrue(edited.valid(), edited.issues().toString());
    assertEquals(1, edited.recipe().outputs().size());
    final var json = new ResourceJsonReader().read(raw);
    assertEquals("cool", json.path("mode").asText());
    assertEquals("minecraft:flowing_water", json.at("/input/fluid/id").asText());
    assertEquals("minecraft:ice", json.at("/output/drops/0/" + itemKey).asText());
    assertEquals(3, json.at("/output/drops/0/count").asInt());
    assertEquals(1, json.path("output").path("drops").size());
  }
}
