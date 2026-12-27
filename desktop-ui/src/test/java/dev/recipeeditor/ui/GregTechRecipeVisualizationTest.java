package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;
import dev.recipeeditor.recipeengine.RecipeSlotState;

import com.google.gson.JsonParser;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.ProjectRecipeParsers;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.RecipeMachineLayout;
import dev.recipeeditor.recipeengine.RecipeOutput;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class GregTechRecipeVisualizationTest {
  @Test
  void preservesNestedRotorIdentityAndShowsUnsupportedSlotsAsOccupied() {
    final var catalog = catalog("gtceu:macerator", "gtceu-runtime-codec", """
        {"codecPayload":{"inputs":{"item":[
          {"content":{"type":"gtceu:sized","count":2,"ingredient":{"type":"forge:nbt","item":"gtceu:turbine_rotor","count":1,
            "nbt":"{GT:{PartStats:{Material:\\"gtceu:iron\\",Damage:8928}}}"}}},
          {"content":{"type":"addon:unknown","field":true}}]}}}
        """);
    final var recipe = catalog.visible().recipes().getFirst();
    final var group = recipe.layout().machine().orElseThrow().groups().getFirst();
    final var rotor = RecipeSlotContent.parse(group.slots().getFirst().rawJson());
    assertEquals(RecipeSlotState.FILLED, rotor.state());
    assertEquals("gtceu:turbine_rotor", rotor.id().toString());
    assertEquals(2, rotor.amount());
    assertTrue(rotor.nbt().contains("gtceu:iron"));
    assertTrue(rotor.nbt().contains("8928"));
    assertFalse(group.slots().get(1).rawJson().isBlank());
  }

  @Test
  void supportsCurrentCapabilityPayloadWithoutMachineRegistryOrKubeJsSchema() {
    final var catalog = catalog("addon:custom", "gtceu-runtime-codec", """
        {"codecPayload":{"duration":120,"outputs":{"gtceu:fluid":[
          {"content":{"amount":144,"value":[{"fluid":"fixture:molten_result"}]},"chance":5,"maxChance":10}
        ]},"tickInputs":{"gtceu:eu":[{"content":{"voltage":32,"amperage":2}}],
           "gtceu:item":[{"content":{"tag":"fixture:catalyst"},"chance":0}]},
           "recipeConditions":[{"type":"fixture:condition"}]},
         "visualPayload":{"inputs":{"gtceu:item":[
            {"content":{"type":"gtceu:sized","count":3,"ingredient":{"item":"fixture:input"}}}
         ],"addon:power":[{"content":{"data":1}}]}}}
        """);
    final var recipe = catalog.visible().recipes().getFirst();
    final var layout = new RecipeLayoutResolver().resolve(recipe).orElseThrow().machine().orElseThrow();
    assertEquals(Set.of("Item inputs", "Fluid outputs"),
        new HashSet<>(layout.groups().stream().map(RecipeMachineLayout.Group::label).toList()));
    final var combined = layout.groups().stream().filter(group -> group.label().equals("Item inputs")).findFirst().orElseThrow();
    assertEquals(2, combined.slots().size());
    assertFalse(combined.slots().getFirst().perTick());
    assertTrue(combined.slots().getLast().perTick());
    assertEquals(1, combined.slots().getLast().contentIndex());
    assertEquals(0, combined.slots().getLast().recipeIndex());
    assertEquals("6 s", layout.properties().get("Duration"));
    assertEquals("64 EU/t", layout.properties().get("Energy usage"));
    assertTrue(layout.groups().stream().flatMap(group -> group.slots().stream()).anyMatch(slot -> slot.annotation().contains("Non-consumable")));
    assertTrue(layout.groups().stream().flatMap(group -> group.slots().stream()).anyMatch(slot -> slot.annotation().contains("50%")));
    assertTrue(layout.properties().values().stream().anyMatch(v -> v.contains("fixture:condition")));
    assertTrue(recipe.diagnostics().stream().anyMatch(note -> note.message().contains("addon:power")));
    final var result = new RecipeDisplayNameResolver(new RegistryIndex(List.of()), new RecipeTypeDisplayNameResolver())
        .resolve(recipe, "en_us");
    assertEquals("fixture:molten_result", result.name());
    assertEquals(ResourceKind.FLUID, result.previewOutput().orElseThrow().kind());
    assertEquals(144, result.previewOutput().orElseThrow().amount());
    assertTrue(catalog.authorable().recipes().isEmpty());
  }

  @Test
  void legacyPayloadRetainsItemStackAndAbsentPayloadStaysUnknown() {
    final var old = catalog("gtceu:assembler", "gtceu-7.1.4", """
        {"outputs":{"item":[{"content":{"type":"gtceu:sized","count":2,
            "ingredient":{"item":"fixture:stack","nbt":"{Damage:1}"}}}]}}
        """).visible().recipes().getFirst();
    final var stack = assertInstanceOf(RecipeOutput.Fixed.class, old.outputs().getFirst());
    assertEquals(2, stack.count());
    assertEquals("{Damage:1}", RecipeSlotContent.parse(stack.rawDetails()).nbt());
    assertTrue(new RecipeLayoutResolver().resolve(old).isPresent());
    final var missing = catalog("gtceu:alloy_blast_smelter", "generic", "{}").visible().recipes().getFirst();
    assertTrue(new RecipeLayoutResolver().resolve(missing).isEmpty());
    assertEquals("Unknown result", new RecipeDisplayNameResolver(new RegistryIndex(List.of()), new RecipeTypeDisplayNameResolver()).resolve(missing, "en_us").name());
  }

  @Test
  void complete753CodecIsEditableWithoutTreatingExportOrV8AsVerified() {
    final String payload = """
        {"codecPayload":{"type":"gtceu:assembler","duration":64,
          "inputs":{"item":[{"content":{"type":"gtceu:circuit","configuration":4},"chance":0}]},
          "outputs":{"item":[{"content":{"item":"gtceu:steel_frame"}}]}},
         "gtExtraction":{"status":"COMPLETE"}}
        """;
    String probes = """
        "inputsStatus":"COMPLETE","inputs":{"item":1},"outputsStatus":"COMPLETE","outputs":{"item":1},
        "tickInputsStatus":"COMPLETE","tickInputs":{},"tickOutputsStatus":"COMPLETE","tickOutputs":{},
        """;
    String measured = payload.replace("\"status\":", probes + "\"status\":");
    assertEquals(1, catalog("gtceu:assembler", "gtceu-runtime-codec", measured, "7.6.1").authorable().recipes().size());
    assertTrue(catalog("gtceu:assembler", "gtceu-runtime-codec", measured.replace("\"item\":1", "\"item\":2"),
        "7.6.1").authorable().recipes().isEmpty());
    final var complete = catalog("gtceu:assembler", "gtceu-runtime-codec", payload, "7.5.3");
    assertEquals(1, complete.authorable().recipes().size());
    assertTrue(complete.visible().recipes().getFirst().layout().machine().isPresent());
    assertTrue(catalog("gtceu:assembler", "gtceu-runtime-codec", payload.replace("COMPLETE", "PARTIAL"), "7.5.3").authorable().recipes().isEmpty());
    assertTrue(catalog("gtceu:assembler", "gtceu-runtime-codec", payload, "8.0.0-SNAPSHOT+e24b238").authorable().recipes().isEmpty());
  }

  @Test
  @org.junit.jupiter.api.Tag("integration")
  void runtimeViewerShowsLocalizedMachineAndSlotsWithoutEditableSelector() throws Exception {
    final var runtime = catalog("gtceu:alloy_blast_smelter", "gtceu-runtime-codec", """
        {"codecPayload":{"inputs":{"gtceu:item":[{"content":{"item":"fixture:ore"}}]},
         "outputs":{"gtceu:fluid":[{"content":{"amount":144,"value":{"fluid":"fixture:result"}}}]},"duration":80}}
        """);
    final var asset = new ResourceDocument(new ResourceSource(SourceType.MOD_JAR, List.of("gtceu"), java.nio.file.Path.of("fixture.jar"),
        "assets/gtceu/lang/en_us.json", "fixture"), "{\"gtceu.alloy_blast_smelter\":\"Alloy Blast Smelter\"}");
    final var registry = new RegistryIndex(List.of(), new ResourceScanResult(List.of(asset), List.of(), List.of()));
    final var originals = new RecipeIndex(List.of(), new TagIndex(List.of()));
    final var editor = new dev.recipeeditor.recipeengine.editor.RecipeEditorService(originals,
        new RecipeValidator(new ProjectRecipeParsers().parsers(), registry));
    final var discovery = new DiscoveryResult(java.nio.file.Path.of("."), registry, originals, List.of(), 0);
    final var type = dev.recipeeditor.core.ResourceLocation.parse("gtceu:alloy_blast_smelter");
    final var machine = new dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine(type, type.toString(), "UNKNOWN", "8.0.0", Map.of());
    try (final var tasks = new EditorTasks()) {
      FxLayoutTestSupport.run(() -> {
        try (final var view = new RecipeBrowserView(discovery, editor, tasks, (recipe, format) -> {
        },
            new IntegrationContext("1.20.1", ModLoaderType.FORGE, Map.of("gtceu", "8.0.0"), Map.of()))) {
          new javafx.scene.Scene(view, 1350, 850);
          view.applyCss();
          view.layout();
          var filter = view.lookupAll(".combo-box").stream()
              .filter(node -> "Source mod or namespace".equals(node.getAccessibleText()))
              .map(node -> (javafx.scene.control.ComboBox<?>) node).findFirst().orElseThrow();
          assertEquals(List.of("All"), filter.getItems());
          editor.applyRuntimeCatalog(registry, runtime.visible(), runtime.authorable(), runtime.incompatible(), runtime.evidence().keySet(), "fixture");
          view.runtime(runtime, discovery, List.of(machine));
          assertEquals(List.of("All", "gtceu"), filter.getItems());
          filter.getSelectionModel().select(1);
          view.showRuntime();
          assertEquals("gtceu", filter.getValue());
          view.applyCss();
          view.layout();
          final var table = (javafx.scene.control.TableView<?>) view.lookup("#recipe-table");
          table.getSelectionModel().selectFirst();
          view.applyCss();
          view.layout();
          assertNotNull(view.lookup(".processing-recipe-layout"));
          assertNull(view.lookup("#gt-machine-type"));
          assertTrue(view.lookupAll(".label").stream().anyMatch(node -> node instanceof javafx.scene.control.Label label
              && label.getText().equals("Machine: Alloy Blast Smelter")));
        }
      });
    }
  }

  private RuntimeRecipeCatalog.Catalog catalog(final String type, final String adapter, final String payload) {
    return catalog(type, adapter, payload, "");
  }

  private RuntimeRecipeCatalog.Catalog catalog(final String type, final String adapter, final String payload, final String version) {
    final var recipes = List.of(new RuntimeData.Recipe("fixture:codec_sample", type, "gtceu:machine",
        "com.gregtechceu.gtceu.api.recipe.GTRecipe", adapter, RuntimeData.Support.PARTIALLY_SUPPORTED,
        JsonParser.parseString(payload).getAsJsonObject(), "fixture", List.of()));
    final var snapshot = new RuntimeData.Snapshot(2, "fixture", true, new RuntimeData.Environment("test", "fixture", "1.20.1",
        "FORGE", "47", "0.1", 0, "now"), List.of(), List.of(), recipes,
        version.isEmpty() ? List.of() : List.of(new RuntimeData.Mod("gtceu", version, "GregTech")), List.of());
    final var tags = new TagIndex(List.of());
    final var originals = new RecipeIndex(List.of(), tags);
    final var registry = new RegistryIndex(List.of());
    return new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot, tags,
        new RecipeValidator(new ProjectRecipeParsers().parsers(), registry),
        new IntegrationContext("1.20.1", ModLoaderType.FORGE, version.isEmpty() ? Map.of() : Map.of("gtceu", version), Map.of()));
  }
}
