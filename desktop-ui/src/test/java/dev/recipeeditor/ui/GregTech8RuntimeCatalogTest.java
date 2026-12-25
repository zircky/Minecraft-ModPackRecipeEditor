package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.Minecraft1211Integration;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.integrations.gregtech.GregTech8Profile;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.TagIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class GregTech8RuntimeCatalogTest {
  private static final String TYPE = "gtceu:alloy_blast_smelter";
  private static final ResourceLocation ID = ResourceLocation.parse(TYPE + "/battery_alloy");
  @TempDir Path instance;

  @Test
  void projectsCompleteGt8CodecAndKeepsIncompletePayloadReadOnly() {
    final var valid = prepare(List.of(), GregTech8Profile.VERSION);
    final var visible = valid.visible().findById(ID).getFirst();
    assertTrue(visible.layout().machine().isPresent());
    assertEquals(3, valid.authorable().findById(ID).getFirst().inputs().size());
    assertEquals(RuntimeData.Support.PARTIALLY_SUPPORTED, valid.evidence().get(ID).runtime().status());
    assertTrue(prepare(List.of("Partial codec"), GregTech8Profile.VERSION).authorable().findById(ID).isEmpty());
    assertTrue(prepare(List.of(), "8.0.0-SNAPSHOT+other").authorable().findById(ID).isEmpty());
  }

  private RuntimeRecipeCatalog.Catalog prepare(final List<String> diagnostics, final String version) {
    return prepare(diagnostics, version, GregTech8Profile.VERSION);
  }

  @Test void otherBuildNeedsCompleteCodecAndMatchingProject() {
    String build = "8.0.0-SNAPSHOT+newhash";
    assertEquals(1, prepare(List.of(), build, build).authorable().findById(ID).size());
    assertTrue(prepare(List.of("partial"), build, build).authorable().findById(ID).isEmpty());
  }

  private RuntimeRecipeCatalog.Catalog prepare(List<String> diagnostics, String version, String projectVersion) {
    final var data = new JsonObject();
    final var payload = JsonParser.parseString("""
        {"category":"gtceu:alloy_blast_smelter","duration":187,"data":{"ebf_temp":660},"type":"gtceu:alloy_blast_smelter",
         "inputs":{"gtceu:item":[{"content":{"ingredient":{"tag":"c:dusts/lead"},"count":4}},
          {"content":{"ingredient":{"tag":"c:dusts/antimony"},"count":1}},
          {"content":{"ingredient":{"configuration":5,"type":"gtceu:circuit"},"count":1},"chance":0}]},
         "outputs":{"gtceu:fluid":[{"content":{"ingredient":{"fluid":"gtceu:battery_alloy"},"amount":720}}]},
         "tickInputs":{"gtceu:eu":[{"content":16}]}}
        """);
    data.add("codecPayload", payload);
    data.add("datapackLayoutCandidate", payload);
    final var recipe = new RuntimeData.Recipe(ID.toString(), TYPE, TYPE,
        "com.gregtechceu.gtceu.api.recipe.GTRecipe", GregTech8Profile.RUNTIME_ADAPTER,
        RuntimeData.Support.PARTIALLY_SUPPORTED, data, "RecipeManager; source unknown", diagnostics);
    final var environment = new RuntimeData.Environment("test", instance.toString(),
        "1.21.1", "NEOFORGE", "21.1.268", "0.2.4", 1, "2026-12-04");
    final var snapshot = new RuntimeData.Snapshot(2, "gt8", true, environment, List.of(),
        List.of(), List.of(recipe), List.of(new RuntimeData.Mod("gtceu", version, "GregTech")), List.of());
    final var tags = new TagIndex(List.of());
    final var originals = new RecipeIndex(List.of(), tags);
    final var format = new Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var integration = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE,
        Map.of("gtceu", projectVersion), Map.of());
    return new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot),
        snapshot, tags, validator, integration);
  }
}
