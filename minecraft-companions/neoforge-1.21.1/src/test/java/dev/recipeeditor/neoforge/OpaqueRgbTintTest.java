package dev.recipeeditor.neoforge;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OpaqueRgbTintTest {
  @Test void retryScopeExcludesMachinesAndLookalikeNames() {
    assertTrue(OpaqueRgbTint.retryEmptyModel("painted_slab"));
    assertTrue(OpaqueRgbTint.retryEmptyModel("clear_glass_dm_pink"));
    assertTrue(OpaqueRgbTint.retryEmptyModel("fused_quartz_enp_lime"));
    assertFalse(OpaqueRgbTint.retryEmptyModel("vat"));
    assertFalse(OpaqueRgbTint.retryEmptyModel("clear_glassware"));
  }

  @Test void missingPaintIsNeutralButBlackGlassAndPartialAlphaKeepTheirColor() {
    var rgba = new Object[4];
    var target = (VertexConsumer) Proxy.newProxyInstance(getClass().getClassLoader(),
        new Class<?>[]{VertexConsumer.class}, (proxy, method, args) -> {
          assertEquals("setColor", method.getName());
          System.arraycopy(args, 0, rgba, 0, 4);
          return proxy;
        });
    var glass = new OpaqueRgbTint(target, false);
    glass.setColor(13, 29, 78, 0);
    assertArrayEquals(new Object[]{13, 29, 78, 255}, rgba);
    glass.setColor(0, 0, 0, 0);
    assertArrayEquals(new Object[]{0, 0, 0, 255}, rgba);
    var painted = new OpaqueRgbTint(target, true);
    painted.setColor(0, 0, 0, 0);
    assertArrayEquals(new Object[]{255, 255, 255, 255}, rgba);
    painted.setColor(4, 5, 6, 48);
    assertArrayEquals(new Object[]{4, 5, 6, 48}, rgba);
  }
}
