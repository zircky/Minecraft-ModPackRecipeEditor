package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.exporters.ExportFormat;
import dev.recipeeditor.exporters.ExportManifest;
import dev.recipeeditor.exporters.ExportWorkspace;
import dev.recipeeditor.integrations.ProjectRecipeParsers;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.SourceType;
import dev.recipeeditor.registry.TagIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class ModdedRuntimeReconciliationTest {
  @TempDir Path game;
  private final String originalJson = """
      {"type":"ad_astra:compressing","cookingtime":800,"energy":20,
       "ingredient":{"item":"minecraft:iron_block"},"result":{"id":"ad_astra:steel_plate","count":1}}
      """;
  private final TagIndex tags = new TagIndex(List.of());
  private final RecipeValidator validator = new RecipeValidator(new ProjectRecipeParsers().parsers(), new RegistryIndex(List.of()));
  private final IntegrationContext integration = new IntegrationContext("1.20.1", ModLoaderType.FORGE,
      Map.of("ad_astra", "1.15.21"), Map.of());

  @Test
  void retainsOriginalSourceAfterAnObservedChangeAndBlocksAnUnrelatedOverride() {
    final var id = ResourceLocation.parse("ad_astra:compressing/steel_plate");
    final var source = new RecipeSource(SourceType.MOD_JAR, List.of("ad_astra"), game.resolve("ad-astra.jar"),
        "data/ad_astra/recipes/compressing/steel_plate.json", "Static source");
    final var original = validator.validate(id, originalJson, source).recipe();
    final String edited = originalJson.replace("800", "777");
    final var replacement = validator.validate(id, edited, source).recipe();
    final var change = new RecipeChange(id, RecipeChangeType.UPDATE, List.of(OriginalRecipeReference.from(original)),
        List.of(replacement), Instant.EPOCH, Map.of());
    final var saved = new RecipeChangeSet(Map.of(id, change));
    final var originals = new RecipeIndex(List.of(original), tags);
    final var matching = catalog(originals, saved, id, edited, new ExportWorkspace());
    assertEquals(List.of(original), matching.authorable().findById(id));
    assertFalse(matching.incompatible().contains(id));
    final var different = catalog(originals, saved, id, edited.replace("777", "222"), new ExportWorkspace());
    assertTrue(different.authorable().findById(id).isEmpty());
    assertTrue(different.incompatible().contains(id));
  }

  @Test
  void onlyVerifiedInstalledCreateReceiptRestoresAuthoringAfterSynchronization() throws Exception {
    final var id = ResourceLocation.parse("example:steel_plate");
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), game.resolve("project.json"), "changes/" + id,
        "Project overlay");
    final var recipe = validator.validate(id, originalJson, source).recipe();
    final var change = new RecipeChange(id, RecipeChangeType.CREATE, List.of(), List.of(recipe), Instant.EPOCH, Map.of());
    final var saved = new RecipeChangeSet(Map.of(id, change));
    final var originals = new RecipeIndex(List.of(), tags);
    final String relative = "kubejs/server_scripts/verified.js";
    final var target = game.resolve(relative);
    Files.createDirectories(target.getParent());
    Files.writeString(target, "// tested generated file");
    final var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(target)));
    final var manifest = new ExportManifest("test1234", game, Set.of(ExportFormat.KUBEJS_JAVASCRIPT), "1.20.1",
        Instant.EPOCH, Map.of(relative, hash), List.of(id.toString()), "GENERATED_RUNTIME_UNVERIFIED",
        Map.of(relative, Map.of(id.toString(), ExportManifest.revision(change))));
    final var workspace = new ExportWorkspace(List.of(), List.of(manifest));
    final var recovered = catalog(originals, saved, id, originalJson, workspace);
    assertFalse(recovered.externalRuntimeIds().contains(id));
    assertTrue(recovered.visible().findById(id).getFirst().layout().machine().isPresent());
    Files.writeString(target, "// external edit");
    assertTrue(catalog(originals, saved, id, originalJson, workspace).externalRuntimeIds().contains(id));
  }

  private RuntimeRecipeCatalog.Catalog catalog(final RecipeIndex originals, final RecipeChangeSet saved,
      final ResourceLocation id, final String raw, final ExportWorkspace workspace) {
    final var properties = new JsonObject();
    properties.add("codecPayload", JsonParser.parseString(raw));
    final var runtime = new RuntimeData.Recipe(id.toString(), "ad_astra:compressing", "ad_astra:compressing",
        "earth.terrarium.adastra.common.recipes.machines.CompressingRecipe", "verified-modded-forge-1.20.1",
        RuntimeData.Support.PARTIALLY_SUPPORTED, properties, "Runtime", List.of());
    final var environment = new RuntimeData.Environment("test", game.toString(), "1.20.1", "FORGE", "47.4.28",
        "0.1.4", 1, Instant.EPOCH.toString());
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, environment,
        List.of(), List.of(), List.of(runtime), List.of(), List.of());
    return new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot,
        tags, validator, integration, saved, originals, workspace);
  }
}
