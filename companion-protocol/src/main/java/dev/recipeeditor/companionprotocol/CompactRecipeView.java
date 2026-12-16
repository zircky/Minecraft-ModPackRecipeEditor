package dev.recipeeditor.companionprotocol;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import java.util.ArrayList;

/** Lossless wire form. Repeated variant keys and implicit slot quantities stay out of the transfer. */
public final class CompactRecipeView {
  public static final String CAPABILITY = "recipe-view-compact-v1";
  public static final String OPTION = "compactViewer";

  private CompactRecipeView() {}

  public static JsonArray encode(final RecipeViewSlots view) {
    final var row = new JsonArray(4);
    row.add(view.source().name());
    row.add(view.categoryId());
    row.add(view.recipeId());
    final var slots = new JsonArray(view.slots().size());
    for (final var slot : view.slots()) {
      final var encoded = new JsonArray(5);
      encoded.add(slot.role().name());
      encoded.add(slot.kind().name());
      encoded.add(slot.amount());
      final var variants = new JsonArray(slot.variants().size());
      for (final var variant : slot.variants()) {
        if (!variant.components() && slot.amount() == variant.amount()) {
          variants.add(variant.id());
        } else {
          final var explicit = new JsonArray(3);
          explicit.add(variant.id());
          explicit.add(variant.amount());
          explicit.add(variant.components());
          variants.add(explicit);
        }
      }
      encoded.add(variants);
      if (slot.hasTruncatedVariants()) encoded.add(true);
      slots.add(encoded);
    }
    row.add(slots);
    return row;
  }

  public static RecipeViewSlots decode(final JsonArray row) {
    if (row.size() != 4) throw new IllegalArgumentException("Invalid compact viewer row");
    final var slots = row.get(3).getAsJsonArray();
    if (slots.size() > RecipeViewSlots.MAX_SLOTS) throw new IllegalArgumentException("Compact viewer slot limit");
    final var decoded = new ArrayList<RecipeViewSlots.Slot>(slots.size());
    for (final var entry : slots) {
      final var slot = entry.getAsJsonArray();
      if (slot.size() < 4 || slot.size() > 5) throw new IllegalArgumentException("Invalid compact viewer slot");
      final long amount = number(slot.get(2));
      final var variants = slot.get(3).getAsJsonArray();
      if (variants.size() > RecipeViewSlots.MAX_VARIANTS) throw new IllegalArgumentException("Compact viewer variant limit");
      final var options = new ArrayList<RecipeViewSlots.Variant>(variants.size());
      for (final var value : variants) {
        if (value.isJsonArray()) {
          final var variant = value.getAsJsonArray();
          if (variant.size() != 3) throw new IllegalArgumentException("Invalid compact viewer variant");
          options.add(new RecipeViewSlots.Variant(string(variant.get(0)), number(variant.get(1)), flag(variant.get(2))));
        } else {
          options.add(new RecipeViewSlots.Variant(string(value), amount, false));
        }
      }
      decoded.add(new RecipeViewSlots.Slot(RecipeViewSlots.Role.valueOf(string(slot.get(0))),
          RecipeViewSlots.Kind.valueOf(string(slot.get(1))), amount, options, slot.size() == 5 && flag(slot.get(4))));
    }
    return new RecipeViewSlots(RecipeViewSlots.Source.valueOf(string(row.get(0))), string(row.get(1)), string(row.get(2)), decoded);
  }

  private static String string(final JsonElement value) {
    if (!value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Expected compact viewer string");
    return value.getAsString();
  }

  private static long number(final JsonElement value) {
    if (!value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Expected compact viewer amount");
    return value.getAsBigDecimal().longValueExact();
  }

  private static boolean flag(final JsonElement value) {
    if (!value.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("Expected compact viewer flag");
    return value.getAsBoolean();
  }
}
