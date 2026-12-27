package dev.recipeeditor.forge;

import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import dev.recipeeditor.companionprotocol.RuntimeData;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;
import java.util.Map;

/** Observes the actual loaded object using the observed serializers' public APIs. */
final class ModdedRecipeObservation implements RuntimeRecipeAdapter {
  private static final String AD_ASTRA = "earth.terrarium.adastra.common.recipes.machines.";
  private final Map<String, String> types = Map.of(
      AD_ASTRA + "CompressingRecipe", "ad_astra:compressing",
      AD_ASTRA + "AlloyingRecipe", "ad_astra:alloying",
      AD_ASTRA + "CryoFreezingRecipe", "ad_astra:cryo_freezing",
      "appeng.recipes.handlers.ChargerRecipe", "ae2:charger");

  @Override public boolean supports(final Recipe<?> recipe) {
    final String type = types.get(recipe.getClass().getName());
    return type != null && type.equals(java.util.Objects.toString(ForgeRegistries.RECIPE_SERIALIZERS.getKey(recipe.getSerializer())));
  }

  @Override public RuntimeData.Recipe convert(final Recipe<?> recipe, final RegistryAccess registries) {
    final var fallback = new GenericRecipeAdapter();
    final String type = types.get(recipe.getClass().getName());
    try {
      final var payload = type.startsWith("ad_astra:") ? adAstra(recipe, registries) : charger(recipe);
      payload.addProperty("type", type);
      final var properties = new JsonObject();
      properties.add("codecPayload", payload);
      return fallback.metadata(recipe, "verified-modded-forge-1.20.1", RuntimeData.Support.PARTIALLY_SUPPORTED,
          properties, List.of("Loaded serializer payload; original pack or script ownership is unknown."));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      var original = fallback.convert(recipe, registries);
      var notes = new java.util.ArrayList<>(original.diagnostics());
      notes.add("Serializer probe failed for " + type + ": " + dev.recipeeditor.companionserver.MaterialApi.reason(unavailable));
      return fallback.metadata(recipe, original.adapter(), original.status(), original.properties(), notes);
    }
  }

  @SuppressWarnings("unchecked")
  private JsonObject adAstra(final Recipe<?> recipe, final RegistryAccess registries) throws ReflectiveOperationException {
    final var codec = (Codec<Recipe<?>>) recipe.getClass().getMethod("codec", ResourceLocation.class).invoke(null, recipe.getId());
    return codec.encodeStart(RegistryOps.create(JsonOps.INSTANCE, registries), recipe)
        .result().orElseThrow().getAsJsonObject();
  }

  private JsonObject charger(final Recipe<?> recipe) throws ReflectiveOperationException {
    final var clazz = recipe.getClass();
    final var ingredient = (Ingredient) clazz.getMethod("getIngredient").invoke(recipe);
    final var stack = (ItemStack) clazz.getMethod("getResultItem").invoke(recipe);
    if (ingredient.isEmpty() || stack.isEmpty() || stack.getCount() != 1 || stack.hasTag())
      throw new IllegalArgumentException("Charger stack has no verified JSON mapping");
    final var payload = new JsonObject();
    payload.add("ingredient", ingredient.toJson());
    final var result = new JsonObject();
    result.addProperty("item", java.util.Objects.requireNonNull(ForgeRegistries.ITEMS.getKey(stack.getItem())).toString());
    payload.add("result", result);
    return payload;
  }
}
