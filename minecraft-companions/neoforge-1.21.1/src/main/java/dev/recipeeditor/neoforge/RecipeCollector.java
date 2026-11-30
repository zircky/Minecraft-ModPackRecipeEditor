package dev.recipeeditor.neoforge;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import dev.recipeeditor.companionprotocol.RuntimeData;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import java.util.*;
import java.util.function.Consumer;

final class RecipeCollector {
    private static final Set<String> VANILLA = Set.of("minecraft:crafting_shaped", "minecraft:crafting_shapeless",
            "minecraft:smelting", "minecraft:blasting", "minecraft:smoking", "minecraft:campfire_cooking",
            "minecraft:stonecutting", "minecraft:smithing_transform", "minecraft:smithing_trim");

    void schedule(final MinecraftServer server, final List<Runnable> jobs, final Consumer<RuntimeData.Recipe> output) {
        final var registries = server.registryAccess();
        server.getRecipeManager().getRecipes().forEach(holder ->
                jobs.add(() -> output.accept(collect(holder, registries))));
    }

    private RuntimeData.Recipe collect(final RecipeHolder<?> holder, final RegistryAccess access) {
        final var recipe = holder.value();
        final var type = Objects.toString(BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType()), "UNKNOWN");
        final var serializer = Objects.toString(BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer()), "UNKNOWN");
        final var data = new JsonObject();
        final var diagnostics = new ArrayList<String>();
        final var ops = RegistryOps.create(JsonOps.INSTANCE, access);
        try {
            Recipe.CODEC.encodeStart(ops, recipe).resultOrPartial(diagnostics::add).ifPresent(payload -> {
                if (payload.isJsonObject()) {
                    data.add("codecPayload", payload);
                    data.add("datapackLayoutCandidate", payload);
                }
            });
        } catch (RuntimeException | LinkageError failure) {
            diagnostics.add("Recipe codec failed: " + failure.getClass().getSimpleName());
        }
        try {
            final var stack = recipe.getResultItem(access);
            if (!stack.isEmpty()) ItemStack.CODEC.encodeStart(ops, stack).result().ifPresent(value -> data.add("result", value));
        } catch (RuntimeException | LinkageError failure) {
            diagnostics.add("Result stack unavailable: " + failure.getClass().getSimpleName());
        }
        final boolean supported = VANILLA.contains(serializer) && !type.equals("UNKNOWN") && data.has("codecPayload")
                && diagnostics.isEmpty();
        final var status = supported ? RuntimeData.Support.SUPPORTED : data.isEmpty()
                ? RuntimeData.Support.UNSUPPORTED : RuntimeData.Support.PARTIALLY_SUPPORTED;
        return new RuntimeData.Recipe(holder.id().toString(), type, serializer, recipe.getClass().getName(),
                supported ? "vanilla-1.21.1" : "neoforge-1.21.1-codec", status, data,
                "Effective RecipeManager definition; declaring source UNKNOWN", diagnostics);
    }
}
