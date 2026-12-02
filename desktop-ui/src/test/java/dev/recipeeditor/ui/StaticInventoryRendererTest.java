package dev.recipeeditor.ui;

import dev.recipeeditor.registry.rendering.BlockGeometryModel.Vector;
import dev.recipeeditor.registry.rendering.GuiDisplayTransform;
import dev.recipeeditor.registry.rendering.InventoryItemModel;
import dev.recipeeditor.ui.rendering.StaticInventoryRenderer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
final class StaticInventoryRendererTest {
  @Test
  void generatedVanillaSignSpriteKeepsAlphaWithoutScene3D() throws Exception {
    final var id = dev.recipeeditor.core.ResourceLocation.parse("minecraft:bamboo_sign");
    final var source = new dev.recipeeditor.registry.ResourceSource(dev.recipeeditor.registry.SourceType.VANILLA_ASSET, List.of(),
        java.nio.file.Path.of("client.jar"), "assets/minecraft/textures/item/bamboo_sign.png", "fixture");
    final var layers = new dev.recipeeditor.registry.ResourceVisual(dev.recipeeditor.registry.ResourceVisual.Status.READY,
        List.of(new dev.recipeeditor.registry.ResourceVisual.Layer(source, null)), "generated");
    final var model = new InventoryItemModel(id, InventoryItemModel.Kind.GENERATED_2D, null, layers, GuiDisplayTransform.identity(), "front", List.of());
    final var sprite = new java.awt.image.BufferedImage(2, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB);
    sprite.setRGB(0, 0, 0x80abcd12);
    final var encoded = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(sprite, "PNG", encoded);
    final var icon = new StaticInventoryRenderer().render(model, Map.of(source, encoded.toByteArray()), 64).get(5, TimeUnit.SECONDS);
    assertEquals(0x80abcd12, icon.argb()[16 * 64]);
    assertEquals(0, icon.argb()[16 * 64 + 32]);
    assertEquals(0, icon.argb()[0]);
  }

  @Test
  void guiScaleChangesActualIconFootprintAndOutputKeepsTransparentBackground() throws Exception {
    FxLayoutTestSupport.run(() -> javafx.application.Platform.setImplicitExit(false));
    final var geometry = BlockRenderFixtures.cube(16, 0, null);
    final var textures = BlockRenderFixtures.textures(geometry);
    final var renderer = new StaticInventoryRenderer();
    final var a = new InventoryItemModel(geometry.id(), InventoryItemModel.Kind.GEOMETRY, geometry, null, new GuiDisplayTransform(new Vector(30, 225, 0), new Vector(0, 0, 0), new Vector(.625, .625, .625), new Vector(0, 0, 0)), "side", List.of());
    final var b = new InventoryItemModel(geometry.id(), InventoryItemModel.Kind.GEOMETRY, geometry, null, new GuiDisplayTransform(new Vector(30, 225, 0), new Vector(0, 0, 0), new Vector(.3, .3, .3), new Vector(0, 0, 0)), "side", List.of());
    final var first = renderer.render(a, textures, 64).get(5, TimeUnit.SECONDS);
    final var second = renderer.render(b, textures, 64).get(5, TimeUnit.SECONDS);
    assertEquals(0, first.argb()[0] >>> 24);
    assertTrue(area(first) > area(second) * 2, "Model GUI scale must be used instead of automatic fit-to-view");
    assertTrue(area(second) > 0);
  }

  private long area(final StaticInventoryRenderer.Pixels image) {
    return java.util.Arrays.stream(image.argb()).filter(pixel -> (pixel >>> 24) > 0).count();
  }
}
