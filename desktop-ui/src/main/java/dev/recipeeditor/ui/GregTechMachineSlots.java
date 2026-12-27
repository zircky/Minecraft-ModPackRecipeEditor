package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.integrations.gregtech.GregTech8Profile;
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
    FLUID_OUTPUT("Fluid outputs", "outputs", "fluid", Direction.OUTPUT, SlotKind.FLUID);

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
      return "UNKNOWN".equals(machine.metadata().get("gt.capabilityStatus"))
          ? null : machine.limits().get(role + "." + capability);
    }

    String role(final boolean perTick) {
      return perTick ? (direction == Direction.INPUT ? "tickInputs" : "tickOutputs") : role;
    }

    JsonNode entries(final JsonNode recipe, final Machine machine, final boolean perTick) {
      return recipe.path(role(perTick)).path((namespaced(recipe, machine) ? "gtceu:" : "") + capability);
    }

    JsonNode entries(final JsonNode recipe) {
      return recipe.path(role).path(capability);
    }

    boolean namespaced(JsonNode recipe, Machine machine) {
      for (String group : List.of(role, role(true))) {
        if (recipe.path(group).has("gtceu:" + capability)) return true;
        if (recipe.path(group).has(capability)) return false;
      }
      return gt8(machine);
    }

    boolean gt8(final Machine machine) {
      return "namespaced".equals(machine.metadata().get("gt.capabilityKeys")) || GregTech8Profile.snapshotFamily(machine.observedVersion());
    }

    Integer tickLimit(final Machine machine) {
      return machine.limits().get(role(true) + "." + capability);
    }

    boolean supportsTick(final Machine machine) {
      // GT 7.5.3 and this GT8 codec use the same machine handlers for both timing modes.
      // A captured timing-specific restriction still takes precedence within that shared capacity.
      final var limit = limit(machine);
      final var separate = tickLimit(machine);
      return limit != null && limit > 0 && (separate == null || separate > 0)
          && (separate != null || gt8(machine) || "7.5.3".equals(machine.observedVersion()));
    }
  }

  record EditAddress(int index, boolean perTick, boolean occupied) {}

  Optional<Category> category(final String group) {
    return Arrays.stream(Category.values()).filter(category -> category.label.equals(group)).findFirst();
  }

  OptionalInt editIndex(final Category category, final Machine machine, final JsonNode raw, final int displayed) {
    final var address = address(category, machine, raw, displayed);
    return address.isPresent() ? OptionalInt.of(address.get().index()) : OptionalInt.empty();
  }

  Optional<EditAddress> address(final Category category, final Machine machine, final JsonNode raw, final int displayed) {
    final var limit = category.limit(machine);
    final var normal = category.entries(raw, machine, false);
    final var tick = category.entries(raw, machine, true);
    if (displayed < 0 || limit == null || displayed >= limit || !validArray(normal) || !validArray(tick))
      return Optional.empty();
    if (displayed < normal.size()) return Optional.of(new EditAddress(displayed, false, true));
    final int tickIndex = displayed - normal.size();
    if (tickIndex < tick.size()) return Optional.of(new EditAddress(tickIndex, true, true));
    if (normal.size() + tick.size() >= limit) return Optional.empty();
    // Empty cells append to one dense codec array. There are no placeholder ingredients.
    return Optional.of(new EditAddress(normal.size(), false, false));
  }

  private boolean validArray(final JsonNode entries) {
    return entries.isArray() || entries.isMissingNode();
  }

  boolean canSwitchTiming(final Category category, final Machine machine, final JsonNode raw, final EditAddress address) {
    if (address.perTick()) return category.limit(machine) != null;
    if (!category.supportsTick(machine)) return false;
    final var tickLimit = category.tickLimit(machine);
    return tickLimit == null || category.entries(raw, machine, true).size() < tickLimit;
  }

  List<String> violations(final Machine machine, final JsonNode raw) {
    final var errors = new ArrayList<String>();
    for (final var category : Category.values()) {
      final var limit = category.limit(machine);
      final int tick = category.entries(raw, machine, true).size();
      final int used = category.entries(raw, machine, false).size() + tick;
      if (limit != null && used > limit)
        errors.add(category.label + " capacity exceeded. Used: " + used + ", maximum: " + limit);
      final var tickLimit = category.tickLimit(machine);
      if (tickLimit != null && tick > tickLimit)
        errors.add(category.label + " per-tick capacity exceeded. Used: " + tick + ", maximum: " + tickLimit);
    }
    return List.copyOf(errors);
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
