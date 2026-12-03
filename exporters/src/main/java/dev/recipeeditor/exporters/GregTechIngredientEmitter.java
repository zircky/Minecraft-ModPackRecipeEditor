package dev.recipeeditor.exporters;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.integrations.gregtech.GregTechCircuit;

import java.util.List;
import java.util.Set;

import static dev.recipeeditor.exporters.GregTechBuilder.*;

/** Converts the pinned GTCEu codec's content entries to GTRecipeJS operations. */
final class GregTechIngredientEmitter {
  private static final long MAX_SAFE_JS_INTEGER = 9_007_199_254_740_991L;
  private static final int FULL_CHANCE = 10_000;
  private static final Set<String> CAPABILITIES = Set.of("item", "fluid", "eu", "cwu");
  private final GregTechBuilder builder;

  GregTechIngredientEmitter(final GregTechBuilder builder) {
    this.builder = builder;
  }

  boolean emit(final JsonNode contents, final String role, final boolean input, final boolean tick) {
    if (contents.isMissingNode()) return false;
    fields(contents, CAPABILITIES, role);
    boolean perTick = false;
    boolean emitted = false;
    for (final var capability : List.of("item", "fluid", "eu", "cwu")) {
      final var entries = contents.path(capability);
      if (entries.isMissingNode()) continue;
      final String path = role + "." + capability;
      if (!entries.isArray()) throw unsupported(path, "expected a content array");
      for (int i = 0; i < entries.size(); i++) {
        final String slot = path + "[" + i + "]";
        final var entry = entries.get(i);
        final boolean useEUt = tick && input && capability.equals("eu");
        if (tick && !useEUt && !perTick) {
          builder.call("perTick", "true");
          perTick = true;
        }
        emitEntry(entry, capability, input, useEUt, slot);
        emitted = true;
      }
    }
    if (perTick) builder.call("perTick", "false");
    return emitted;
  }

  private void emitEntry(final JsonNode entry, final String capability, final boolean input,
                         final boolean useEUt, final String path) {
    fields(entry, Set.of("content", "chance", "maxChance", "tierChanceBoost"), path);
    final int chance = optional(entry, "chance", FULL_CHANCE, 0, FULL_CHANCE, path);
    final int max = optional(entry, "maxChance", FULL_CHANCE, 1, FULL_CHANCE, path);
    final int boost = optional(entry, "tierChanceBoost", 0, Integer.MIN_VALUE, Integer.MAX_VALUE, path);
    if (chance > max) throw unsupported(path + ".chance", "exceeds maxChance");
    final var value = entry.path("content");
    if (capability.equals("eu") || capability.equals("cwu")) {
      if (chance != FULL_CHANCE || max != FULL_CHANCE || boost != 0)
        throw unsupported(path, "chanced energy or computation has no verified builder mapping");
      emitEnergy(value, capability, input, useEUt, path);
      return;
    }

    final boolean item = capability.equals("item");
    if (item && GregTechCircuit.TYPE.equals(value.path("type").asText())) {
      fields(value, Set.of("type", "configuration"), path);
      if (!input || chance != 0 || max != FULL_CHANCE || boost != 0)
        throw unsupported(path, "circuit() requires a non-consumable input");
      builder.call("circuit", Long.toString(integer(value.path("configuration"), GregTechCircuit.MIN, GregTechCircuit.MAX, path + ".configuration")));
      return;
    }

    final var normal = item ? (input ? "itemInputs" : "itemOutputs") : (input ? "inputFluids" : "outputFluids");
    if (value.has("count_provider")) {
      if (chance != FULL_CHANCE || max != FULL_CHANCE || boost != 0)
        throw unsupported(path, "ranged content combined with chance has no verified builder mapping");
      emitRange(value, normal + "Ranged", item, path);
      return;
    }

    final String argument = item ? item(value, input, path) : fluid(value, input, path);
    if (chance == 0) {
      if (!input || max != FULL_CHANCE || boost != 0) throw unsupported(path, "unsupported zero-chance content");
      builder.call(item ? "notConsumable" : "notConsumableFluid", argument);
    } else if (chance != FULL_CHANCE || boost != 0 || max != FULL_CHANCE) {
      final String method = (item ? "chanced" : "chancedFluid") + (input ? "Input" : "Output");
      // The fraction overload multiplies both values by floor(10000 / denominator).
      if (max != FULL_CHANCE && (input || chance >= max || FULL_CHANCE / max != 1))
        throw unsupported(path + ".maxChance", "no fraction overload preserves these exact chance values");
      builder.call(method, argument, max == FULL_CHANCE ? Integer.toString(chance) : quote(chance + "/" + max),
          Integer.toString(boost));
    } else builder.call(normal, argument);
  }

  private void emitEnergy(final JsonNode value, final String capability, final boolean input,
                          final boolean useEUt, final String path) {
    if (capability.equals("cwu")) {
      builder.call(input ? "inputCWU" : "outputCWU", Long.toString(integer(value, 1, Integer.MAX_VALUE, path)));
      return;
    }
    long voltage;
    long amperage = 1;
    if (value.isObject()) {
      fields(value, Set.of("voltage", "amperage"), path);
      voltage = integer(value.path("voltage"), 1, MAX_SAFE_JS_INTEGER, path + ".voltage");
      if (value.has("amperage")) amperage = integer(value.get("amperage"), 1, MAX_SAFE_JS_INTEGER, path + ".amperage");
    } else voltage = integer(value, 1, MAX_SAFE_JS_INTEGER, path);
    builder.call(useEUt ? "EUt" : input ? "inputEU" : "outputEU", Long.toString(voltage), Long.toString(amperage));
  }

  private void emitRange(final JsonNode value, final String method, final boolean item, final String path) {
    fields(value, item ? Set.of("type", "ingredient", "count_provider", "sampledCount")
        : Set.of("inner", "count_provider", "sampledCount"), path);
    if (item && !"gtceu:int_provider".equals(value.path("type").asText()))
      throw unsupported(path, "unknown ranged item codec");
    if (optional(value, "sampledCount", -1, -1, Integer.MAX_VALUE, path) != -1)
      throw unsupported(path + ".sampledCount", "a previously sampled quantity cannot be represented by the builder");
    final var provider = value.path("count_provider");
    fields(provider, Set.of("type", "value"), path + ".count_provider");
    if (!Set.of("minecraft:uniform", "uniform").contains(provider.path("type").asText()))
      throw unsupported(path + ".count_provider", "only uniform integer ranges are verified");
    final var bounds = provider.path("value");
    fields(bounds, Set.of("min_inclusive", "max_inclusive"), path + ".count_provider.value");
    final long min = integer(bounds.path("min_inclusive"), 1, Integer.MAX_VALUE, path + ".min_inclusive");
    final long max = integer(bounds.path("max_inclusive"), min, Integer.MAX_VALUE, path + ".max_inclusive");
    final var reference = value.path(item ? "ingredient" : "inner");
    if (item && !reference.has("item")) throw unsupported(path, "ranged tag or custom item is not verified");
    builder.call(method, item ? item(reference, false, path) : fluid(reference, false, path),
        Long.toString(min), Long.toString(max));
  }

  private String item(final JsonNode node, final boolean input, final String path) {
    final boolean sized = "gtceu:sized".equals(node.path("type").asText());
    final var ingredient = sized ? node.path("ingredient") : node;
    if (sized) fields(node, Set.of("type", "count", "ingredient"), path);
    final long count = sized ? integer(node.path("count"), 1, Integer.MAX_VALUE, path + ".count") : 1;
    if ("forge:nbt".equals(ingredient.path("type").asText())) {
      fields(ingredient, Set.of("type", "item", "count", "nbt"), path);
      if (sized && ingredient.has("count")) integer(ingredient.path("count"), 1, 1, path + ".ingredient.count");
      final long units = !sized && ingredient.has("count")
          ? integer(ingredient.path("count"), 1, Integer.MAX_VALUE, path + ".count") : count;
      final String stack = "Item.of(" + quote(id(ingredient.path("item"), path)) + ", " + (input ? 1 : units) + ", "
          + quote(GregTechConditionEmitter.compound(ingredient.path("nbt"), path + ".nbt")) + ")";
      return input ? "Java.loadClass('dev.latvian.mods.kubejs.item.InputItem').of(" + stack + ".strongNBT(), " + units + ")" : stack;
    }
    fields(ingredient, Set.of("item", "tag"), path);
    if (ingredient.has("item") == ingredient.has("tag")) throw unsupported(path, "expected exactly one item or tag");
    final boolean tag = ingredient.has("tag");
    if (tag && !input) throw unsupported(path, "output tags have no verified lossless coercion");
    final String reference = tag ? "#" + id(ingredient.path("tag"), path) : id(ingredient.path("item"), path);
    return quote((count == 1 ? "" : count + "x ") + reference);
  }

  private String fluid(final JsonNode node, final boolean input, final String path) {
    fields(node, Set.of("amount", "value", "nbt"), path);
    final long amount = integer(node.path("amount"), 1, Integer.MAX_VALUE, path + ".amount");
    var reference = node.path("value");
    if (reference.isArray() && reference.size() == 1) reference = reference.get(0);
    fields(reference, Set.of("fluid", "tag"), path);
    if (reference.has("fluid") == reference.has("tag")) throw unsupported(path, "expected exactly one fluid or tag");
    final String nbt = node.has("nbt") ? GregTechConditionEmitter.compound(node.get("nbt"), path + ".nbt") : null;
    if (reference.has("tag")) {
      if (!input) throw unsupported(path, "fluid output tags are not accepted by FluidStackJS");
      return quote("#" + id(reference.path("tag"), path) + " " + amount + (nbt == null ? "" : " " + nbt));
    }
    final String resource = quote(id(reference.path("fluid"), path));
    return "Fluid.of(" + resource + ", " + amount + (nbt == null ? "" : ", " + quote(nbt)) + ")";
  }

  private int optional(final JsonNode node, final String key, final int fallback, final int min, final int max, final String path) {
    return node.has(key) ? (int) integer(node.get(key), min, max, path + "." + key) : fallback;
  }
}
