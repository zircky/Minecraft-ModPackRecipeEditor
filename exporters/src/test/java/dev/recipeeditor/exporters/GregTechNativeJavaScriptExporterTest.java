package dev.recipeeditor.exporters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import dev.recipeeditor.recipeengine.editor.RuntimeRecipeBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mozilla.javascript.Context;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

final class GregTechNativeJavaScriptExporterTest {
  private static final Map<String, String> VERSIONS = Map.of("gtceu", "7.5.3", "kubejs", "2001.6.5-build.26", "gtna", "0.5.2");
  private static final String ASSEMBLER = "gtceu:assembler/assemble_steel_frame";
  private static final String ADDON = "gtna:godforge_molten/godforge_molten/gtceu/soda_ash_from_calcite";
  @TempDir Path root;

  @ParameterizedTest
  @CsvSource({
      "assembler, acacia_boat",
      "macerator, ores/iron/assembler/crushed",
      "custom_machine, materials/alloys/plate"
  })
  void passesTheRecipeNameToTheBuilderAndKeepsTheOriginalIdForRemoval(
      final String machine, final String name) throws Exception {
    final var files = new ExportFixtures(root);
    final String fullId = "gtceu:" + machine + "/" + name;
    final String originalJson = """
        {"type":"gtceu:%s","duration":20,"inputs":{"item":[{"content":{"item":"minecraft:oak_planks"}}]},
         "outputs":{"item":[{"content":{"item":"minecraft:acacia_boat"}}]}}
        """.formatted(machine);
    final var original = files.original(fullId, originalJson);
    final var change = files.change(original, RecipeChangeType.UPDATE, originalJson.replace("\"duration\":20", "\"duration\":25"));
    final var plan = files.planner.plan(files.request(context(files, List.of(change), List.of(original), List.of(), Map.of())));

    assertTrue(plan.valid(), plan.diagnostics().toString());
    final String script = plan.files().get(ExportTargetResolver.DEFAULT_SCRIPT);
    assertTrue(script.contains("event.recipes.gtceu." + machine + "('" + name + "')"), script);
    assertTrue(script.contains("event.remove({id: '" + fullId + "'});"), script);
    assertTrue(script.contains(".duration(25)"), script);
    final var operations = new ScriptRecipeIndex(script).operations;
    assertEquals(List.of(true, false), operations.stream().map(ScriptRecipeIndex.Operation::removal).toList());
    assertEquals(List.of(original.id(), original.id()), operations.stream().map(ScriptRecipeIndex.Operation::id).toList());
  }

  @Test
  void nestedStrictNbtRetainsTheOuterQuantityAndExactTag() {
    final var emitter = new GregTechBuilder();
    final var contents = new ExportText().json("""
        {"item":[{"content":{"type":"gtceu:sized","count":3,"ingredient":{
          "type":"forge:nbt","item":"gtceu:turbine_rotor","count":1,
          "nbt":"{GT.PartStats:{Damage:8928,Material:\\"gtceu:iron\\"}}"}}}]}
        """);
    new GregTechIngredientEmitter(emitter).emit(contents, "inputs", true, false);
    assertEquals(".itemInputs(Java.loadClass('dev.latvian.mods.kubejs.item.InputItem').of("
        + "Item.of('gtceu:turbine_rotor', 1, '{GT.PartStats:{Damage:8928,Material:\\\"gtceu:iron\\\"}}').strongNBT(), 3));",
        emitter.finish().strip());
  }

  @Test
  void actualSnapshotDraftsExportOfflineWithExactIdentityAndStableFileContents() throws Exception {
    final var files = new ExportFixtures(root);
    final var snapshot = new ExportText().json(resource("runtime-753.json"));
    final var originals = new ArrayList<dev.recipeeditor.recipeengine.RecipeDefinition>();
    final var changes = new ArrayList<RecipeChange>();
    for (final var entry : snapshot.properties()) {
      final var id = ResourceLocation.parse(entry.getKey());
      final var type = entry.getValue().path("type").asText();
      final var source = new RuntimeRecipeBase().source(files.source, "gtceu-runtime-codec", type, "gtceu:machine");
      final var original = files.validator.validate(id, entry.getValue().toString(), source);
      assertTrue(original.valid(), original.issues().toString());
      final var draft = (ObjectNode) entry.getValue().deepCopy();
      final var first = (ObjectNode) draft.at("/inputs/item/0/content");
      first.put("count", first.path("count").intValue() + 1);
      final var replacement = files.validator.validate(id, draft.toString(), source);
      assertTrue(replacement.valid(), replacement.issues().toString());
      originals.add(original.recipe());
      changes.add(new RecipeChange(id, RecipeChangeType.UPDATE,
          List.of(dev.recipeeditor.recipeengine.editor.OriginalRecipeReference.from(original.recipe())),
          List.of(replacement.recipe()), java.time.Instant.EPOCH, Map.of()));
    }
    final var schema = Map.of("gtna:godforge_molten", "OBSERVED");
    final var golden = context(files, changes.subList(0, 1), originals, List.of(), schema);
    assertEquals(resource("assembler.golden.js").replace("\r\n", "\n"),
        files.planner.plan(files.request(golden)).files().get(ExportTargetResolver.DEFAULT_SCRIPT));
    try (var service = new RecipeExportService(files.planner)) {
      final var initial = context(files, changes, originals, List.of(), schema);
      final var plan = service.dryRun(files.request(initial)).get(10, TimeUnit.SECONDS);
      assertTrue(plan.valid(), plan.diagnostics().toString());
      final String file = ExportTargetResolver.DEFAULT_SCRIPT;
      final String script = plan.files().get(file);
      assertFalse(script.contains("JSON.parse"));
      assertFalse(script.contains("event.custom"));
      assertTrue(script.contains(".chancedOutput('gtceu:raw_crystal_chip', 2500, 0)"));
      assertTrue(script.contains(".inputFluids('#forge:europium 16')"));
      assertTrue(script.contains(".cleanroom(CleanroomType.CLEANROOM)"));
      assertTrue(script.contains(".blastFurnaceTemp(1200)") && script.contains(".blastFurnaceTemp(4200)"));
      assertTrue(script.contains(".outputFluids(Fluid.of('gtna:aluminium_bronze', 1008))"));
      assertTrue(script.contains(".researchWithoutRecipe('1x_gtceu_wetware_processor_computer', Item.of('gtceu:data_module'"));
      assertTrue(script.contains("event.recipes.gtna.godforge_molten('gtna:godforge_molten/gtceu/soda_ash_from_calcite')"));
      assertEquals(ExportResult.Status.SUCCESS, service.export(plan, ignored -> {}).result().get(10, TimeUnit.SECONDS).status());
      assertEquals(script, Files.readString(files.target.resolve(file)));

      final var addon = changes.getLast();
      final var edited = files.validator.validate(addon.id(), addon.replacement().getFirst().rawJson().replace("\"duration\":120", "\"duration\":121"),
          addon.replacement().getFirst().source()).recipe();
      final var revised = new RecipeChange(addon.id(), addon.type(), addon.originals(), List.of(edited), addon.timestamp(), Map.of());
      final var manifest = service.workspace(files.project).get(10, TimeUnit.SECONDS).manifests();
      final var next = context(files, List.of(revised), originals, manifest, schema);
      final var repeat = service.dryRun(files.request(next)).get(10, TimeUnit.SECONDS);
      assertTrue(repeat.valid(), repeat.diagnostics().toString());
      final String updated = repeat.files().get(file);
      assertEquals(script.replace(".duration(120)\n        .category('gtna:godforge_molten')",
          ".duration(121)\n        .category('gtna:godforge_molten')"), updated);
      final var index = new ScriptRecipeIndex(updated, schema.keySet());
      assertEquals(changes.stream().map(RecipeChange::id).collect(java.util.stream.Collectors.toSet()),
          index.operations.stream().filter(op -> !op.removal()).map(ScriptRecipeIndex.Operation::id).collect(java.util.stream.Collectors.toSet()));
      assertEquals(changes.size() * 2, index.operations.size());
      assertEquals(ResourceLocation.parse(ADDON), revised.id());
      assertEquals(ExportResult.Status.SUCCESS, service.export(repeat, ignored -> {}).result().get(10, TimeUnit.SECONDS).status());
      assertEquals(updated, Files.readString(files.target.resolve(file)));
    }
  }

  @Test
  void chanceResourcesRangesComputationAndPerTickArePassedToTheCorrectMethods() throws Exception {
    final var fixture = new ExportFixtures(root);
    final var change = fixture.create("test:assembler/semantics", """
        {"type":"gtceu:assembler","duration":70,
        "inputs":{"item":[{"content":{"type":"gtceu:circuit","configuration":0},"chance":0},
          {"content":{"item":"minecraft:diamond"},"chance":0},{"content":{"tag":"forge:dusts/iron"},"chance":1250,"tierChanceBoost":75},
          {"content":{"type":"gtceu:int_provider","ingredient":{"item":"minecraft:coal"},"sampledCount":-1,
                      "count_provider":{"type":"minecraft:uniform","value":{"min_inclusive":2,"max_inclusive":5}}}}],
          "fluid":[{"content":{"amount":400,"value":{"tag":"forge:water"}},"chance":0},
                   {"content":{"amount":5,"value":{"fluid":"minecraft:water"}},"chance":500,"tierChanceBoost":-20}],
          "eu":[{"content":{"voltage":12,"amperage":3}}]},
        "outputs":{"item":[{"content":{"item":"minecraft:gold_ingot"},"chance":8500,"tierChanceBoost":10}],
          "fluid":[{"content":{"amount":9,"value":{"fluid":"minecraft:lava"}},"chance":3000},
                   {"content":{"inner":{"amount":1,"value":{"fluid":"minecraft:water"}},"sampledCount":-1,
                      "count_provider":{"type":"minecraft:uniform","value":{"min_inclusive":2,"max_inclusive":10}}}}]},
        "tickInputs":{"item":[{"content":{"item":"minecraft:iron_ingot"}}],"eu":[{"content":{"voltage":120,"amperage":4}}],"cwu":[{"content":48}]},
        "tickOutputs":{"eu":[{"content":{"voltage":16,"amperage":2}}]},
        "inputChanceLogics":{"item":"xor","fluid":"and"},"outputChanceLogics":{"item":"first","fluid":"or"},
        "tickInputChanceLogics":{"item":"and"}}
        """);
    final var context = context(fixture, List.of(change), List.of(), List.of(), Map.of());
    final var plan = fixture.planner.plan(fixture.request(context));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final String script = plan.files().get(ExportTargetResolver.DEFAULT_SCRIPT);
    final Context engine = Context.enter();
    try {
      engine.setLanguageVersion(Context.VERSION_ES6);
      final var scope = engine.initStandardObjects();
      final String stub = """
          var calls = [], tick = false;
          var Fluid = { of: function() { return Array.prototype.slice.call(arguments); } };
          var builder = {};
          ['circuit','notConsumable','chancedInput','itemInputsRanged','notConsumableFluid','chancedFluidInput',
           'inputEU','chancedOutput','chancedFluidOutput','outputFluidsRanged','itemInputs','EUt','inputCWU','outputEU',
           'chancedItemInputLogic','chancedFluidInputLogic','chancedItemOutputLogic','chancedFluidOutputLogic',
           'chancedTickInputLogic','duration'].forEach(function(name) {
             builder[name] = function() { calls.push([tick, name].concat(Array.prototype.slice.call(arguments))); return builder; };
          });
          builder.perTick = function(flag) { tick = flag; return builder; };
          var ServerEvents = { recipes: function(callback) {
            callback({ recipes: { gtceu: { assembler: function(id) { calls.push(id); return builder; } } } });
          } };
          """;
      engine.evaluateString(scope, stub + script, "native.js", 1, null);
      assertEquals(new ExportText().json("""
          ["test:semantics",[false,"circuit",0],[false,"notConsumable","minecraft:diamond"],
           [false,"chancedInput","#forge:dusts/iron",1250,75],[false,"itemInputsRanged","minecraft:coal",2,5],
           [false,"notConsumableFluid","#forge:water 400"],[false,"chancedFluidInput",["minecraft:water",5],500,-20],
           [false,"inputEU",12,3],[false,"chancedOutput","minecraft:gold_ingot",8500,10],
           [false,"chancedFluidOutput",["minecraft:lava",9],3000,0],
           [false,"outputFluidsRanged",["minecraft:water",1],2,10],
           [true,"itemInputs","minecraft:iron_ingot"],[true,"EUt",120,4],[true,"inputCWU",48],
           [true,"outputEU",16,2],[false,"chancedItemInputLogic","xor"],[false,"chancedFluidInputLogic","and"],
           [false,"chancedItemOutputLogic","first"],[false,"chancedFluidOutputLogic","or"],
           [false,"chancedTickInputLogic","item","and"],[false,"duration",70]]
          """), new ExportText().json(Context.toString(engine.evaluateString(scope, "JSON.stringify(calls)", "assert", 1, null))));
    } finally {
      Context.exit();
    }
  }

  @Test
  void exportsEditedConditionsAndBlocksMissingIntegrations() throws Exception {
    final var f = new ExportFixtures(root);
    final var model = new dev.recipeeditor.integrations.gregtech.GregTechConditions();
    final var api = new dev.recipeeditor.integrations.api.IntegrationContext("1.20.1",
        dev.recipeeditor.core.importing.ModLoaderType.FORGE, VERSIONS, Map.of());
    final var choices = model.available(api);
    assertFalse(choices.stream().anyMatch(type -> type.id().equals("ftb_quest")));
    String raw = new ExportText().json(resource("runtime-753.json")).get(ASSEMBLER).toString();
    raw = model.replace(raw, -1, model.condition(choices.stream().filter(type -> type.id().equals("dimension")).findFirst().orElseThrow(),
        Map.of("dimension", "minecraft:the_end"), false));
    raw = model.replace(raw, -1, model.condition(choices.stream().filter(type -> type.id().equals("pos_y")).findFirst().orElseThrow(),
        Map.of("min", "120", "max", "130"), false));
    raw = model.replace(raw, -1, model.condition(choices.stream().filter(type -> type.id().equals("daytime")).findFirst().orElseThrow(),
        Map.of(), true));
    final var change = f.create(ASSEMBLER, raw);
    final var plan = f.planner.plan(f.request(context(f, List.of(change), List.of(), List.of(), Map.of())));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final String script = plan.files().get(ExportTargetResolver.DEFAULT_SCRIPT);
    assertTrue(script.contains(".dimension('minecraft:the_end', false)"));
    assertTrue(script.contains(".posY(120, 130, false)"));
    assertTrue(script.contains(".daytime(true)"));
    final var unknown = new ExportText().json("{\"type\":\"other_condition\",\"data\":{\"keep\":[1,2]}}");
    final var extended = model.replace(raw, -1, unknown);
    assertEquals(unknown, new ExportText().json(model.replace(extended, 0, null)).at("/recipeConditions/2"));
    final var quest = new ExportText().json("{\"type\":\"ftb_quest\",\"questId\":42}");
    final var withQuest = f.create(ASSEMBLER, model.replace(raw, -1, quest));
    final var blocked = f.planner.plan(f.request(context(f, List.of(withQuest), List.of(), List.of(), Map.of())));
    assertFalse(blocked.valid());
    assertTrue(blocked.diagnostics().stream().anyMatch(d -> d.message().contains("ftbquests")));
  }

  @Test
  void unsupportedSchemasAndPropertiesStopExplicitJavascriptWithoutFallback() throws Exception {
    final var f = new ExportFixtures(root);
    final JsonNode base = new ExportText().json(resource("runtime-753.json")).get(ADDON);
    final var addon = f.create(ADDON, base.toString());
    final var absentPlan = f.planner.plan(f.request(context(f, List.of(addon), List.of(), List.of(), Map.of("gtna:godforge_molten", "ABSENT"))));
    assertFalse(absentPlan.valid());
    assertTrue(absentPlan.files().isEmpty());
    assertTrue(absentPlan.diagnostics().stream().anyMatch(d -> d.message().contains("schema is not available")));

    final var unknown = new ExportText().json(resource("runtime-753.json")).get(ASSEMBLER);
    ((ObjectNode) unknown).putObject("data").put("extension", 7);
    final var change = f.create(ASSEMBLER, unknown.toString());
    final var plan = f.planner.plan(f.request(context(f, List.of(change), List.of(), List.of(), Map.of())));
    assertFalse(plan.valid());
    assertTrue(plan.files().isEmpty());
    assertTrue(plan.diagnostics().stream().anyMatch(d -> d.message().contains("data.extension")));
  }

  private ExportContext context(final ExportFixtures f, final List<RecipeChange> changes,
                                final List<dev.recipeeditor.recipeengine.RecipeDefinition> originals,
                                final List<ExportManifest> manifests, final Map<String, String> schemas) {
    final var base = f.context(changes, originals, ExportFormat.KUBEJS_JAVASCRIPT, VERSIONS, manifests, OverwritePolicy.OWNED_UNCHANGED);
    return new ExportContext(base.modpack(), base.originals(), base.savedChanges(), f.project,
        base.profile(), manifests, Set.of(), false, schemas);
  }

  private String resource(final String name) throws Exception {
    try (final var input = getClass().getResourceAsStream("/gregtech/" + name)) {
      return new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
