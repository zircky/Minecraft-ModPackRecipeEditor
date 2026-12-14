package dev.recipeeditor.ui;

import com.google.gson.JsonElement;
import dev.recipeeditor.companionprotocol.RuntimeData;

import java.util.Optional;

final class GregTechConcreteRecipeWarning {
  private GregTechConcreteRecipeWarning() {}

  static Optional<String> describe(final RuntimeData.Recipe recipe) {
    final String id = recipe.id();
    final boolean extractor = id.startsWith("gtceu:extractor/extract_") && id.endsWith("_concrete");
    final boolean macerator = id.startsWith("gtceu:macerator/macerate_") && id.endsWith("_concrete");
    final boolean solidifier = id.equals("gtceu:fluid_solidifier/solidify_concrete_block");
    if (!extractor && !macerator && !solidifier) return Optional.empty();
    final JsonElement payload = recipe.property("codecPayload");
    if (payload == null) return Optional.empty();
    if (extractor && contains(payload, "tag", "c:storage_blocks/concrete")
        || macerator && contains(payload, "category", "gtceu:macerator_recycling")
            && contains(payload, "item", "gtceu:concrete_dust")) {
      return Optional.of("GregTech generates this concrete recycling ID from the selected concrete variant. "
          + "The ID can change between world sessions. Verify the target ID after the next reload.");
    }
    if (solidifier && contains(payload, "tag", "c:concrete") && contains(payload, "item", "gtceu:block_casting_mold")) {
      return Optional.of("GregTech generates this recipe. Its ID is stable across observed sessions, "
          + "but the concrete output variant can change. Verify the output after the next reload.");
    }
    return Optional.empty();
  }

  private static boolean contains(final JsonElement node, final String field, final String value) {
    if (node.isJsonObject()) {
      final var object = node.getAsJsonObject();
      final var element = object.get(field);
      return element != null && element.isJsonPrimitive() && element.getAsString().equals(value)
          || object.asMap().values().stream().anyMatch(child -> contains(child, field, value));
    }
    if (node.isJsonArray()) {
      for (final var child : node.getAsJsonArray()) if (contains(child, field, value)) return true;
    }
    return false;
  }
}
