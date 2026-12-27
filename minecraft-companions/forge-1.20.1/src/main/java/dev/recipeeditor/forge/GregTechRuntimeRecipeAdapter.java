package dev.recipeeditor.forge;

import dev.recipeeditor.companionprotocol.RuntimeData;
import com.google.gson.*;
import com.mojang.serialization.*;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
import net.minecraftforge.fml.ModList;

import java.util.*;

/**
 * Public read APIs for GTCEu. No setAccessible, writes or network-selected class names.
 * Reflection isolates the optional mod from class linking and keeps the base JAR loadable without GTCEu.
 */
public final class GregTechRuntimeRecipeAdapter implements RuntimeRecipeAdapter {
  private final Class<?> recipeClass, typeClass, categoryClass;
  private final Codec<Object> codec;
  private final Object registry;
  private final boolean legacyCodec;
  private final String adapterId;
  private final GregTechObservedContents observedContents;
  private final Map<String, java.lang.reflect.Field> roleFields = new LinkedHashMap<>();
  private final java.lang.reflect.Field chance, maxChance, tierChanceBoost, capabilityName;

  @SuppressWarnings("unchecked")
  public GregTechRuntimeRecipeAdapter() throws ReflectiveOperationException {
    final String version = ModList.get().getModContainerById("gtceu").orElseThrow().getModInfo().getVersion().toString();
    recipeClass = Class.forName("com.gregtechceu.gtceu.api.recipe.GTRecipe");
    typeClass = Class.forName("com.gregtechceu.gtceu.api.recipe.GTRecipeType");
    categoryClass = Class.forName("com.gregtechceu.gtceu.api.recipe.category.GTRecipeCategory");
    codec = recipeCodec();
    // Keep the 7.1.4 project wire representation when its public fields actually exist.
    // Other builds prefer the runtime codec with independent slot counts.
    observedContents = observedExtractor();
    legacyCodec = codec != null && (version.equals("7.1.4") || observedContents == null) && legacyFields();
    adapterId = legacyCodec ? "gtceu-7.1.4" : "gtceu-runtime-codec";
    if (!legacyCodec) {
      chance = null;
      maxChance = null;
      tierChanceBoost = null;
      capabilityName = null;
    } else {
      for (final String role : List.of("inputs", "outputs", "tickInputs", "tickOutputs"))
        roleFields.put(role, recipeClass.getField(role));
      final var contentClass = Class.forName("com.gregtechceu.gtceu.api.recipe.content.Content");
      chance = contentClass.getField("chance");
      maxChance = contentClass.getField("maxChance");
      tierChanceBoost = contentClass.getField("tierChanceBoost");
      capabilityName = Class.forName("com.gregtechceu.gtceu.api.capability.recipe.RecipeCapability").getField("name");
    }
    registry = Class.forName("com.gregtechceu.gtceu.api.registry.GTRegistries").getField("RECIPE_TYPES").get(null);
  }

  private boolean legacyFields() {
    try {
      for (String role : List.of("inputs", "outputs", "tickInputs", "tickOutputs"))
        if (!Map.class.isAssignableFrom(recipeClass.getField(role).getType())) return false;
      var content = Class.forName("com.gregtechceu.gtceu.api.recipe.content.Content");
      for (String field : List.of("chance", "maxChance", "tierChanceBoost"))
        if (content.getField(field).getType() != int.class) return false;
      recipeClass.getField("recipeCategory");
      categoryClass.getField("registryKey");
      for (String name : List.of("getInputEUt", "getOutputEUt"))
        recipeClass.getMethod(name).getReturnType().getMethod("getTotalEU");
      return Class.forName("com.gregtechceu.gtceu.api.capability.recipe.RecipeCapability")
          .getField("name").getType() == String.class;
    } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
      return false;
    }
  }

  String report() {
    if (legacyCodec) return "Recipe probes: GT legacy public fields and codec available";
    if (codec == null || observedContents == null)
      return "Recipe probes: [PARTIAL] GT " + (codec == null ? "GTRecipeSerializer.CODEC" : "Content accessors") + " unavailable";
    return "Recipe probes: GT codec and Content accessors available. Coverage checked per recipe.";
  }

  @SuppressWarnings("unchecked")
  private Codec<Object> recipeCodec() {
    try {
      return (Codec<Object>) Class.forName("com.gregtechceu.gtceu.api.recipe.GTRecipeSerializer").getField("CODEC").get(null);
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      return null;
    }
  }

  private GregTechObservedContents observedExtractor() {
    try {
      return new GregTechObservedContents(recipeClass);
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      return null;
    }
  }

  @Override
  public boolean supports(final Recipe<?> recipe) {
    return recipeClass.isInstance(recipe);
  }

  public Collection<Recipe<?>> additionalRecipes() throws ReflectiveOperationException {
    final var result = new ArrayList<Recipe<?>>();
    for (final var type : (Iterable<?>) registry) {
      for (final var category : (Set<?>) typeClass.getMethod("getCategories").invoke(type))
        for (final var recipe : (Set<?>) typeClass.getMethod("getRecipesInCategory", categoryClass).invoke(type, category))
          result.add((Recipe<?>) recipe);
      final var proxy = (Map<?, ?>) typeClass.getMethod("getProxyRecipes").invoke(type);
      for (final var values : proxy.values()) for (final var recipe : (List<?>) values) result.add((Recipe<?>) recipe);
    }
    return result;
  }

  private void annotateContents(final Object recipe, final JsonObject properties) throws IllegalAccessException {
    for (final var role : roleFields.entrySet()) {
      final var capabilities = (Map<?, ?>) role.getValue().get(recipe);
      if (!properties.has(role.getKey())) continue;
      for (final var entry : capabilities.entrySet()) {
        final String name = capabilityName.get(entry.getKey()).toString();
        if (!properties.getAsJsonObject(role.getKey()).has(name)) continue;
        final var encoded = properties.getAsJsonObject(role.getKey()).getAsJsonArray(name);
        final var original = (List<?>) entry.getValue();
        if (encoded.size() != original.size()) throw new IllegalStateException("GT content cardinality mismatch");
        for (int index = 0; index < original.size(); index++) {
          final Object content = original.get(index);
          final var json = encoded.get(index).getAsJsonObject();
          json.addProperty("chance", chance.getInt(content));
          json.addProperty("maxChance", maxChance.getInt(content));
          json.addProperty("tierChanceBoost", tierChanceBoost.getInt(content));
          if (role.getKey().endsWith("Inputs") || role.getKey().equals("inputs"))
            json.addProperty("nonConsumableInput", chance.getInt(content) == 0);
        }
      }
    }
  }

  private List<String> messages(final List<String> errors, final String explanation) {
    final var result = new ArrayList<>(errors);
    result.add(explanation);
    return result;
  }

  @Override
  public RuntimeData.Recipe convert(final Recipe<?> recipe, final RegistryAccess registries) {
    if (!legacyCodec) return inspectCodec(recipe, registries);
    try {
      final var conversionDiagnostics = new ArrayList<String>();
      final var encoded = codec.encodeStart(JsonOps.INSTANCE, recipe).resultOrPartial(conversionDiagnostics::add);
      if (encoded.isEmpty())
        return new GenericRecipeAdapter().metadata(recipe, "gtceu-7.1.4", RuntimeData.Support.PARTIALLY_SUPPORTED, new JsonObject(), List.of("GT codec could not represent all loaded properties"));
      final var properties = encoded.get().getAsJsonObject().deepCopy();
      annotateContents(recipe, properties);
      properties.addProperty("sourceJsonAvailable", false);
      final var category = recipeClass.getField("recipeCategory").get(recipe);
      if (category != null)
        properties.addProperty("recipeCategory", categoryClass.getField("registryKey").get(category).toString());
      final Object inputEU = recipeClass.getMethod("getInputEUt").invoke(recipe), outputEU = recipeClass.getMethod("getOutputEUt").invoke(recipe);
      properties.addProperty("inputEUt", (Number) inputEU.getClass().getMethod("getTotalEU").invoke(inputEU));
      properties.addProperty("outputEUt", (Number) outputEU.getClass().getMethod("getTotalEU").invoke(outputEU));
      return new GenericRecipeAdapter().metadata(recipe, "gtceu-7.1.4", RuntimeData.Support.PARTIALLY_SUPPORTED, properties, messages(conversionDiagnostics, "GT codec state preserves item/fluid/tick contents, chance/maxChance/tierChanceBoost, conditions and data. It is not proof of original source or lossless builder reconstruction. chance=0 remains distinct; no flattening into ItemStacks."));
    } catch (ReflectiveOperationException | RuntimeException failure) {
      return new GenericRecipeAdapter().metadata(recipe, "gtceu-7.1.4", RuntimeData.Support.PARTIALLY_SUPPORTED, new JsonObject(), List.of("GT conversion unavailable: " + failure.getClass().getSimpleName()));
    }
  }

  private RuntimeData.Recipe inspectCodec(final Recipe<?> recipe, final RegistryAccess registries) {
    final var notes = new ArrayList<String>();
    final var ops = RegistryOps.create(JsonOps.INSTANCE, registries);
    final var properties = new JsonObject();
    try {
      final var encoded = codec == null ? Optional.<JsonElement>empty() : codec.encodeStart(ops, recipe).resultOrPartial(notes::add);
      if (encoded.isPresent() && encoded.get().isJsonObject()) {
        properties.add("codecPayload", encoded.get());
        if (!notes.isEmpty()) properties.addProperty("partialCodecPayload", true);
      }
    } catch (RuntimeException | LinkageError failure) {
      notes.add("Full GTCEu codec failed: " + failure.getClass().getSimpleName());
    }
    if (observedContents != null) {
      var diagnostics = observedContents.measure(recipe, notes);
      final JsonObject encoded = properties.getAsJsonObject("codecPayload");
      final boolean codecComplete = encoded != null && !properties.has("partialCodecPayload") && coversRoles(encoded, diagnostics);
      if (codecComplete) diagnostics.addProperty("status", "COMPLETE");
      else {
        final var observed = observedContents.capture(recipe, ops, notes);
        properties.add("visualPayload", observed.payload());
        diagnostics = observed.diagnostics();
        diagnostics.addProperty("status", !observed.complete() && observed.payload().size() <= 1 ? "FAILED" : "PARTIAL");
      }
      properties.add("gtExtraction", diagnostics);
    } else notes.add("Direct GTCEu content fields are unavailable in this build");
    notes.add("GTCEu runtime evidence. Editing requires complete codec coverage. Export needs separate validation.");
    return new GenericRecipeAdapter().metadata(recipe, adapterId, RuntimeData.Support.PARTIALLY_SUPPORTED, properties, notes);
  }

  private boolean coversRoles(final JsonObject encoded, final JsonObject observed) {
    for (final String role : List.of("inputs", "outputs", "tickInputs", "tickOutputs")) {
      if (!"COMPLETE".equals(observed.get(role + "Status").getAsString())) return false;
      for (final var entry : observed.getAsJsonObject(role).entrySet()) {
        final int count = entry.getValue().getAsInt();
        if (count == 0) continue;
        if (!encoded.has(role) || !encoded.get(role).isJsonObject()) return false;
        final var group = encoded.getAsJsonObject(role);
        final var slots = group.has(entry.getKey()) ? group.get(entry.getKey()) : group.get(entry.getKey().replaceFirst("^gtceu:", ""));
        if (slots == null || !slots.isJsonArray() || slots.getAsJsonArray().size() != count) return false;
      }
    }
    return true;
  }
}
