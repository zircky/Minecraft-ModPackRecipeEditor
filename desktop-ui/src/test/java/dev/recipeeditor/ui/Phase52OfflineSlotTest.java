package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionclient.RegistryMergeService;
import dev.recipeeditor.companionclient.RuntimeSnapshotService;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.*;
import dev.recipeeditor.integrations.Minecraft1211Integration;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.TagIndex;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("integration")
final class Phase52OfflineSlotTest {
  @TempDir Path pack;

  @Test
  void realPackBSlotsOpenThePrefilledPickerAndSwitchingDoesNotCreateSidebars() throws Exception {
    final var snapshotPath = System.getProperty("runtimeSnapshotFile", System.getenv("MRE_PHASE52_SNAPSHOT"));
    assumeTrue(snapshotPath != null && System.getenv("MRE_PHASE52_CHEMICALS") != null,
        "Supply the saved B recipe snapshot and the later chemical registry snapshot");
    final var store = new RuntimeSnapshotService();
    final var archive = store.load(Path.of(snapshotPath));
    final var chemicalFile = System.getenv("MRE_PHASE52_CHEMICALS");
    final var inventory = chemicalFile == null ? archive : store.load(Path.of(chemicalFile));
    final var checks = List.of(
        new PickerCheck("create:crushing/amethyst_block", "ingredients", "Pick ingredient", "minecraft:amethyst_block"),
        new PickerCheck("create:crushing/amethyst_block", "results", "Pick ingredient", "minecraft:amethyst_shard"),
        new PickerCheck("immersiveengineering:crusher/raw_ore_aluminum", "input", "Pick ingredient", "c:raw_materials/aluminum"),
        new PickerCheck("enderio:sag_milling/cobblestone", "outputs", "Pick ingredient", "minecraft:gravel"),
        new PickerCheck("mekanism:chemical_infusing/hydrogen_chloride", "left_input", "Pick chemical reference", "mekanism:hydrogen"),
        new PickerCheck("mekanism:evaporating/lithium", "input", "Pick fluid reference", "c:brine"),
        new PickerCheck("twilightforest:uncrafting/tipped_arrow", "key", "Pick ingredient", "minecraft:arrow"));
    final var ids = new java.util.HashSet<>(checks.stream().map(PickerCheck::recipe).toList());
    final var screens = System.getenv("MRE_PHASE52_SCREENS");
    final var examples = System.getenv("MRE_PHASE52C") != null ? List.of(
        "create:mechanical_crafting/crushing_wheel", "create:mechanical_crafting/potato_cannon",
        "create:sequenced_assembly/precision_mechanism", "create:sequenced_assembly/sturdy_sheet",
        "create:sequenced_assembly/track") : List.of("create:crushing/amethyst_block", "immersiveengineering:cokeoven/coke",
        "immersiveengineering:bottling/grindingdisk", "immersiveengineering:crafting/hammercrushing_iron",
        "enderio:fermenting/fluid_hootch_still", "immersiveengineering:mineral/alluvial_sift",
        "gtceu:assembler/acacia_boat", "mekanism:chemical_infusing/hydrogen_chloride");
    if (screens != null) {
      ids.addAll(examples);
      final var serializers = archive.recipes().stream().filter(row -> examples.contains(row.id()) && !row.id().startsWith("gtceu:"))
          .map(RuntimeData.Recipe::serializer).collect(java.util.stream.Collectors.toSet());
      archive.recipes().stream().filter(row -> serializers.contains(row.serializer())).map(RuntimeData.Recipe::id).forEach(ids::add);
    }
    final var snapshot = new RuntimeData.Snapshot(archive.schemaVersion(), archive.snapshotId(), true, archive.environment(),
        inventory.registries(), inventory.tags(), archive.recipes().stream().filter(recipe -> ids.contains(recipe.id())).toList(),
        archive.mods(), archive.diagnostics(), archive.materials());
    assertEquals(ids.size(), snapshot.recipes().size());
    final var assets = System.getenv("MRE_PHASE52_ASSETS");
    final var root = assets == null ? pack : Path.of(assets);
    final var resources = new RegistryMergeService().merge(assets == null ? new RegistryIndex(List.of()) : offlineAssets(root),
        snapshot, Path.of(snapshotPath));
    if (screens != null) {
      final var detected = new java.util.TreeMap<String, Integer>();
      for (final var row : archive.recipes()) {
        if (!(row.property("codecPayload") instanceof com.google.gson.JsonObject payload)) continue;
        for (final var slot : ImplicitFluidSlots.project(payload, row.type(), resources.preferred(), List.of())) {
          detected.merge(row.serializer() + slot.pointer() + " " + slot.roleSource(), 1, Integer::sum);
        }
      }
      System.out.println("IMPLICIT " + archive.recipes().size() + " " + detected);
      final var fingerprint = System.getenv("MRE_PHASE52_PREVIEW_SCOPE");
      if (fingerprint != null) {
        final var cache = new dev.recipeeditor.companionclient.SqliteSnapshotStore(
            dev.recipeeditor.core.ApplicationDirectories.current().cache());
        final var file = cache.database(new dev.recipeeditor.companionclient.ModpackFingerprint(fingerprint));
        // Capture the saved preview context for the chosen generation, without reading another full recipe catalog.
        final RuntimeData.Snapshot previewSnapshot;
        try (var db = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file.toUri() + "?mode=ro");
             var query = db.prepareStatement("SELECT snapshot_id, environment, diagnostics FROM snapshots WHERE generation=?")) {
          query.setLong(1, Long.parseLong(System.getenv("MRE_PHASE52_PREVIEW_GENERATION")));
          try (var rows = query.executeQuery()) {
            assertTrue(rows.next());
            final var gson = new com.google.gson.Gson();
            previewSnapshot = new RuntimeData.Snapshot(1, rows.getString(1), true,
                gson.fromJson(rows.getString(2), RuntimeData.Environment.class), List.of(), List.of(), List.of(), List.of(),
                List.of(gson.fromJson(rows.getString(3), String[].class)));
          }
        }
        dev.recipeeditor.ui.rendering.InventoryPreviewProvider.shared()
            .bindSnapshot(resources.preferred(), previewSnapshot, fingerprint);
      }
    }
    final var original = new RecipeIndex(List.of(), new TagIndex(List.of()));
    final var context = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE,
        snapshot.mods().stream().collect(java.util.stream.Collectors.toMap(RuntimeData.Mod::id, RuntimeData.Mod::version, (a,b) -> a)),
        Map.of());
    final var format = new Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), resources.preferred(), format.layout());
    final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(original, snapshot), snapshot,
        resources.runtimeTags(), validator, context);
    final var editor = new RecipeEditorService(original, validator);
    editor.applyRuntimeCatalog(resources.preferred(), catalog.visible(), catalog.authorable(), catalog.incompatible(),
        catalog.evidence().keySet(), "phase52-b");
    final var discovery = new DiscoveryResult(root, resources.preferred(), catalog.visible(), List.of(), 0);
    final var view = new RecipeBrowserView[1];
    final var stage = new Stage[1];
    final var select = RecipeBrowserView.class.getDeclaredMethod("select", RecipeDefinition.class);
    select.setAccessible(true);
    final var sidebar = RecipeBrowserView.class.getDeclaredField("staticDraft");
    sidebar.setAccessible(true);
    try (final var tasks = new EditorTasks()) {
      try {
        FxLayoutTestSupport.run(() -> {
          Platform.setImplicitExit(false);
          stage[0] = new Stage();
          view[0] = new RecipeBrowserView(discovery, editor, tasks, (recipe, formatChoice) -> {}, context);
          view[0].creationPack(modpack());
          view[0].setId("phase52-browser");
          stage[0].setScene(new Scene(view[0], 1300, 850));
          new UiTheme().apply(stage[0].getScene());
          view[0].runtime(catalog, discovery, List.of());
          view[0].showRuntime();
          stage[0].show();
        });
        if (screens != null) {
          final var viewer = RecipeBrowserView.class.getDeclaredField("viewer");
          viewer.setAccessible(true);
          final var leaveFor = RecipeBrowserView.class.getDeclaredMethod("leaveFor", RecipeDefinition.class);
          leaveFor.setAccessible(true);
          final var tableField = RecipeBrowserView.class.getDeclaredField("table");
          tableField.setAccessible(true);
          final var table = (javafx.scene.control.TableView<?>) field(tableField, view[0]);
          await(() -> !table.getItems().isEmpty());
          for (final var id : examples) {
            final var recipe = editor.effective().findById(ResourceLocation.parse(id)).getFirst();
            FxLayoutTestSupport.run(() -> {
              invoke(leaveFor, view[0], recipe);
              final int selected = table.getSelectionModel().getSelectedIndex();
              assertTrue(selected >= 0, id);
              table.scrollTo(selected);
              view[0].applyCss();
              view[0].layout();
            });
            await(() -> ((Parent) field(viewer, view[0])).lookupAll(".inventory-preview").stream()
                .noneMatch(node -> "PREVIEW_REQUESTED".equals(node.getProperties().get("inventory.preview.status"))));
            FxLayoutTestSupport.run(() -> {
              final var window = (Parent) field(viewer, view[0]);
              window.applyCss();
              window.layout();
              final String name = id.replace(':', '-').replace('/', '-');
              capture(window, Path.of(screens), name);
              capture(view[0], Path.of(screens), name + "-browser");
              if (!id.startsWith("gtceu:")) {
                final var title = (javafx.scene.control.Label) window.lookup("#dynamic-result-title");
                assertNotNull(title, id);
                assertTrue(title.getText().contains(id.contains("hootch") ? "250 mB" : "\u00d7"), title.getText());
              }
              if (id.contains("mechanical_crafting")) assertNotNull(window.lookup("#mechanical-grid"), id);
              if (id.contains("sequenced_assembly")) assertNotNull(window.lookup("#assembly-sequence"), id);
              if (id.contains("precision_mechanism")) {
                final var weight = (TextField) window.lookup("#weight-0");
                assertEquals("120", weight.getText());
                weight.setText("30");
                weight.fireEvent(new javafx.event.ActionEvent());
              }
              if (id.contains("crushing_wheel")) {
                final var output = (RecipeSlotView) window.lookup("#create-resource");
                final var failure = new AtomicReference<Throwable>();
                final var waitForIcons = new javafx.animation.PauseTransition(javafx.util.Duration.millis(1200));
                waitForIcons.setOnFinished(event -> {
                  try {
                    final var pane = Window.getWindows().stream().filter(Window::isShowing)
                        .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                        .map(DialogPane.class::cast).findFirst().orElseThrow();
                    assertEquals("create:crushing_wheel", ((TextField) pane.lookup("#ingredient-id")).getText());
                    assertEquals(2, ((Spinner<?>) pane.lookup("#ingredient-amount")).getValue());
                    capture(pane, Path.of(screens), name + "-picker");
                  } catch (Throwable e) { failure.set(e); }
                  finally {
                    Window.getWindows().stream().filter(w -> w.getScene().getRoot() instanceof DialogPane)
                        .toList().forEach(Window::hide);
                  }
                });
                waitForIcons.play();
                output.fire();
                if (failure.get() != null) throw new AssertionError(failure.get());
              }
              if (id.contains("alluvial_sift")) assertEquals(6, window.lookupAll(".recipe-chance-overlay").size());
              if (id.contains("cokeoven") || id.contains("grindingdisk") || id.contains("amethyst_block")) {
                final var slot = new AtomicReference<RecipeSlotView>();
                ((RecipeLayoutRenderer) window.lookup(".recipe-layout")).machineSlots((tile, address) -> {
                  if ("creosote".equals(address.group()) || "results".equals(address.group())
                      && address.index() == (id.contains("grindingdisk") ? 2 : 1)) slot.set(tile);
                });
                assertNotNull(slot.get());
                assertNotNull(slot.get().getOnAction());
                final var failure = new AtomicReference<Throwable>();
                final var selectedId = new AtomicReference<String>();
                Platform.runLater(() -> {
                  try {
                    final var pane = Window.getWindows().stream().filter(Window::isShowing)
                        .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                        .map(DialogPane.class::cast).findFirst().orElseThrow();
                    if (id.contains("amethyst_block")) {
                      final var chance = (TextField) pane.lookup("#slot-chance-percent");
                      assertNotNull(chance);
                      capture(pane, Path.of(screens), name + "-chance");
                      chance.setText("25");
                    } else if (id.contains("grindingdisk")) {
                      final var entry = (TextField) pane.lookup("#ingredient-id");
                      selectedId.set(entry.getText());
                      assertFalse(selectedId.get().isBlank());
                      capture(pane, Path.of(screens), name + "-add");
                    } else {
                      final var amount = (TextField) pane.lookup("#ingredient-amount");
                      assertEquals("500", amount.getText());
                      assertNull(pane.lookup("#ingredient-id"));
                      capture(pane, Path.of(screens), name + "-amount");
                      amount.setText("750");
                    }
                    ((Button) pane.lookupButton(ButtonType.OK)).fire();
                  } catch (Throwable problem) {
                    failure.set(problem);
                    Window.getWindows().stream().filter(w -> w.getScene().getRoot() instanceof DialogPane)
                        .toList().forEach(Window::hide);
                  }
                });
                slot.get().fire();
                if (failure.get() != null) throw new AssertionError(failure.get());
                try {
                  final var raw = RecipeEditorSidebar.class.getDeclaredField("raw");
                  raw.setAccessible(true);
                  final var after = ((TextArea) field(raw, field(sidebar, view[0]))).getText();
                  final var expected = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
                  if (id.contains("amethyst_block")) {
                    expected.getAsJsonArray("results").get(1).getAsJsonObject().addProperty("chance", 0.25);
                  } else if (id.contains("grindingdisk")) {
                    final var results = JsonParser.parseString(after).getAsJsonObject().getAsJsonArray("results");
                    assertEquals(3, results.size());
                    assertTrue(results.get(2).toString().contains(selectedId.get()));
                    expected.getAsJsonArray("results").add(results.get(2));
                  } else expected.addProperty("creosote", 750);
                  assertEquals(expected, JsonParser.parseString(after));
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
              }
            });
            if (id.contains("precision_mechanism") || id.contains("crushing_wheel")) {
              final var close = RecipeBrowserView.class.getDeclaredMethod("closeStaticDraft");
              close.setAccessible(true);
              if (id.contains("precision_mechanism")) {
                await(() -> ((Parent) field(sidebar, view[0])).lookupAll(".label").stream()
                    .anyMatch(node -> node instanceof javafx.scene.control.Label label && "50%".equals(label.getText())));
                await(() -> ((Parent) field(sidebar, view[0])).lookupAll(".inventory-preview").stream()
                    .noneMatch(node -> "PREVIEW_REQUESTED".equals(node.getProperties().get("inventory.preview.status"))));
              }
              FxLayoutTestSupport.run(() -> {
                if (id.contains("precision_mechanism")) {
                  final var draft = (RecipeEditorSidebar) field(sidebar, view[0]);
                  draft.applyCss();
                  draft.layout();
                  capture(draft, Path.of(screens), "precision-mechanism-weight-30");
                }
                invoke(close, view[0]);
              });
            }
            if (id.contains("cokeoven") || id.contains("grindingdisk") || id.contains("amethyst_block")) {
              final var close = RecipeBrowserView.class.getDeclaredMethod("closeStaticDraft");
              close.setAccessible(true);
              await(() -> ((Parent) field(sidebar, view[0])).lookup(".recipe-layout") != null);
              await(() -> ((Parent) field(sidebar, view[0])).lookupAll(".inventory-preview").stream()
                  .noneMatch(node -> "PREVIEW_REQUESTED".equals(node.getProperties().get("inventory.preview.status"))));
              FxLayoutTestSupport.run(() -> {
                final var draft = (RecipeEditorSidebar) field(sidebar, view[0]);
                draft.applyCss();
                draft.layout();
                capture(draft, Path.of(screens), id.replace(':', '-').replace('/', '-') + "-draft");
                if (id.contains("grindingdisk")) {
                  final var added = new AtomicReference<RecipeSlotView>();
                  ((RecipeLayoutRenderer) draft.lookup(".recipe-layout")).machineSlots((tile, address) -> {
                    if ("results".equals(address.group()) && address.index() == 2) added.set(tile);
                  });
                  added.get().getContextMenu().getItems().stream().filter(item -> item.getText().equals("Clear slot"))
                      .findFirst().orElseThrow().fire();
                  try {
                    final var raw = RecipeEditorSidebar.class.getDeclaredField("raw");
                    raw.setAccessible(true);
                    assertEquals(JsonParser.parseString(recipe.rawJson()), JsonParser.parseString(((TextArea) field(raw, draft)).getText()));
                  } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                }
                invoke(close, view[0]);
              });
            }
          }
        }
        final var choices = checks.stream().map(check -> editor.effective().findById(ResourceLocation.parse(check.recipe())).getFirst()).toList();
        for (int i = 0; i < 20; i++) FxLayoutTestSupport.run(() -> {
          for (int j = 0; j < 100; j++) {
            invoke(select, view[0], choices.get(j % choices.size()));
            assertNull(field(sidebar, view[0]), "Selection must keep the draft sidebar lazy");
          }
        });
        for (int i = 0; i < checks.size(); i++) {
          final var check = checks.get(i);
          final var recipe = choices.get(i);
          FxLayoutTestSupport.run(() -> {
            invoke(select, view[0], recipe);
            view[0].applyCss();
            view[0].layout();
            final var layout = view[0].lookup(".recipe-layout");
            assertInstanceOf(RecipeLayoutRenderer.class, layout, check.recipe());
            final var slot = new AtomicReference<RecipeSlotView>();
            ((RecipeLayoutRenderer) layout).machineSlots((tile, address) -> {
              if (address.group().equals(check.group()) && address.recipeIndex() == 0) slot.set(tile);
            });
            assertNotNull(slot.get(), check.recipe());
            assertNotNull(slot.get().getOnAction(), check.recipe());
            final var failure = new AtomicReference<Throwable>();
            Platform.runLater(() -> {
              try {
                final var open = Window.getWindows().stream().filter(Window::isShowing)
                    .filter(window -> window instanceof Stage popup && check.title().equals(popup.getTitle())).findFirst();
                assertTrue(open.isPresent(), "Expected direct " + check.title() + " for " + check.recipe());
                final var entry = (TextField) open.orElseThrow().getScene().lookup("#ingredient-id");
                assertEquals(check.value(), entry.getText(), check.recipe());
                if (check.group().equals("results")) {
                  final var quantity = (Spinner<?>) open.orElseThrow().getScene().lookup("#ingredient-amount");
                  assertFalse(quantity.isDisabled());
                  assertEquals(3, quantity.getValue());
                  assertEquals(64, ((SpinnerValueFactory.IntegerSpinnerValueFactory) quantity.getValueFactory()).getMax());
                }
              } catch (Throwable error) {
                failure.set(error);
              } finally {
                Window.getWindows().stream().filter(Window::isShowing)
                    .filter(window -> window.getScene() != null && window.getScene().getRoot() instanceof DialogPane)
                    .toList().forEach(Window::hide);
              }
            });
            slot.get().fire();
            if (failure.get() != null) throw new AssertionError(check.recipe(), failure.get());
            assertInstanceOf(RecipeEditorSidebar.class, field(sidebar, view[0]));
            System.out.println("PICKER " + check.recipe() + " -> " + check.title() + " / " + check.value());
            view[0].leaveDraftFor(() -> {});
          });
        }
        final var uncrafting = editor.effective().findById(ResourceLocation.parse("twilightforest:uncrafting/tipped_arrow")).getFirst();
        final var key = new InferredRecipeSlots().find(JsonParser.parseString(uncrafting.rawJson()).getAsJsonObject(),
            catalog.viewerRoles(), uncrafting.id().toString()).stream().filter(slot -> slot.pointer().equals("/key/A"))
            .findFirst().orElseThrow();
        assertEquals(RecipeMachineLayout.Direction.OUTPUT, key.role());
        System.out.println("UNCRAFTING " + key.pointer() + " " + key.roleHint() + "; pickable=" + key.pickable());
        System.out.println("SELECTIONS=2000 DRAFT_SIDEBARS=0");
      } finally {
        FxLayoutTestSupport.run(() -> {
          if (view[0] != null) view[0].close();
          if (stage[0] != null) stage[0].close();
        });
      }
    }
  }

  @Test
  void offlineSlotMutationSavesPendingAndConnectedCodecRejectionKeepsOriginal() throws Exception {
    final var raw = """
        {"type":"fixture:machine","input":{"item":"minecraft:amethyst_block"},"processing_time":150}
        """;
    final var id = ResourceLocation.parse("fixture:machine/recipe");
    final var format = new Minecraft1211Integration();
    final var registry = new RegistryIndex(List.of());
    final var validator = new RecipeValidator(format.parsers(), registry, format.layout());
    final var editor = new RecipeEditorService(new RecipeIndex(List.of(), new TagIndex(List.of())), validator);
    final var discovery = FxLayoutTestSupport.discovery();
    final var dynamic = new DynamicRecipeSource();
    final var source = dynamic.draft(modpack(), id);
    final var slot = new InferredRecipeSlots().find(JsonParser.parseString(raw).getAsJsonObject()).getFirst();
    final var edit = RecipeEditorSidebar.class.getDeclaredMethod("validateInferredSlot", InferredRecipeSlots.Slot.class,
        java.util.function.UnaryOperator.class);
    edit.setAccessible(true);
    final var sidebar = new RecipeEditorSidebar[1];
    final var attempted = new AtomicBoolean();
    final java.util.function.UnaryOperator<String> replace =
        body -> slot.replace(body, ResourceLocation.parse("minecraft:stone"), 1, false);
    try (final var tasks = new EditorTasks()) {
      FxLayoutTestSupport.run(() -> {
        sidebar[0] = new RecipeEditorSidebar(discovery, editor, tasks, new RecipeEditSession(id, source, raw),
            true, new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of(), Map.of()));
        new Scene(sidebar[0]);
        sidebar[0].dynamicValidation((recipe, body) -> {
          attempted.set(true);
          return CompletableFuture.completedFuture("Codec rejected resource");
        }, () -> true);
        invoke(edit, sidebar[0], slot, replace);
      });
      final var checking = RecipeEditorSidebar.class.getDeclaredField("checkingInferredSlot");
      checking.setAccessible(true);
      final var rawField = RecipeEditorSidebar.class.getDeclaredField("raw");
      rawField.setAccessible(true);
      await(() -> attempted.get() && !((boolean) field(checking, sidebar[0])));
      FxLayoutTestSupport.run(() -> {
        final var body = (TextArea) field(rawField, sidebar[0]);
        assertEquals(raw, body.getText());
        sidebar[0].dynamicValidation((recipe, json) -> fail("Offline edits must not call Companion"), () -> false);
        invoke(edit, sidebar[0], slot, replace);
        assertTrue(body.getText().contains("minecraft:stone"));
        sidebar[0].undoDraft(false);
        assertEquals(raw, body.getText());
        sidebar[0].undoDraft(true);
        assertTrue(body.getText().contains("minecraft:stone"));
        sidebar[0].undoDraft(false);
        sidebar[0].dynamicValidation((recipe, json) ->
            CompletableFuture.failedFuture(new java.util.concurrent.TimeoutException()), () -> true);
        invoke(edit, sidebar[0], slot, replace);
      });
      await(() -> !((boolean) field(checking, sidebar[0])));
      FxLayoutTestSupport.run(() -> {
        assertTrue(((TextArea) field(rawField, sidebar[0])).getText().contains("minecraft:stone"));
        sidebar[0].undoDraft(false);
        sidebar[0].dynamicValidation((recipe, json) ->
            CompletableFuture.completedFuture("Connect and synchronize the current world before validating recipes"), () -> true);
        invoke(edit, sidebar[0], slot, replace);
      });
      await(() -> !((boolean) field(checking, sidebar[0])));
      FxLayoutTestSupport.run(() -> {
        assertTrue(((TextArea) field(rawField, sidebar[0])).getText().contains("minecraft:stone"));
      });
      final var save = RecipeEditorSidebar.class.getDeclaredField("saveButton");
      save.setAccessible(true);
      await(() -> !((Button) field(save, sidebar[0])).isDisabled());
      FxLayoutTestSupport.run(() -> ((Button) field(save, sidebar[0])).fire());
      await(() -> editor.effective().findById(id).stream().anyMatch(recipe -> dynamic.isPending(recipe.source())));
      FxLayoutTestSupport.run(sidebar[0]::close);
    }
  }

  @Test
  void dynamicFormHidesSlotDuplicatesAndLocksConflicts() throws Exception {
    final String raw = """
        {"type":"fixture:machine","input":{"item":"minecraft:coal"},"extra":{"ticks":15}}
        """;
    final var id = ResourceLocation.parse("fixture:sample");
    final var recipe = new RecipeValidator(new Minecraft1211Integration().parsers(), new RegistryIndex(List.of()))
        .validate(id, raw, new DynamicRecipeSource().draft(modpack(), id)).recipe();
    final var conflict = new InferredRecipeSlots().find(JsonParser.parseString(raw).getAsJsonObject())
        .getFirst().withRoleConflict("EMI and JEI disagree");
    FxLayoutTestSupport.run(() -> {
      try (final var textures = new TextureResourceService()) {
        final var renderer = new DynamicRecipeEditor();
        final var advanced = new javafx.scene.layout.VBox();
        final var form = renderer.create(recipe, FxLayoutTestSupport.discovery(), textures, 64, "en_us",
            RecipeViewerRoles.EMPTY, false, change -> fail(), (slot, change) -> fail(), null, "", advanced);
        assertEquals(1, advanced.getChildren().size());
        assertEquals("extra", ((TitledPane) advanced.getChildren().getFirst()).getText());
        assertTrue(form.lookupAll(".titled-pane").isEmpty());
        final var view = (javafx.scene.layout.VBox) renderer.visualSlots(recipe, List.of(conflict),
            FxLayoutTestSupport.discovery(), textures, 64, "en_us", "", (owner, slot) -> fail()).orElseThrow();
        final var layout = (RecipeLayoutRenderer) view.getChildren().getFirst();
        final var inspected = new AtomicBoolean();
        layout.machineSlots((tile, address) -> {
          inspected.set(true);
          assertTrue(tile.isDisabled());
          assertNull(tile.getOnAction());
          tile.fire();
        });
        assertTrue(inspected.get());
        assertTrue(((Label) view.getChildren().getLast()).getText().contains("EMI and JEI disagree"));
      }
    });
  }

  @Test
  void numericFieldAppliesOnEnterWithoutApplyButton() throws Exception {
    final var raw = new AtomicReference<>("{\"type\":\"fixture:machine\",\"processing_time\":150}");
    final var recipe = new RecipeValidator(new Minecraft1211Integration().parsers(), new RegistryIndex(List.of()))
        .validate(ResourceLocation.parse("fixture:recipe"), raw.get(), new DynamicRecipeSource().draft(modpack(), ResourceLocation.parse("fixture:recipe"))).recipe();
    FxLayoutTestSupport.run(() -> {
      try (final var textures = new TextureResourceService()) {
        final var form = new DynamicRecipeEditor().create(recipe, FxLayoutTestSupport.discovery(), textures, 64,
            "en_us", RecipeViewerRoles.EMPTY, false, change -> raw.updateAndGet(change), (slot, change) -> fail(),
            null, "", new javafx.scene.layout.VBox());
        new Scene((Parent) form);
        form.applyCss();
        assertTrue(form.lookupAll(".button").stream().map(Button.class::cast).noneMatch(button -> button.getText().equals("Apply")));
        final var field = (TextField) form.lookup(".text-field");
        field.setText("200");
        field.fireEvent(new ActionEvent());
        assertEquals(200, JsonParser.parseString(raw.get()).getAsJsonObject().get("processing_time").getAsInt());
        field.setText("invalid");
        field.fireEvent(new ActionEvent());
        assertEquals("200", field.getText());
      }
    });
  }

  private RegistryIndex offlineAssets(Path root) throws java.io.IOException {
    final var jars = new java.util.ArrayList<ModScanResult>();
    try (var files = java.nio.file.Files.list(root.resolve("mods"))) {
      files.filter(path -> path.getFileName().toString().matches("(?i)(immersiveengineering|enderio|create|mekanism)-[0-9].*\\.jar"))
          .forEach(path -> jars.add(new ModScanResult(path, List.of(), ScanStatus.OK, List.of())));
    }
    final var fixture = new ModpackDefinition(root, root, "test", modpack().minecraftVersion(), modpack().loader(), jars);
    final var scanner = new dev.recipeeditor.registry.ResourceScanner(new dev.recipeeditor.registry.DiscoveryLimits(),
        new Minecraft1211Integration().layout());
    return new RegistryIndex(List.of(), scanner.scan(fixture, ignored -> {}));
  }

  private static void capture(Parent node, Path folder, String name) {
    final var parameters = new javafx.scene.SnapshotParameters();
    parameters.setFill(javafx.scene.paint.Color.web("#1e1f22"));
    final var image = node.snapshot(parameters, null);
    final int width = (int) image.getWidth(), height = (int) image.getHeight();
    final var png = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
    final int[] pixels = new int[width * height];
    image.getPixelReader().getPixels(0, 0, width, height, javafx.scene.image.PixelFormat.getIntArgbInstance(), pixels, 0, width);
    png.setRGB(0, 0, width, height, pixels, 0, width);
    try {
      java.nio.file.Files.createDirectories(folder);
      assertTrue(javax.imageio.ImageIO.write(png, "png", folder.resolve(name + ".png").toFile()));
      System.out.println("PNG " + name + " " + width + "x" + height);
    } catch (java.io.IOException error) { throw new AssertionError(error); }
  }

  private ModpackDefinition modpack() {
    return new ModpackDefinition(pack, pack, "test", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()), List.of());
  }

  private static void await(final BooleanSupplier condition) throws Exception {
    final long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
    final var done = new AtomicBoolean();
    do {
      FxLayoutTestSupport.run(() -> done.set(condition.getAsBoolean()));
      if (done.get()) return;
      Thread.sleep(30);
    } while (System.nanoTime() < until);
    fail("Timed out waiting for the editor");
  }

  private static void invoke(final Method method, final Object owner, final Object... args) {
    try { method.invoke(owner, args); } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
  }

  private static Object field(final java.lang.reflect.Field field, final Object owner) {
    try { return field.get(owner); } catch (IllegalAccessException failure) { throw new AssertionError(failure); }
  }

  private record PickerCheck(String recipe, String group, String title, String value) {}
}
