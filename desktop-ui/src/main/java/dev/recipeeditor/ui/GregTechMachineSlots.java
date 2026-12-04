package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine;
import dev.recipeeditor.recipeengine.RecipeMachineLayout;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.*;

import java.util.*;

/** Keeps native geometry while filling in slots established by the captured Recipe Type. */
final class GregTechMachineSlots {
  enum Category {
    ITEM_INPUT("Item inputs", "inputs", "item", Direction.INPUT, SlotKind.ITEM),
    FLUID_INPUT("Fluid inputs", "inputs", "fluid", Direction.INPUT, SlotKind.FLUID),
    ITEM_OUTPUT("Item outputs", "outputs", "item", Direction.OUTPUT, SlotKind.ITEM),
    FLUID_OUTPUT("Fluid outputs", "outputs", "fluid", Direction.OUTPUT, SlotKind.FLUID),
    TICK_ITEM_INPUT("Item Tick inputs", "tickInputs", "item", Direction.INPUT, SlotKind.ITEM),
    TICK_FLUID_INPUT("Fluid Tick inputs", "tickInputs", "fluid", Direction.INPUT, SlotKind.FLUID),
    TICK_ITEM_OUTPUT("Item Tick outputs", "tickOutputs", "item", Direction.OUTPUT, SlotKind.ITEM),
    TICK_FLUID_OUTPUT("Fluid Tick outputs", "tickOutputs", "fluid", Direction.OUTPUT, SlotKind.FLUID);

    final String label, role, capability;
    final Direction direction;
    final SlotKind kind;

    Category(final String label, final String role, final String capability, final Direction direction, final SlotKind kind) {
      this.label = label;
      this.role = role;
      this.capability = capability;
      this.direction = direction;
      this.kind = kind;
    }

    Integer limit(final Machine machine) {
      final boolean tick = role.startsWith("tick");
      if (tick && !gt8(machine)) return null;
      final String direction = tick ? role.equals("tickInputs") ? "inputs" : "outputs" : role;
      final Integer limit = machine.limits().get(direction + "." + capability);
      return limit == null || "UNKNOWN".equals(machine.metadata().get("gt.capabilityStatus")) ? null : limit;
    }

    String key(final Machine machine) {
      return gt8(machine) ? "gtceu:" + capability : capability;
    }

    JsonNode entries(final JsonNode recipe, final Machine machine) {
      return recipe.path(role).path(key(machine));
    }

    JsonNode entries(final JsonNode recipe) {
      return recipe.path(role).path(capability);
    }

    private static boolean gt8(final Machine machine) {
      return dev.recipeeditor.integrations.gregtech.GregTech8Profile.VERSION.equals(machine.observedVersion());
    }
  }

  Optional<Category> category(final String group) {
    return Arrays.stream(Category.values()).filter(category -> category.label.equals(group)).findFirst();
  }

  OptionalInt editIndex(final Category category, final Machine machine, final JsonNode raw, final int displayed) {
    final var limit = category.limit(machine);
    final var entries = category.entries(raw, machine);
    if (displayed < 0 || limit == null || displayed >= capacity(category, machine, raw, limit)
        || !(entries.isMissingNode() || entries.isArray()))
      return OptionalInt.empty();
    // GT codecs store dense arrays. Clicking any empty cell appends one real entry, with no dummy ingredients.
    return OptionalInt.of(Math.min(displayed, entries.size()));
  }

  List<String> violations(final Machine machine, final JsonNode raw) {
    final var errors = new ArrayList<String>();
    for (final var category : Category.values()) {
      final var limit = category.limit(machine);
      final var entries = category.entries(raw, machine);
      if (limit != null && entries.isArray() && entries.size() > capacity(category, machine, raw, limit))
        errors.add(category.label + " capacity exceeded. Used: " + entries.size() + ", maximum: " + limit);
    }
    return List.copyOf(errors);
  }

  int capacity(final Category category, final Machine machine, final JsonNode raw, final int limit) {
    if (!Category.gt8(machine)) return limit;
    final String otherRole = switch (category.role) {
      case "inputs" -> "tickInputs";
      case "outputs" -> "tickOutputs";
      case "tickInputs" -> "inputs";
      default -> "outputs";
    };
    return Math.max(0, limit - raw.path(otherRole).path(category.key(machine)).size());
  }

  RecipeLayoutModel apply(final RecipeLayoutModel model, final Machine machine) {
    if (model.machine().isEmpty()) return model;
    final var layout = model.machine().orElseThrow();
    final var groups = new LinkedHashMap<String, Group>();
    layout.groups().forEach(group -> groups.put(group.label(), group));
    for (final var category : Category.values()) {
      final var limit = category.limit(machine);
      if (limit == null || limit <= 0 || limit > 256) continue;
      final var existing = groups.get(category.label);
      final var slots = new TreeMap<Integer, Slot>();
      if (existing != null) existing.slots().forEach(slot -> slots.put(slot.contentIndex(), slot));
      for (int index = 0; index < limit; index++)
        slots.putIfAbsent(index, new Slot(category.kind, category.label + " #" + (index + 1), "", index, "", ""));
      groups.put(category.label, new Group(category.label, category.direction, List.copyOf(slots.values())));
    }
    final var expanded = new RecipeMachineLayout(layout.style(), List.copyOf(groups.values()), layout.properties(),
        layout.brew(), layout.geometry(), layout.icons(), layout.colors());
    return new RecipeLayoutModel(model.recipeType(), model.kind(), model.inputs(), model.output(), model.dynamicOutput(),
        model.parameters(), Optional.of(expanded));
  }
}
