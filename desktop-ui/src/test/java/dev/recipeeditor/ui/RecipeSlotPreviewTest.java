package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;

import dev.recipeeditor.registry.TextureResourceService;
import dev.recipeeditor.ui.rendering.InventoryPreviewProvider;
import javafx.scene.Scene;
import javafx.scene.layout.HBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
final class RecipeSlotPreviewTest {
  @Test
  void inputAndOutputSlotsShareDefaultIconWhileNbtVariantHasItsOwnRequestAndImage() throws Exception {
    final var fake = new InventorySurfaceTestSupport.Client();
    InventoryPreviewProvider.shared().client(fake);
    final var stage = new AtomicReference<Stage>();
    final var slots = new AtomicReference<HBox>();
    final var variant = new AtomicReference<RecipeSlotView>();
    try (final var textures = new TextureResourceService()) {
      FxLayoutTestSupport.run(() -> {
        javafx.application.Platform.setImplicitExit(false);
        final var discovery = InventorySurfaceTestSupport.discovery();
        final var content = RecipeSlotContent.parse("{\"item\":\"test:inventory_icon\"}");
        final var a = new RecipeSlotView(content, discovery, textures);
        final var b = new RecipeSlotView(content, discovery, textures);
        variant.set(new RecipeSlotView(RecipeSlotContent.parse("{\"item\":\"test:inventory_icon\",\"nbt\":\"{color:1}\"}"), discovery, textures));
        slots.set(new HBox(a, b, variant.get()));
        final var window = new Stage();
        stage.set(window);
        window.setScene(new Scene(slots.get(), 300, 100));
        window.show();
      });
      assertEquals("MINECRAFT_CLIENT_INVENTORY", InventorySurfaceTestSupport.await(variant.get()).source());
      InventorySurfaceTestSupport.await(slots.get());
      assertEquals(2, fake.requests.size(), "Default slots must coalesce; NBT must remain distinct");
      assertTrue(fake.requests.stream().anyMatch(r -> r.variant().equals("nbt") && r.nbt().equals("{color:1}")));
    } finally {
      FxLayoutTestSupport.run(() -> {
        if (stage.get() != null) stage.get().close();
      });
      InventoryPreviewProvider.shared().client(null);
    }
  }

  @Test
  void mountedSlotLabelsTheBaseIconWhenTheExactComponentPreviewFails() throws Exception {
    final var fake = new InventorySurfaceTestSupport.Client();
    fake.rejectVariants = true;
    InventoryPreviewProvider.shared().client(fake);
    final var stage = new AtomicReference<Stage>();
    final var slot = new AtomicReference<RecipeSlotView>();
    try (final var textures = new TextureResourceService()) {
      FxLayoutTestSupport.run(() -> {
        final var content = RecipeSlotContent.parseResult("""
            {"id":"test:inventory_icon","count":1,"components":{"minecraft:damage":1}}
            """);
        slot.set(new RecipeSlotView(content, InventorySurfaceTestSupport.discovery(), textures));
        final var window = new Stage();
        stage.set(window);
        window.setScene(new Scene(new HBox(slot.get()), 300, 100));
        window.show();
      });
      assertEquals("BASE_ITEM_FALLBACK", InventorySurfaceTestSupport.await(slot.get()).source());
      FxLayoutTestSupport.run(() -> {
        assertTrue(slot.get().getTooltip().getText().contains("BASE_ITEM_FALLBACK"));
        assertTrue(slot.get().lookupAll(".image-view").stream().anyMatch(node ->
            node instanceof javafx.scene.image.ImageView view && view.getImage() != null));
      });
    } finally {
      FxLayoutTestSupport.run(() -> {
        if (stage.get() != null) stage.get().close();
      });
      InventoryPreviewProvider.shared().client(null);
    }
  }

  @Test
  void rotatesTagPreviewsAndKeepsFailedMembersOutOfTheRotation() throws Exception {
    final var fake = new InventorySurfaceTestSupport.Client();
    fake.rejectedItems = java.util.Set.of("test:b");
    InventoryPreviewProvider.shared().client(fake);
    final var stage = new AtomicReference<Stage>();
    final var slot = new AtomicReference<RecipeSlotView>();
    try (final var textures = new TextureResourceService()) {
      FxLayoutTestSupport.run(() -> {
        final var source = new dev.recipeeditor.registry.ResourceSource(dev.recipeeditor.registry.SourceType.MOD_JAR,
            java.util.List.of(), java.nio.file.Path.of("fixture.jar"), "data/test/tags/items/choices.json", "test");
        final var tags = new dev.recipeeditor.registry.TagIndex(java.util.List.of(new dev.recipeeditor.registry.ResourceDocument(source,
            "{\"values\":[\"test:a\",\"test:b\",\"test:c\"]}")));
        final var resources = new dev.recipeeditor.registry.RegistryIndex(java.util.List.of("a", "b", "c").stream()
            .map(id -> new dev.recipeeditor.registry.RegistryEntry(dev.recipeeditor.core.ResourceLocation.parse("test:" + id),
                dev.recipeeditor.registry.ResourceKind.ITEM, id, "", java.util.Map.of(), java.util.List.of(), java.util.List.of(),
                dev.recipeeditor.registry.DiscoveryConfidence.INFERRED_FROM_RESOURCES, "test")).toList());
        final var discovery = new dev.recipeeditor.recipeengine.DiscoveryResult(java.nio.file.Path.of("."), resources,
            new dev.recipeeditor.recipeengine.RecipeIndex(java.util.List.of(), tags), java.util.List.of(), 0);
        slot.set(new RecipeSlotView(RecipeSlotContent.parse("{\"tag\":\"test:choices\"}"), discovery, textures));
        final var window = new Stage();
        stage.set(window);
        window.setScene(new Scene(new HBox(slot.get()), 300, 100));
        window.show();
      });
      final var latest = new AtomicReference<>("");
      final long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(12);
      while (System.nanoTime() < deadline) {
        FxLayoutTestSupport.run(() -> latest.set(slot.get().getTooltip().getText()));
        if (latest.get().contains("Displayed item ID: test:c")) break;
        assertTrue(!latest.get().contains("Displayed item ID: test:b"), latest.get());
        Thread.sleep(50);
      }
      assertTrue(latest.get().contains("Displayed item ID: test:c"), latest.get());
      assertTrue(latest.get().contains("Accepted indexed members: 3"), latest.get());
      assertTrue(fake.requests.stream().anyMatch(request -> request.resourceId().equals("test:b")));
    } finally {
      FxLayoutTestSupport.run(() -> {
        if (stage.get() != null) stage.get().close();
      });
      InventoryPreviewProvider.shared().client(null);
    }
  }
}
