package dev.recipeeditor.integrations.gregtech;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Optional;

/** The uniform subset of the GT8 int-provider ingredient codec. */
public record GregTechAmountRange(int minimum, int maximum) {
  public GregTechAmountRange {
    if (minimum < 1 || maximum < minimum) throw new IllegalArgumentException("Expected 1 ≤ minimum ≤ maximum");
  }

  public static Optional<GregTechAmountRange> inspect(final JsonNode ingredient) {
    final var provider = ingredient.path("count_provider");
    final var min = provider.path("min_inclusive");
    final var max = provider.path("max_inclusive");
    if (!ingredient.path("type").asText().equals("gtceu:int_provider")
        || !provider.path("type").asText().equals("minecraft:uniform") || provider.size() != 3
        || !min.isIntegralNumber() || !min.canConvertToInt() || !max.isIntegralNumber() || !max.canConvertToInt()
        || min.intValue() < 1 || max.intValue() < min.intValue()
        || ingredient.size() != (ingredient.has("sampled_count") ? 4 : 3)
        || ingredient.path("sampled_count").asInt(-1) != -1) return Optional.empty();
    return Optional.of(new GregTechAmountRange(min.intValue(), max.intValue()));
  }

  ObjectNode encode(final ObjectNode reference) {
    final var ingredient = reference.objectNode().put("type", "gtceu:int_provider");
    ingredient.set("inner", reference);
    ingredient.putObject("count_provider").put("type", "minecraft:uniform")
        .put("min_inclusive", minimum).put("max_inclusive", maximum);
    return ingredient;
  }
}
