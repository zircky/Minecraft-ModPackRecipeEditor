package dev.recipeeditor.ui.rendering;

import dev.recipeeditor.registry.DiscoveryConfidence;
import dev.recipeeditor.registry.RegistryEntry;
import dev.recipeeditor.registry.ResourceKind;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

final class OpaqueItemPreview {
  private OpaqueItemPreview() {}

  static boolean isCable(final RegistryEntry entry) {
    final String type = entry.metadata().get("runtimeClass");
    return entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME
        && entry.localizationKey().startsWith("tag_prefix.gtceu.cable_gt_")
        && ("com.gregtechceu.gtceu.api.item.MaterialPipeBlockItem".equals(type)
            || "com.gregtechceu.gtceu.common.block.CableBlock".equals(type));
  }

  static boolean requiresOpaqueCoverage(final RegistryEntry entry) {
    if (isCable(entry)) return true;
    if (entry.kind() != ResourceKind.ITEM || entry.confidence() != DiscoveryConfidence.CONFIRMED_BY_RUNTIME
        || !entry.id().namespace().equals("gtceu")) return false;
    final String type = entry.metadata().get("runtimeClass");
    return entry.id().path().endsWith("_crate") && "com.gregtechceu.gtceu.api.item.MetaMachineItem".equals(type)
        || entry.id().path().endsWith("_drum") && "com.gregtechceu.gtceu.common.item.DrumMachineItem".equals(type);
  }

  static byte[] recoverCableRgb(final byte[] png) {
    try {
      final var image = ImageIO.read(new ByteArrayInputStream(png));
      if (image == null || image.getWidth() > 128 || image.getHeight() > 128) return png;
      boolean recovered = false;
      for (int y = 0; y < image.getHeight(); y++) {
        for (int x = 0; x < image.getWidth(); x++) {
          final int pixel = image.getRGB(x, y);
          if ((pixel >>> 24) != 0 || (pixel & 0xffffff) == 0) continue;
          image.setRGB(x, y, pixel | 0xff000000);
          recovered = true;
        }
      }
      if (!recovered) return png;
      final var output = new ByteArrayOutputStream();
      return ImageIO.write(image, "PNG", output) ? output.toByteArray() : png;
    } catch (IOException failure) {
      return png;
    }
  }
}
