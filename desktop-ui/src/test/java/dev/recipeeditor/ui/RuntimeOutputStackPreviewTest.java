package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionprotocol.ItemPreviewRequest;
import dev.recipeeditor.companionprotocol.ItemStackDescriptor;
import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.ProjectRecipeParsers;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.SourceType;
import dev.recipeeditor.registry.TagIndex;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RuntimeOutputStackPreviewTest {
  @Test
  void observedSoulForgeStacksReachPreviewCollectionWithDistinctPayloads() {
    final var recipes = new ArrayList<RuntimeData.Recipe>();
    for (int level : List.of(1, 2)) {
      final var state = new JsonObject();
      state.add("observedOutputStack", ProtocolCodec.GSON.toJsonTree(new ItemStackDescriptor("bloodmagic:shaped_charge", 6,
          ItemStackDescriptor.PayloadFormat.SNBT, "{Damage:" + level + "}", "1.20.1")));
      recipes.add(new RuntimeData.Recipe("bloodmagic:test_" + level, "bloodmagic:soulforge", "bloodmagic:soulforge",
          "wayoftime.bloodmagic.recipe.RecipeTartaricForge", "generic", RuntimeData.Support.PARTIALLY_SUPPORTED, state, "fixture", List.of()));
    }
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, new RuntimeData.Environment("test", Path.of(".").toAbsolutePath().toString(),
        "1.20.1", "FORGE", "47", "0.1", 0, "now"), List.of(), List.of(), recipes, List.of(), List.of());
    final var tags = new TagIndex(List.of());
    final var originals = new RecipeIndex(List.of(), tags);
    final var registry = new RegistryIndex(List.of());
    final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot, tags,
        new RecipeValidator(new ProjectRecipeParsers().parsers(), registry),
        new IntegrationContext("1.20.1", ModLoaderType.FORGE, Map.of(), Map.of()));
    final var requests = new RecipePreviewVariants().collect(catalog.visible().recipes());
    assertEquals(Set.of("{Damage:1}", "{Damage:2}"), new HashSet<>(requests.stream().map(ItemPreviewRequest::nbt).toList()));
    assertTrue(catalog.authorable().recipes().isEmpty());
  }

  @Test
  void explicitIngredientsAndReadOnlyRecipesShareTheVariantQueue() {
    final var source = new dev.recipeeditor.recipeengine.RecipeSource(SourceType.MOD_JAR, List.of(), Path.of("fixture.jar"), "test.json", "fixture");
    final var ingredient = new dev.recipeeditor.recipeengine.IngredientDefinition.Custom("forge:nbt", """
        {"type":"forge:nbt","item":"test:component","nbt":"{Damage:4}"}
        """);
    final var recipe = new dev.recipeeditor.recipeengine.RecipeDefinition(dev.recipeeditor.core.ResourceLocation.parse("test:recipe"),
        new dev.recipeeditor.recipeengine.RecipeTypeDefinition("test:fixture"), List.of(ingredient), List.of(),
        new dev.recipeeditor.recipeengine.RecipeLayout(List.of(), Map.of("x", ingredient)), List.of(), source,
        "{}", dev.recipeeditor.recipeengine.RecipeParseStatus.PARTIALLY_PARSED, List.of());
    final var requests = new RecipePreviewVariants().collect(List.of(), List.of(recipe));
    assertEquals(List.of(new ItemPreviewRequest("test:component", 64, "nbt", "{Damage:4}")), requests);
  }

  @Test
  void matchingInstalledOverrideKeepsTheOriginalEditableAfterRuntimeRefresh() {
    final var id = dev.recipeeditor.core.ResourceLocation.parse("minecraft:compass");
    final String raw = """
        {"type":"minecraft:crafting_shaped","pattern":["A"],"key":{"A":{"item":"minecraft:iron_ingot"}},
         "result":{"id":"minecraft:compass","count":1}}
        """;
    final String exported = raw.replace("minecraft:iron_ingot", "minecraft:gold_ingot");
    final var paths = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var tags = new TagIndex(List.of());
    final var registry = new RegistryIndex(List.of());
    final var validator = new RecipeValidator(paths.parsers(), registry, paths.layout());
    final var entry = "data/minecraft/recipe/compass.json";
    final var originalSource = new dev.recipeeditor.recipeengine.RecipeSource(SourceType.VANILLA_ASSET, List.of(),
        Path.of("vanilla.jar"), entry, "fixture");
    final var installedSource = new dev.recipeeditor.recipeengine.RecipeSource(SourceType.DATAPACK, List.of(),
        Path.of("installed"), entry, "fixture");
    final var original = validator.validate(id, raw, originalSource).recipe();
    final var previous = new RecipeIndex(List.of(original, validator.validate(id, exported, installedSource).recipe()), tags);
    final var editor = new dev.recipeeditor.recipeengine.editor.RecipeEditorService(previous, validator);
    editor.update(id, validator.validate(id, exported, originalSource).recipe());
    final var state = new JsonObject();
    state.add("codecPayload", com.google.gson.JsonParser.parseString(exported.replace("minecraft:crafting_shaped", "kubejs:shaped")));
    final var row = new RuntimeData.Recipe(id.toString(), "minecraft:crafting", "kubejs:shaped", "fixture",
        "generic", RuntimeData.Support.PARTIALLY_SUPPORTED, state, "fixture", List.of());
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, new RuntimeData.Environment("test",
        Path.of(".").toAbsolutePath().toString(), "1.21.1", "NEOFORGE", "21.1", "0.1", 0, "now"),
        List.of(), List.of(), List.of(row), List.of(), List.of());
    final var merge = new RecipeMergeService().merge(previous, snapshot);
    final var catalog = new RuntimeRecipeCatalog();
    final var integration = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of(), Map.of());
    assertTrue(catalog.prepare(merge, snapshot, tags, validator, integration).authorable().findById(id).isEmpty());
    final var recovered = catalog.prepare(merge, snapshot, tags, validator, integration, editor.persistentSnapshot(),
        editor.authoringBases(), new dev.recipeeditor.exporters.ExportWorkspace());
    editor.applyRuntimeCatalog(registry, recovered.visible(), recovered.authorable(), recovered.incompatible(),
        recovered.evidence().keySet(), "test reload");
    assertTrue(editor.canChange(id));
    assertEquals(exported, editor.snapshot().changes().get(id).replacement().getFirst().rawJson());
    assertTrue(editor.originals().findById(id).contains(original));
  }
}
