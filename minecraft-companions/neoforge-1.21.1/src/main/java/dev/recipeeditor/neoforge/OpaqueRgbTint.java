package dev.recipeeditor.neoforge;

import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * Some models supply 24-bit RGB vertex tints. NeoForge reads the
 * absent alpha byte as zero. Correct the vertex color before texture sampling.
 */
final class OpaqueRgbTint implements VertexConsumer {
  private final VertexConsumer delegate;

  private final boolean neutralPaint;

  static boolean retryEmptyModel(String path) {
    return path.equals("clear_glass") || path.startsWith("clear_glass_")
        || path.equals("fused_quartz") || path.startsWith("fused_quartz_") || path.startsWith("painted_");
  }

  OpaqueRgbTint(final VertexConsumer delegate, final boolean neutralPaint) {
    this.neutralPaint = neutralPaint;
    this.delegate = delegate;
  }

  @Override
  public VertexConsumer addVertex(final float x, final float y, final float z) {
    delegate.addVertex(x, y, z);
    return this;
  }

  @Override
  public VertexConsumer setColor(final int red, final int green, final int blue, final int alpha) {
    // Zero is the absent paint sentinel. White leaves the reference texture untinted.
    if (neutralPaint && (red | green | blue | alpha) == 0) delegate.setColor(255, 255, 255, 255);
    else delegate.setColor(red, green, blue, alpha == 0 ? 255 : alpha);
    return this;
  }

  @Override
  public VertexConsumer setUv(final float u, final float v) {
    delegate.setUv(u, v);
    return this;
  }

  @Override
  public VertexConsumer setUv1(final int u, final int v) {
    delegate.setUv1(u, v);
    return this;
  }

  @Override
  public VertexConsumer setUv2(final int u, final int v) {
    delegate.setUv2(u, v);
    return this;
  }

  @Override
  public VertexConsumer setNormal(final float x, final float y, final float z) {
    delegate.setNormal(x, y, z);
    return this;
  }
}
