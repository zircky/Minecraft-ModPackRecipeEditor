package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;
import dev.recipeeditor.recipeengine.RecipeSlotState;

import dev.recipeeditor.core.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RecipeSlotViewTest {
  @org.junit.jupiter.api.Tag("integration")
  @Test
  void tagPreviewUsesAnIndexedMemberAndKeepsTagIdentity() throws Exception {
    FxLayoutTestSupport.run(() -> {
      final var source = new dev.recipeeditor.registry.ResourceSource(dev.recipeeditor.registry.SourceType.MOD_JAR, java.util.List.of(), java.nio.file.Path.of("fixture.jar"), "data/test/tags/items/tag.json", "fixture");
      final var tags = new dev.recipeeditor.registry.TagIndex(java.util.List.of(new dev.recipeeditor.registry.ResourceDocument(source, "{\"values\":[\"test:member\"]}")));
      final var entry = new dev.recipeeditor.registry.RegistryEntry(ResourceLocation.parse("test:member"), dev.recipeeditor.registry.ResourceKind.ITEM, "Member", "item.test.member", java.util.Map.of("en_us", "Member"), java.util.List.of(source), java.util.List.of(), dev.recipeeditor.registry.DiscoveryConfidence.INFERRED_FROM_RESOURCES, "fixture");
      final var discovery = new dev.recipeeditor.recipeengine.DiscoveryResult(java.nio.file.Path.of("."), new dev.recipeeditor.registry.RegistryIndex(java.util.List.of(entry)), new dev.recipeeditor.recipeengine.RecipeIndex(java.util.List.of(), tags), java.util.List.of(), 0);
      try (final var textures = new dev.recipeeditor.registry.TextureResourceService()) {
        final var slot = new RecipeSlotView(RecipeSlotContent.parse("{\"tag\":\"test:tag\"}"), discovery, textures, 64);
        assertTrue(slot.getTooltip().getText().startsWith("Tag #test:tag"));
        assertTrue(slot.getTooltip().getText().contains("Displayed item ID: test:member"));
        assertTrue(slot.getTooltip().getText().contains("Accepted indexed members: 1"));
        assertTrue(slot.getTooltip().getText().contains("Ingredient type: TAG"));
      }
    });
  }

  @org.junit.jupiter.api.Tag("integration")
  @Test
  void javafxSlotRendersQuantityAndHasExplicitSelectionAndDisabledStates() throws Exception {
    FxLayoutTestSupport.run(() -> {
      try (final var textures = new dev.recipeeditor.registry.TextureResourceService()) {
        final var slot = new RecipeSlotView(RecipeSlotContent.parse("{\"item\":\"minecraft:stone\",\"count\":64}"), FxLayoutTestSupport.discovery(), textures);
        assertEquals(36, slot.getPrefWidth());
        assertTrue(slot.getTooltip().getText().contains("minecraft:stone"));
        final var graphic = (javafx.scene.layout.StackPane) slot.getGraphic();
        assertTrue(graphic.getChildren().stream().anyMatch(node -> node instanceof javafx.scene.control.Label label && label.getText().equals("64")));
        slot.showChance("100%", 36);
        assertFalse(graphic.getChildren().stream().anyMatch(node -> node.getStyleClass().contains("recipe-chance-overlay")));
        slot.showChance("25%", 36);
        final var chance = (javafx.scene.text.Text) graphic.getChildren().stream()
            .filter(node -> node.getStyleClass().contains("recipe-chance-overlay")).findFirst().orElseThrow();
        assertEquals("25%", chance.getText());
        assertEquals(javafx.geometry.Pos.TOP_RIGHT, javafx.scene.layout.StackPane.getAlignment(chance));
        final var quantity = graphic.getChildren().stream().filter(node -> node instanceof javafx.scene.control.Label label
            && label.getText().equals("64")).findFirst().orElseThrow();
        assertEquals(javafx.geometry.Pos.BOTTOM_RIGHT, javafx.scene.layout.StackPane.getAlignment(quantity));
        slot.setSelected(true);
        assertEquals(RecipeSlotState.SELECTED, slot.slotState());
        slot.setDisable(true);
        assertEquals(RecipeSlotState.DISABLED, slot.slotState());
        final var empty = new RecipeSlotView(RecipeSlotContent.parse(""), FxLayoutTestSupport.discovery(), textures);
        assertTrue(((javafx.scene.layout.StackPane) empty.getGraphic()).getChildren().isEmpty());
      }
    });
  }

  @Test
  void retainsItemQuantityAndDistinguishesChemicalFromFluid() {
    final var item = RecipeSlotContent.parse("{\"item\":\"minecraft:stone\",\"count\":64}");
    assertEquals(ResourceLocation.parse("minecraft:stone"), item.id());
    assertEquals(64, item.amount());
    assertEquals(RecipeSlotContent.Kind.FLUID, RecipeSlotContent.parse("{\"fluid\":\"minecraft:water\",\"amount\":1000}").kind());
    assertEquals(RecipeSlotContent.Kind.CHEMICAL, RecipeSlotContent.parse("{\"chemical\":\"mekanism:oxygen\",\"amount\":5}").kind());
  }

  @Test
  void retainsNeoForgeWaterBottleIdentityAndIgnoresAnEmptyComponentPatch() {
    final var water = RecipeSlotContent.parse("""
        {"type":"neoforge:components","items":"minecraft:potion",
         "components":{"minecraft:potion_contents":{"potion":"minecraft:water"}}}
        """);
    assertEquals(ResourceLocation.parse("minecraft:potion"), water.id());
    assertEquals("{\"minecraft:potion_contents\":{\"potion\":\"minecraft:water\"}}", water.components());
    assertEquals("", RecipeSlotContent.parseResult("{\"id\":\"minecraft:chest\",\"components\":{}}").components());
  }

  @Test
  void emptyTagsAlternativesAndInvalidAreExplicit() {
    assertEquals(RecipeSlotState.EMPTY, RecipeSlotContent.parse("").state());
    assertEquals(RecipeSlotContent.Kind.TAG, RecipeSlotContent.parse("{\"tag\":\"minecraft:logs\"}").kind());
    assertEquals(2, RecipeSlotContent.parse("[{\"item\":\"minecraft:oak_log\"},{\"item\":\"minecraft:birch_log\"}]").alternatives().size());
    assertEquals(RecipeSlotState.INVALID, RecipeSlotContent.parse("{\"item\":\"minecraft:stone\",\"count\":0}").state());
    assertEquals(RecipeSlotState.INVALID, RecipeSlotContent.parse("{").state());
    assertEquals(RecipeSlotState.UNKNOWN, RecipeSlotContent.parse("{\"custom\":true}").state());
  }
}
