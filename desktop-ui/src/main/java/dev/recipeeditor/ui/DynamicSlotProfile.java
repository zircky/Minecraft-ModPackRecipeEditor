package dev.recipeeditor.ui;

import com.google.gson.*;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import java.util.*;
import static dev.recipeeditor.ui.InferredRecipeSlots.*;

/** Only shapes witnessed for this serializer in this index may supply a new entry. */
final class DynamicSlotProfile {
  private static final Map<RecipeIndex, Map<String, DynamicSlotProfile>> CACHE = new WeakHashMap<>();
  private final Map<String, Sample> samples = new LinkedHashMap<>();
  private boolean fractional = true;
  private boolean positiveChance;

  static synchronized DynamicSlotProfile forRecipe(RecipeDefinition recipe, RecipeIndex index) {
    return CACHE.computeIfAbsent(index, ignored -> new HashMap<>()).computeIfAbsent(recipe.type().displayId(), key -> {
      final var rows = recipe.type().location().map(index::findRecipesByType).orElse(List.of());
      final var profile = new DynamicSlotProfile();
      final var inference = new InferredRecipeSlots();
      for (var row : rows) {
        try {
          final var parsed = JsonParser.parseString(row.rawJson());
          if (!(parsed instanceof JsonObject root)) continue;
          final var body = root.get("codecPayload") instanceof JsonObject payload ? payload : root;
          if (!new JsonPrimitive(key).equals(body.get("type"))) continue;
          profile.observe(body, inference.find(body));
        } catch (JsonParseException invalid) {
          profile.fractional = false;
        }
      }
      return profile;
    });
  }

  private static final class Sample {
    final List<Step> path;
    final boolean array;
    final String group;
    final Direction role;
    final RecipeMachineLayout.SlotKind kind;
    final Map<Integer, JsonElement> examples = new HashMap<>();
    int max;
    int min = Integer.MAX_VALUE;
    boolean ambiguous;

    Sample(List<Step> path, boolean array, Slot slot) {
      this.path = List.copyOf(path);
      this.array = array;
      group = slot.group();
      role = slot.role();
      kind = slot.kind();
    }
  }

  // Count presence independently of slot inference. An opaque ingredient is not an absent field.
  private final Map<String, Integer> present = new HashMap<>();
  private int observations;

  void observe(JsonObject root, List<Slot> slots) {
    observations++;
    root.keySet().forEach(key -> present.merge(key, 1, Integer::sum));
    inspect(root);
    final var counted = new HashSet<String>();
    for (var slot : slots) {
      if (!slot.pickable() || slot.amountOnly()) continue;
      final var address = slot.address();
      final boolean array = address.getLast().key() == null;
      final var path = array ? address.subList(0, address.size() - 1) : address;
      if (path.isEmpty() || path.stream().anyMatch(step -> step.key() == null)) continue;
      // Named maps such as crafting keys do not represent optional resource groups.
      if (!array && path.size() != 1) continue;
      final String pointer = array ? slot.pointer().substring(0, slot.pointer().lastIndexOf('/')) : slot.pointer();
      final var sample = samples.computeIfAbsent(pointer, ignored -> new Sample(path, array, slot));
      if (sample.array != array || sample.kind != slot.kind() || sample.role != slot.role()) sample.ambiguous = true;
      final var container = read(root, path);
      final int size = array ? container.getAsJsonArray().size() : 1;
      if (counted.add(pointer)) {
        sample.max = Math.max(sample.max, size);
        sample.min = Math.min(sample.min, size);
      }
      final var value = read(root, address);
      if (hasVariantData(value)) continue;
      sample.examples.putIfAbsent(slot.index(), value.deepCopy());
    }
  }

  private static boolean hasVariantData(JsonElement value) {
    if (value instanceof JsonObject object)
      return object.has("components") || object.has("nbt") || object.entrySet().stream().anyMatch(e -> hasVariantData(e.getValue()));
    if (value instanceof JsonArray array) for (var element : array) if (hasVariantData(element)) return true;
    return false;
  }

  private void inspect(JsonElement node) {
    if (node instanceof JsonArray array) array.forEach(this::inspect);
    if (!(node instanceof JsonObject object)) return;
    object.entrySet().forEach(entry -> {
      final var value = entry.getValue();
      if (entry.getKey().equals("chance")) {
        positiveChance |= value instanceof JsonPrimitive number && number.isNumber() && number.getAsBigDecimal().signum() > 0;
        fractional &= value instanceof JsonPrimitive n && n.isNumber() && n.getAsBigDecimal().signum() >= 0
            && n.getAsBigDecimal().compareTo(java.math.BigDecimal.ONE) <= 0;
      }
      inspect(value);
    });
  }

  String scale(RecipeTypePresentation presentation, JsonObject current) {
    if (presentation.chanceScale() != null) return presentation.chanceScale();
    final var draft = new DynamicSlotProfile();
    draft.inspect(current);
    if (!fractional || !draft.fractional) return null;
    return positiveChance || draft.positiveChance ? "fraction" : "noData";
  }

  private static JsonElement read(JsonObject root, List<Step> path) {
    JsonElement node = root;
    for (var step : path) {
      if (step.key() != null && !(node instanceof JsonObject)) return null;
      node = step.get(node);
    }
    return node;
  }

  record Addition(String group, int index, Direction role, RecipeMachineLayout.SlotKind kind,
                  List<Step> path, boolean array, JsonElement example, String singular) {
    Slot append(JsonObject draft) {
      final var parent = read(draft, path.subList(0, path.size() - 1)).getAsJsonObject();
      final String key = path.getLast().key();
      final var address = new ArrayList<>(path);
      if (array) {
        if (!parent.has(key)) parent.add(key, new JsonArray());
        final var items = parent.getAsJsonArray(key);
        if (singular != null) items.add(parent.remove(singular));
        address.add(new Step(null, items.size()));
        items.add(example.deepCopy());
      } else {
        if (parent.has(key)) throw new IllegalArgumentException("Field already present");
        parent.add(key, example.deepCopy());
      }
      return new InferredRecipeSlots().find(draft).stream()
          .filter(slot -> slot.address().equals(address) && slot.kind() == kind && slot.pickable()).findFirst()
          .orElseThrow(() -> new IllegalArgumentException("No matching slot shape"));
    }
  }

  List<Addition> additions(JsonObject root, RecipeTypePresentation config, List<Slot> slots) {
    final var result = new ArrayList<Addition>();
    samples.forEach((pointer, sample) -> {
      if (sample.ambiguous || sample.examples.isEmpty() || slots.stream().anyMatch(s -> s.group().equals(sample.group)
          && (s.roleConflict() || s.role() != sample.role || s.kind() != sample.kind))) return;
      if (!(read(root, sample.path.subList(0, sample.path.size() - 1)) instanceof JsonObject)) return;
      final var value = read(root, sample.path);
      if (value != null && (!sample.array || !value.isJsonArray())) return;
      // Only combine singular and plural paths with explicit array capacity and both shapes observed.
      final String key = sample.path.getLast().key();
      final String single = key.endsWith("s") ? key.substring(0, key.length() - 1) : "";
      if (!sample.array && config.capacity().containsKey(pointer + "s") && samples.containsKey(pointer + "s")
          && root.has(key + "s")) return;
      final boolean convert = sample.array && sample.path.size() == 1 && config.capacity().containsKey(pointer)
          && value == null && root.has(single) && samples.containsKey("/" + single)
          && slots.stream().anyMatch(s -> s.group().equals(single) && s.pickable()
              && s.kind() == sample.kind && s.role() == sample.role);
      final int size = convert ? 1 : value == null ? 0 : value.getAsJsonArray().size();
      final int capacity = Math.min(sample.array ? 256 : 1, config.capacity().getOrDefault(pointer, sample.max));
      for (int i = size; i < capacity; i++) {
        final var example = sample.examples.getOrDefault(i, sample.examples.get(0));
        if (example == null) continue;
        result.add(new Addition(convert ? single : sample.group, i, sample.role, sample.kind, sample.path, sample.array, example, convert ? single : null));
      }
    });
    return result;
  }

  boolean removable(JsonObject root, Slot slot, RecipeTypePresentation config) {
    if (!slot.pickable() || slot.amountOnly()) return false;
    final boolean array = slot.address().getLast().key() == null;
    final var pointer = slot.pointer();
    final var sample = samples.get(array ? pointer.substring(0, pointer.lastIndexOf('/')) : pointer);
    if (sample == null || sample.ambiguous || array != sample.array) return false;
    if (!array && config.capacity().containsKey(pointer + "s") && samples.containsKey(pointer + "s")) return false;
    if (array && config.capacity().containsKey(pointer) && pointer.endsWith("s")
        && samples.containsKey(pointer.substring(0, pointer.length() - 1)))
      return read(root, sample.path).getAsJsonArray().size() > 1;
    final boolean optional = sample.path.size() == 1 && present.getOrDefault(sample.path.getFirst().key(), 0) < observations;
    final int min = optional ? 0 : sample.min;
    return array ? read(root, sample.path).getAsJsonArray().size() > min : min == 0;
  }

  String remove(String raw, Slot slot, RecipeTypePresentation config) {
    final var root = JsonParser.parseString(raw).getAsJsonObject();
    final var address = slot.address();
    final var parent = read(root, address.subList(0, address.size() - 1));
    final var last = address.getLast();
    if (!removable(root, slot, config)) throw new IllegalArgumentException("Cannot remove a required slot");
    if (last.key() == null) {
      final var array = parent.getAsJsonArray();
      array.remove(last.index());
      final var key = address.getFirst().key();
      final var pointer = slot.pointer().substring(0, slot.pointer().lastIndexOf('/'));
      if (address.size() == 2 && array.size() == 1 && key.endsWith("s") && config.capacity().containsKey(pointer)
          && samples.containsKey(pointer.substring(0, pointer.length() - 1)) && !root.has(key.substring(0, key.length() - 1))) {
        root.remove(key);
        root.add(key.substring(0, key.length() - 1), array.get(0));
      }
    } else parent.getAsJsonObject().remove(last.key());
    return root.toString();
  }
}
