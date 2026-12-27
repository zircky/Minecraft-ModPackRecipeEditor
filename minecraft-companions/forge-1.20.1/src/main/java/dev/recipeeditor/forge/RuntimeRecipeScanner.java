package dev.recipeeditor.forge;

import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.companionprotocol.RuntimeData;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraftforge.fml.ModList;

import java.util.*;
import java.util.function.Consumer;

public final class RuntimeRecipeScanner {
  public List<Runnable> jobs(final MinecraftServer server, final Consumer<RuntimeData.Recipe> output, final List<String> diagnostics) {
    return jobs(server, output, diagnostics, false);
  }

  List<Runnable> jobs(final MinecraftServer server, final Consumer<RuntimeData.Recipe> output, final List<String> diagnostics,
                      final boolean gregTechOnly) {
    final var adapters = new ArrayList<RuntimeRecipeAdapter>();
    final var recipes = new LinkedHashMap<String, Recipe<?>>();
    final var variants = new LinkedHashMap<String, List<Recipe<?>>>();
    final var managerIds = new HashSet<String>();
    if (ModList.get().isLoaded("gtceu")) {
      try {
        final var gt = new GregTechRuntimeRecipeAdapter();
        adapters.add(gt);
        diagnostics.add(gt.report());
        addManagerRecipes(server, recipes, managerIds, gregTechOnly ? gt::supports : recipe -> true);
        for (final var recipe : gt.additionalRecipes()) {
          final String id = recipe.getId().toString();
          final var old = recipes.putIfAbsent(id, recipe);
          if (old != null && old != recipe) {
            final var alternatives = variants.computeIfAbsent(id, key -> new ArrayList<>());
            if (alternatives.stream().noneMatch(value -> value == recipe)) alternatives.add(recipe);
            if (alternatives.size() > 64) throw new IllegalStateException("Runtime variant count exceeds 64 for " + id);
          }
        }
      } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
        if (gregTechOnly) throw new IllegalStateException("GTCEu recipe collection incomplete", unavailable);
        diagnostics.add("Recipe probes: [PARTIAL] GT enumeration unavailable: " + unavailable.getClass().getSimpleName() + " " + unavailable.getMessage());
      }
    } else diagnostics.add("GTCEu absent; GT runtime collection not performed");
    if (!gregTechOnly && managerIds.isEmpty()) addManagerRecipes(server, recipes, managerIds, recipe -> true);
    adapters.add(new VanillaRecipeAdapter());
    adapters.add(new ModdedRecipeObservation());
    adapters.add(new GenericRecipeAdapter());
    variants.forEach((id, values) -> diagnostics.add("Runtime ID " + id + " has " + values.size() + " additional category/proxy definitions; variants retained, machine winner not inferred"));
    final var jobs = new ArrayList<Runnable>();
    var unavailableSerializers = new HashSet<String>();
    recipes.forEach((id, recipe) -> jobs.add(() -> {
      final var primary = convert(recipe, server, adapters);
      final var properties = primary.properties();
      final var notes = new ArrayList<>(primary.diagnostics());
      for (String note : notes)
        if (note.startsWith("Serializer probe failed") && unavailableSerializers.add(primary.serializer()))
          diagnostics.add("Recipe probes: [PARTIAL] " + note);
      if (primary.serializer().equals("bloodmagic:soulforge")
          && primary.runtimeClass().equals("wayoftime.bloodmagic.recipe.RecipeTartaricForge"))
        stack(recipe).ifPresent(result -> properties.add("observedOutputStack", ProtocolCodec.GSON.toJsonTree(result)));
      if (primary.adapter().equals("generic") && !primary.type().startsWith("gtceu:") && !primary.serializer().startsWith("gtceu:")
          && !primary.runtimeClass().startsWith("com.gregtechceu.gtceu."))
        candidate(recipe, server, primary.serializer()).ifPresent(json -> {
          properties.add("datapackLayoutCandidate", json);
          notes.add("Matching datapack resource is layout evidence. Scripts or reload listeners can change the loaded recipe.");
        });
      final var alternatives = new JsonArray();
      for (final var variant : variants.getOrDefault(id, List.of()))
        alternatives.add(ProtocolCodec.GSON.toJsonTree(convert(variant, server, adapters)));
      if (alternatives.size() > 0) {
        properties.add("runtimeVariants", alternatives);
        notes.add("Additional runtime variants are retained in properties.runtimeVariants; do not infer a universal winner from the primary ID.");
      }
      final String origin = (managerIds.contains(id) ? "Server RecipeManager" : "GTCEu category/proxy collection") + "; original pack/source UNKNOWN";
      output.accept(new RuntimeData.Recipe(primary.id(), primary.type(), primary.serializer(), primary.runtimeClass(), primary.adapter(), alternatives.size() > 0 ? RuntimeData.Support.PARTIALLY_SUPPORTED : primary.status(), properties, origin, notes));
    }));
    return jobs;
  }

  private void addManagerRecipes(final MinecraftServer server, final Map<String, Recipe<?>> recipes,
                                 final Set<String> managerIds, final java.util.function.Predicate<Recipe<?>> filter) {
    for (final var recipe : server.getRecipeManager().getRecipes()) {
      if (!filter.test(recipe)) continue;
      final String id = recipe.getId().toString();
      recipes.put(id, recipe);
      managerIds.add(id);
    }
  }

  private Optional<dev.recipeeditor.companionprotocol.ItemStackDescriptor> stack(final Recipe<?> recipe) {
    try {
      final Object output = recipe.getClass().getMethod("getOutput").invoke(recipe);
      if (!(output instanceof net.minecraft.world.item.ItemStack stack) || stack.isEmpty()) return Optional.empty();
      final var key = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem());
      if (key == null) return Optional.empty();
      final String nbt = stack.hasTag() ? stack.getTag().toString() : "";
      final var format = nbt.isEmpty() ? dev.recipeeditor.companionprotocol.ItemStackDescriptor.PayloadFormat.NONE
          : dev.recipeeditor.companionprotocol.ItemStackDescriptor.PayloadFormat.SNBT;
      return Optional.of(new dev.recipeeditor.companionprotocol.ItemStackDescriptor(key.toString(), stack.getCount(), format, nbt, "1.20.1"));
    } catch (ReflectiveOperationException | IllegalArgumentException unavailable) {
      return Optional.empty();
    }
  }

  private Optional<JsonObject> candidate(final Recipe<?> recipe, final MinecraftServer server, final String serializer) {
    final var id = recipe.getId();
    final var path = new net.minecraft.resources.ResourceLocation(id.getNamespace(), "recipes/" + id.getPath() + ".json");
    try {
      final var resource = server.getResourceManager().getResource(path);
      if (resource.isEmpty()) return Optional.empty();
      try (final var stream = resource.get().open()) {
        final var bytes = stream.readNBytes(8193);
        if (bytes.length > 8192) return Optional.empty();
        final var value = ProtocolCodec.parse(bytes);
        if (value.isJsonObject() && value.getAsJsonObject().has("type") &&
            com.google.gson.JsonPrimitive.class.isInstance(value.getAsJsonObject().get("type")) &&
            serializer.equals(value.getAsJsonObject().get("type").getAsString()))
          return Optional.of(value.getAsJsonObject());
      }
    } catch (java.io.IOException | RuntimeException unavailable) { /* No bounded source evidence. */ }
    return Optional.empty();
  }

  private RuntimeData.Recipe convert(final Recipe<?> recipe, final MinecraftServer server, final List<RuntimeRecipeAdapter> adapters) {
    try {
      return adapters.stream().filter(a -> a.supports(recipe)).findFirst().orElseThrow().convert(recipe, server.registryAccess());
    } catch (RuntimeException | LinkageError failed) {
      return new GenericRecipeAdapter().metadata(recipe, "adapter-failure", RuntimeData.Support.PARTIALLY_SUPPORTED, new JsonObject(), List.of("Conversion failed: " + failed.getClass().getSimpleName()));
    }
  }
}
