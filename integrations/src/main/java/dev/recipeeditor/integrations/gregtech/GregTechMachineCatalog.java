package dev.recipeeditor.integrations.gregtech;

import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;

import java.util.*;

public final class GregTechMachineCatalog {
  public record MachineDefinition(ResourceLocation id, String label, List<ResourceLocation> recipeTypes,
                                  String relationshipStatus) {
    public MachineDefinition {
      recipeTypes = List.copyOf(recipeTypes);
    }
  }

  public record Machine(ResourceLocation id, String label, String sourceMod, String observedVersion,
                        Map<String, Integer> limits, List<MachineDefinition> registeredMachines, int recipeCount,
                        Map<String, String> metadata) {
    public Machine {
      limits = Map.copyOf(limits);
      registeredMachines = List.copyOf(registeredMachines);
      metadata = Map.copyOf(metadata);
    }

    public Machine(final ResourceLocation id, final String label, final String sourceMod,
                   final String observedVersion, final Map<String, Integer> limits) {
      this(id, label, sourceMod, observedVersion, limits, List.of(), 0, Map.of());
    }

    public boolean confirmed() {
      return "GTCEU".equals(metadata.get("gt.registry"));
    }

    public boolean schemaObserved() {
      return "OBSERVED".equals(metadata.get("gt.schemaStatus"));
    }

    @Override
    public String toString() {
      return label;
    }
  }

  public List<MachineDefinition> machines(final RuntimeData.Snapshot snapshot) {
    return snapshot.registries().stream().filter(row -> row.kind() == RuntimeData.Kind.GTCEU_MACHINE)
        .map(row -> new MachineDefinition(ResourceLocation.parse(row.id()), row.displayName(),
            row.stateProperties().getOrDefault("gt.recipeTypes", List.of()).stream().map(ResourceLocation::parse).toList(),
            row.metadata().getOrDefault("gt.machineLinks", "UNKNOWN"))).toList();
  }

  public List<Machine> load(final RuntimeData.Snapshot snapshot) {
    final boolean authoritative = snapshot.registries().stream().anyMatch(row -> "GTCEU".equals(row.metadata().get("gt.registry")));
    final var registeredMachines = new HashMap<ResourceLocation, List<MachineDefinition>>();
    for (final var machine : machines(snapshot))
      for (final var type : machine.recipeTypes())
        registeredMachines.computeIfAbsent(type, ignored -> new ArrayList<>()).add(machine);
    final var observed = new HashMap<String, Integer>();
    final var cleanrooms = new com.google.gson.JsonObject();
    final var gt8 = new GregTech8Profile();
    for (final var recipe : snapshot.recipes()) {
      if (!recipe.type().equals("UNKNOWN") && (authoritative || recipe.adapter().startsWith("gtceu-")
          || recipe.serializer().equals("gtceu:machine"))) observed.merge(recipe.type(), 1, Integer::sum);
      if (gt8.observes(recipe)
          && recipe.properties().get("codecPayload") instanceof com.google.gson.JsonObject codec
          && codec.get("recipeConditions") instanceof com.google.gson.JsonArray conditions) {
        for (final var condition : conditions) {
          if (condition instanceof com.google.gson.JsonObject row
              && new com.google.gson.JsonPrimitive("gtceu:cleanroom").equals(row.get("type"))
              && row.get("cleanroom") instanceof com.google.gson.JsonPrimitive id && id.isString())
            cleanrooms.addProperty(id.getAsString(), id.getAsString());
        }
      }
    }
    final var result = new TreeMap<ResourceLocation, Machine>();
    snapshot.registries().stream().filter(row -> row.kind() == RuntimeData.Kind.RECIPE_TYPE).forEach(row -> {
      if (authoritative && !"GTCEU".equals(row.metadata().get("gt.registry"))) return;
      if (!authoritative && !observed.containsKey(row.id()) && !row.metadata().containsKey("gt.machineVersion")
          && !row.runtimeClass().equals("com.gregtechceu.gtceu.api.recipe.GTRecipeType")) return;
      final var limits = new TreeMap<String, Integer>();
      row.metadata().forEach((key, value) -> {
        if (key.startsWith("gt.limit.")) try {
          final int count = Integer.parseInt(value);
          if (count >= 0) limits.put(key.substring("gt.limit.".length()), count);
        } catch (NumberFormatException ignored) { /* No verified capacity for this entry. */ }
      });
      final var id = ResourceLocation.parse(row.id());
      final var metadata = new HashMap<>(row.metadata());
      if ("NEOFORGE".equals(snapshot.environment().loader())) metadata.put("gt.capabilityKeys", "namespaced");
      if (!cleanrooms.isEmpty() && "NEOFORGE".equals(snapshot.environment().loader()))
        metadata.putIfAbsent("gt.presentation.cleanrooms", cleanrooms.toString());
      result.put(id, new Machine(id, row.displayName().isBlank() ? row.id() : row.displayName(),
          row.metadata().getOrDefault("sourceMod", "UNKNOWN"), row.metadata().getOrDefault("gt.machineVersion", "UNKNOWN"),
          limits, registeredMachines.getOrDefault(id, List.of()), observed.getOrDefault(row.id(), 0), metadata));
    });
    if (!authoritative) for (final String value : observed.keySet()) {
      final var id = ResourceLocation.parse(value);
      result.putIfAbsent(id, new Machine(id, value, "UNKNOWN", "UNKNOWN", Map.of()));
    }
    return List.copyOf(result.values());
  }
}
