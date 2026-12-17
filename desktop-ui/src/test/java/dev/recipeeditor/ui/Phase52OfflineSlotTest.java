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
    ids.add("twilightforest:uncrafting/tipped_arrow");
    final var snapshot = new RuntimeData.Snapshot(archive.schemaVersion(), archive.snapshotId(), true, archive.environment(),
        inventory.registries(), inventory.tags(), archive.recipes().stream().filter(recipe -> ids.contains(recipe.id())).toList(),
        archive.mods(), archive.diagnostics(), archive.materials());
    assertEquals(ids.size(), snapshot.recipes().size());
    final var resources = new RegistryMergeService().merge(new RegistryIndex(List.of()), snapshot, Path.of(snapshotPath));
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
    final var discovery = new DiscoveryResult(pack, resources.preferred(), catalog.visible(), List.of(), 0);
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
          view[0].runtime(catalog, discovery, List.of());
          view[0].showRuntime();
          stage[0].show();
        });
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
  void numericFieldAppliesOnEnterWithoutApplyButton() throws Exception {
    final var raw = new AtomicReference<>("{\"type\":\"fixture:machine\",\"processing_time\":150}");
    final var recipe = new RecipeValidator(new Minecraft1211Integration().parsers(), new RegistryIndex(List.of()))
        .validate(ResourceLocation.parse("fixture:recipe"), raw.get(), new DynamicRecipeSource().draft(modpack(), ResourceLocation.parse("fixture:recipe"))).recipe();
    FxLayoutTestSupport.run(() -> {
      try (final var textures = new TextureResourceService()) {
        final var form = new DynamicRecipeEditor().create(recipe, FxLayoutTestSupport.discovery(), textures, 64,
            "en_us", RecipeViewerRoles.EMPTY, false, change -> raw.updateAndGet(change), (slot, change) -> fail(),
            null, () -> {}, List.of());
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
