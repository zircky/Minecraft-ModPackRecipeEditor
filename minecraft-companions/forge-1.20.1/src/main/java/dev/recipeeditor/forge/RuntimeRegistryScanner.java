package dev.recipeeditor.forge;

import dev.recipeeditor.companionprotocol.RuntimeData;
import net.minecraftforge.registries.*;

import java.util.*;
import java.util.function.Consumer;

/**
 * Builds work only on the server thread; each job converts a single registry entry.
 */
public final class RuntimeRegistryScanner {
  List<Runnable> worldJobs(final net.minecraft.server.MinecraftServer server, final Consumer<RuntimeData.Registry> output) {
    final var jobs = new ArrayList<Runnable>();
    final String world = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize().toString();
    server.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.BIOME).entrySet()
        .forEach(entry -> jobs.add(() -> {
          final var id = entry.getKey().location();
          final var key = "biome." + id.getNamespace() + "." + id.getPath().replace('/', '.');
          output.accept(new RuntimeData.Registry(RuntimeData.Kind.BIOME, id.toString(), id.toString(),
              entry.getValue().getClass().getName(), Map.of("world", world, "localizationKey", key), Map.of()));
        }));
    server.getAllLevels().forEach(level -> jobs.add(() -> {
      final var id = level.dimension().location().toString();
      output.accept(new RuntimeData.Registry(RuntimeData.Kind.DIMENSION, id, id,
          level.getClass().getName(), Map.of("world", world), Map.of()));
    }));
    return jobs;
  }
  public List<Runnable> jobs(final Consumer<RuntimeData.Registry> output) {
    return jobs(output, Map.of());
  }

  public List<Runnable> jobs(final Consumer<RuntimeData.Registry> output, final Map<String, Map<String, String>> presentation) {
    final Consumer<RuntimeData.Registry> decorated = row -> {
      final var metadata = new TreeMap<>(row.metadata());
      metadata.putAll(presentation.getOrDefault(row.kind() + ":" + row.id(), Map.of()));
      output.accept(new RuntimeData.Registry(row.kind(), row.id(), row.displayName(), row.runtimeClass(), metadata, row.stateProperties()));
    };
    final var blocksWithItems = new HashSet<net.minecraft.world.level.block.Block>();
    ForgeRegistries.ITEMS.forEach(item -> {
      if (item instanceof net.minecraft.world.item.BlockItem blockItem) blocksWithItems.add(blockItem.getBlock());
    });
    final var jobs = new ArrayList<Runnable>();
    ForgeRegistries.ITEMS.forEach(value -> jobs.add(() -> decorated.accept(new ItemRegistryCollector().collect(ForgeRegistries.ITEMS.getKey(value), value))));
    ForgeRegistries.BLOCKS.forEach(value -> jobs.add(() -> decorated.accept(new BlockRegistryCollector().collect(ForgeRegistries.BLOCKS.getKey(value), value, blocksWithItems.contains(value)))));
    ForgeRegistries.FLUIDS.forEach(value -> jobs.add(() -> decorated.accept(new FluidRegistryCollector().collect(ForgeRegistries.FLUIDS.getKey(value), value))));
    final var gregTech = new GregTechMachineMetadata().collect();
    metadata(ForgeRegistries.RECIPE_TYPES, RuntimeData.Kind.RECIPE_TYPE, jobs, output, gregTech.types().keySet());
    metadata(ForgeRegistries.RECIPE_SERIALIZERS, RuntimeData.Kind.RECIPE_SERIALIZER, jobs, output, Set.of());
    gregTech.types().values().forEach(row -> jobs.add(() -> output.accept(row)));
    gregTech.machines().forEach(row -> jobs.add(() -> output.accept(row)));
    return jobs;
  }

  private <T> void metadata(final IForgeRegistry<T> registry, final RuntimeData.Kind kind, final List<Runnable> jobs,
                            final Consumer<RuntimeData.Registry> output, final Set<net.minecraft.resources.ResourceLocation> collected) {
    registry.forEach(value -> jobs.add(() -> {
      final var id = registry.getKey(value);
      if (id == null || collected.contains(id)) return;
      final var properties = new TreeMap<String, String>();
      properties.put("namespace", id.getNamespace());
      output.accept(new RuntimeData.Registry(kind, id.toString(), id.toString(), value.getClass().getName(), properties, Map.of()));
    }));
  }
}
