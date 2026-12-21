package dev.recipeeditor.ui;

import com.google.gson.*;

import java.util.List;
import java.util.Set;

/** Compare an original resource with a codec observation. Never mutate either input. */
final class RecipeSourceComparison {
  private static final List<String> CONDITIONS = List.of("neoforge:conditions", "forge:conditions");

  private RecipeSourceComparison() {}

  static String missingMod(String raw, Set<String> installed) {
    if (installed.isEmpty() || !raw.contains("mod_loaded")) return "";
    try {
      if (JsonParser.parseString(raw) instanceof JsonObject recipe) {
        for (var key : CONDITIONS) {
          if (!(recipe.get(key) instanceof JsonArray conditions)) continue;
          for (var value : conditions) {
            if (value instanceof JsonObject condition && condition.get("modid") instanceof JsonPrimitive mod
                && mod.isString() && !mod.getAsString().isBlank() && !installed.contains(mod.getAsString())
                && (named(condition, "type", "neoforge:mod_loaded") || named(condition, "type", "forge:mod_loaded")))
              return mod.getAsString();
          }
        }
      }
    } catch (JsonParseException ignored) {
      // Invalid JSON is reported separately by the browser.
    }
    return "";
  }

  static String difference(String raw, JsonElement codec) {
    if (!(codec instanceof JsonObject observed)) return "Missing serializer JSON.";
    try {
      if (!(JsonParser.parseString(raw) instanceof JsonObject source)) return "Invalid source object.";
      for (var key : CONDITIONS)
        if (!observed.has(key) && source.get(key) instanceof JsonArray) source.remove(key);
      if (source.get("type") instanceof JsonPrimitive type && type.equals(observed.get("type"))) {
        switch (type.getAsString()) {
          case "create:sequenced_assembly" -> expandFirstStep(source, observed);
          case "create:crushing", "create:milling", "create:mixing" -> expandCompounds(source, observed);
          case "mekanism:mek_data" -> {
            if (!source.has("category") && named(observed, "category", "misc")) source.addProperty("category", "misc");
            defaultCount(source, observed, "result");
          }
          case "mekanism:enriching" -> defaultCount(source, observed, "output");
          case "apothic_enchanting:infusion" -> {
            if (source.get("requirements") instanceof JsonObject stats
                && observed.get("requirements") instanceof JsonObject values)
              for (var name : List.of("arcana", "quanta", "eterna"))
                if (!values.has(name) && number(stats.get(name), 0)) stats.remove(name);
          }
        }
      }
      return first(source, observed, "");
    } catch (JsonParseException | NumberFormatException invalid) {
      return "Invalid source JSON or number.";
    }
  }

  private static boolean named(JsonObject object, String key, String value) {
    return new JsonPrimitive(value).equals(object.get(key));
  }

  private static boolean number(JsonElement value, int expected) {
    return value instanceof JsonPrimitive n && n.isNumber() && n.getAsBigDecimal().compareTo(java.math.BigDecimal.valueOf(expected)) == 0;
  }

  private static void defaultCount(JsonObject source, JsonObject observed, String key) {
    if (source.get(key) instanceof JsonObject stack && stack.has("id") && !stack.has("count")
        && observed.get(key) instanceof JsonObject result && number(result.get("count"), 1)) stack.addProperty("count", 1);
  }

  private static void expandCompounds(JsonObject source, JsonObject observed) {
    if (!(source.get("ingredients") instanceof JsonArray inputs)
        || !(observed.get("ingredients") instanceof JsonArray actual) || inputs.size() != actual.size()) return;
    for (int i = 0; i < inputs.size(); i++) {
      if (inputs.get(i) instanceof JsonObject wrapper && wrapper.size() == 2 && named(wrapper, "type", "neoforge:compound")
          && wrapper.get("ingredients") instanceof JsonArray choices && !choices.isEmpty()
          && actual.get(i) instanceof JsonArray) inputs.set(i, choices);
    }
  }

  private static JsonArray firstInputs(JsonObject recipe) {
    return recipe.get("sequence") instanceof JsonArray steps && !steps.isEmpty()
        && steps.get(0) instanceof JsonObject step && step.get("ingredients") instanceof JsonArray inputs
        && !inputs.isEmpty() ? inputs : null;
  }

  // Create SequencedRecipe.initFromSequencedAssembly adds the initial input only to step zero.
  private static void expandFirstStep(JsonObject source, JsonObject observed) {
    var inputs = firstInputs(source);
    var actual = firstInputs(observed);
    if (inputs != null && actual != null && actual.get(0) instanceof JsonArray
        && inputs.get(0) instanceof JsonObject transit && transit.size() == 1 && transit.has("item")
        && source.get("transitional_item") instanceof JsonObject stack && transit.get("item").equals(stack.get("id"))
        && source.get("ingredient") instanceof JsonObject input) {
      var alternatives = new JsonArray();
      alternatives.add(transit);
      alternatives.add(input);
      inputs.set(0, alternatives);
    }
  }

  private static String first(JsonElement a, JsonElement b, String path) {
    if (a instanceof JsonObject left && b instanceof JsonObject right) {
      for (var key : left.keySet()) {
        var diff = first(left.get(key), right.get(key), path + "/" + key);
        if (!diff.isEmpty()) return diff;
      }
      for (var key : right.keySet())
        if (!left.has(key)) return first(null, right.get(key), path + "/" + key);
      return "";
    }
    if (a instanceof JsonArray left && b instanceof JsonArray right) {
      for (int i = 0; i < Math.max(left.size(), right.size()); i++) {
        var diff = first(i < left.size() ? left.get(i) : null, i < right.size() ? right.get(i) : null, path + "/" + i);
        if (!diff.isEmpty()) return diff;
      }
      return "";
    }
    if (a instanceof JsonPrimitive x && x.isNumber() && b instanceof JsonPrimitive y && y.isNumber()) {
      if (x.getAsBigDecimal().compareTo(y.getAsBigDecimal()) == 0) return "";
    } else if (java.util.Objects.equals(a, b)) return "";
    return path + " — JAR: " + describe(a) + " • Game: " + describe(b);
  }

  private static String describe(JsonElement value) {
    if (value == null) return "(missing)";
    var text = value.toString();
    return text.length() <= 180 ? text : text.substring(0, 177) + "...";
  }
}
