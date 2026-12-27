package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.RuntimeData;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.material.*;
import net.neoforged.fml.ModList;
import net.minecraft.core.registries.BuiltInRegistries;

import net.minecraft.resources.ResourceLocation;
import java.util.*;
import java.util.function.Consumer;

public final class GregTechMaterialCollector extends dev.recipeeditor.companionserver.MaterialCollector {
  private final net.minecraft.core.RegistryAccess registries;

  GregTechMaterialCollector(net.minecraft.core.RegistryAccess registries) { this.registries = registries; }

  public List<Runnable> jobs(final Consumer<RuntimeData.Material> output, final List<String> diagnostics) {
    if (!ModList.get().isLoaded("gtceu")) {
      diagnostics.add("Materials: GTCEu is not installed");
      return List.of();
    }
    final String version = ModList.get().getModContainerById("gtceu").orElseThrow().getModInfo().getVersion().toString();
    return schedule(version, true, ItemLike.class, ResourceLocation.class, output, diagnostics);
  }

  @Override protected void registrations(Consumer<Object> items, Consumer<Object> blocks) {
    BuiltInRegistries.ITEM.forEach(items);
    BuiltInRegistries.BLOCK.forEach(blocks);
  }

  @Override protected String resource(Object value, RuntimeData.Kind kind) {
    return (kind == RuntimeData.Kind.ITEM ? BuiltInRegistries.ITEM.getKey((net.minecraft.world.item.Item) value)
        : BuiltInRegistries.BLOCK.getKey((net.minecraft.world.level.block.Block) value)).toString();
  }

  @Override protected String display(Object value, Map<String, String> metadata) {
    var component = (Component) value;
    metadata.put("nameComponent", Component.Serializer.toJson(component, registries));
    return component.getString();
  }

  @Override protected Object parent(Object value) {
    return value instanceof net.minecraft.core.Holder<?> holder ? holder.value() : value;
  }

  @Override protected void addFluid(List<RuntimeData.MaterialForm> forms, String prefix, Object value) {
    if (value instanceof Fluid fluid) {
      registered(forms, prefix, fluid);
      if (fluid instanceof FlowingFluid flowing) registered(forms, prefix + "/flowing", flowing.getFlowing());
    }
  }

  private void registered(final List<RuntimeData.MaterialForm> values, final String prefix, final Fluid fluid) {
    final var id = BuiltInRegistries.FLUID.getKey(fluid);
    if (id != null && !id.toString().equals("minecraft:empty") && BuiltInRegistries.FLUID.get(id) == fluid)
      values.add(new RuntimeData.MaterialForm(prefix, RuntimeData.Kind.FLUID, id.toString()));
  }

}
