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
import dev.recipeeditor.integrations.ModdedRecipeSchema;
import dev.recipeeditor.integrations.StorageCellDisassemblySchema;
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
  void strictGregTechCraftingProjectsSlotsWithoutConvertingTheSerializer() {
    final var raw = JsonParser.parseString("""
        {"type":"gtceu:crafting_shaped_strict","pattern":["X"],"key":{"X":{"item":"minecraft:stone"}},
         "result":{"id":"minecraft:stick","count":1},"show_notification":false,"category":"misc","opaque":{"mode":2}}
        """).getAsJsonObject();
    final var slot = new InferredRecipeSlots().find(raw).stream().filter(row -> row.pointer().equals("/key/X"))
        .findFirst().orElseThrow();
    assertTrue(slot.editable());
    final var edited = JsonParser.parseString(slot.replace(raw.toString(), ResourceLocation.parse("minecraft:glass"), 1, false))
        .getAsJsonObject();
    assertEquals("minecraft:glass", edited.getAsJsonObject("key").getAsJsonObject("X").get("item").getAsString());
    edited.add("key", raw.get("key"));
    assertEquals(raw, edited);
  }

  @Test
  void unknownSerializerUsesItsOwnCodecPayloadWithoutInferringTheManagerType() {
    final var id = ResourceLocation.parse("fixture:machine/recipe");
    final String serializer = "fixture:compact";
    final var payload = JsonParser.parseString("""
        {"type":"fixture:compact","input":{"item":"minecraft:stick"},
         "result":{"id":"minecraft:torch","count":2,"components":{"minecraft:custom_data":{"opaque":[1,2]}}},
         "constraints":{"opaque":{"mode":"keep"}}}
        """).getAsJsonObject();
    final var properties = new JsonObject();
    properties.add("codecPayload", payload);
    final var result = new RuntimeData.Recipe(id.toString(), "minecraft:crafting", serializer, "fixture.CustomRecipe",
        "neoforge-1.21.1-codec", RuntimeData.Support.PARTIALLY_SUPPORTED, properties, "UNKNOWN", List.of());
    final var environment = new RuntimeData.Environment("test", game.toString(), "1.21.1", "NEOFORGE", "21.1.268",
        "0.3.0", 1, Instant.EPOCH.toString());
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, environment, List.of(), List.of(), List.of(result),
        List.of(), List.of());
    final var originals = new RecipeIndex(List.of(), tags);
    final var context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of("fixture", "1"), Map.of());
    final var format = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var neoValidator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot,
        tags, neoValidator, context, new RecipeChangeSet(), originals, new ExportWorkspace());
    final var base = catalog.authorable().findById(id).getFirst();
    assertTrue(new DynamicRecipeSource().isBase(base.source(), serializer));
    assertEquals(serializer, base.type().displayId());
    assertEquals(payload, JsonParser.parseString(base.rawJson()));
    assertNotEquals(dev.recipeeditor.recipeengine.RecipeParseStatus.PARSED, base.status());
  }

  @Test
  void dissolutionConditionsMissingFromRuntimeDoNotBlockExactJarBase() {
    final String serializer = "industrialforegoing:dissolution_chamber";
    final var id = ResourceLocation.parse("industrialforegoing:dissolution_chamber/lens");
    final String body = "{\"type\":\"" + serializer + "\",\"input\":[{\"tag\":\"c:glass_panes\"}],"
        + "\"inputFluid\":{\"fluid\":\"industrialforegoing:latex\",\"amount\":250},"
        + "\"output\":{\"id\":\"industrialforegoing:orange_laser_lens\",\"count\":1},\"processingTime\":100}";
    final var payload = JsonParser.parseString(body).getAsJsonObject();
    final var props = new JsonObject();
    props.add("codecPayload", payload);
    final var runtime = new RuntimeData.Recipe(id.toString(), serializer, serializer, "fixture.Dissolution",
        "neoforge-1.21.1-codec", RuntimeData.Support.PARTIALLY_SUPPORTED, props, "fixture", List.of());
    final var environment = new RuntimeData.Environment("test", game.toString(), "1.21.1", "NEOFORGE", "21.1.268",
        "0.3.1", 1, Instant.EPOCH.toString());
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, environment, List.of(), List.of(), List.of(runtime), List.of(), List.of());
    final var format = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of("industrialforegoing", "3.6.40"), Map.of());
    final var source = new RecipeSource(SourceType.MOD_JAR, List.of("industrialforegoing"), game.resolve("if.jar"),
        "data/industrialforegoing/recipe/dissolution_chamber/lens.json", "fixture");
    for (final var key : List.of("neoforge:conditions", "forge:conditions")) {
      final var raw = payload.deepCopy();
      raw.add(key, JsonParser.parseString("[{\"type\":\"fixture:condition\"}]"));
      final var jar = validator.validate(id, raw.toString(), source).recipe();
      final var index = new RecipeIndex(List.of(jar), tags);
      final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(index, snapshot),
          snapshot, tags, validator, context);
      assertEquals(List.of(jar), catalog.authorable().findById(id));
      assertEquals(raw, JsonParser.parseString(catalog.visible().findById(id).getFirst().rawJson()));
      raw.addProperty("processingTime", 200);
      assertFalse(RecipeLoadConditions.matchesObservation(raw.toString(), body));
    }
  }

  @Test
  void dynamicVisualSlotsKeepTheOriginAddressWhenAnUnrecognizedArrayEntryIsSkipped() throws Exception {
    final var format = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var neoValidator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var source = new RuntimeRecipeBase().source(game, DynamicRecipeSource.ADAPTER, "fixture:mixing", "fixture:mixing");
    final var recipe = neoValidator.validate(dev.recipeeditor.core.ResourceLocation.parse("fixture:mixed"), """
        {"type":"fixture:mixing","inputs":[{"ambiguous":"minecraft:stone"},{"item":"minecraft:stick","count":2}],
         "outputs":[{"fluid":"minecraft:water","amount":250}]}
        """, source).recipe();
    FxLayoutTestSupport.run(() -> {
      try (final var textures = new dev.recipeeditor.registry.TextureResourceService()) {
        final var editor = (javafx.scene.layout.VBox) new DynamicRecipeEditor().create(recipe,
            FxLayoutTestSupport.discovery(), textures, 64, "en_us", RecipeViewerRoles.EMPTY, false,
            change -> fail("Rendering cannot mutate the recipe"),
            (slot, change) -> fail("Rendering cannot mutate a slot"), null, "", new javafx.scene.layout.VBox());
        final var layout = editor.getChildren().stream().filter(javafx.scene.layout.VBox.class::isInstance)
            .map(javafx.scene.layout.VBox.class::cast).flatMap(box -> box.getChildren().stream())
            .filter(RecipeLayoutRenderer.class::isInstance)
            .map(RecipeLayoutRenderer.class::cast).findFirst().orElseThrow();
        final var slots = new java.util.HashSet<String>();
        layout.machineSlots((slot, address) -> {
          assertNotNull(slot.getOnAction());
          slots.add(address.group() + ":" + address.recipeIndex());
        });
        assertEquals(Set.of("inputs:1", "outputs:0"), slots);
      }
    });
  }

  @Test
  void entropyFromAnExistingSnapshotHasEditableStateSlotsAndAnExtraDropSlot() throws Exception {
    final var id = ResourceLocation.parse("ae2:entropy/cool/flowing_water_snowball");
    final var codec = JsonParser.parseString("""
        {"mode":"cool","input":{"fluid":{"id":"minecraft:flowing_water"}},
         "output":{"drops":[{"id":"minecraft:snowball","count":1}]},"type":"ae2:entropy"}
        """);
    final var properties = new JsonObject();
    properties.add("codecPayload", codec);
    final var runtime = new RuntimeData.Recipe(id.toString(), "ae2:entropy", "ae2:entropy",
        "appeng.recipes.entropy.EntropyRecipe", "neoforge-1.21.1-codec",
        RuntimeData.Support.PARTIALLY_SUPPORTED, properties, "Runtime", List.of());
    final var environment = new RuntimeData.Environment("test", game.toString(), "1.21.1", "NEOFORGE", "21.1.268",
        "0.2.4", 1, Instant.EPOCH.toString());
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, environment,
        List.of(), List.of(), List.of(runtime), List.of(), List.of());
    final var originals = new RecipeIndex(List.of(), tags);
    final var context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of("ae2", "19.2.20"), Map.of());
    final var format = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var neoValidator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot,
        tags, neoValidator, context, new RecipeChangeSet(), originals, new ExportWorkspace());
    final var base = catalog.authorable().findById(id).getFirst();
    assertTrue(new RuntimeRecipeBase().matches(base.source()));
    assertEquals(1, base.outputs().size());
    final var schema = ModdedRecipeSchema.editable(base, context).orElseThrow();
    final var layout = new RecipeLayoutResolver().resolve(base).orElseThrow();
    FxLayoutTestSupport.run(() -> {
      try (final var textures = new dev.recipeeditor.registry.TextureResourceService()) {
        final var view = new RecipeLayoutRenderer(layout, FxLayoutTestSupport.discovery(), textures, 64,
            "en_us", RecipeLayoutRenderer.Mode.VIEWER, null);
        final var clicks = new java.util.ArrayList<String>();
        RecipeEditorSidebar.configureSchemaSlots(view, schema, (group, index) -> clicks.add(group + ":" + index),
            (group, index) -> fail("Unexpected clear"));
        view.machineSlots((slot, address) -> slot.fire());
        assertEquals(Set.of("input.block:0", "input.fluid:0", "output.block:0", "output.fluid:0",
            "output.drops:0", "output.drops:1"), Set.copyOf(clicks));
      }
    });
  }

  @Test
  void disassemblyFromNeoForgeSnapshotKeepsStaticProvenanceAndExposesThreeClickableSlots() throws Exception {
    final var id = ResourceLocation.parse("ae2:cell_upgrade/item_storage_cell_16k");
    final String type = StorageCellDisassemblySchema.TYPE;
    final String raw = """
        {"type":"ae2:storage_cell_disassembly","cell":"ae2:item_storage_cell_16k",
         "cell_disassembly_items":[{"count":1,"id":"ae2:item_cell_housing"},{"count":1,"id":"ae2:cell_component_16k"}]}
        """;
    final var properties = new JsonObject();
    properties.add("codecPayload", JsonParser.parseString(raw.replace("\"count\":1,", "")));
    final var runtime = new RuntimeData.Recipe(id.toString(), type, type,
        "appeng.recipes.game.StorageCellDisassemblyRecipe", "neoforge-1.21.1-codec",
        RuntimeData.Support.PARTIALLY_SUPPORTED, properties, "Runtime", List.of());
    final var environment = new RuntimeData.Environment("test", game.toString(), "1.21.1", "NEOFORGE", "21.1.268",
        "0.2.4", 1, Instant.EPOCH.toString());
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, environment,
        List.of(), List.of(), List.of(runtime), List.of(), List.of());
    final var context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of("ae2", "19.2.20"), Map.of());
    final var format = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var neoValidator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var source = new RecipeSource(SourceType.MOD_JAR, List.of("ae2"), game.resolve("ae2.jar"),
        "data/ae2/recipe/cell_upgrade/item_storage_cell_16k.json", "Static source");
    final var original = neoValidator.validate(id, raw, source).recipe();
    final var originals = new RecipeIndex(List.of(original), tags);
    final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot,
        tags, neoValidator, context, new RecipeChangeSet(), originals, new ExportWorkspace());
    assertFalse(catalog.incompatible().contains(id));
    assertEquals(List.of(original), catalog.authorable().findById(id));
    final var visible = catalog.visible().findById(id).getFirst();
    final var schema = ModdedRecipeSchema.editable(visible, context).orElseThrow();
    final var layout = new RecipeLayoutResolver().resolve(visible).orElseThrow();
    FxLayoutTestSupport.run(() -> {
      try (final var textures = new dev.recipeeditor.registry.TextureResourceService()) {
        final var view = new RecipeLayoutRenderer(layout, FxLayoutTestSupport.discovery(), textures, 64,
            "en_us", RecipeLayoutRenderer.Mode.VIEWER, null);
        final var edits = new java.util.ArrayList<String>();
        final var removals = new java.util.ArrayList<Integer>();
        RecipeEditorSidebar.configureSchemaSlots(view, schema, (group, index) -> edits.add(group + ":" + index),
            (group, index) -> removals.add(index));
        view.machineSlots((slot, address) -> {
          slot.fire();
          if (slot.getContextMenu() != null)
            slot.getContextMenu().getItems().stream().filter(item -> item.getText().equals("Clear slot"))
                .forEach(javafx.scene.control.MenuItem::fire);
        });
        assertEquals(List.of("cell:0", "cell_disassembly_items:0", "cell_disassembly_items:1", "cell_disassembly_items:2"), edits);
        assertEquals(List.of(0, 1), removals);
      }
    });
  }

  @Test
  void importsChargerAndCraftingUnitTransformAsEditableFromTheExistingNeoForgeSnapshot() throws Exception {
    final var inputs = List.of(
        Map.entry("appeng.recipes.handlers.ChargerRecipe", """
            {"type":"ae2:charger","ingredient":{"item":"minecraft:book"},"result":{"id":"ae2:guide","count":1}}
            """),
        Map.entry("appeng.recipes.game.CraftingUnitTransformRecipe", """
            {"type":"ae2:crafting_unit_transform","upgrade_item":"ae2:cell_component_16k","upgraded_block":"ae2:16k_crafting_storage"}
            """));
    final var environment = new RuntimeData.Environment("test", game.toString(), "1.21.1", "NEOFORGE", "21.1.268",
        "0.2.4", 1, Instant.EPOCH.toString());
    final var observed = inputs.stream().map(entry -> {
      final var codec = JsonParser.parseString(entry.getValue()).getAsJsonObject();
      final String type = codec.get("type").getAsString();
      final var properties = new JsonObject();
      properties.add("codecPayload", codec);
      return new RuntimeData.Recipe(type, type, type, entry.getKey(), "neoforge-1.21.1-codec",
          RuntimeData.Support.PARTIALLY_SUPPORTED, properties, "Runtime", List.of());
    }).toList();
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, environment, List.of(), List.of(), observed, List.of(), List.of());
    final var context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of("ae2", "19.2.20"), Map.of());
    final var format = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var neoValidator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var originals = new RecipeIndex(List.of(), tags);
    final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot,
        tags, neoValidator, context, new RecipeChangeSet(), originals, new ExportWorkspace());

    for (final var runtime : observed) {
      final var id = ResourceLocation.parse(runtime.id());
      final var recipe = catalog.authorable().findById(id).getFirst();
      assertTrue(new RuntimeRecipeBase().matches(recipe.source()));
      final var schema = ModdedRecipeSchema.editable(recipe, context).orElseThrow();
      final var blank = neoValidator.validate(id, schema.emptyDraft().orElseThrow(), recipe.source()).recipe();
      final var layout = new RecipeLayoutResolver().resolve(blank).orElseThrow();
      FxLayoutTestSupport.run(() -> {
        try (final var textures = new dev.recipeeditor.registry.TextureResourceService()) {
          final var view = new RecipeLayoutRenderer(layout, FxLayoutTestSupport.discovery(), textures, 64,
              "en_us", RecipeLayoutRenderer.Mode.VIEWER, null);
          final var opened = new java.util.ArrayList<String>();
          RecipeEditorSidebar.configureSchemaSlots(view, schema, (group, index) -> opened.add(group),
              (group, index) -> fail("These slots are required"));
          view.machineSlots((slot, address) -> slot.fire());
          assertEquals(schema.charger() ? List.of("ingredient", "result") : List.of("upgrade_item", "upgraded_block"), opened);
        }
      });
    }
  }

  @Test
  void projectsAQuartzCuttingSerializerWhoseRuntimeTypeIsCrafting() throws Exception {
    final String serializer = "ae2:quartz_cutting";
    final var id = ResourceLocation.parse("ae2:network/parts/cable_anchor");
    final var properties = new JsonObject();
    properties.add("codecPayload", JsonParser.parseString("""
        {"type":"ae2:quartz_cutting","ingredients":[{"tag":"ae2:knife"},{"tag":"ae2:metal_ingots"}],
         "result":{"id":"ae2:cable_anchor","count":4}}
        """));
    final var observation = new RuntimeData.Recipe(id.toString(), "minecraft:crafting", serializer,
        "appeng.recipes.quartzcutting.QuartzCuttingRecipe", "neoforge-1.21.1-codec",
        RuntimeData.Support.PARTIALLY_SUPPORTED, properties, "Runtime", List.of());
    final var environment = new RuntimeData.Environment("test", game.toString(), "1.21.1", "NEOFORGE", "21.1.268",
        "0.2.4", 1, Instant.EPOCH.toString());
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, environment, List.of(), List.of(),
        List.of(observation), List.of(), List.of());
    final var context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of("ae2", "19.2.20"), Map.of());
    final var format = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var neoValidator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var originals = new RecipeIndex(List.of(), tags);
    final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot,
        tags, neoValidator, context, new RecipeChangeSet(), originals, new ExportWorkspace());
    final var recipe = catalog.authorable().findById(id).getFirst();
    assertEquals(serializer, recipe.type().displayId());
    assertTrue(new RuntimeRecipeBase().matches(recipe.source(), ModdedRecipeSchema.neoForgeProjection(serializer).orElseThrow(),
        "minecraft:crafting", serializer));
    final var schema = ModdedRecipeSchema.editable(recipe, context).orElseThrow();
    final var layout = new RecipeLayoutResolver().resolve(recipe).orElseThrow();
    FxLayoutTestSupport.run(() -> {
      try (final var textures = new dev.recipeeditor.registry.TextureResourceService()) {
        final var view = new RecipeLayoutRenderer(layout, FxLayoutTestSupport.discovery(), textures, 64,
            "en_us", RecipeLayoutRenderer.Mode.VIEWER, null);
        final var edits = new java.util.ArrayList<String>();
        RecipeEditorSidebar.configureSchemaSlots(view, schema, (group, index) -> edits.add(group + ":" + index),
            (group, index) -> fail("Unexpected clear"));
        view.machineSlots((slot, address) -> slot.fire());
        assertEquals(List.of("ingredients:0", "ingredients:1", "ingredients:2", "result:0"), edits);
      }
    });
  }

  @Test
  void theEmptyInscriberLayoutOpensThePickerForEachNamedSlot() throws Exception {
    final var context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of("ae2", "19.2.20"), Map.of());
    final var schema = ModdedRecipeSchema.available(context).stream().filter(ModdedRecipeSchema::inscriber).findFirst().orElseThrow();
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), game.resolve("draft.json"), "", "Draft");
    final var draft = validator.validate("test:inscriber/empty", schema.emptyDraft().orElseThrow(), source).recipe();
    final var layout = new RecipeLayoutResolver().resolve(draft).orElseThrow();
    FxLayoutTestSupport.run(() -> {
      try (final var textures = new dev.recipeeditor.registry.TextureResourceService()) {
        final var view = new RecipeLayoutRenderer(layout, FxLayoutTestSupport.discovery(), textures, 64,
            "en_us", RecipeLayoutRenderer.Mode.VIEWER, null);
        final var edits = new java.util.ArrayList<String>();
        final var clears = new java.util.ArrayList<String>();
        RecipeEditorSidebar.configureSchemaSlots(view, schema, (group, index) -> edits.add(group), (group, index) -> clears.add(group));
        view.machineSlots((slot, address) -> {
          slot.fire();
          if (slot.getContextMenu() != null)
            slot.getContextMenu().getItems().stream().filter(item -> item.getText().equals("Clear slot"))
                .forEach(javafx.scene.control.MenuItem::fire);
        });
        assertEquals(Set.of("top", "middle", "bottom", "result"), Set.copyOf(edits));
        assertEquals(Set.of("top", "middle", "bottom"), Set.copyOf(clears));
      }
    });
  }

  @Test
  void inscriberFromExistingNeoForgeSnapshotHasAnEditableBaseAndMatterCannonIsExcluded() {
    final var id = ResourceLocation.parse("ae2:inscriber/logic_processor");
    final var ammo = ResourceLocation.parse("ae2:matter_cannon/matter_ball");
    final var properties = new JsonObject();
    properties.add("codecPayload", JsonParser.parseString("""
        {"ingredients":{"top":{"item":"ae2:printed_logic_processor"},"middle":{"item":"minecraft:redstone"},
         "bottom":{"item":"ae2:printed_silicon"}},"result":{"id":"ae2:logic_processor","count":1},
         "mode":"press","type":"ae2:inscriber"}
        """));
    final var runtime = new RuntimeData.Recipe(id.toString(), "ae2:inscriber", "ae2:inscriber",
        "appeng.recipes.handlers.InscriberRecipe", "neoforge-1.21.1-codec",
        RuntimeData.Support.PARTIALLY_SUPPORTED, properties, "Runtime", List.of());
    final var matter = new RuntimeData.Recipe(ammo.toString(), "ae2:matter_cannon", "ae2:matter_cannon",
        "appeng.recipes.handlers.MatterCannonAmmo", "neoforge-1.21.1-codec",
        RuntimeData.Support.PARTIALLY_SUPPORTED, new JsonObject(), "Runtime", List.of());
    final var environment = new RuntimeData.Environment("test", game.toString(), "1.21.1", "NEOFORGE", "21.1.268",
        "0.2.4", 1, Instant.EPOCH.toString());
    final var snapshot = new RuntimeData.Snapshot(2, "test", true, environment,
        List.of(), List.of(), List.of(runtime, matter), List.of(), List.of());
    final var source = new RecipeSource(SourceType.MOD_JAR, List.of("ae2"), game.resolve("ae2.jar"),
        "data/ae2/recipe/matter_cannon/matter_ball.json", "Static source");
    final var originals = new RecipeIndex(List.of(validator.validate(ammo,
        "{\"type\":\"ae2:matter_cannon\",\"ammo\":{\"item\":\"ae2:matter_ball\"},\"weight\":32}", source).recipe()), tags);
    final var context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of("ae2", "19.2.20"), Map.of());
    final var format = new dev.recipeeditor.integrations.Minecraft1211Integration();
    final var neoValidator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final String payload = properties.get("codecPayload").toString();
    final var observedSchema = ModdedRecipeSchema.find("ae2:inscriber", payload).orElseThrow();
    assertTrue(observedSchema.supports(context.minecraftVersion(), context.loader(), context.mods().get(observedSchema.modId())), observedSchema.toString());
    final var parsed = neoValidator.validate(id, payload, source);
    assertTrue(parsed.valid(), parsed.issues().toString());
    assertEquals(1, parsed.recipe().outputs().size(), parsed.recipe().diagnostics().toString());
    final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot,
        tags, neoValidator, context, new RecipeChangeSet(), originals, new ExportWorkspace());

    assertTrue(originals.findById(ammo).isEmpty());
    assertTrue(catalog.visible().findById(ammo).isEmpty());
    assertFalse(catalog.externalRuntimeIds().contains(ammo));
    assertTrue(new dev.recipeeditor.companionclient.RecipeTypeRegistry().discover(snapshot).stream()
        .noneMatch(type -> type.type().equals("ae2:matter_cannon")));
    assertFalse(catalog.authorable().findById(id).isEmpty(), () -> catalog.visible().findById(id).toString());
    final var base = catalog.authorable().findById(id).getFirst();
    assertTrue(new RuntimeRecipeBase().matches(base.source()));
    assertEquals(1, base.outputs().size());
    final var schema = ModdedRecipeSchema.editable(base, context).orElseThrow();
    final String edited = schema.replaceInscriberInput(base.rawJson(), "middle", "{\"item\":\"minecraft:glowstone_dust\"}");
    assertTrue(validator.validate(id, edited, base.source()).valid());
    assertEquals("ae2:printed_silicon", JsonParser.parseString(edited).getAsJsonObject()
        .getAsJsonObject("ingredients").getAsJsonObject("bottom").get("item").getAsString());
  }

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
