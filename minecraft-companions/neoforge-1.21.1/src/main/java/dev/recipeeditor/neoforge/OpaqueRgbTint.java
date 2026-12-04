package dev.recipeeditor.neoforge;

import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * GTCEu supplies 24-bit RGB tints for these opaque models. NeoForge reads the
 * absent alpha byte as zero. Correct the vertex color before texture sampling.
 */
final class OpaqueRgbTint implements VertexConsumer {
  private final VertexConsumer delegate;

  OpaqueRgbTint(final VertexConsumer delegate) {
    this.delegate = delegate;
  }

  @Override
  public VertexConsumer addVertex(final float x, final float y, final float z) {
    delegate.addVertex(x, y, z);
    return this;
  }

  @Override
  public VertexConsumer setColor(final int red, final int green, final int blue, final int alpha) {
    delegate.setColor(red, green, blue, alpha == 0 ? 255 : alpha);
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
