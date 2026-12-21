package dev.recipeeditor.exporters;

import dev.recipeeditor.core.importing.MinecraftVersion;
import dev.recipeeditor.core.importing.ModLoaderDefinition;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.core.importing.ModDefinition;
import dev.recipeeditor.core.importing.ModMetadata;
import dev.recipeeditor.core.importing.ModScanResult;
import dev.recipeeditor.core.importing.ScanStatus;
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
  void validatesVanillaCodecSeparatelyFromLoaderConditions() throws Exception {
    final var f = new ExportFixtures(root);
    final var jar = f.source.resolve("kubejs.jar");
    final var metadata = new ModMetadata("kubejs", "KubeJS", "2101.7.2-build.381", "", List.of(), List.of(),
        ModLoaderType.NEOFORGE, "fixture", "");
    final var scan = new ModScanResult(jar, List.of(new ModDefinition(metadata, jar, ScanStatus.OK, List.of())), ScanStatus.OK, List.of());
    final var pack = new ModpackDefinition(f.source, f.source, "Prism", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()), List.of(scan));
    final var format = new Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var id = dev.recipeeditor.core.ResourceLocation.parse("test:conditional_paper");
    final var raw = """
        {"type":"minecraft:crafting_shapeless","ingredients":[{"item":"minecraft:stick"}],
         "result":{"id":"minecraft:paper","count":2},
         "neoforge:conditions":[{"type":"neoforge:item_exists","item":"test:missing"}]}
        """;
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), root, "changes", "test");
    final var recipe = validator.validate(id, raw, source).recipe();
    final var change = new RecipeChange(id, RecipeChangeType.CREATE, List.of(), List.of(recipe), Instant.EPOCH, Map.of());
    final var profile = new ExportProfile("conditions", "Conditions", f.target, ExportFormat.DATAPACK,
        OverwritePolicy.REFUSE, true, "1.21.1", "NEOFORGE");
    final var context = new ExportContext(pack, new RecipeIndex(List.of(), new TagIndex(List.of())),
        new RecipeChangeSet(Map.of(id, change)), f.project, profile, List.of(), Set.of(), false);
    for (final RecipeExporter exporter : List.of(new DatapackRecipeExporter(), new KubeJsDataExporter())) {
      assertTrue(exporter.checkCapability(change, context).supported());
      final var emitted = exporter.generate(List.of(change), context).entrySet().stream()
          .filter(file -> file.getKey().endsWith(".json")).findFirst().orElseThrow().getValue();
      assertEquals(new ExportText().json(raw), new ExportText().json(emitted));
    }
    assertFalse(new KubeJsJavaScriptExporter().checkCapability(change, context).supported());
  }

  @Test
  void exportsAe2AndSpecialCraftingWithTheirExactCodecFields() throws Exception {
    final var f = new ExportFixtures(root);
    final var format = new Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), root, "changes", "test");
    final var jar = f.source.resolve("ae2.jar");
    final var metadata = new ModMetadata("ae2", "Applied Energistics 2", "19.2.20", "", List.of(), List.of(),
        ModLoaderType.NEOFORGE, "fixture", "");
    final var scan = new ModScanResult(jar, List.of(new ModDefinition(metadata, jar, ScanStatus.OK, List.of())), ScanStatus.OK, List.of());
    final var pack = new ModpackDefinition(f.source, f.source, "Prism", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()), List.of(scan));
    final var profile = new ExportProfile("testprofile", "Modern", f.target, ExportFormat.DATAPACK,
        OverwritePolicy.REFUSE, true, "1.21.1", "NEOFORGE");
    final var payloads = Map.of("test:charger", """
        {"type":"ae2:charger","ingredient":{"item":"minecraft:book"},"result":{"id":"ae2:guide","count":1}}
        """, "test:transform", """
        {"type":"ae2:crafting_unit_transform","upgrade_item":"ae2:cell_component_16k","upgraded_block":"ae2:16k_crafting_storage"}
        """, "test:cutting", """
        {"type":"ae2:quartz_cutting","ingredients":[{"tag":"ae2:knife"},{"tag":"ae2:metal_ingots"}],
         "result":{"id":"ae2:cable_anchor","count":4}}
        """, "test:pot", """
        {"type":"minecraft:crafting_decorated_pot","category":"misc"}
        """);
    final var changes = new java.util.HashMap<dev.recipeeditor.core.ResourceLocation, RecipeChange>();
    for (final var entry : payloads.entrySet()) {
      final var parsed = validator.validate(entry.getKey(), entry.getValue().strip(), source);
      assertTrue(parsed.valid(), parsed.issues().toString());
      final var recipe = parsed.recipe();
      changes.put(recipe.id(), new RecipeChange(recipe.id(), RecipeChangeType.CREATE, List.of(),
          List.of(recipe), Instant.EPOCH, Map.of()));
    }
    final var context = new ExportContext(pack, new RecipeIndex(List.of(), new TagIndex(List.of())),
        new RecipeChangeSet(changes), f.project, profile, List.of(), Set.of(), false);
    final var plan = f.planner.plan(f.request(context));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    for (final var entry : payloads.entrySet())
      assertEquals(entry.getValue(), plan.files().get("custom_recipes/data/test/recipe/" + entry.getKey().substring(5) + ".json"));
  }

  @Test
  void exportsOriginalLoaderConditionsAndWarnsWhenEditing() throws Exception {
    final var id = dev.recipeeditor.core.ResourceLocation.parse("industrialforegoing:dissolution_chamber/lens");
    final String json = "{\"type\":\"industrialforegoing:dissolution_chamber\",\"processingTime\":200}";
    final String old = json.replace("200", "100").replace("{\"type\"", "{\"neoforge:conditions\":[{\"type\":\"neoforge:item_exists\","
        + "\"item\":\"industrialforegoing:orange_laser_lens\"}],\"type\"");
    checkLoaderConditions(id, old, json, "processingTime", 200);
  }

  @Test
  void createCrushingRestoresPartnerConditionAfterCompoundExpansionAndSlotEdit() throws Exception {
    final var id = dev.recipeeditor.core.ResourceLocation.parse("create:crushing/compat/immersiveengineering/coal_coke");
    final String old = """
        {"neoforge:conditions":[{"type":"neoforge:mod_loaded","modid":"immersiveengineering"}],
         "type":"create:crushing","ingredients":[{"type":"neoforge:compound",
         "ingredients":[{"item":"immersiveengineering:coal_coke"}]}],
         "processing_time":200,"results":[{"id":"immersiveengineering:dust_coke"}]}
        """;
    final String json = """
        {"type":"create:crushing","ingredients":[[{"item":"minecraft:coal"}]],
         "processing_time":200,"results":[{"id":"immersiveengineering:dust_coke"}]}
        """;
    checkLoaderConditions(id, old, json, "processing_time", 200);
  }

  private void checkLoaderConditions(dev.recipeeditor.core.ResourceLocation id, String old, String json,
                                     String field, int expected) throws Exception {
    final String path = "data/" + id.namespace() + "/recipe/" + id.path() + ".json";
    final var f = new ExportFixtures(root);
    final var jar = f.source.resolve("kubejs.jar");
    final var kubejs = new ModMetadata("kubejs", "KubeJS", "2101.7.2-build.381", "", List.of(), List.of(),
        ModLoaderType.NEOFORGE, "fixture", "");
    final var scan = new ModScanResult(jar, List.of(new ModDefinition(kubejs, jar, ScanStatus.OK, List.of())), ScanStatus.OK, List.of());
    final var pack = new ModpackDefinition(f.source, f.source, "Prism", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()), List.of(scan));
    final var profile = new ExportProfile("conditions", "Conditions", f.target, ExportFormat.DATAPACK,
        OverwritePolicy.REFUSE, true, "1.21.1", "NEOFORGE");
    Files.createDirectories(f.source.resolve(path).getParent());
    Files.writeString(f.source.resolve(path), old);
    final var format = new Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var original = validator.validate(id, old,
        new RecipeSource(SourceType.DATAPACK, List.of(), f.source, path, "fixture")).recipe();
    final var originals = new RecipeIndex(List.of(original), new TagIndex(List.of()));
    final var dynamic = new DynamicRecipeSource();
    final var replacement = validator.validate(id, json, dynamic.validated(dynamic.draft(pack, id), id, json)).recipe();
    final var change = new RecipeChange(id, RecipeChangeType.UPDATE, List.of(OriginalRecipeReference.from(original)),
        List.of(replacement), Instant.EPOCH, Map.of());
    final var context = new ExportContext(pack, originals, new RecipeChangeSet(Map.of(id, change)), f.project,
        profile, List.of(), Set.of(), false);
    for (final RecipeExporter writer : List.of(new DatapackRecipeExporter(), new KubeJsDataExporter())) {
      final var exported = writer.generate(List.of(change), context).values().stream().filter(raw -> raw.contains(field)).findFirst().orElseThrow();
      final var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
      final var actual = mapper.readTree(exported);
      assertEquals(expected, actual.path(field).asInt());
      assertEquals(mapper.readTree(old).get("neoforge:conditions"), actual.get("neoforge:conditions"));
      assertEquals(mapper.readTree(json).get("ingredients"), actual.get("ingredients"));
    }
    assertFalse(new KubeJsJavaScriptExporter().checkCapability(change, context).supported());
    final var diagnostics = new ExportValidator(validator).check(change, context, false);
    assertTrue(diagnostics.stream().anyMatch(row -> row.level() == ExportDiagnostic.Level.WARNING && row.message().contains("loader conditions")));
    assertFalse(diagnostics.stream().anyMatch(row -> row.level() == ExportDiagnostic.Level.ERROR), diagnostics.toString());
  }

  @Test
  void dynamicExportRequiresValidationOfTheExactPayloadInTheSameInstance() throws Exception {
    final var f = new ExportFixtures(root);
    final var jar = f.source.resolve("kubejs.jar");
    final var kubejs = new ModMetadata("kubejs", "KubeJS", "2101.7.2-build.381", "", List.of(), List.of(),
        ModLoaderType.NEOFORGE, "fixture", "");
    final var scan = new ModScanResult(jar, List.of(new ModDefinition(kubejs, jar, ScanStatus.OK, List.of())), ScanStatus.OK, List.of());
    final var pack = new ModpackDefinition(f.source, f.source, "Prism", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()), List.of(scan));
    final var profile = new ExportProfile("dynamictest", "Dynamic", f.target, ExportFormat.DATAPACK,
        OverwritePolicy.REFUSE, true, "1.21.1", "NEOFORGE");
    final var context = new ExportContext(pack, new RecipeIndex(List.of(), new TagIndex(List.of())),
        new RecipeChangeSet(), f.project, profile, List.of(), Set.of(), false);
    final var format = new Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var id = dev.recipeeditor.core.ResourceLocation.parse("test:dynamic/fixture");
    final String json = """
        {"type":"fixture:press","result":{"id":"minecraft:stick","components":{"minecraft:custom_data":{"key":[1,2]}}},
         "opaque":{"values":[{"mode":"custom"}]}}
        """.strip();
    final var dynamic = new DynamicRecipeSource();
    final var draft = dynamic.draft(pack, id);
    final var validated = dynamic.validated(draft, id, json);
    final var exporter = new DatapackRecipeExporter();
    final var project = new RecipeEditorService(context.originals(), validator);
    project.create(validator.validate(id, json, draft).recipe());
    final var document = ProjectDocument.capture(pack.gameDirectory(), project.snapshot());
    project.restore(document.materialize(validator, f.project));
    final var pending = project.snapshot().changes().get(id);
    assertTrue(dynamic.isPending(pending.replacement().getFirst().source()));
    assertEquals(json, pending.replacement().getFirst().rawJson());
    final var kubeData = new KubeJsDataExporter();
    final var kubeScript = new KubeJsJavaScriptExporter();
    final var acknowledged = new ExportContext(pack, context.originals(), new RecipeChangeSet(Map.of(id, pending)),
        f.project, profile, List.of(), Set.of(), false, Map.of(), false, Set.of(id));
    assertTrue(exporter.checkCapability(pending, acknowledged).supported());
    assertTrue(kubeData.checkCapability(pending, acknowledged).supported());
    assertFalse(kubeScript.checkCapability(pending, acknowledged).supported());
    assertTrue(exporter.generate(List.of(pending), acknowledged).values().stream()
        .anyMatch(payload -> payload.equals(json + "\n")));
    for (final RecipeExporter formatExporter : List.of(exporter, kubeData, kubeScript)) {
      final var result = formatExporter.checkCapability(pending, context);
      assertFalse(result.supported());
      assertTrue(result.reason().contains("Validate this dynamic recipe revision"));
    }
    project.update(id, validator.validate(id, json, validated).recipe());
    final var change = project.snapshot().changes().get(id);
    final var copyId = dev.recipeeditor.core.ResourceLocation.parse("test:dynamic/copy");
    final var copy = project.duplicate(change.replacement().getFirst(), copyId);
    assertTrue(dynamic.isPending(copy.source()));
    assertEquals("changes/" + copyId, copy.source().internalPath());
    assertEquals(json, copy.rawJson());
    assertTrue(kubeData.checkCapability(change, context).supported());
    assertTrue(kubeScript.checkCapability(change, context).supported());
    assertTrue(kubeScript.generate(List.of(change), context).values().stream()
        .anyMatch(script -> script.contains("event.custom(") && script.contains("opaque")));
    assertTrue(exporter.checkCapability(change, context).supported());
    assertEquals(json + "\n", exporter.generate(List.of(change), context).get("custom_recipes/data/test/recipe/dynamic/fixture.json"));

    final var altered = new RecipeChange(id, RecipeChangeType.CREATE, List.of(),
        List.of(validator.validate(id, json.replace("custom", "changed"), validated).recipe()), Instant.EPOCH, Map.of());
    assertFalse(exporter.checkCapability(altered, context).supported());
    assertFalse(dynamic.verified(validated, new ModpackDefinition(root, root, "Prism", pack.minecraftVersion(),
        pack.loader(), List.of()), id, json));
  }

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
