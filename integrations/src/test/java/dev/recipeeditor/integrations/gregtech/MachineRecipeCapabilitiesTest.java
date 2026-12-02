package dev.recipeeditor.integrations.gregtech;

import com.google.gson.JsonObject;
import dev.recipeeditor.companionprotocol.RuntimeData.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MachineRecipeCapabilitiesTest {
  @Test
  void authoritativeRegistryIncludesEmptyTypesAndKeepsManyToManyMachineLinks() {
    final var first = type("addon:polymerization", Map.of("gt.registry", "GTCEU", "gt.limit.inputs.addon:steam", "4"));
    final var empty = type("addon:empty", Map.of("gt.registry", "GTCEU", "gt.schemaStatus", "OBSERVED"));
    final var legacy = type("gtceu:old", Map.of("gt.machineVersion", "7.1.4"));
    final var machine = new Registry(Kind.GTCEU_MACHINE, "addon:tiered", "Tiered", "fixture.Machine",
        Map.of("gt.machineLinks", "OBSERVED"), Map.of("gt.recipeTypes", List.of(first.id(), empty.id())));
    final var other = new Registry(Kind.GTCEU_MACHINE, "addon:shared", "Shared", "fixture.Machine", Map.of(),
        Map.of("gt.recipeTypes", List.of(first.id())));
    final var previous = new Recipe("test:old", legacy.id(), "gtceu:machine", "gt.Recipe", "gtceu-7.1.4",
        Support.PARTIALLY_SUPPORTED, new JsonObject(), "runtime", List.of());
    final var current = new Recipe("addon:one", first.id(), first.id(), "gt.Recipe", "gtceu-runtime-codec",
        Support.PARTIALLY_SUPPORTED, new JsonObject(), "runtime", List.of());
    final var snapshot = new Snapshot(2, "fixture", true, new Environment("session", "source", "1.20.1", "FORGE",
        "47.4.28", "0.1.0", 1, "2026-11-26T00:00:00Z"), List.of(first, empty, legacy, machine, other), List.of(),
        List.of(previous, current), List.of(), List.of());
    final var catalog = new GregTechMachineCatalog();
    final var rows = catalog.load(snapshot);
    assertEquals(List.of(empty.id(), first.id()), rows.stream().map(row -> row.id().toString()).toList());
    assertEquals(0, rows.getFirst().recipeCount());
    assertTrue(rows.getFirst().schemaObserved());
    assertEquals(2, rows.getLast().registeredMachines().size());
    assertEquals(1, rows.getLast().recipeCount());
    assertEquals(4, rows.getLast().limits().get("inputs.addon:steam"));
    assertEquals(2, catalog.machines(snapshot).getFirst().recipeTypes().size());
  }

  private Registry type(final String id, final Map<String, String> metadata) {
    return new Registry(Kind.RECIPE_TYPE, id, id, "fixture.Type", metadata, Map.of());
  }

  @Test
  void discoversAddonMachineOnceAndReadsOnlyCapturedLimits() {
    final var machine = new Registry(Kind.RECIPE_TYPE, "addon:custom_machine", "Custom machine", "addon.GTType",
        Map.of("gt.machineVersion", "7.1.4", "gt.limit.inputs.item", "6", "gt.limit.outputs.fluid", "invalid",
            "gt.limit.outputs.item", "1"), Map.of());
    final var recipe = new Recipe("test:one", "addon:custom_machine", "gtceu:machine", "gt.Recipe", "gtceu-7.1.4",
        Support.PARTIALLY_SUPPORTED, new JsonObject(), "runtime", List.of());
    final var snapshot = new Snapshot(1, "fixture", true, new Environment("session", "source", "1.20.1", "FORGE",
        "47.4.28", "0.1.0", 1, "2026-11-26T00:00:00Z"), List.of(machine), List.of(), List.of(recipe), List.of(), List.of());
    final var rows = new GregTechMachineCatalog().load(snapshot);
    assertEquals(1, rows.size());
    assertEquals("addon:custom_machine", rows.getFirst().id().toString());
    assertEquals("UNKNOWN", rows.getFirst().sourceMod());
    assertEquals(Map.of("inputs.item", 6, "outputs.item", 1), rows.getFirst().limits());
  }
}
