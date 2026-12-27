package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.RuntimeData.Kind;
import dev.recipeeditor.companionprotocol.RuntimeData.Tag;
import dev.recipeeditor.companionprotocol.RuntimeData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.FlowingFluid;

import java.util.*;
import java.util.function.Consumer;

final class RegistryCollector {
  static final net.minecraft.resources.ResourceLocation CHEMICALS =
      net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("mekanism", "chemical");

  void schedule(final MinecraftServer server, final List<Runnable> jobs, final List<Runnable> tagJobs,
                final Consumer<dev.recipeeditor.companionprotocol.RuntimeData.Registry> output,
                final Consumer<Tag> tags) {
    final var blocksWithItems = new HashSet<Block>();
    final var registry = server.registryAccess();
    final var items = registry.registryOrThrow(Registries.ITEM);
    final var blocks = registry.registryOrThrow(Registries.BLOCK);
    final var fluids = registry.registryOrThrow(Registries.FLUID);
    items.forEach(item -> {
      if (item instanceof BlockItem blockItem) blocksWithItems.add(blockItem.getBlock());
    });
    items.forEach(item -> jobs.add(() -> {
      final var data = new HashMap<String, String>();
      data.put(RuntimeData.REGISTRY_STACK_LIMIT,
          Integer.toString(item.components().getOrDefault(DataComponents.MAX_STACK_SIZE, 1)));
      try {
        data.put(RuntimeData.DEFAULT_STACK_LIMIT, Integer.toString(new ItemStack(item).getMaxStackSize()));
        final var owner = item.getClass().getMethod("getMaxStackSize", ItemStack.class).getDeclaringClass();
        data.put(RuntimeData.COMPONENT_STACK_LIMIT,
            Boolean.toString(owner == net.neoforged.neoforge.common.extensions.IItemExtension.class));
      } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
        // A mod may require additional context for a custom stack limit.
      }
      data.put("localizationKey", item.getDescriptionId());
      data.put("blockItem", Boolean.toString(item instanceof BlockItem));
      if (item instanceof BlockItem blockItem) data.put("blockId", blocks.getKey(blockItem.getBlock()).toString());
      row(output, Kind.ITEM, items, item, item.getDescription().getString(), data, Map.of());
    }));
    blocks.forEach(block -> jobs.add(() -> {
      final var properties = new TreeMap<String, List<String>>();
      for (final var property : block.getStateDefinition().getProperties()) {
        properties.put(property.getName(), values(property));
      }
      row(output, Kind.BLOCK, blocks, block, block.getName().getString(),
          Map.of("localizationKey", block.getDescriptionId(),
              "hasBlockItem", Boolean.toString(blocksWithItems.contains(block))), properties);
    }));
    fluids.forEach(fluid -> jobs.add(() -> {
      final var data = new HashMap<String, String>();
      data.put("isSource", Boolean.toString(fluid.defaultFluidState().isSource()));
      if (fluid instanceof FlowingFluid flowing) {
        data.put("source", Boolean.toString(flowing.getSource() == fluid));
        data.put("flowing", Boolean.toString(flowing.getFlowing() == fluid));
        data.put("sourceFluid", fluids.getKey(flowing.getSource()).toString());
        data.put("flowingFluid", fluids.getKey(flowing.getFlowing()).toString());
      }
      final var description = fluid.getFluidType().getDescription();
      if (description.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text) {
        data.put("localizationKey", text.getKey());
      }
      row(output, Kind.FLUID, fluids, fluid, description.getString(), data, Map.of());
    }));
    final var recipeTypes = BuiltInRegistries.RECIPE_TYPE;
    final var gregTech = new GregTechRecipeTypeMetadata();
    recipeTypes.forEach(type -> jobs.add(() -> {
      final String id = recipeTypes.getKey(type).toString();
      final var extras = gregTech.recognizes(type) ? gregTech.describe(type) : Map.<String, String>of();
      row(output, Kind.RECIPE_TYPE, recipeTypes, type, gregTech.displayName(id, extras), extras, Map.of());
    }));
    final var serializers = BuiltInRegistries.RECIPE_SERIALIZER;
    serializers.forEach(serializer -> jobs.add(() -> {
      final var details = new java.util.HashMap<String, String>();
      details.put("format", "json-codec");
      try (var keys = serializer.codec().keys(com.mojang.serialization.JsonOps.INSTANCE)) {
        final var hints = keys.limit(64).filter(value -> value.isJsonPrimitive() && value.getAsJsonPrimitive().isString())
            .map(com.google.gson.JsonElement::getAsString).distinct().sorted().toList();
        details.put("codecKeyHints", dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(hints));
      } catch (RuntimeException | LinkageError unavailable) {
        details.put("codecKeyDiagnostic", unavailable.getClass().getSimpleName());
      }
      row(output, Kind.RECIPE_SERIALIZER, serializers, serializer, serializers.getKey(serializer).toString(), details, Map.of());
    }));
    tags(items, Kind.ITEM, tagJobs, tags);
    tags(blocks, Kind.BLOCK, tagJobs, tags);
    tags(fluids, Kind.FLUID, tagJobs, tags);
    final var chemicals = BuiltInRegistries.REGISTRY.get(CHEMICALS);
    if (chemicals != null) chemicals(chemicals, jobs, tagJobs, output, tags);
    final String world = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize().toString();
    final var biomes = registry.registryOrThrow(Registries.BIOME);
    biomes.forEach(biome -> jobs.add(() -> {
      final var id = Objects.requireNonNull(biomes.getKey(biome));
      final var key = "biome." + id.getNamespace() + "." + id.getPath().replace('/', '.');
      row(output, Kind.BIOME, biomes, biome, id.toString(), Map.of("world", world, "localizationKey", key), Map.of());
    }));
    tags(biomes, Kind.BIOME, tagJobs, tags);
    server.getAllLevels().forEach(level -> jobs.add(() -> {
      final var id = level.dimension().location().toString();
      output.accept(new dev.recipeeditor.companionprotocol.RuntimeData.Registry(Kind.DIMENSION, id, id,
          level.getClass().getName(), Map.of("world", world), Map.of()));
    }));
  }

  private <T> void chemicals(final Registry<T> registry, final List<Runnable> jobs, final List<Runnable> tagJobs,
                             final Consumer<RuntimeData.Registry> output, final Consumer<Tag> tags) {
    registry.forEach(value -> jobs.add(() -> {
      final var id = registry.getKey(value);
      if (id == null || id.equals(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("mekanism", "empty"))) return;
      var data = new HashMap<String, String>();
      data.put("registry", CHEMICALS.toString());
      try {
        // Mekanism is optional.
        var chemical = Class.forName("mekanism.api.chemical.Chemical", false, value.getClass().getClassLoader());
        if (chemical.isInstance(value)) {
          var icon = chemical.getMethod("getIcon").invoke(value);
          if (icon instanceof net.minecraft.resources.ResourceLocation sprite) data.put("icon", sprite.toString());
          int rgb = (int) chemical.getMethod("getTint").invoke(value);
          data.put("tintColor", "%08x".formatted(0xff000000 | rgb));
        }
      } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
        // Older chemical APIs still expose a registry ID.
      }
      row(output, Kind.CHEMICAL, registry, value, id.toString(), data, Map.of());
    }));
    tags(registry, Kind.CHEMICAL, tagJobs, tags);
  }

  private <T> void row(final Consumer<dev.recipeeditor.companionprotocol.RuntimeData.Registry> output,
                       final Kind kind, final Registry<T> registry,
                       final T value, final String name, final Map<String, String> extras,
                       final Map<String, List<String>> states) {
    final var id = Objects.requireNonNull(registry.getKey(value));
    final var data = new TreeMap<>(extras);
    data.put("namespace", id.getNamespace());
    output.accept(new dev.recipeeditor.companionprotocol.RuntimeData.Registry(kind, id.toString(),
        name, value.getClass().getName(), data, states));
  }

  private <T> void tags(final Registry<T> registry, final Kind kind, final List<Runnable> jobs,
                        final Consumer<Tag> output) {
    registry.getTags().forEach(pair -> jobs.add(() -> output.accept(new Tag(kind, pair.getFirst().location().toString(),
        pair.getSecond().stream().map(holder -> registry.getKey(holder.value()).toString()).sorted().toList()))));
  }

  private <T extends Comparable<T>> List<String> values(final Property<T> property) {
    return property.getPossibleValues().stream().map(property::getName).toList();
  }
}
