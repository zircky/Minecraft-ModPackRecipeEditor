package dev.recipeeditor.ui;

import com.google.gson.*;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.SlotKind;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.ResourceKind;
import java.util.*;

import static dev.recipeeditor.ui.InferredRecipeSlots.*;

final class ImplicitFluidSlots {
  private static final Map<RegistryIndex, Map<String, List<ResourceLocation>>> INDEX = new WeakHashMap<>();

  private static synchronized Map<String, List<ResourceLocation>> fluids(RegistryIndex registry) {
    return INDEX.computeIfAbsent(registry, index -> index.entries(ResourceKind.FLUID).stream()
        .filter(entry -> entry.confidence() == dev.recipeeditor.registry.DiscoveryConfidence.CONFIRMED_BY_RUNTIME)
        .map(entry -> entry.id()).distinct().collect(java.util.stream.Collectors.groupingBy(ResourceLocation::path)));
  }

  static List<Slot> project(JsonObject root, String type, RegistryIndex registry, List<Slot> inferred) {
    final var serializer = root.get("type") instanceof JsonPrimitive name ? name.getAsString() : "";
    final var rules = RecipeTypePresentation.get(serializer, type).implicitFluids();
    final var result = new ArrayList<>(inferred);
    rules.forEach((pointer, fluid) -> {
      JsonElement value = root;
      final var path = new ArrayList<Step>();
      for (String token : pointer.substring(1).split("/")) {
        final String key = token.replace("~1", "/").replace("~0", "~");
        if (value instanceof JsonObject object) {
          path.add(new Step(key, -1));
          value = object.get(key);
        } else if (value instanceof JsonArray array && key.matches("0|[1-9][0-9]{0,8}") && Integer.parseInt(key) < array.size()) {
          path.add(new Step(null, Integer.parseInt(key)));
          value = array.get(Integer.parseInt(key));
        } else return;
      }
      if (positiveInteger(value)) add(result, List.copyOf(path), fluid.id(), fluid.role(), true, value.getAsInt());
    });
    root.entrySet().forEach(entry -> {
      if (!positiveInteger(entry.getValue())) return;
      final String key = entry.getKey();
      final var matches = fluids(registry).get(key);
      if (matches == null || matches.size() != 1) return;
      add(result, List.of(new Step(key, -1)), matches.getFirst(), Direction.OUTPUT, false, entry.getValue().getAsInt());
    });
    return List.copyOf(result);
  }

  private static boolean positiveInteger(JsonElement value) {
    if (!(value instanceof JsonPrimitive number) || !number.isNumber()) return false;
    final String token = number.getAsString();
    return token.matches("[1-9][0-9]{0,9}") && Long.parseLong(token) <= Integer.MAX_VALUE;
  }

  private static void add(List<Slot> result, List<Step> path, ResourceLocation id, Direction role, boolean explicit, int amount) {
    if (result.stream().anyMatch(slot -> slot.address().equals(path))) return;
    final var display = new JsonObject();
    display.addProperty("fluid", id.toString());
    display.addProperty("amount", amount);
    final String group = path.size() == 1 ? path.getFirst().key() : path.stream()
        .map(step -> step.key() == null ? Integer.toString(step.index()) : step.key()).collect(java.util.stream.Collectors.joining("/"));
    result.add(new Slot(group, 0, path, path, path, role, SlotKind.FLUID, explicit ? Confidence.HIGH : Confidence.LOW,
        explicit ? RoleSource.SERIALIZER_CONTRACT : RoleSource.GENERAL_RULE, "$implicit-fluid", "amount", display,
        explicit ? "Fixed fluid · amount only" : "Fluid inferred from field name · role unknown · amount only"));
  }
}
