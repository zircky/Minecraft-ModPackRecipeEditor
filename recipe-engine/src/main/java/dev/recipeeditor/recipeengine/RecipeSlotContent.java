package dev.recipeeditor.recipeengine;

import dev.recipeeditor.core.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Canonical slot value; chemical references are deliberately distinct from fluids.
 */
public record RecipeSlotContent(Kind kind, ResourceLocation id, long amount, List<RecipeSlotContent> alternatives,
                                RecipeSlotState state, String nbt, String components) {
  private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

  public enum Kind {EMPTY, ITEM, BLOCK, FLUID, CHEMICAL, TAG, ALTERNATIVES, DIFFERENCE, INTERSECTION, UNKNOWN}

  public RecipeSlotContent(final Kind kind, final ResourceLocation id, final long amount, final List<RecipeSlotContent> alternatives, final RecipeSlotState state) {
    this(kind, id, amount, alternatives, state, "");
  }

  public RecipeSlotContent(final Kind kind, final ResourceLocation id, final long amount, final List<RecipeSlotContent> alternatives, final RecipeSlotState state, final String nbt) {
    this(kind, id, amount, alternatives, state, nbt, "");
  }

  public RecipeSlotContent {
    alternatives = List.copyOf(alternatives);
    Objects.requireNonNull(nbt);
    Objects.requireNonNull(components);
    if (nbt.length() > 8192 || components.length() > 8192) throw new IllegalArgumentException("Item variant limit");
  }

  public static RecipeSlotContent parse(final String json) {
    if (json.isBlank()) return new RecipeSlotContent(Kind.EMPTY, null, 0, List.of(), RecipeSlotState.EMPTY);
    try {
      return read(JSON.readTree(json), 0);
    } catch (Exception error) {
      return new RecipeSlotContent(Kind.UNKNOWN, null, 0, List.of(), RecipeSlotState.INVALID);
    }
  }

  public static RecipeSlotContent parseResult(final String json) {
    if (json.isBlank()) return parse(json);
    try {
      final var node = JSON.readTree(json);
      if (node.isObject() && node.path("id").isTextual() && !node.has("item")) {
        final long count = node.path("count").asLong(1);
        if (count < 1) throw new IllegalArgumentException("Positive amount required");
        return new RecipeSlotContent(Kind.ITEM, ResourceLocation.parse(node.path("id").asText()),
            count, List.of(), RecipeSlotState.FILLED, nbt(node), components(node));
      }
      return read(node, 0);
    } catch (Exception invalid) {
      return new RecipeSlotContent(Kind.UNKNOWN, null, 0, List.of(), RecipeSlotState.INVALID);
    }
  }

  private static String components(final com.fasterxml.jackson.databind.JsonNode node) {
    final var value = node.path("components");
    return value.isObject() && !value.isEmpty() ? value.toString() : "";
  }

  private static String nbt(final com.fasterxml.jackson.databind.JsonNode node) {
    final var variant = node.has("nbt") ? node.get("nbt") : node.get("nbtSnbt");
    return variant == null ? "" : variant.isTextual() ? variant.textValue() : variant.toString();
  }

  private static RecipeSlotContent read(final com.fasterxml.jackson.databind.JsonNode node, final int depth) {
    if (depth > 16) throw new IllegalArgumentException("Ingredient depth limit");
    if (node.isArray()) {
      final var choices = new ArrayList<RecipeSlotContent>();
      for (final var child : node) choices.add(read(child, depth + 1));
      return new RecipeSlotContent(Kind.ALTERNATIVES, null, 1, choices, choices.isEmpty() ? RecipeSlotState.INVALID : RecipeSlotState.FILLED);
    }
    final long amount = node.path("count").asLong(node.path("amount").asLong(1));
    if (amount < 1) throw new IllegalArgumentException("Positive amount required");
    if (node.path("type").asText().equals("neoforge:difference")) {
      final var base = read(node.path("base"), depth + 1);
      final var subtracted = read(node.path("subtracted"), depth + 1);
      return new RecipeSlotContent(Kind.DIFFERENCE, null, amount, List.of(base, subtracted), RecipeSlotState.FILLED);
    }
    if (node.path("type").asText().equals("neoforge:intersection") && node.path("children").isArray()) {
      final var children = new ArrayList<RecipeSlotContent>();
      for (final var child : node.path("children")) children.add(read(child, depth + 1));
      return new RecipeSlotContent(Kind.INTERSECTION, null, amount, children,
          children.size() < 2 ? RecipeSlotState.INVALID : RecipeSlotState.FILLED);
    }
    if (node.path("type").asText().equals("neoforge:compound") && node.path("children").isArray()) {
      final var children = new ArrayList<RecipeSlotContent>();
      for (final var child : node.path("children")) children.add(read(child, depth + 1));
      return new RecipeSlotContent(Kind.ALTERNATIVES, null, amount, children,
          children.isEmpty() ? RecipeSlotState.INVALID : RecipeSlotState.FILLED);
    }
    if (node.path("type").asText().equals("neoforge:components") && node.path("items").isTextual()) {
      final String items = node.path("items").textValue();
      if (node.path("components").isObject()) {
        final boolean tag = items.startsWith("#");
        return new RecipeSlotContent(tag ? Kind.TAG : Kind.ITEM, ResourceLocation.parse(tag ? items.substring(1) : items),
            amount, List.of(), RecipeSlotState.FILLED, "", components(node));
      }
    }
    if (node.isTextual())
      return new RecipeSlotContent(Kind.ITEM, ResourceLocation.parse(node.asText()), amount, List.of(), RecipeSlotState.FILLED);
    for (final var kind : List.of(Kind.ITEM, Kind.BLOCK, Kind.FLUID, Kind.CHEMICAL, Kind.TAG)) {
      final String key = kind.name().toLowerCase(Locale.ROOT);
      if (node.path(key).isTextual()) {
        return new RecipeSlotContent(kind, ResourceLocation.parse(node.path(key).asText()), amount, List.of(), RecipeSlotState.FILLED,
            nbt(node), components(node));
      }
    }
    return new RecipeSlotContent(Kind.UNKNOWN, null, amount, List.of(), RecipeSlotState.UNKNOWN);
  }
}
