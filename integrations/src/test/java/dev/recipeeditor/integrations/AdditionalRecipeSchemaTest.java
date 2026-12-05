package dev.recipeeditor.integrations;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeOutput;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.RecipeTypeDefinition;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.SourceType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class AdditionalRecipeSchemaTest {
  private final Minecraft1211Integration format = new Minecraft1211Integration();
  private final RecipeValidator validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
  private final RecipeSource source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), Path.of("draft"), "changes", "test");
  private final IntegrationContext context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE,
      Map.of("ae2", "19.2.20", "sophisticatedbackpacks", "3.26.23", "sophisticatedcore", "1.5.44",
          "twilightforest", "4.8.3345"), Map.of());

  @Test
  void acceptsAndRendersAnObservedCodecForEveryRequestedSerializer() throws Exception {
    final var seen = new HashSet<String>();
    try (final var fixture = getClass().getResourceAsStream("/recipe-codecs-1.21.1.json")) {
      assertNotNull(fixture);
      for (final var raw : new ObjectMapper().readTree(fixture)) {
        final String type = raw.path("type").asText();
        seen.add(type);
        final var schema = ModdedRecipeSchema.find(type, raw.toString(), context).orElseThrow(() -> new AssertionError(raw));
        final var verified = validator.validate("test:verified", raw.toString(), source);
        assertTrue(verified.valid(), () -> type + " " + verified.issues());
        assertTrue(verified.recipe().layout().machine().isPresent(), type);
        assertTrue(ModdedRecipeSchema.editable(verified.recipe(), context).isPresent(), type);
        final var draft = validator.validate("test:new", schema.emptyDraft().orElseThrow(), source);
        assertTrue(ModdedRecipeSchema.editable(draft.recipe(), context).isPresent(), type);
        if (schema.additional().orElseThrow().kind() == AdditionalRecipeSchema.Kind.SPECIAL) {
          assertInstanceOf(RecipeOutput.Dynamic.class, draft.recipe().outputs().getFirst());
          assertTrue(draft.valid(), type);
        }
      }
    }
    assertEquals(AdditionalRecipeSchema.all().stream().map(AdditionalRecipeSchema::type).collect(java.util.stream.Collectors.toSet()), seen);
    for (final String id : List.of("remove_item_upgrade", "facade", "add_item_upgrade"))
      assertFalse(RecipeTypeDefinition.isRecipe("ae2:" + id));
  }

  @Test
  void createsQuartzCuttingAndPreservesAnUntouchedNestedPotionIngredient() throws Exception {
    final var cutting = AdditionalRecipeSchema.find("ae2:quartz_cutting").orElseThrow();
    final var ingredients = cutting.field("ingredients").orElseThrow();
    final String first = cutting.replace(cutting.template(), ingredients, 0, "{\"tag\":\"ae2:knife\"}", null, 1);
    final String second = cutting.replace(first, ingredients, 1, "{\"tag\":\"ae2:metal_ingots\"}", null, 1);
    final String recipe = cutting.replace(second, cutting.field("result").orElseThrow(), 0,
        "", ResourceLocation.parse("ae2:cable_anchor"), 4);
    assertTrue(validator.validate("ae2:test_anchor", recipe, source).valid());

    final var twilight = AdditionalRecipeSchema.find("twilightforest:travellers_gear_modifier_shaped_recipe").orElseThrow();
    final var grid = twilight.field("grid").orElseThrow();
    final String raw = """
        {"type":"twilightforest:travellers_gear_modifier_shaped_recipe",
         "pattern":{"pattern":["AB"],"key":{"A":{"type":"neoforge:components","items":"minecraft:potion",
         "components":{"minecraft:potion_contents":{"potion":"minecraft:leaping"}}},"B":{"item":"minecraft:piston"}}},
         "modifier_key":"twilightforest:double_jump","is_rotated":false}
        """;
    final var updated = twilight.object(twilight.replace(raw, grid, 1, "{\"item\":\"minecraft:sticky_piston\"}", null, 1));
    assertEquals(twilight.value(twilight.object(raw), grid, 0), twilight.value(updated, grid, 0));
    assertEquals("twilightforest:double_jump", updated.path("modifier_key").asText());
    assertTrue(validator.validate("test:modifier", updated.toString(), source).valid());
  }
}
