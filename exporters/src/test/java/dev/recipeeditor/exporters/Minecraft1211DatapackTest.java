package dev.recipeeditor.exporters;

import dev.recipeeditor.core.importing.MinecraftVersion;
import dev.recipeeditor.core.importing.ModLoaderDefinition;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.integrations.Minecraft1211Integration;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.SourceType;
import dev.recipeeditor.registry.TagIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class Minecraft1211DatapackTest {
  @TempDir
  Path root;

  @Test
  void preservesComponentsAndWritesSingularRecipePath() throws Exception {
    final var f = new ExportFixtures(root);
    final var format = new Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final String raw = """
        {"type":"minecraft:crafting_shapeless","group":"planks","ingredients":[{"tag":"twilightforest:mining_logs"}],
        "result":{"id":"twilightforest:mining_planks","count":4,"components":{"minecraft:custom_data":{"kept":true}}}}
        """;
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), root, "changes", "test");
    final var recipe = validator.validate("twilightforest:wood/mining_planks", raw, source).recipe();
    final var output = assertInstanceOf(RecipeOutput.Fixed.class, recipe.outputs().getFirst());
    final String edited = new RecipeFormService(format.vanillaSchema()).replaceResult(raw, output.id(), 6);
    final var parsed = validator.validate(recipe.id(), edited, source);
    assertTrue(parsed.valid(), parsed.issues().toString());
    assertEquals(RecipeParseStatus.PARSED, parsed.recipe().status());
    assertInstanceOf(IngredientDefinition.Tag.class, parsed.recipe().inputs().getFirst());
    final var change = new RecipeChange(recipe.id(), RecipeChangeType.CREATE, List.of(), List.of(parsed.recipe()), Instant.EPOCH, Map.of());
    final var pack = new ModpackDefinition(f.source, f.source, "Prism", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()), List.of());
    final var profile = new ExportProfile("testprofile", "Modern", f.target, ExportFormat.AUTO, OverwritePolicy.REFUSE, true, "1.21.1", "NEOFORGE");
    final var context = new ExportContext(pack, new RecipeIndex(List.of(), new TagIndex(List.of())),
        new RecipeChangeSet(Map.of(recipe.id(), change)), f.project, profile, List.of(), Set.of(), false);
    final var plan = f.planner.plan(f.request(context));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final var file = "custom_recipes/data/twilightforest/recipe/wood/mining_planks.json";
    assertEquals(List.of(file), plan.recipes().getFirst().targetFiles());
    assertEquals(edited + "\n", plan.files().get(file));
    assertTrue(plan.files().values().stream().anyMatch(body -> body.contains("\"pack_format\":48")));
    assertTrue(edited.contains("\"kept\""));
    new ExportFileWriter().write(plan, new ExportControl(), ignored -> {
    }, () -> {
    });
    assertEquals(edited + "\n", Files.readString(f.target.resolve(file)));
  }
}
