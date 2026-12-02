package dev.recipeeditor.exporters;

import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import dev.recipeeditor.recipeengine.editor.VanillaRecipeConversion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class KubeJsJavaScriptExporterTest {
  @TempDir
  Path root;

  @ParameterizedTest
  @ValueSource(strings = {"crafting_shaped", "crafting_shapeless", "smelting", "blasting", "smoking", "campfire_cooking", "stonecutting", "smithing_transform", "smithing_trim"})
  void createsAllNineVanillaSerializersWithExactIdsAndLosslessJson(final String type) throws Exception {
    final var f = new ExportFixtures(root);
    final var helper = new KubeJsTestSupport();
    final String raw = helper.recipe(type);
    final var change = f.create("minecraft:nested/" + type, raw);
    final var c = helper.context(f, List.of(change), List.of(), KubeJsExportMode.JAVASCRIPT);
    final var plan = f.planner.plan(f.request(c));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final String script = plan.files().values().iterator().next();
    assertTrue(script.contains("ServerEvents.recipes"));
    assertTrue(script.contains(".id(\"minecraft:nested/" + type + "\")"));
    if (type.equals("smithing_trim")) assertTrue(script.contains(new ExportText().quote(raw)));
    else {
      final String method = switch (type) {
        case "crafting_shaped" -> "shaped";
        case "crafting_shapeless" -> "shapeless";
        case "campfire_cooking" -> "campfireCooking";
        case "smithing_transform" -> "smithing";
        default -> type;
      };
      assertTrue(script.contains("event." + method + "("), script);
      if (type.startsWith("crafting"))
        assertTrue(script.contains("Item.of(\"minecraft:iron_block\", 2)") && script.contains("#forge:ingots/iron"));
      if (type.equals("stonecutting")) assertTrue(script.contains("Item.of(\"minecraft:stone_slab\", 2)"));
      if (List.of("smelting", "blasting", "smoking", "campfire_cooking").contains(type))
        assertTrue(script.contains(".xp(0.35).cookingTime(100)"));
    }
    assertFalse(script.contains("event.remove"));
    assertEquals(List.of("kubejs/server_scripts/recipes/custom_recipes.js"), plan.recipes().getFirst().targetFiles());
  }

  @Test
  void updateRemovesOnlyExactIdThenAddsOnceAndDeleteNeverAdds() throws Exception {
    final var f = new ExportFixtures(root);
    final var original = f.original("minecraft:tnt", f.raw);
    final var helper = new KubeJsTestSupport();
    for (final var operation : List.of(RecipeChangeType.UPDATE, RecipeChangeType.DELETE)) {
      final var change = f.change(original, operation, operation == RecipeChangeType.DELETE ? "" : f.raw);
      final var c = helper.context(f, List.of(change), List.of(original), KubeJsExportMode.JAVASCRIPT);
      final String script = new KubeJsRecipeExporter().generate(List.of(change), c).values().iterator().next();
      assertEquals(1, script.split("event.remove", -1).length - 1);
      assertTrue(script.contains("event.remove({id: \"minecraft:tnt\"})"));
      assertFalse(script.contains("{mod:"));
      assertFalse(script.contains("{output:"));
      assertEquals(operation == RecipeChangeType.DELETE ? 0 : 1, script.split("event.shapeless", -1).length - 1);
    }
  }

  @Test
  void convertedRecipeReplacesTheSameIdWithTheTargetSerializer() throws Exception {
    final var f = new ExportFixtures(root);
    final var helper = new KubeJsTestSupport();
    final String id = "test:converted_recipe";
    final String raw = helper.recipe("crafting_shaped").replace("\"count\":2", "\"count\":1");
    final var original = f.original(id, raw);
    final var converted = new VanillaRecipeConversion().preview(raw, "minecraft:smelting", -1).json();
    final var change = f.change(original, RecipeChangeType.UPDATE, converted);
    final var context = helper.context(f, List.of(change), List.of(original), KubeJsExportMode.JAVASCRIPT);
    final var plan = f.planner.plan(f.request(context));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final var script = plan.files().values().iterator().next();
    assertTrue(script.indexOf("event.remove({id: \"" + id + "\"})") < script.indexOf("event.smelting"));
    assertEquals(1, script.split("event.remove", -1).length - 1);
    assertTrue(script.contains("event.smelting("), script);
    assertTrue(script.contains(".id(\"" + id + "\")"));
  }
}
