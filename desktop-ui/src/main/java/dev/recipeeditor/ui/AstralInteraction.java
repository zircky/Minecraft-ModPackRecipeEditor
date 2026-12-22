package dev.recipeeditor.ui;

import com.google.gson.*;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeIndex;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** JEI sharesReactants tests the first stacks against both orientations of each sized recipe. */
record AstralInteraction(long otherWeight, boolean known) {
  static AstralInteraction of(ResourceLocation id, JsonObject recipe, RecipeIndex index) {
    long others = 0;
    if (index == null) return new AstralInteraction(0, false);
    boolean found = false;
    for (var candidate : index.findRecipesByType(ResourceLocation.parse("astralsorcery:liquid_interaction"))) {
      if (candidate.id().equals(id)) {
        found = true;
        continue;
      }
      try {
        var peer = JsonParser.parseString(candidate.rawJson()).getAsJsonObject();
        if (matches(recipe, peer)) others = Math.addExact(others, peer.get("weight").getAsInt());
      } catch (RuntimeException unresolved) {
        return new AstralInteraction(0, false);
      }
    }
    return new AstralInteraction(others, found);
  }

  static boolean matches(JsonObject current, JsonObject candidate) {
    var a = current.getAsJsonObject("reactant_a");
    var b = current.getAsJsonObject("reactant_b");
    var x = candidate.getAsJsonObject("reactant_a");
    var y = candidate.getAsJsonObject("reactant_b");
    return accepts(a, x) && accepts(b, y) || accepts(a, y) && accepts(b, x);
  }

  private static boolean accepts(JsonObject stack, JsonObject requirement) {
    var a = stack.getAsJsonObject("ingredient");
    var b = requirement.getAsJsonObject("ingredient");
    if (a.size() != 1 || b.size() != 1 || !a.has("fluid") || !b.has("fluid"))
      throw new IllegalArgumentException("Unresolved fluid predicate");
    return a.equals(b) && stack.get("amount").getAsLong() >= requirement.get("amount").getAsLong();
  }

  String percentage(int weight) {
    if (!known || weight <= 0) return "—";
    return BigDecimal.valueOf(weight).movePointRight(2)
        .divide(BigDecimal.valueOf(otherWeight + weight), 2, RoundingMode.HALF_UP).toPlainString() + "%";
  }

  // The on-disk weight is an integer. Never silently round an unrepresentable probability.
  int weight(String text, int previous) {
    var percent = new SlotChance(List.of(), BigDecimal.ZERO, "percent").encode(text);
    if (!known || percent.signum() <= 0 || percent.compareTo(BigDecimal.valueOf(100)) >= 0)
      throw new IllegalArgumentException("Edit the positive weight instead");
    int value = percent.multiply(BigDecimal.valueOf(otherWeight))
        .divide(BigDecimal.valueOf(100).subtract(percent), 0, RoundingMode.HALF_UP).intValueExact();
    var requested = percent.setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
    if (requested.equals(percentage(previous))) return previous;
    if (value <= 0 || !requested.equals(percentage(value)))
      throw new IllegalArgumentException("No integer weight gives that chance. Edit the weight instead.");
    return value;
  }
}
