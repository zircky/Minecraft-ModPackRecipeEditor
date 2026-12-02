package dev.recipeeditor.app.project;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.MinecraftVersion;
import dev.recipeeditor.core.importing.ModLoaderDefinition;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.exporters.*;
import dev.recipeeditor.integrations.Minecraft1211Integration;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.SourceType;
import dev.recipeeditor.registry.TagIndex;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
final class ExportProjectLifecycleTest {
  @TempDir
  Path root;

  @Test
  void editsPersistsReopensPlansAndExportsModernRecipes() throws Exception {
    final var instance = Files.createDirectory(root.resolve("instance"));
    final var output = Files.createDirectory(root.resolve("staging"));
    final var project = root.resolve("test.json");
    final var format = new Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final String raw = """
        {"type":"minecraft:crafting_shapeless","ingredients":[{"tag":"minecraft:planks"}],
         "result":{"id":"minecraft:stick","count":4,"components":{"minecraft:custom_data":{"phase39":1}}}}
        """;
    final var base = original(instance, "wood/sticks", raw, validator);
    final var obsolete = original(instance, "wood/old_sticks", raw, validator);
    final var editor = new RecipeEditorService(new RecipeIndex(List.of(base, obsolete), new TagIndex(List.of())), validator);
    final var form = new RecipeFormService(format.vanillaSchema());
    final var edited = form.replaceResult(form.shapeless(raw, List.of(form.ingredient(ResourceLocation.parse("minecraft:logs"), true))),
        ResourceLocation.parse("minecraft:stick"), 6);
    final var converted = new VanillaRecipeConversion(format.vanillaSchema()).preview(edited, "minecraft:smelting", 0).json();
    editor.update(base.id(), validator.validate(base.id(), converted, base.source()).recipe());
    final var newId = ResourceLocation.parse("test:wood/other_output");
    final var created = form.replaceResult(raw.replace(",\"components\":{\"minecraft:custom_data\":{\"phase39\":1}}", ""),
        ResourceLocation.parse("minecraft:bowl"), 2);
    editor.create(validator.validate(newId, created, base.source()).recipe());
    editor.delete(obsolete.id());
    editor.undo();
    assertFalse(editor.snapshot().changes().containsKey(obsolete.id()));
    editor.redo();
    assertTrue(editor.snapshot().changes().containsKey(obsolete.id()));
    try (var save = new FileProjectPersistence()) {
      save.save(project, ProjectDocument.capture(instance, editor.persistentSnapshot())).get(10, TimeUnit.SECONDS);
    }
    final var pack = new ModpackDefinition(instance, instance, "test", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()), List.of());
    final var profile = new ExportProfile("phase39test", "Phase 39", output, ExportFormat.AUTO, OverwritePolicy.REFUSE, true, "1.21.1", "NEOFORGE");
    try (var reopen = new FileProjectPersistence();
         var exports = new RecipeExportService(new ExportPlanner(List.of(new DatapackRecipeExporter(), new KubeJsRecipeExporter()), new ExportValidator(validator)))) {
      final var saved = reopen.load(project).get(10, TimeUnit.SECONDS).materialize(validator, project);
      assertEquals(3, saved.changes().size());
      final var context = new ExportContext(pack, editor.originals(), saved, project, profile, List.of(), Set.of(), false);
      final var blocked = exports.dryRun(new ExportRequest(context, saved.changes().keySet(), Map.of(), List.of())).get(10, TimeUnit.SECONDS);
      assertEquals(3, blocked.recipes().size());
      assertFalse(blocked.valid());
      assertTrue(blocked.diagnostics().stream().anyMatch(d -> d.recipeIds().contains(obsolete.id()) && d.message().contains("delete")));
      final var plan = exports.dryRun(new ExportRequest(context, Set.of(base.id(), newId), Map.of(), List.of())).get(10, TimeUnit.SECONDS);
      assertTrue(plan.valid(), plan.diagnostics().toString());
      assertTrue(plan.recipes().stream().allMatch(row -> row.resolvedFormat().orElseThrow() == ExportFormat.DATAPACK));
      assertEquals(ExportResult.Status.SUCCESS, exports.export(plan, ignored -> {
      }).result().get(10, TimeUnit.SECONDS).status());
      final var dir = output.resolve("custom_recipes");
      final var json = new ObjectMapper();
      final var exported = json.readTree(dir.resolve("data/test/recipe/wood/sticks.json").toFile());
      assertEquals("minecraft:smelting", exported.path("type").asText());
      assertEquals("minecraft:logs", exported.at("/ingredient/tag").asText());
      assertEquals("minecraft:stick", exported.at("/result/id").asText());
      assertEquals(6, exported.at("/result/count").asInt());
      assertEquals(1, exported.at("/result/components/minecraft:custom_data/phase39").asInt());
      assertEquals(48, json.readTree(dir.resolve("pack.mcmeta").toFile()).at("/pack/pack_format").asInt());
      assertEquals(raw, Files.readString(instance.resolve(base.source().internalPath())));
    }
  }

  private RecipeDefinition original(final Path instance, final String id, final String raw, final RecipeValidator validator) throws Exception {
    final String relative = "data/test/recipe/" + id + ".json";
    final var file = instance.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, raw);
    return validator.validate("test:" + id, raw, new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), instance, relative, "Datapack fixture")).recipe();
  }
}
