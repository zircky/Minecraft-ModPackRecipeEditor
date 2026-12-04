package dev.recipeeditor.ui.rendering;

import dev.recipeeditor.registry.DiscoveryConfidence;
import dev.recipeeditor.registry.RegistryEntry;
import javafx.scene.image.Image;
import javafx.scene.image.WritableImage;

final class InventoryPreviewFraming {
  private InventoryPreviewFraming() {}

  static boolean isGregTechCable(final RegistryEntry entry) {
    final String type = entry.metadata().get("runtimeClass");
    return entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME
        && entry.localizationKey().startsWith("tag_prefix.gtceu.cable_gt_")
        && ("com.gregtechceu.gtceu.api.item.MaterialPipeBlockItem".equals(type)
            || "com.gregtechceu.gtceu.common.block.CableBlock".equals(type));
  }

  static Image focusCable(final Image image) {
    final var pixels = image.getPixelReader();
    final int side = (int) image.getWidth();
    if (pixels == null || side != (int) image.getHeight()) return image;

    int left = side, right = -1, top = side, bottom = -1;
    for (int y = 0; y < side; y++) {
      for (int x = 0; x < side; x++) {
        if ((pixels.getArgb(x, y) >>> 24) == 0) continue;
        left = Math.min(left, x);
        top = Math.min(top, y);
        right = Math.max(right, x);
        bottom = Math.max(bottom, y);
      }
    }
    if (right < 0 || left == 0 || top == 0 || right == side - 1 || bottom == side - 1) return image;
    final int extent = Math.max(right - left + 1, bottom - top + 1);
    if (extent * 4 > side) return image;

    // Focus the affected cable family only. Preserve aspect ratio and cap magnification at 6x.
    final int span = Math.max((side + 5) / 6, (extent * 4 + 2) / 3);
    final int x = Math.clamp((left + right + 1 - span) / 2, 0, side - span);
    final int y = Math.clamp((top + bottom + 1 - span) / 2, 0, side - span);
    return new WritableImage(pixels, x, y, span, span);
  }
}
