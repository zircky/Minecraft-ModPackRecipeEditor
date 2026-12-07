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
import java.util.function.IntConsumer;

/** Runs the same guarded slot probes as the editor and records their results in the project cache. */
final class SlotValidationBatch {
  record Candidate(RecipeDefinition recipe, InferredRecipeSlots.Slot slot) {}
  record Result(int slots, int available, int accepted, int rejected, int noResponse, int notRun, Map<String, Integer> reasons) {}

  Result run(final List<Candidate> candidates, final String fingerprint, final DiscoveryResult discovery,
             final SlotCapabilityChecks checks, final BooleanSupplier connected,
             final BiFunction<String, String, CompletableFuture<String>> validator) {
    return run(candidates, fingerprint, discovery, checks, connected, validator, () -> false, ignored -> {});
  }

  Result run(final List<Candidate> candidates, final String fingerprint, final DiscoveryResult discovery,
             final SlotCapabilityChecks checks, final BooleanSupplier connected,
             final BiFunction<String, String, CompletableFuture<String>> validator,
             final BooleanSupplier cancelled, final IntConsumer progress) {
    final Map<String, Integer> reasons = new TreeMap<>();
    int visited = 0, available = 0, accepted = 0, rejected = 0, noResponse = 0;
    for (final var candidate : candidates) {
      if (cancelled.getAsBoolean() || !connected.getAsBoolean() || Thread.currentThread().isInterrupted()) break;
      visited++;
      final List<String> responses = java.util.Collections.synchronizedList(new ArrayList<>());
      try {
        final var actions = checks.available(fingerprint, candidate.recipe(), candidate.slot(), discovery, (id, raw) ->
            validator.apply(id, raw).orTimeout(12, TimeUnit.SECONDS).thenApply(diagnostic -> {
              if (!connected.getAsBoolean()) throw new NoExactResponse("Companion disconnected");
              if (sessionDiagnostic(diagnostic)) throw new NoExactResponse(diagnostic);
              responses.add(diagnostic);
              return diagnostic;
            })).join();
        if (!actions.isEmpty()) available++;
      } catch (CompletionException failed) {
        noResponse++;
        final var cause = failed.getCause();
        final var detail = cause instanceof NoExactResponse ? cause.getMessage() : cause.getClass().getSimpleName();
        reasons.merge("No exact response · " + detail, 1, Integer::sum);
      }
      for (final var diagnostic : List.copyOf(responses)) {
        if (diagnostic.isEmpty()) accepted++;
        else {
          rejected++;
          reasons.merge(diagnostic, 1, Integer::sum);
        }
      }
      progress.accept(visited);
    }
    return new Result(candidates.size(), available, accepted, rejected, noResponse, candidates.size() - visited, Map.copyOf(reasons));
  }

  private static boolean sessionDiagnostic(final String diagnostic) {
    return diagnostic.startsWith("Connect and synchronize")
        || diagnostic.startsWith("The connected instance differs")
        || diagnostic.startsWith("World or datapacks changed")
        || diagnostic.startsWith("Open a world")
        || diagnostic.startsWith("IllegalStateException: Synchronize the current world")
        || diagnostic.startsWith("IllegalStateException: Another runtime operation")
        || diagnostic.startsWith("IllegalStateException: Installed Companion")
        || diagnostic.startsWith("TimeoutException:");
  }

  private static final class NoExactResponse extends RuntimeException {
    private NoExactResponse(final String diagnostic) { super(diagnostic); }
  }
}
