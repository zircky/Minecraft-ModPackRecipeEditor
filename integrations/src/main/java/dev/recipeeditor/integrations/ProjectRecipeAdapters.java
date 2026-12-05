package dev.recipeeditor.integrations;

import dev.recipeeditor.integrations.api.ModdedRecipeAdapterRegistry;
import dev.recipeeditor.integrations.botania.BotaniaRecipeAdapter;

import java.util.List;

/**
 * Composition point for verified static serializers; no runtime JSON is synthesized.
 */
public final class ProjectRecipeAdapters {
  public ModdedRecipeAdapterRegistry registry() {
    final var adapters = new java.util.ArrayList<>(legacy());
    adapters.addAll(modern());
    return new ModdedRecipeAdapterRegistry(adapters);
  }

  ModdedRecipeAdapterRegistry modernRegistry() {
    final var adapters = new java.util.ArrayList<>(modern());
    adapters.add(new MachineRecipeAdapter(java.util.Set.of(ModdedRecipeSchema.INSCRIBER, ModdedRecipeSchema.CHARGER,
        ModdedRecipeSchema.CRAFTING_UNIT_TRANSFORM, EntropyRecipeSchema.TYPE,
        StorageCellDisassemblySchema.TYPE)));
    return new ModdedRecipeAdapterRegistry(adapters);
  }

  ModdedRecipeAdapterRegistry legacyRegistry() {
    return new ModdedRecipeAdapterRegistry(legacy());
  }

  private List<dev.recipeeditor.integrations.api.ModdedRecipeAdapter> legacy() {
    return List.of(new BotaniaRecipeAdapter(), new BloodMagicArrayAdapter(), new MachineRecipeAdapter());
  }

  private List<dev.recipeeditor.integrations.api.ModdedRecipeAdapter> modern() {
    return List.of(new TwilightDryingAdapter(), new SophisticatedUpgradeAdapter());
  }
}
