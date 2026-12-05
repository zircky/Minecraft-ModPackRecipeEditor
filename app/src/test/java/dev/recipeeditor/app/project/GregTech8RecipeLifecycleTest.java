package dev.recipeeditor.app.project;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.*;
import dev.recipeeditor.exporters.*;
import dev.recipeeditor.integrations.Minecraft1211Integration;
import dev.recipeeditor.integrations.gregtech.GregTech8Profile;
import dev.recipeeditor.integrations.gregtech.GregTechAmountRange;
import dev.recipeeditor.integrations.gregtech.GregTechComponentMatch;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeEditing;
import dev.recipeeditor.integrations.gregtech.GregTechSlotEditing;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.TagIndex;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
final class GregTech8RecipeLifecycleTest {
  private static final String BATTERY = "gtceu:alloy_blast_smelter/battery_alloy";
  @TempDir Path root;
  private final ObjectMapper json = new ObjectMapper();
  private final GregTech8Profile gt8 = new GregTech8Profile();

  static Stream<Arguments> capturedRecipes() throws IOException {
    final JsonNode fixtures;
    try (final var input = GregTech8RecipeLifecycleTest.class.getResourceAsStream("/gregtech/runtime-d49b430.json")) {
      fixtures = new ObjectMapper().readTree(input);
    }
    return fixtures.properties().stream().map(entry -> Arguments.of(entry.getKey(), entry.getValue()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("capturedRecipes")
  void editSaveReopenAndExportRealMachinePayload(final String key, final JsonNode captured) throws Exception {
    final var lifecycle = new Lifecycle(key, captured);
    final int time = captured.path("duration").asInt() + 5;
    final var changed = lifecycle.edit("/duration", Integer.toString(time));
    assertEquals(captured.path("inputs"), changed.path("inputs"));
    assertEquals(captured.path("data"), changed.path("data"));
    assertEquals(captured.path("recipeConditions"), changed.path("recipeConditions"));
    final var saved = lifecycle.reopen();
    assertEquals(changed, json.readTree(saved.changes().get(lifecycle.id).replacement().getFirst().rawJson()));
    final String path = "data/" + lifecycle.id.namespace() + "/recipe/" + lifecycle.id.path() + ".json";
    for (final var format : List.of(ExportFormat.DATAPACK, ExportFormat.KUBEJS_JSON)) {
      final var plan = lifecycle.plan(saved, format, List.of());
      assertTrue(plan.valid(), plan.diagnostics().toString());
      final String target = (format == ExportFormat.DATAPACK ? "custom_recipes/" : "kubejs/") + path;
      assertEquals(changed, json.readTree(plan.files().get(target)));
    }
  }

  @Test
  void updatesTheSameManagedScriptAfterReopenAndAFurtherSlotEdit() throws Exception {
    final var lifecycle = new Lifecycle(BATTERY, battery());
    lifecycle.edit("/inputs/gtceu:item/2/content/ingredient/configuration", "7");
    final var first = lifecycle.plan(lifecycle.reopen(), ExportFormat.KUBEJS_JAVASCRIPT, List.of());
    assertTrue(first.valid(), first.diagnostics().toString());
    final var result = lifecycle.export(first);
    final String edited = new GregTechSlotEditing().replace(lifecycle.current(), "outputs", "fluid", 0, 1,
        "{\"fluid\":\"gtceu:battery_alloy\"}", 1440, null, false, true);
    lifecycle.update(edited);
    final var repeated = lifecycle.plan(lifecycle.reopen(), ExportFormat.KUBEJS_JAVASCRIPT, result.manifests());
    assertTrue(repeated.valid(), repeated.diagnostics().toString());
    lifecycle.export(repeated);
    final var script = Files.readString(lifecycle.output.resolve("kubejs/server_scripts/recipes/custom_recipes.js"));
    assertEquals(1, script.lines().filter(line -> line.contains("event.recipes.gtceu.alloy_blast_smelter")).count());
    assertTrue(script.contains(".alloy_blast_smelter('gtceu:battery_alloy')"));
    assertTrue(script.contains("event.remove({id: 'gtceu:alloy_blast_smelter/battery_alloy'})"));
    assertTrue(script.contains(".circuit(7)"));
    assertTrue(script.contains(".outputFluids(Fluid.of('gtceu:battery_alloy', 1440))"));
    assertTrue(script.contains(".EUt(16, 1)"));
    assertTrue(script.contains(".blastFurnaceTemp(660)"));
  }

  @Test
  void preservesComplexCodecStateAndRejectsLossyExplicitJavascript() throws Exception {
    final var lifecycle = new Lifecycle(BATTERY, battery());
    final var slots = new GregTechSlotEditing();
    final var range = new GregTechAmountRange(2, 6);
    final String ranged = slots.replace(lifecycle.current(), "inputs", "item", 0, 9,
        "{\"item\":\"minecraft:iron_ingot\"}", 2, null, false, true, range);
    final var predicate = new GregTechComponentMatch("{\"minecraft:custom_data\":{\"batch\":4}}", true);
    lifecycle.update(slots.replace(ranged, "inputs", "item", 1, 9,
        "{\"item\":\"minecraft:copper_ingot\"}", 1, null, false, true, null, predicate));
    final var saved = lifecycle.reopen();
    final var root = json.readTree(saved.changes().get(lifecycle.id).replacement().getFirst().rawJson());
    assertEquals(range, slots.range(root.at("/inputs/gtceu:item/0/content")).orElseThrow());
    assertEquals(predicate, slots.components(root.at("/inputs/gtceu:item/1/content"), "item").orElseThrow());
    assertEquals(5, root.at("/inputs/gtceu:item/2/content/ingredient/configuration").asInt());
    final var javascript = lifecycle.plan(saved, ExportFormat.KUBEJS_JAVASCRIPT, List.of());
    assertFalse(javascript.valid());
    assertTrue(javascript.files().isEmpty());
    final var datapack = lifecycle.plan(saved, ExportFormat.DATAPACK, List.of());
    assertTrue(datapack.valid(), datapack.diagnostics().toString());
    assertEquals(root, json.readTree(datapack.files().get("custom_recipes/data/gtceu/recipe/alloy_blast_smelter/battery_alloy.json")));
  }

  @Test
  void createsNewMachineRecipeFromEmptySlots() throws Exception {
    final var lifecycle = new Lifecycle(BATTERY, battery());
    final String type = "gtceu:alloy_blast_smelter";
    final var id = ResourceLocation.parse("mre_test:alloy_blast_smelter/created");
    final var slots = new GregTechSlotEditing();
    String draft = gt8.emptyDraft(type, true, false);
    draft = slots.replace(draft, "inputs", "item", 0, 9,
        "{\"tag\":\"c:dusts/lead\"}", 4, null, false, true);
    draft = slots.replaceGt8Circuit(draft, "inputs", 1, 9, 12);
    draft = slots.replace(draft, "outputs", "fluid", 0, 1,
        "{\"fluid\":\"gtceu:battery_alloy\"}", 720, null, false, true);
    final var validated = lifecycle.validator.validate(id, draft, gt8.draftSource(id.toString(), type));
    assertTrue(validated.valid(), validated.issues().toString());
    lifecycle.editor.create(validated.recipe());
    final var saved = lifecycle.reopen();
    final var plan = lifecycle.plan(saved, ExportFormat.KUBEJS_JAVASCRIPT, List.of(), id);
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final String script = plan.files().values().iterator().next();
    assertTrue(script.contains(".alloy_blast_smelter('mre_test:created')"));
    assertTrue(script.contains(".circuit(12)"));
    assertFalse(script.contains("event.remove"));
  }

  @Test
  void movesBismuthBronzeFluidBetweenTimingsAcrossSaveAndExport() throws Exception {
    // Exact codec payload from NeoForge 1.21.1 snapshot 8030e36c-a870-49b9-8645-29f5a3bbc615.
    final var original = json.readTree("""
        {"category":"gtceu:alloy_blast_smelter","duration":2512,"data":{"ebf_temp":1100},"type":"gtceu:alloy_blast_smelter",
         "inputs":{"gtceu:item":[{"content":{"ingredient":{"tag":"c:dusts/bismuth"},"count":1}},
           {"content":{"ingredient":{"tag":"c:dusts/zinc"},"count":1}},
           {"content":{"ingredient":{"tag":"c:dusts/copper"},"count":3}},
           {"content":{"ingredient":{"configuration":13,"type":"gtceu:circuit"},"count":1},"chance":0}],
           "gtceu:fluid":[{"content":{"ingredient":{"tag":"c:nitrogen"},"amount":5000}}]},
         "outputs":{"gtceu:fluid":[{"content":{"ingredient":{"fluid":"gtceu:bismuth_bronze"},"amount":720}}]},
         "tickInputs":{"gtceu:eu":[{"content":120}]}}
        """);
    final var lifecycle = new Lifecycle("gtceu:alloy_blast_smelter/bismuth_bronze_gas", original);
    final var slots = new GregTechSlotEditing();
    String moved = slots.moveTiming(lifecycle.current(), "inputs", "fluid", 0, 3, null, true);
    moved = slots.moveTiming(moved, "outputs", "fluid", 0, 1, null, true);
    lifecycle.update(moved);
    final var saved = lifecycle.reopen();
    final var raw = json.readTree(saved.changes().get(lifecycle.id).replacement().getFirst().rawJson());
    assertTrue(raw.at("/inputs/gtceu:fluid").isMissingNode());
    assertTrue(raw.at("/outputs/gtceu:fluid").isMissingNode());
    assertEquals(original.at("/inputs/gtceu:fluid"), raw.at("/tickInputs/gtceu:fluid"));
    assertEquals(original.at("/outputs/gtceu:fluid"), raw.at("/tickOutputs/gtceu:fluid"));
    assertEquals(original.at("/tickInputs/gtceu:eu"), raw.at("/tickInputs/gtceu:eu"));
    for (final var format : List.of(ExportFormat.DATAPACK, ExportFormat.KUBEJS_JSON)) {
      final var plan = lifecycle.plan(saved, format, List.of());
      assertTrue(plan.valid(), plan.diagnostics().toString());
      final String exported = plan.files().entrySet().stream()
          .filter(entry -> entry.getKey().endsWith("/bismuth_bronze_gas.json")).findFirst().orElseThrow().getValue();
      assertEquals(raw, json.readTree(exported));
    }
    final var nativePlan = lifecycle.plan(saved, ExportFormat.KUBEJS_JAVASCRIPT, List.of());
    assertTrue(nativePlan.valid(), nativePlan.diagnostics().toString());
    final var script = nativePlan.files().values().iterator().next();
    final int input = script.indexOf(".inputFluids(");
    final int output = script.indexOf(".outputFluids(");
    assertTrue(script.contains("parse('c:nitrogen')), 5000)"));
    assertTrue(script.indexOf(".perTick(true)") < input);
    assertTrue(script.indexOf(".perTick(false)") > input);
    assertTrue(script.lastIndexOf(".perTick(true)") < output);
    assertTrue(script.lastIndexOf(".perTick(false)") > output);
    String restored = slots.moveTiming(raw.toString(), "tickInputs", "fluid", 0, 3, null, true);
    restored = slots.moveTiming(restored, "tickOutputs", "fluid", 0, 1, null, true);
    assertEquals(original, json.readTree(restored));
  }

  @Test
  void savesAndReexportsAnAssemblyResearchPairWithoutGeneratingDuplicates() throws Exception {
    final var assemblyId = ResourceLocation.parse("test:assembly_line/conveyor");
    final var scannerId = ResourceLocation.parse("test:scanner/mre_research/assembly_line/conveyor");
    final var assembly = json.readTree("""
        {"type":"gtceu:assembly_line","category":"gtceu:assembly_line","duration":100,
         "inputs":{"gtceu:item":[{"content":{"ingredient":{"item":"minecraft:iron_ingot"},"count":1}}]},
         "outputs":{"gtceu:item":[{"content":{"ingredient":{"item":"minecraft:iron_block"},"count":1}}]}}
        """);
    final var lifecycle = new Lifecycle(assemblyId.toString(), assembly);
    final var parent = (com.fasterxml.jackson.databind.node.ObjectNode) assembly;
    parent.set("recipeConditions", json.readTree("""
        [{"type":"gtceu:research","research":[{"research_id":"mre_test",
          "data_item":{"id":"gtceu:data_stick","count":1,"components":{
            "gtceu:research_item":{"research_id":"mre_test","research_type":"gtceu:assembly_line"}}}}]}]
        """));
    final String scanner = """
        {"type":"gtceu:scanner","category":"gtceu:scanner","duration":900,"data":{"scan_for_research":1},
         "inputs":{"gtceu:item":[{"content":{"ingredient":{"item":"gtceu:data_stick"},"count":1}},
                                {"content":{"ingredient":{"item":"minecraft:iron_ingot"},"count":1}}]},
         "outputs":{"gtceu:item":[{"content":{"ingredient":{"type":"neoforge:components","items":"gtceu:data_stick",
           "components":{"gtceu:research_item":{"research_id":"mre_test","research_type":"gtceu:assembly_line"}},
           "strict":true},"count":1}}]},
         "tickInputs":{"gtceu:eu":[{"content":1920}]}}
        """;
    final var edited = lifecycle.validator.validate(assemblyId, parent.toString(),
        gt8.draftSource(assemblyId.toString(), "gtceu:assembly_line")).recipe();
    final var research = lifecycle.validator.validate(scannerId, scanner,
        gt8.draftSource(scannerId.toString(), "gtceu:scanner")).recipe();
    lifecycle.editor.saveWithResearch(edited, research, "mre_test", false);
    lifecycle.editor.undo();
    assertTrue(lifecycle.editor.snapshot().changes().isEmpty());
    lifecycle.editor.redo();
    final var saved = lifecycle.reopen();
    assertEquals(Set.of(assemblyId, scannerId), saved.changes().keySet());
    final var incomplete = lifecycle.plan(saved, ExportFormat.KUBEJS_JAVASCRIPT, List.of());
    assertFalse(incomplete.valid());
    final var profile = incomplete.request().context().profile();
    final var context = new ExportContext(lifecycle.pack, lifecycle.editor.originals(), saved, lifecycle.project, profile, List.of(), Set.of(), false);
    final var request = new ExportRequest(context, saved.changes().keySet(), Map.of(), List.of());
    final var first = lifecycle.planner().plan(request);
    assertTrue(first.valid(), first.diagnostics().toString());
    final var result = lifecycle.export(first);
    final var repeatContext = new ExportContext(lifecycle.pack, lifecycle.editor.originals(), lifecycle.reopen(), lifecycle.project, profile,
        result.manifests(), Set.of(), false);
    final var repeated = lifecycle.planner().plan(new ExportRequest(repeatContext, saved.changes().keySet(), Map.of(), List.of()));
    assertTrue(repeated.valid(), repeated.diagnostics().toString());
    assertEquals(first.files(), repeated.files());
    assertEquals(1, repeated.files().values().stream().flatMap(String::lines)
        .filter(line -> line.contains(".id('test:scanner/mre_research/assembly_line/conveyor')")).count());
  }

  private JsonNode battery() throws IOException {
    return (JsonNode) capturedRecipes().filter(args -> args.get()[0].equals(BATTERY)).findFirst().orElseThrow().get()[1];
  }

  private final class Lifecycle {
    private final ResourceLocation id;
    private final String type;
    private final Path instance = Files.createDirectory(root.resolve("instance"));
    private final Path output = Files.createDirectory(root.resolve("output"));
    private final Path project = root.resolve("project.json");
    private final RecipeValidator validator;
    private final RecipeEditorService editor;
    private final ModpackDefinition pack;

    Lifecycle(final String key, final JsonNode captured) throws IOException {
      id = ResourceLocation.parse(key);
      type = captured.path("type").asText();
      final var format = new Minecraft1211Integration();
      validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
      final var runtimeSource = new RuntimeRecipeBase().source(instance, GregTech8Profile.RUNTIME_ADAPTER, type, type);
      final var base = validator.validate(id, captured.toString(), runtimeSource);
      assertTrue(base.valid(), base.issues().toString());
      editor = new RecipeEditorService(new RecipeIndex(List.of(base.recipe()), new TagIndex(List.of())), validator);
      pack = new ModpackDefinition(instance, instance, "GT8 snapshot fixture", new MinecraftVersion("1.21.1", List.of()),
          new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()),
          List.of(mod("gtceu", GregTech8Profile.VERSION), mod("kubejs", GregTech8Profile.KUBEJS)));
    }

    private ModScanResult mod(final String key, final String version) {
      final var file = instance.resolve(key + ".jar");
      final var metadata = new ModMetadata(key, key, version, "", List.of(), List.of(), ModLoaderType.NEOFORGE, "fixture", "");
      return new ModScanResult(file, List.of(new ModDefinition(metadata, file, ScanStatus.OK, List.of())), ScanStatus.OK, List.of());
    }

    String current() {
      return editor.effective().findById(id).getFirst().rawJson();
    }

    void update(final String raw) {
      final var edited = validator.validate(id, raw, gt8.draftSource(id.toString(), type));
      assertTrue(edited.valid(), edited.issues().toString());
      editor.update(id, edited.recipe());
    }

    JsonNode edit(final String path, final String value) throws IOException {
      update(new GregTechRecipeEditing().replace(current(), path, value));
      return json.readTree(current());
    }

    RecipeChangeSet reopen() throws Exception {
      try (final var persistence = new FileProjectPersistence()) {
        persistence.save(project, ProjectDocument.capture(instance, editor.persistentSnapshot())).get(10, TimeUnit.SECONDS);
      }
      try (final var persistence = new FileProjectPersistence()) {
        final var saved = persistence.load(project).get(10, TimeUnit.SECONDS).materialize(validator, project);
        editor.restore(saved);
        return saved;
      }
    }

    ExportPlan plan(final RecipeChangeSet saved, final ExportFormat format, final List<ExportManifest> manifests) {
      return plan(saved, format, manifests, id);
    }

    ExportPlan plan(final RecipeChangeSet saved, final ExportFormat format, final List<ExportManifest> manifests,
                    final ResourceLocation selectedId) {
      final var profile = new ExportProfile("gt8fixture", "GT8", output, format,
          OverwritePolicy.OWNED_UNCHANGED, true, "1.21.1", "NEOFORGE");
      final var context = new ExportContext(pack, editor.originals(), saved, project, profile, manifests, Set.of(), false);
      return planner().plan(new ExportRequest(context, Set.of(selectedId), Map.of(), List.of()));
    }

    private ExportPlanner planner() {
      return new ExportPlanner(List.of(new DatapackRecipeExporter(), new KubeJsRecipeExporter()), new ExportValidator(validator));
    }

    ExportResult export(final ExportPlan plan) throws Exception {
      try (final var service = new RecipeExportService(planner())) {
        final var result = service.export(plan, ignored -> {}).result().get(10, TimeUnit.SECONDS);
        assertEquals(ExportResult.Status.SUCCESS, result.status(), result.diagnostics().toString());
        return result;
      }
    }
  }
}
