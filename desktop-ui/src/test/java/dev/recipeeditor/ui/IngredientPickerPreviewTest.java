package dev.recipeeditor.ui;

import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.ui.rendering.InventoryPreviewProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("integration")
final class IngredientPickerPreviewTest {
  @Test
  void selectingAChemicalWritesTheChemicalSlotReference() throws Exception {
    final var id = dev.recipeeditor.core.ResourceLocation.parse("mekanism:hydrogen");
    final var base = FxLayoutTestSupport.discovery();
    final var hydrogen = new dev.recipeeditor.registry.RegistryEntry(id, ResourceKind.CHEMICAL, "Hydrogen", "",
        java.util.Map.of(), java.util.List.of(), java.util.List.of(), dev.recipeeditor.registry.DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
    final var discovery = new dev.recipeeditor.recipeengine.DiscoveryResult(base.selectedRoot(),
        new dev.recipeeditor.registry.RegistryIndex(java.util.List.of(hydrogen)), base.recipes(), java.util.List.of(), 0);
    FxLayoutTestSupport.run(() -> {
      javafx.application.Platform.setImplicitExit(false);
      final var picker = new IngredientPicker(null, discovery, ResourceKind.CHEMICAL, false, false);
      picker.show();
      try {
        final var root = picker.getDialogPane();
        root.applyCss();
        root.layout();
        final var tile = root.lookupAll(".ingredient-picker-entry").stream()
            .filter(node -> id.equals(node.getUserData())).map(javafx.scene.control.Button.class::cast).findFirst().orElseThrow();
        tile.fire();
        ((javafx.scene.control.Button) root.lookupButton(javafx.scene.control.ButtonType.OK)).fire();
        final var selection = picker.getResult();
        assertEquals(id, selection.id());
        assertEquals("{\"chemical\":\"mekanism:hydrogen\"}", selection.json());
        final var raw = "{\"type\":\"mekanism:activating\",\"input\":{\"chemical\":\"mekanism:oxygen\",\"amount\":10}}";
        final var slot = new InferredRecipeSlots(java.util.Map.of()).find(com.google.gson.JsonParser.parseString(raw).getAsJsonObject()).getFirst();
        final var changed = slot.withUserRole(dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction.INPUT)
            .replace(raw, selection.id(), slot.amount(), selection.tag());
        assertEquals(raw.replace("mekanism:oxygen", "mekanism:hydrogen"), changed);
      } finally {
        picker.hide();
      }
    });
  }
  @Test
  void pickerUsesTheSameInventoryProviderAndDoesNotInventItsOwnTextureResolver() throws Exception {
    final var fake = new InventorySurfaceTestSupport.Client();
    InventoryPreviewProvider.shared().client(fake);
    final var picker = new AtomicReference<IngredientPicker>();
    try {
      FxLayoutTestSupport.run(() -> {
        javafx.application.Platform.setImplicitExit(false);
        picker.set(new IngredientPicker(null, InventorySurfaceTestSupport.discovery(), ResourceKind.ITEM, false, false));
        picker.get().show();
      });
      assertEquals("MINECRAFT_CLIENT_INVENTORY", InventorySurfaceTestSupport.await(picker.get().getDialogPane()).source());
      assertEquals("test:inventory_icon", fake.requests.getFirst().resourceId());
    } finally {
      FxLayoutTestSupport.run(() -> {
        if (picker.get() != null) picker.get().hide();
      });
      InventoryPreviewProvider.shared().client(null);
    }
  }
}
