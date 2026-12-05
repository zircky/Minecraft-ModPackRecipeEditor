package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.GregTechPresentation;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Position;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.SourceType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class AssemblyLineResearchTest {
  @Test
  void assemblyLinePlacesAllObservedSlotsWithoutReorderingThem() {
    final var layout = new GregTechPresentation(Map.of("gt.capabilityStatus", "OBSERVED",
        "gt.limit.inputs.item", "16", "gt.limit.inputs.fluid", "4", "gt.limit.outputs.item", "1"))
        .geometry("gtceu:assembly_line").orElseThrow();
    assertEquals(21, layout.slots().size());
    assertEquals(4, layout.height());
    for (int i = 0; i < 16; i++) assertEquals(new Position("Item inputs", i, i % 4, i / 4), layout.slots().get(i));
    for (int i = 0; i < 4; i++) assertEquals(new Position("Fluid inputs", i, 4, i), layout.slots().get(16 + i));
    assertEquals(5, layout.arrowColumn());
    assertEquals(6, layout.slots().getLast().column());
  }

  @Test
  void legacyStationCopyKeepsResearchNbtAndComputation() {
    final var model = new GregTechResearch();
    final var validator = new RecipeValidator(new dev.recipeeditor.integrations.ProjectRecipeParsers().parsers(), new RegistryIndex(List.of()));
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), Path.of("project.json"), "", "Test");
    final var recipe = validator.validate("gtceu:research_station/legacy", """
        {"type":"gtceu:research_station","category":"gtceu:research_station","duration":16000,
         "data":{"hide_duration":1,"duration_is_total_cwu":1},
         "inputs":{"item":[{"content":{"type":"gtceu:sized","ingredient":{"item":"gtceu:data_orb"},"count":1}},
                           {"content":{"type":"gtceu:sized","ingredient":{"item":"gtceu:luv_field_generator"},"count":1}}]},
         "outputs":{"item":[{"content":{"type":"gtceu:sized","ingredient":{"type":"forge:nbt","item":"gtceu:data_orb","count":1,
         "nbt":"{assembly_line_research:{research_id:\"legacy\",research_type:\"gtceu:assembly_line\"},Other:1}"},"count":1}}]},
         "tickInputs":{"eu":[{"content":30720}],"cwu":[{"content":4}]}}
        """.replace("research_id:\"legacy\",research_type:\"gtceu:assembly_line\"",
            "research_id:\\\"legacy\\\",research_type:\\\"gtceu:assembly_line\\\""), source).recipe();
    final var original = model.read(recipe).orElseThrow();
    final var copy = model.fork(original, original, ResourceLocation.parse("test:assembly_line/legacy"),
        ResourceLocation.parse("gtceu:zpm_field_generator"), 32768, 8192, 8);
    assertTrue(copy.result().path("nbt").asText().contains("Other:1"));
    assertEquals(copy.key(), model.key(copy.reference().path("research").get(0), false));
    assertEquals(8, copy.payload().at("/tickInputs/cwu/0/content").asInt());
    assertEquals(1, copy.payload().at("/data/duration_is_total_cwu").asInt());
  }

  @Test
  void researchCopyRetainsComponentsAndItsRecipeIdAcrossLaterEdits() {
    final var model = new GregTechResearch();
    final var adapter = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var validator = new RecipeValidator(adapter.parsers(), new RegistryIndex(List.of()), adapter.layout());
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), Path.of("project.json"), "", "Test");
    final var recipe = validator.validate("gtceu:scanner/1_x_gtceu_iv_conveyor_module", """
        {"type":"gtceu:scanner","category":"gtceu:scanner","duration":900,"data":{"scan_for_research":1},
         "inputs":{"gtceu:item":[{"content":{"ingredient":{"item":"gtceu:data_stick"},"count":1}},
                               {"content":{"ingredient":{"item":"gtceu:iv_conveyor_module"},"count":1}}]},
         "outputs":{"gtceu:item":[{"content":{"ingredient":{"type":"neoforge:components","items":"gtceu:data_stick",
         "components":{"gtceu:research_item":{"research_id":"1x_gtceu_iv_conveyor_module","research_type":"gtceu:assembly_line"},
                       "gtceu:data_item":{"capacity":8,"requires_data_bank":false}},"strict":true},"count":1}}]},
         "tickInputs":{"gtceu:eu":[{"content":1920}]}}
        """, source).recipe();
    final var original = model.read(recipe).orElseThrow();
    final var parent = ResourceLocation.parse("test:assembly_line/conveyor");
    final var item = ResourceLocation.parse("gtceu:luv_conveyor_module");
    final var first = model.fork(original, original, parent, item, 600, 128, 0);
    final var second = model.fork(first, first, parent, item, 1200, 128, 0);
    assertEquals(first.recipe().id(), second.recipe().id());
    assertNotEquals(first.key(), second.key());
    assertEquals(900, original.payload().path("duration").asInt());
    assertEquals(1200, second.payload().path("duration").asInt());
    assertEquals(8, second.result().path("components").path("gtceu:data_item").path("capacity").asInt());
    assertEquals(second.key(), model.key(second.reference().path("research").get(0), true));
  }
}
