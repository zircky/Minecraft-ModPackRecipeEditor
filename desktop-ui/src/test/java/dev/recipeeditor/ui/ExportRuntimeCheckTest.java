package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.*;
import dev.recipeeditor.exporters.DatapackRecipeExporter;
import dev.recipeeditor.exporters.ExportCapability;
import dev.recipeeditor.exporters.ExportContext;
import dev.recipeeditor.exporters.ExportFormat;
import dev.recipeeditor.exporters.ExportPlan;
import dev.recipeeditor.exporters.ExportPlanner;
import dev.recipeeditor.exporters.ExportProfile;
import dev.recipeeditor.exporters.ExportRequest;
import dev.recipeeditor.exporters.ExportValidator;
import dev.recipeeditor.exporters.OverwritePolicy;
import dev.recipeeditor.exporters.PlannedRecipe;
import dev.recipeeditor.integrations.Minecraft1211Integration;
import dev.recipeeditor.integrations.gregtech.GregTech8Profile;
import dev.recipeeditor.recipeengine.ProvenanceConfidence;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeParseStatus;
import dev.recipeeditor.recipeengine.RecipeProvenance;
import dev.recipeeditor.recipeengine.RecipeTypeDefinition;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import dev.recipeeditor.recipeengine.editor.RecipeChangeSet;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.TagIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.time.Instant;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ExportRuntimeCheckTest {
  private static final ResourceLocation BOAT = ResourceLocation.parse("gtceu:assembler/acacia_boat");
  private static final String ASSEMBLER = "gtceu:assembler";
  private static final String SCRIPT = "kubejs/server_scripts/gregtech/test3.js";
  private static final String OUTPUT = "{\"type\":\"gtceu:assembler\",\"outputs\":{\"gtceu:item\":[{\"content\":{\"id\":\"minecraft:acacia_boat\",\"count\":%d}}]}}";

  @Test
  void identifiesAnObservedCountMismatchAndFindsTheCompetingScriptInTheModpack(@TempDir Path root) throws Exception {
    final var instance = Files.createDirectory(root.resolve("instance"));
    final var script = instance.resolve(SCRIPT);
    Files.createDirectories(script.getParent());
    Files.writeString(script, "ServerEvents.recipes(event => { event.remove({id: 'gtceu:assembler/acacia_boat'}); });");
    final var jar = instance.resolve("gtceu.jar");
    final var metadata = new ModMetadata("gtceu", "GregTech", GregTech8Profile.VERSION, "", List.of(), List.of(),
        ModLoaderType.NEOFORGE, "fixture", "");
    final var mod = new ModDefinition(metadata, jar, ScanStatus.OK, List.of());
    final var pack = new ModpackDefinition(instance, instance, "fixture", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()),
        List.of(new ModScanResult(jar, List.of(mod), ScanStatus.OK, List.of())));
    final var serializer = new Minecraft1211Integration();
    final var validator = new RecipeValidator(serializer.parsers(), new RegistryIndex(List.of()), serializer.layout());
    final String minecraftPayload = """
        {"category":"gtceu:assembler","duration":100,"type":"gtceu:assembler",
         "inputs":{"gtceu:item":[{"content":{"ingredient":{"item":"minecraft:acacia_planks"},"count":6}}]},
         "outputs":{"gtceu:item":[{"content":{"ingredient":{"item":"minecraft:acacia_boat"},"count":%d}}]},
         "tickInputs":{"gtceu:eu":[{"content":4}]}}
        """;
    final var recipe = validator.validate(BOAT, minecraftPayload.formatted(2),
        new GregTech8Profile().draftSource(BOAT.toString(), ASSEMBLER)).recipe();
    final var change = new RecipeChange(BOAT, RecipeChangeType.CREATE, List.of(), List.of(recipe), Instant.EPOCH, Map.of());
    final var target = Files.createDirectory(root.resolve("export"));
    final var context = new ExportContext(pack, new RecipeIndex(List.of(), new TagIndex(List.of())),
        new RecipeChangeSet(Map.of(BOAT, change)), root.resolve("project.json"),
        new ExportProfile("testprofile", "Test", target, ExportFormat.DATAPACK, OverwritePolicy.REFUSE, true, "1.21.1", "NEOFORGE"),
        List.of(), Set.of(), false);
    final var plan = new ExportPlanner(List.of(new DatapackRecipeExporter()), new ExportValidator(validator))
        .plan(new ExportRequest(context, Set.of(BOAT), Map.of(), List.of()));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final var result = new ExportRuntimeCheck().describe(plan, snapshot(minecraftPayload.formatted(1)));
    assertEquals(BOAT + " — Runtime payload differs · possible override: " + Path.of(SCRIPT), result);
  }

  @Test
  void comparesCodecWithoutLoaderMetadataAndSeparatelyReportsAMissingConditionalRecipe() {
    final var conditional = JsonParser.parseString(OUTPUT.formatted(2)).getAsJsonObject();
    conditional.add("neoforge:conditions", JsonParser.parseString("[{\"type\":\"neoforge:false\"}]"));
    final var exported = plan(conditional.toString());
    assertEquals(BOAT + " — Applied", new ExportRuntimeCheck().describe(exported, snapshot(OUTPUT.formatted(2))));
    assertEquals(BOAT + " — Not found · loader conditions may have excluded it",
        new ExportRuntimeCheck().describe(exported, snapshot(null)));
  }

  private static ExportPlan plan(final String payload) {
    final var recipe = new RecipeDefinition(BOAT, new RecipeTypeDefinition(ASSEMBLER), List.of(), List.of(),
        null, List.of(), null, payload, RecipeParseStatus.PARSED, List.of());
    final var change = new RecipeChange(BOAT, RecipeChangeType.CREATE, List.of(), List.of(recipe), Instant.EPOCH, Map.of());
    final var provenance = new RecipeProvenance(BOAT, RecipeProvenance.Scope.PROJECT, List.of(), Optional.empty(),
        List.of(), ProvenanceConfidence.PROJECT_OVERLAY);
    final String path = "data/gtceu/recipe/assembler/acacia_boat.json";
    final var planned = new PlannedRecipe(change, ExportFormat.DATAPACK, Optional.of(ExportFormat.DATAPACK),
        ExportCapability.supported(""), List.of(), provenance, "", List.of(path));
    return new ExportPlan(null, List.of(planned), Map.of(path, payload), Map.of(), Set.of(), List.of());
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
