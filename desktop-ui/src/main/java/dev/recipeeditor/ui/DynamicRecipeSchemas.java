package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.integrations.ModdedRecipeSchema;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.RecipeTypeDefinition;
import dev.recipeeditor.recipeengine.editor.DynamicRecipeSource;

import java.util.HashMap;
import java.util.Map;

/** Project-local examples. Codec key hints are advisory and never declare required fields. */
final class DynamicRecipeSchemas {
  record Example(String recipeId, String json, boolean loadedCodec, String codecKeys) {
    String evidence() {
      return (loadedCodec ? "Captured from the loaded codec." : "Copied from a matching datapack resource.")
          + (codecKeys.isBlank() ? "" : " Codec key hints: " + codecKeys);
    }
  }

  Map<String, Example> discover(final RecipeIndex visible, final RuntimeData.Snapshot snapshot) {
    final var keyHints = new HashMap<String, String>();
    final var examples = new HashMap<String, Example>();
    for (final var row : snapshot.registries())
      if (row.kind() == RuntimeData.Kind.RECIPE_SERIALIZER && row.metadata().containsKey("codecKeyHints"))
        keyHints.put(row.id(), row.metadata().get("codecKeyHints"));
    final var provenance = new DynamicRecipeSource();
    for (final var recipe : visible.recipes()) {
      final String serializer = recipe.type().displayId();
      if (provenance.isBase(recipe.source(), serializer))
        examples.putIfAbsent(serializer, new Example(recipe.id().toString(), recipe.rawJson(), true,
            keyHints.getOrDefault(serializer, "")));
    }
    if (snapshot.environment().minecraftVersion().equals("1.20.1")) collectDatapackExamples(snapshot, examples);
    return Map.copyOf(examples);
  }

  private void collectDatapackExamples(final RuntimeData.Snapshot snapshot, final Map<String, Example> examples) {
    for (final var observed : snapshot.recipes()) {
      final String serializer = observed.serializer();
      if (!observed.adapter().equals("generic") || examples.containsKey(serializer)
          || serializer.startsWith("gtceu:") || !RecipeTypeDefinition.isRecipe(serializer)
          || ModdedRecipeSchema.declared(serializer)) continue;
      final var candidate = observed.properties().get("datapackLayoutCandidate");
      if (candidate instanceof JsonObject json && new JsonPrimitive(serializer).equals(json.get("type")))
        examples.put(serializer, new Example(observed.id(), json.toString(), false, ""));
    }
  }
}
