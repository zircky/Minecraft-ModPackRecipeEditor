package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;

/** Runs the same guarded slot probes as the editor and records their results in the project cache. */
final class SlotValidationBatch {
  record Candidate(RecipeDefinition recipe, InferredRecipeSlots.Slot slot) {}
  record Result(int slots, int available, int accepted, int rejected, int noResponse, int notRun, Map<String, Integer> reasons) {}

  Result run(final List<Candidate> candidates, final String fingerprint, final DiscoveryResult discovery,
             final SlotCapabilityChecks checks, final BooleanSupplier connected,
             final BiFunction<String, String, CompletableFuture<String>> validator) {
    final Map<String, Integer> reasons = new TreeMap<>();
    int visited = 0, available = 0, accepted = 0, rejected = 0, noResponse = 0;
    for (final var candidate : candidates) {
      if (!connected.getAsBoolean() || Thread.currentThread().isInterrupted()) break;
      visited++;
      final List<String> responses = java.util.Collections.synchronizedList(new ArrayList<>());
      try {
        final var actions = checks.available(fingerprint, candidate.recipe(), candidate.slot(), discovery, (id, raw) ->
            validator.apply(id, raw).orTimeout(12, TimeUnit.SECONDS).thenApply(diagnostic -> {
              if (!connected.getAsBoolean() || diagnostic.startsWith("Connect and synchronize")
                  || diagnostic.startsWith("The connected instance differs") || diagnostic.startsWith("World or datapacks changed"))
                throw new IllegalStateException("Companion session is no longer available");
              responses.add(diagnostic);
              return diagnostic;
            })).join();
        if (!actions.isEmpty()) available++;
      } catch (CompletionException failed) {
        noResponse++;
        reasons.merge("No exact response · " + failed.getCause().getClass().getSimpleName(), 1, Integer::sum);
      }
      for (final var diagnostic : List.copyOf(responses)) {
        if (diagnostic.isEmpty()) accepted++;
        else {
          rejected++;
          reasons.merge(diagnostic, 1, Integer::sum);
        }
      }
    }
    return new Result(candidates.size(), available, accepted, rejected, noResponse, candidates.size() - visited, Map.copyOf(reasons));
  }
}
