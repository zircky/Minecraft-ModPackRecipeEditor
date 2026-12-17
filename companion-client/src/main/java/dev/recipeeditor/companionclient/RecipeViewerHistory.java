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
  private static final String CAPTURED_AT = "historyCapturedAt";
  private static final java.time.Duration MAX_AGE = java.time.Duration.ofDays(30);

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
      for (final var row : rows(recipe)) {
        final var source = source(row);
        if (VIEWERS.contains(source)) refreshedSources.add(source);
      }
    }

    final var now = java.time.Instant.now();
    final var priorCapture = instant(previous.environment().collectedAt(), now);
    final var cutoff = now.minus(MAX_AGE);
    final var merged = new ArrayList<RuntimeData.Recipe>(current.recipes().size());
    for (final var recipe : current.recipes()) {
      merged.add(retain(priorById.get(recipe.id()), recipe, refreshedSources, priorCapture, cutoff));
    }
    return current.withViewerCollection(merged, List.of(), current.viewerCollectionFailure().orElse(""));
  }

  private static RuntimeData.Recipe retain(final RuntimeData.Recipe previous, final RuntimeData.Recipe current,
                                           final Set<String> refreshedSources, final java.time.Instant priorCapture,
                                           final java.time.Instant cutoff) {
    if (previous == null || previous == current || !previous.type().equals(current.type()) || !previous.serializer().equals(current.serializer()))
      return current;
    if (!(previous.property("codecPayload") instanceof JsonObject payload) || !payload.equals(current.property("codecPayload"))
        || previous.hasProperty("runtimeVariants") || current.hasProperty("runtimeVariants")) return current;

    final var retained = new JsonArray();
    for (final var row : rows(previous)) {
      final var source = source(row);
      if (!VIEWERS.contains(source) || refreshedSources.contains(source) || !(row instanceof JsonObject observation)) continue;
      final var savedTime = observation.get(CAPTURED_AT);
      final var captured = savedTime instanceof com.google.gson.JsonPrimitive text && text.isString()
          ? instant(text.getAsString(), priorCapture) : priorCapture;
      if (captured.isBefore(cutoff)) continue;
      observation.addProperty(CAPTURED_AT, captured.toString());
      retained.add(observation);
    }
    if (retained.isEmpty()) return current;
    final var observations = rows(current);
    observations.addAll(retained);
    final var next = current.propertiesWithoutViewer();
    next.add(RecipeViewSlots.CAPABILITY, observations);
    return new RuntimeData.Recipe(current.id(), current.type(), current.serializer(), current.runtimeClass(), current.adapter(),
        current.status(), next, current.sourceInformation(), current.diagnostics());
  }

  private static java.time.Instant instant(final String text, final java.time.Instant fallback) {
    try {
      return java.time.Instant.parse(text);
    } catch (java.time.format.DateTimeParseException invalid) {
      return fallback;
    }
  }

  private static JsonArray rows(final RuntimeData.Recipe recipe) {
    return recipe.property(RecipeViewSlots.CAPABILITY) instanceof JsonArray values ? values : new JsonArray();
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
