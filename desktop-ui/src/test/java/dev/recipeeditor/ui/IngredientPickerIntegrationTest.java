package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.registry.DiscoveryConfidence;
import dev.recipeeditor.registry.RegistryEntry;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.ResourceKind;
import javafx.css.PseudoClass;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextField;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
final class IngredientPickerIntegrationTest {
  @Test
  void largeCatalogMountsOnlyViewportTilesAndSupportsEndNavigation() throws Exception {
    final var base = FxLayoutTestSupport.discovery();
    final var rows = java.util.stream.IntStream.range(0, 5000)
        .mapToObj(index -> entry("test:item_%05d".formatted(index))).toList();
    final var context = new DiscoveryResult(base.selectedRoot(), new RegistryIndex(rows), base.recipes(), List.of(), 0);
    FxLayoutTestSupport.run(() -> {
      javafx.application.Platform.setImplicitExit(false);
      final var picker = new IngredientPicker(null, context, ResourceKind.ITEM, false, false);
      try {
        picker.show();
        final var pane = picker.getDialogPane();
        pane.applyCss();
        pane.layout();
        final var grid = (IngredientGrid) pane.lookup("#ingredient-grid");
        assertTrue(grid.getItems().size() > 100);
        final int mounted = grid.lookupAll(".ingredient-picker-entry").size();
        assertTrue(mounted > 0 && mounted < 200, "Mounted tiles: " + mounted);
        javafx.event.Event.fireEvent(grid, new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
            "", "", javafx.scene.input.KeyCode.END, false, false, false, false));
        assertEquals("test:item_04999", ((TextField) pane.lookup("#ingredient-id")).getText());
        ((javafx.scene.control.Button) pane.lookupButton(ButtonType.OK)).fire();
        assertEquals(ResourceLocation.parse("test:item_04999"), picker.getResult().id());
      } finally {
        picker.hide();
      }
    });
  }

  @Test
  void gregTechPickerConfiguresChanceAndKeepsInputOnlyModesOutOfResults() throws Exception {
    FxLayoutTestSupport.run(() -> {
      javafx.application.Platform.setImplicitExit(false);
      final var initial = new dev.recipeeditor.integrations.gregtech.GregTechSlotChance(false, 2500, 10000, 0);
      final var picker = new IngredientPicker(null, context(List.of(entry("test:crystal"))), ResourceKind.ITEM, false, true,
          "{\"item\":\"test:crystal\",\"count\":2}", "en_us", initial);
      try {
        picker.show();
        final var pane = picker.getDialogPane();
        final var mode = (javafx.scene.control.ComboBox<?>) pane.lookup("#gt-slot-chance-mode");
        assertEquals(2, mode.getItems().size());
        final var amount = (TextField) pane.lookup("#gt-slot-chance");
        assertEquals("25", amount.getText());
        amount.setText("50");
        ((javafx.scene.control.Button) pane.lookupButton(ButtonType.OK)).fire();
        assertEquals(5000, picker.getResult().chance().chance());
        assertEquals(2, picker.getResult().amount());
      } finally {
        picker.hide();
      }
    });
  }

  @Test
  void opensPerTickFluidWithItsCurrentQuantityAndUpdatesUnitsWhenTimingChanges() throws Exception {
    FxLayoutTestSupport.run(() -> {
      javafx.application.Platform.setImplicitExit(false);
      final var water = new RegistryEntry(ResourceLocation.parse("minecraft:water"), ResourceKind.FLUID, "Water",
          "", Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
      final var initial = new dev.recipeeditor.integrations.gregtech.GregTechSlotChance(false, 2500, 10000, 0);
      final var picker = new IngredientPicker(null, context(List.of(water)), ResourceKind.FLUID, false, true,
          "{\"fluid\":\"minecraft:water\",\"amount\":5000}", "en_us", initial, true, null, null,
          new IngredientPicker.Timing(true, true));
      try {
        picker.show();
        final var pane = picker.getDialogPane();
        final var timing = (javafx.scene.control.CheckBox) pane.lookup("#ingredient-per-tick");
        final var units = (javafx.scene.control.Label) pane.lookup("#ingredient-amount-unit");
        assertTrue(timing.isSelected());
        assertEquals("Amount (mB/t)", units.getText());
        assertNull(pane.lookup("#ingredient-mode"));
        timing.fire();
        assertEquals("Amount (mB)", units.getText());
        ((javafx.scene.control.Button) pane.lookupButton(ButtonType.OK)).fire();
        assertFalse(picker.getResult().perTick());
        assertEquals(5000, picker.getResult().amount());
        assertEquals(ResourceLocation.parse("minecraft:water"), picker.getResult().id());
      } finally {
        picker.hide();
      }
    });
  }

  @Test
  void selectsExactFormationPlaneAndLeavesAnEmptySlotUnselected() throws Exception {
    FxLayoutTestSupport.run(() -> {
      javafx.application.Platform.setImplicitExit(false);
      final var base = FxLayoutTestSupport.discovery();
      final var current = ResourceLocation.parse("ae2:formation_plane");
      final var registry = new RegistryIndex(List.of(entry("minecraft:air"), entry("another:formation_plane"),
          entry("expatternprovider:active_formation_plane"), entry(current.toString())));
      final var context = new DiscoveryResult(base.selectedRoot(), registry, base.recipes(), List.of(), 0);
      final var chosen = new IngredientPicker(null, context, ResourceKind.ITEM, true, false,
          "{\"item\":\"ae2:formation_plane\",\"nbt\":\"{test:1}\"}");
      try {
        chosen.show();
        final var root = chosen.getDialogPane();
        assertEquals("formation_plane", ((TextField) root.lookup("#ingredient-search")).getText());
        final var selected = root.lookupAll(".ingredient-picker-entry").stream()
            .filter(card -> card.getPseudoClassStates().contains(PseudoClass.getPseudoClass("selected"))).toList();
        assertEquals(List.of(current), selected.stream().map(javafx.scene.Node::getUserData).toList());
        ((javafx.scene.control.Button) root.lookupButton(ButtonType.OK)).fire();
        assertEquals(current, chosen.getResult().id());
        assertTrue(chosen.getResult().json().contains("{test:1}"));
      } finally {
        chosen.hide();
      }
      final var empty = new IngredientPicker(null, context, ResourceKind.ITEM, true, false);
      try {
        empty.show();
        final var root = empty.getDialogPane();
        assertTrue(((TextField) root.lookup("#ingredient-search")).getText().isEmpty());
        assertTrue(root.lookupButton(ButtonType.OK).isDisabled());
        assertNotNull(root.lookup("#ingredient-grid"));
        assertNull(root.lookup(".pagination-view"));
        assertTrue(root.lookupAll(".ingredient-picker-entry").stream()
            .noneMatch(card -> ResourceLocation.parse("minecraft:air").equals(card.getUserData())));
      } finally {
        empty.hide();
      }
    });
  }

  private RegistryEntry entry(final String id) {
    return new RegistryEntry(ResourceLocation.parse(id), ResourceKind.ITEM, id, "", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
  }

  @Test
  void acceptingExistingAlternativesDoesNotFlattenOrAppendDuplicateChoices() throws Exception {
    FxLayoutTestSupport.run(() -> {
      javafx.application.Platform.setImplicitExit(false);
      final String json = "[{\"item\":\"test:a\",\"custom\":true},{\"tag\":\"forge:ingots\"}]";
      final var picker = new IngredientPicker(null, context(List.of(entry("test:a"))), ResourceKind.ITEM, true, false, json);
      try {
        picker.show();
        ((javafx.scene.control.Button) picker.getDialogPane().lookupButton(javafx.scene.control.ButtonType.OK)).fire();
        assertNotNull(picker.getResult());
        assertEquals(json, picker.getResult().json());
      } finally {
        picker.hide();
      }
    });
  }

  @Test
  void removingLastAlternativeDoesNotReinsertItOnOk() throws Exception {
    FxLayoutTestSupport.run(() -> {
      javafx.application.Platform.setImplicitExit(false);
      final var picker = new IngredientPicker(null, FxLayoutTestSupport.discovery(), dev.recipeeditor.registry.ResourceKind.ITEM, true, false, "[{\"item\":\"test:a\"}]");
      try {
        picker.show();
        final var remove = picker.getDialogPane().lookupAll(".button").stream().filter(node -> node instanceof javafx.scene.control.Button button && button.getText().equals("Remove selected alternative")).map(node -> (javafx.scene.control.Button) node).findFirst().orElseThrow();
        remove.fire();
        ((javafx.scene.control.Button) picker.getDialogPane().lookupButton(javafx.scene.control.ButtonType.OK)).fire();
        assertNull(picker.getResult());
        assertTrue(picker.isShowing());
      } finally {
        picker.hide();
      }
    });
  }

  private DiscoveryResult context(final List<RegistryEntry> entries) {
    final var base = FxLayoutTestSupport.discovery();
    final var source = new dev.recipeeditor.registry.ResourceSource(dev.recipeeditor.registry.SourceType.MOD_JAR,
        List.of(), java.nio.file.Path.of("fixture.jar"), "data/forge/tags/items/ingots.json", "fixture");
    final var tags = new dev.recipeeditor.registry.TagIndex(List.of(
        new dev.recipeeditor.registry.ResourceDocument(source, "{\"values\":[\"test:a\"]}")));
    return new DiscoveryResult(base.selectedRoot(), new RegistryIndex(entries),
        new dev.recipeeditor.recipeengine.RecipeIndex(List.of(), tags), List.of(), 0);
  }

  @Test
  void changingModeUsesTheRealTagAndRestoresExactIdentityAndAmount() throws Exception {
    FxLayoutTestSupport.run(() -> {
      javafx.application.Platform.setImplicitExit(false);
      final var chance = new dev.recipeeditor.integrations.gregtech.GregTechSlotChance(true, 0, 10000, 0);
      final var picker = new IngredientPicker(null, context(List.of(entry("test:a"))), ResourceKind.ITEM, true, true,
          "{\"item\":\"test:a\",\"amount\":4}", "en_us", chance);
      try {
        picker.show();
        final var pane = picker.getDialogPane();
        @SuppressWarnings("unchecked") final var mode = (javafx.scene.control.ComboBox<String>) pane.lookup("#ingredient-mode");
        final var location = (TextField) pane.lookup("#ingredient-id");
        assertFalse(location.isEditable());
        mode.setValue("Tag");
        assertEquals("forge:ingots", location.getText());
        mode.setValue("Exact Item");
        assertEquals("test:a", location.getText());
        mode.setValue("Tag");
        ((javafx.scene.control.Button) pane.lookupButton(ButtonType.OK)).fire();
        assertEquals("forge:ingots", picker.getResult().id().toString());
        assertEquals("{\"tag\":\"forge:ingots\"}", picker.getResult().json());
        assertEquals(4, picker.getResult().amount());
        final var picked = picker.getResult();
        assertNull(picked.chance(), "Unchanged chance leaves the original wrapper intact");
        final String updated = new dev.recipeeditor.integrations.gregtech.GregTechSlotEditing().replace(
            "{\"inputs\":{\"item\":[{\"content\":{\"item\":\"test:a\"},\"chance\":0,\"maxChance\":10000}]}}",
            "inputs", "item", 0, 1, picked.json(), picked.amount(), picked.chance());
        final var wrapper = new dev.recipeeditor.integrations.gregtech.GregTechRecipeMapper().object(updated).at("/inputs/item/0");
        assertEquals(0, wrapper.path("chance").asInt(-1));
        assertEquals(10000, wrapper.path("maxChance").asInt());
      } finally {
        picker.hide();
      }
    });
  }

  @Test
  void anItemWithoutTagsRemainsSelectableAndAnUnknownTagCannotBeConfirmed() throws Exception {
    FxLayoutTestSupport.run(() -> {
      javafx.application.Platform.setImplicitExit(false);
      final var context = context(List.of(entry("test:other")));
      final var exact = new IngredientPicker(null, context, ResourceKind.ITEM, true, false, "{\"item\":\"test:other\"}");
      try {
        exact.show();
        final var pane = exact.getDialogPane();
        assertEquals(List.of("Exact Item"), ((javafx.scene.control.ComboBox<?>) pane.lookup("#ingredient-mode")).getItems());
        assertFalse(pane.lookupButton(ButtonType.OK).isDisabled());
      } finally {
        exact.hide();
      }
      final var broken = new IngredientPicker(null, context, ResourceKind.ITEM, true, false, "{\"tag\":\"test:other\"}");
      try {
        broken.show();
        assertEquals("test:other", ((TextField) broken.getDialogPane().lookup("#ingredient-id")).getText());
        assertTrue(broken.getDialogPane().lookupButton(ButtonType.OK).isDisabled());
      } finally {
        broken.hide();
      }
    });
  }

}
