package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.exporters.ExportCapability;
import dev.recipeeditor.exporters.ExportDiagnostic;
import dev.recipeeditor.exporters.ExportFormat;
import dev.recipeeditor.exporters.ExportPlan;
import dev.recipeeditor.exporters.PlannedRecipe;
import dev.recipeeditor.recipeengine.ProvenanceConfidence;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeParseStatus;
import dev.recipeeditor.recipeengine.RecipeProvenance;
import dev.recipeeditor.recipeengine.RecipeTypeDefinition;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class ExportRuntimeCheckTest {
  private static final ResourceLocation BOAT = ResourceLocation.parse("gtceu:assembler/acacia_boat");
  private static final String ASSEMBLER = "gtceu:assembler";
  private static final String SCRIPT = "kubejs/server_scripts/gregtech/test3.js";
  private static final String OUTPUT = "{\"type\":\"gtceu:assembler\",\"outputs\":{\"gtceu:item\":[{\"content\":{\"id\":\"minecraft:acacia_boat\",\"count\":%d}}]}}";

  @Test
  void identifiesAnObservedCountMismatchAndNamesTheCompetingScriptAsPossible() {
    final var risk = new ExportDiagnostic(ExportDiagnostic.Level.WARNING, ExportDiagnostic.Code.RECIPE_LOAD_ORDER,
        "Explicit recipe operation", List.of(BOAT), ExportFormat.DATAPACK, "", SCRIPT);
    final var result = new ExportRuntimeCheck().describe(plan(OUTPUT.formatted(2), List.of(risk)), snapshot(OUTPUT.formatted(1)));
    assertEquals(BOAT + " — Runtime payload differs · possible override: " + SCRIPT, result);
  }

  @Test
  void comparesCodecWithoutLoaderMetadataAndSeparatelyReportsAMissingConditionalRecipe() {
    final var conditional = JsonParser.parseString(OUTPUT.formatted(2)).getAsJsonObject();
    conditional.add("neoforge:conditions", JsonParser.parseString("[{\"type\":\"neoforge:false\"}]"));
    final var exported = plan(conditional.toString(), List.of());
    assertEquals(BOAT + " — Applied", new ExportRuntimeCheck().describe(exported, snapshot(OUTPUT.formatted(2))));
    assertEquals(BOAT + " — Not found · loader conditions may have excluded it",
        new ExportRuntimeCheck().describe(exported, snapshot(null)));
  }

  private static ExportPlan plan(final String payload, final List<ExportDiagnostic> diagnostics) {
    final var recipe = new RecipeDefinition(BOAT, new RecipeTypeDefinition(ASSEMBLER), List.of(), List.of(),
        null, List.of(), null, payload, RecipeParseStatus.PARSED, List.of());
    final var change = new RecipeChange(BOAT, RecipeChangeType.CREATE, List.of(), List.of(recipe), Instant.EPOCH, Map.of());
    final var provenance = new RecipeProvenance(BOAT, RecipeProvenance.Scope.PROJECT, List.of(), Optional.empty(),
        List.of(), ProvenanceConfidence.PROJECT_OVERLAY);
    final String path = "data/gtceu/recipe/assembler/acacia_boat.json";
    final var planned = new PlannedRecipe(change, ExportFormat.DATAPACK, Optional.of(ExportFormat.DATAPACK),
        ExportCapability.supported(""), List.of(), provenance, "", List.of(path));
    return new ExportPlan(null, List.of(planned), Map.of(path, payload), Map.of(), Set.of(), diagnostics);
  }

  private static RuntimeData.Snapshot snapshot(final String payload) {
    final var recipes = new java.util.ArrayList<RuntimeData.Recipe>();
    if (payload != null) {
      final var properties = new JsonObject();
      properties.add("codecPayload", JsonParser.parseString(payload));
      recipes.add(new RuntimeData.Recipe(BOAT.toString(), ASSEMBLER, ASSEMBLER, "GTRecipe", "gtceu",
          RuntimeData.Support.SUPPORTED, properties, "UNKNOWN", List.of()));
    }
    final var environment = new RuntimeData.Environment("test", ".", "1.21.1", "NEOFORGE", "21.1.268", "0.3.1", 1,
        Instant.EPOCH.toString());
    return new RuntimeData.Snapshot(1, "test", true, environment, List.of(), List.of(), recipes, List.of(), List.of());
  }
}
