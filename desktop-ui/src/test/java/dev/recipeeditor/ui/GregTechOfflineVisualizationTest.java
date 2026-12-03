package dev.recipeeditor.ui;

import dev.recipeeditor.integrations.gregtech.GregTechRecipeVisualization;
import dev.recipeeditor.integrations.gregtech.GregTechPresentation;

import dev.recipeeditor.companionclient.RuntimeSnapshotService;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.editor.RuntimeRecipeBase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("external")
@EnabledIfSystemProperty(named = "runtimeSnapshotFile", matches = ".+")
final class GregTechOfflineVisualizationTest {
  @Test
  void readsRealLegacySnapshotWithoutMinecraft() throws Exception {
    final var snapshot = new RuntimeSnapshotService().load(Path.of(System.getProperty("runtimeSnapshotFile")));
    final var adapter = new GregTechRecipeVisualization();
    final var resolver = new RecipeLayoutResolver();
    final var types = new HashSet<String>();
    final var projected = new HashSet<String>();
    int resources = 0;
    for (final var row : snapshot.recipes()) {
      if (!adapter.supports(row)) continue;
      types.add(row.type());
      final var observed = adapter.project(ResourceLocation.parse(row.id()), row, row.properties(),
          new RuntimeRecipeBase().source(Path.of(snapshot.environment().sourceInstance()), row.adapter(), row.type(), row.serializer()),
          new GregTechPresentation(Map.of()));
      if (observed.isEmpty()) continue;
      final var recipe = observed.orElseThrow();
      if (row.id().equals("gtceu:assembly_line/research_station") && row.adapter().equals("gtceu-7.1.4")
          && row.properties().has("recipeConditions")) {
        final var layout = resolver.resolve(recipe).orElseThrow().machine().orElseThrow();
        assertFalse(layout.groups().isEmpty());
        assertTrue(layout.properties().containsKey("Duration"));
        assertTrue(layout.properties().containsKey("Energy usage"));
        assertTrue(recipe.outputs().stream().anyMatch(dev.recipeeditor.recipeengine.RecipeOutput.Fixed.class::isInstance));
        System.out.println("Research station · input slots " + recipe.inputs().size() + " · output slots " + recipe.outputs().size()
            + " · duration " + layout.properties().get("Duration") + " · EU/t " + layout.properties().get("Energy usage"));
      }
      if (!recipe.inputs().isEmpty() || !recipe.outputs().isEmpty()) {
        assertTrue(resolver.resolve(recipe).flatMap(RecipeLayoutModel::machine).isPresent(), row.id());
        projected.add(row.type());
        resources++;
      }
    }
    assertFalse(types.isEmpty());
    final var version = snapshot.mods().stream().filter(mod -> mod.id().equals("gtceu")).findFirst().orElseThrow().version();
    if (version.equals("7.1.4")) assertFalse(projected.isEmpty());
    else if (snapshot.recipes().stream().filter(adapter::supports).allMatch(row -> row.properties().size() == 0))
      assertTrue(projected.isEmpty());
    System.out.println("GTCEu " + version + " · observed types " + types.size() + " · types with resource layouts " + projected.size()
        + " · recipes with resource layouts " + resources);
  }
}
