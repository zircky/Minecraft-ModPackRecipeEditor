package dev.recipeeditor.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.RuntimeData;

import java.util.List;
import java.util.Set;
import java.util.TreeMap;

final class RecipeViewerCoverage {
  record Row(String type, int emi, int jei, int both, int missing) {
    int either() { return emi + jei - both; }

    String sources() {
      return emi > 0 ? jei > 0 ? "EMI + JEI" : "EMI" : jei > 0 ? "JEI" : "None";
    }

    String guidance(final Set<String> installed) {
      if (missing == 0) return "";
      if (emi > 0 && jei == 0) return suggestion("jei", installed);
      if (jei > 0 && emi == 0) return suggestion("emi", installed);
      if (emi > 0) return "Both tried. Some recipes have no linked slots.";
      if (installed.contains("emi")) return suggestion("emi", installed) + " Coverage unknown.";
      if (installed.contains("jei")) return suggestion("jei", installed) + " Coverage unknown.";
      return "Try EMI or JEI. Coverage unknown.";
    }

    private static String suggestion(final String viewer, final Set<String> installed) {
      final String name = viewer.toUpperCase(java.util.Locale.ROOT);
      return installed.contains(viewer) ? "Collect with " + name + "." : "Try enabling " + name + " in the launcher.";
    }
  }

  static String summarize(final List<Row> rows, final int recipes) {
    return String.join("\n",
        line("With EMI alone", rows, recipes, Row::emi),
        line("With JEI alone", rows, recipes, Row::jei),
        line("Accumulated EMI or JEI", rows, recipes, Row::either));
  }

  private static String line(final String label, final List<Row> rows, final int recipes,
                             final java.util.function.ToIntFunction<Row> count) {
    final int linked = rows.stream().mapToInt(count).sum();
    final long types = rows.stream().filter(row -> count.applyAsInt(row) > 0).count();
    final double percent = recipes == 0 ? 0 : 100.0 * linked / recipes;
    return String.format(java.util.Locale.ROOT, "%s · %,d / %,d recipes (%.1f%%) · %,d / %,d types · %,d without slots",
        label, linked, recipes, percent, types, rows.size(), recipes - linked);
  }

  static List<Row> count(final RuntimeData.Snapshot data) {
    final var byType = new TreeMap<String, int[]>();
    for (final var recipe : data.recipes()) {
      final var counts = byType.computeIfAbsent(recipe.type(), ignored -> new int[4]);
      boolean hasEmi = false;
      boolean hasJei = false;
      if (recipe.hasProperty(RecipeViewSlots.CAPABILITY)
          && recipe.property(RecipeViewSlots.CAPABILITY) instanceof JsonArray rows) {
        for (final var item : rows) {
          if (!(item instanceof JsonObject row) || !new JsonPrimitive(recipe.id()).equals(row.get("recipeId"))
              || !(row.get("slots") instanceof JsonArray slots) || slots.isEmpty()) continue;
          hasEmi |= new JsonPrimitive("emi").equals(row.get("source"));
          hasJei |= new JsonPrimitive("jei").equals(row.get("source"));
        }
      }
      if (hasEmi) counts[0]++;
      if (hasJei) counts[1]++;
      if (hasEmi && hasJei) counts[2]++;
      if (!hasEmi && !hasJei) counts[3]++;
    }
    return byType.entrySet().stream().map(entry -> {
      final var n = entry.getValue();
      return new Row(entry.getKey(), n[0], n[1], n[2], n[3]);
    }).toList();
  }
}
