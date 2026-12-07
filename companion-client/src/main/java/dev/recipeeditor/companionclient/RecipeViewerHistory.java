package dev.recipeeditor.companionclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.RuntimeData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Reuses observations from an earlier collection of the same installed project. */
public final class RecipeViewerHistory {
  private static final Set<String> VIEWERS = Set.of("emi", "jei", "rei");

  private RecipeViewerHistory() {}

  public static RuntimeData.Snapshot merge(final RuntimeData.Snapshot previous, final RuntimeData.Snapshot current) {
    if (previous == null || !sameProjectEnvironment(previous, current)) return current;
    final var priorById = new HashMap<String, RuntimeData.Recipe>();
    for (final var recipe : previous.recipes()) {
      if (recipe.hasProperty(RecipeViewSlots.CAPABILITY)) priorById.put(recipe.id(), recipe);
    }
    if (priorById.isEmpty()) return current;

    final var refreshedSources = new HashSet<String>();
    for (final var recipe : current.recipes()) {
      if (!recipe.hasProperty(RecipeViewSlots.CAPABILITY)) continue;
      for (final var row : rows(recipe.properties())) {
        final var source = source(row);
        if (VIEWERS.contains(source)) refreshedSources.add(source);
      }
    }

    final var merged = new ArrayList<RuntimeData.Recipe>(current.recipes().size());
    for (final var recipe : current.recipes()) {
      merged.add(retain(priorById.get(recipe.id()), recipe, refreshedSources));
    }
    return current.withViewerCollection(merged, List.of(), current.viewerCollectionFailure().orElse(""));
  }

  private static RuntimeData.Recipe retain(final RuntimeData.Recipe previous, final RuntimeData.Recipe current,
                                           final Set<String> refreshedSources) {
    if (previous == null || !previous.type().equals(current.type()) || !previous.serializer().equals(current.serializer()))
      return current;
    final var old = previous.properties();
    final var next = current.properties();
    if (!(old.get("codecPayload") instanceof JsonObject payload) || !payload.equals(next.get("codecPayload"))
        || old.has("runtimeVariants") || next.has("runtimeVariants")) return current;

    final var observations = rows(next);
    boolean added = false;
    for (final var row : rows(old)) {
      final var source = source(row);
      if (VIEWERS.contains(source) && !refreshedSources.contains(source)) {
        observations.add(row);
        added = true;
      }
    }
    if (!added) return current;
    next.add(RecipeViewSlots.CAPABILITY, observations);
    return new RuntimeData.Recipe(current.id(), current.type(), current.serializer(), current.runtimeClass(), current.adapter(),
        current.status(), next, current.sourceInformation(), current.diagnostics());
  }

  private static JsonArray rows(final JsonObject properties) {
    return properties.get(RecipeViewSlots.CAPABILITY) instanceof JsonArray values ? values : new JsonArray();
  }

  private static String source(final com.google.gson.JsonElement row) {
    if (!(row instanceof JsonObject object)) return "";
    return object.get("source") instanceof com.google.gson.JsonPrimitive name && name.isString() ? name.getAsString() : "";
  }

  private static boolean sameProjectEnvironment(final RuntimeData.Snapshot previous, final RuntimeData.Snapshot current) {
    final var old = previous.environment();
    final var now = current.environment();
    return old.sourceInstance().equals(now.sourceInstance()) && old.minecraftVersion().equals(now.minecraftVersion())
        && old.loader().equals(now.loader()) && old.loaderVersion().equals(now.loaderVersion())
        && Set.copyOf(previous.mods().stream().filter(mod -> !VIEWERS.contains(mod.id())).toList())
            .equals(Set.copyOf(current.mods().stream().filter(mod -> !VIEWERS.contains(mod.id())).toList()))
        && Set.copyOf(previous.tags()).equals(Set.copyOf(current.tags()));
  }
}
