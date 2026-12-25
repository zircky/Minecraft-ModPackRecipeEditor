package dev.recipeeditor.integrations.gregtech;

import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.registry.SourceType;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.file.Path;
import java.util.List;

/** The observed 1.21.1 NeoForge codec, independent of the Forge GT7 authoring profile. */
public final class GregTech8Profile {
  public static final String VERSION = "8.0.0-SNAPSHOT+d49b430";
  public static final String KUBEJS = "2101.7.2-build.381";
  public static final String RUNTIME_ADAPTER = "neoforge-1.21.1-codec";
  private static final String DRAFT_METHOD = "GT8 project draft";

  public static boolean snapshotFamily(String version) {
    return version != null && "8.0.0-SNAPSHOT".equals(version.split("\\+", 2)[0]);
  }

  public static boolean platform(IntegrationContext context) {
    return "1.21.1".equals(context.minecraftVersion()) && context.loader() == ModLoaderType.NEOFORGE
        && context.mods().containsKey("gtceu");
  }

  public boolean matches(final IntegrationContext context) {
    return "1.21.1".equals(context.minecraftVersion()) && context.loader() == ModLoaderType.NEOFORGE
        && snapshotFamily(context.mods().get("gtceu"));
  }

  public RecipeSource draftSource(final String recipeId, final String recipeType) {
    return new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), Path.of("unsaved-project.json"),
        "changes/" + recipeId, DRAFT_METHOD + " | " + recipeType);
  }

  public boolean matchesDraft(final RecipeSource source, final String recipeType) {
    return source.type() == SourceType.LOCAL_RESOURCE && ((DRAFT_METHOD + " | " + recipeType).equals(source.discoveryMethod())
        || ("GT8 d49b430 project draft | " + recipeType).equals(source.discoveryMethod()));
  }

  public boolean observes(final RuntimeData.Recipe recipe) {
    return RUNTIME_ADAPTER.equals(recipe.adapter())
        && "com.gregtechceu.gtceu.api.recipe.GTRecipe".equals(recipe.runtimeClass());
  }

  public String copyObserved(final RuntimeData.Recipe recipe) {
    final var properties = recipe.properties();
    final var payload = properties.get("codecPayload");
    if (!observes(recipe) || !recipe.type().equals(recipe.serializer())
        || !recipe.diagnostics().isEmpty() || properties.has("runtimeVariants")
        || payload == null || !payload.isJsonObject()
        || !payload.equals(properties.get("datapackLayoutCandidate")))
      throw new IllegalArgumentException("Complete, unambiguous GT8 machine codec evidence is required");
    final var codec = payload.getAsJsonObject();
    if (!codec.has("type") || !recipe.type().equals(codec.get("type").getAsString()) || !codec.has("category") || !codec.has("duration"))
      throw new IllegalArgumentException("Missing GT8 machine codec fields");
    for (String role : List.of("inputs", "outputs", "tickInputs", "tickOutputs")) {
      if (!codec.has(role)) continue;
      for (var entry : codec.getAsJsonObject(role).entrySet()) {
        if (!entry.getKey().contains(":") || !entry.getValue().isJsonArray())
          throw new IllegalArgumentException("Expected namespaced GT capability array in " + role);
        for (var slot : entry.getValue().getAsJsonArray())
          if (!slot.isJsonObject() || !slot.getAsJsonObject().has("content"))
            throw new IllegalArgumentException("Missing Content wrapper in " + role);
      }
    }
    return codec.toString();
  }

  public String emptyDraft(final String recipeType, final boolean inputEnergy, final boolean outputEnergy) {
    final var root = new JsonObject();
    root.addProperty("type", recipeType);
    root.addProperty("category", recipeType);
    root.addProperty("duration", 1);
    if (inputEnergy) root.add("tickInputs", energy());
    if (outputEnergy) root.add("tickOutputs", energy());
    return root.toString();
  }

  private JsonObject energy() {
    final var energy = new JsonObject();
    final var entry = new JsonObject();
    entry.addProperty("content", 1);
    final var entries = new JsonArray();
    entries.add(entry);
    energy.add("gtceu:eu", entries);
    return energy;
  }
}
