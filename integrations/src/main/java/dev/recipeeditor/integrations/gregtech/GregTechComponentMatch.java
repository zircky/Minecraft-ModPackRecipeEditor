package dev.recipeeditor.integrations.gregtech;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** A single item/fluid holder with a GT8 data-component predicate. */
public record GregTechComponentMatch(String json, boolean strict) {
  public GregTechComponentMatch {
    new GregTechRecipeMapper().object(json);
  }

  public static boolean editable(final JsonNode ingredient, final String capability) {
    final var holders = ingredient.path(capability + "s");
    final boolean oneHolder = holders.isTextual()
        || holders.isArray() && holders.size() == 1 && holders.path(0).isTextual();
    return "gtceu:components".equals(ingredient.path("type").asText())
        && oneHolder && ingredient.path("components").isObject()
        && ingredient.size() == (ingredient.has("strict") ? 4 : 3)
        && (!ingredient.has("strict") || ingredient.path("strict").isBoolean());
  }

  ObjectNode encode(final ObjectNode reference, final String capability, final JsonNode previous) {
    final var ingredient = reference.objectNode().put("type", "gtceu:components");
    final String field = capability + "s";
    if (reference.has("tag")) ingredient.put(field, "#" + reference.path("tag").asText());
    else {
      final String id = reference.path(capability).asText();
      if (previous.path(field).isTextual() && previous.path(field).asText().equals(id)) ingredient.put(field, id);
      else ingredient.putArray(field).add(id);
    }
    ingredient.set("components", new GregTechRecipeMapper().object(json));
    if (strict || previous.has("strict")) ingredient.put("strict", strict);
    return ingredient;
  }
}
