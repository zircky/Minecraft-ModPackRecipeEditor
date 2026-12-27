package dev.recipeeditor.integrations.gregtech;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.companionprotocol.RuntimeData;

/**
 * Explicit new-ID copy of serializable loaded state, never an original-source reconstruction.
 */
public final class GregTechRuntimeDraft {
  public String copyObserved753(final RuntimeData.Recipe recipe) {
    return copyObserved(recipe, true);
  }

  public String copyObserved(final RuntimeData.Recipe recipe, boolean trustedLegacySummary) {
    final var state = recipe.properties();
    if (!recipe.adapter().equals("gtceu-runtime-codec")
        || !recipe.serializer().equals("gtceu:machine") || state.has("runtimeVariants") || state.has("partialCodecPayload")
        || !state.has("gtExtraction") || !state.get("gtExtraction").isJsonObject()
        || !state.getAsJsonObject("gtExtraction").has("status")
        || !"COMPLETE".equals(state.getAsJsonObject("gtExtraction").get("status").getAsString())
        || !state.has("codecPayload") || !state.get("codecPayload").isJsonObject())
      throw new IllegalArgumentException("Complete unambiguous GTCEu machine codec evidence is required");
    final var codec = state.getAsJsonObject("codecPayload");
    if (!codec.has("type") || !codec.get("type").getAsString().equals(recipe.type()))
      throw new IllegalArgumentException("GT recipe type does not match the codec payload");
    if (!trustedLegacySummary) {
      // Earlier snapshots may only have a top-level status. For a new ABI require independent role counts.
      var stats = state.getAsJsonObject("gtExtraction");
      for (String role : java.util.List.of("inputs", "outputs", "tickInputs", "tickOutputs")) {
        if (!new com.google.gson.JsonPrimitive("COMPLETE").equals(stats.get(role + "Status"))
            || !stats.has(role) || !stats.get(role).isJsonObject())
          throw new IllegalArgumentException("Missing GT runtime probe for " + role);
        var counts = stats.getAsJsonObject(role);
        var slots = codec.has(role) ? codec.getAsJsonObject(role) : new com.google.gson.JsonObject();
        for (var entry : counts.entrySet()) {
          String key = slots.has(entry.getKey()) ? entry.getKey() : entry.getKey().replaceFirst("^gtceu:", "");
          int expected = entry.getValue().getAsInt();
          if ((slots.has(key) ? slots.getAsJsonArray(key).size() : 0) != expected)
            throw new IllegalArgumentException("GT runtime slot count mismatch in " + role);
        }
        for (String name : slots.keySet())
          if (!counts.has(name) && !counts.has("gtceu:" + name))
            throw new IllegalArgumentException("Unobserved GT capability " + name);
      }
    }
    return codec.toString();
  }

  public String copy(final RuntimeData.Recipe recipe) {
    new GregTechRecipeMapper().map(recipe);
    final var root = (ObjectNode) new GregTechRecipeMapper().object(recipe.properties().toString()).deepCopy();
    if (root.has("runtimeVariants"))
      throw new IllegalArgumentException("Ambiguous runtime variants: choose an unambiguous source");
    for (final String key : java.util.List.of("sourceJsonAvailable", "recipeCategory", "inputEUt", "outputEUt"))
      root.remove(key);
    for (final String role : java.util.List.of("inputs", "outputs", "tickInputs", "tickOutputs"))
      root.path(role).forEach(values -> values.forEach(value -> {
        if (value instanceof ObjectNode content) content.remove("nonConsumableInput");
      }));
    return root.toPrettyString();
  }
}
