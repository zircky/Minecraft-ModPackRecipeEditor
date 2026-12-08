package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeDefinition;

import java.util.ArrayList;
import java.util.LinkedHashSet;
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
  record Result(int slots, int available, int accepted, int rejected, int noResponse, int notRun,
                Map<String, Integer> reasons, List<String> coverage) {}
  private record Stratum(String serializer, SlotCapabilityChecks.Action action) {}
  private static final int MINIMUM = 5;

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
    final var strata = new java.util.LinkedHashMap<Stratum, List<Integer>>();
    for (int i = 0; i < candidates.size() && !cancelled.getAsBoolean(); i++) {
      final var candidate = candidates.get(i);
      for (final var action : checks.probes(candidate.recipe().rawJson(), candidate.slot(), discovery).keySet())
        strata.computeIfAbsent(new Stratum(candidate.recipe().type().displayId(), action), ignored -> new ArrayList<>()).add(i);
    }
    final var order = new LinkedHashSet<Integer>();
    for (int round = 0; round < MINIMUM; round++)
      for (final var indexes : strata.values()) if (round < indexes.size()) order.add(indexes.get(round));
    for (int i = 0; i < candidates.size(); i++) order.add(i);
    final var responsesByStratum = new java.util.concurrent.ConcurrentHashMap<Stratum, Integer>();
    int visited = 0, available = 0, accepted = 0, rejected = 0, noResponse = 0;
    for (final int index : order) {
      if (cancelled.getAsBoolean() || !connected.getAsBoolean() || Thread.currentThread().isInterrupted()) break;
      final var candidate = candidates.get(index);
      visited++;
      final List<String> responses = java.util.Collections.synchronizedList(new ArrayList<>());
      try {
        final var actions = checks.available(fingerprint, candidate.recipe(), candidate.slot(), discovery, (id, raw) ->
            validator.apply(id, raw).orTimeout(12, TimeUnit.SECONDS).thenApply(diagnostic -> {
              if (!connected.getAsBoolean()) throw new NoExactResponse("Companion disconnected");
              if (sessionDiagnostic(diagnostic)) throw new NoExactResponse(diagnostic);
              return diagnostic;
            }), (action, diagnostic) -> {
              responses.add(diagnostic);
              responsesByStratum.merge(new Stratum(candidate.recipe().type().displayId(), action), 1, Integer::sum);
            }).join();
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
    final var coverage = new ArrayList<String>();
    final var serializers = new java.util.TreeSet<String>();
    candidates.forEach(candidate -> serializers.add(candidate.recipe().type().displayId()));
    for (final String serializer : serializers) for (final var action : SlotCapabilityChecks.Action.values()) {
      final var key = new Stratum(serializer, action);
      final int eligible = strata.getOrDefault(key, List.of()).size();
      final int measured = responsesByStratum.getOrDefault(key, 0);
      String detail = eligible == 0 ? " · no eligible slot for this action" : measured == eligible ? ""
          : " · cached, not reached, or no exact response";
      if (eligible > 0 && eligible < MINIMUM) detail += " · fewer than " + MINIMUM + " candidates";
      coverage.add(serializer + " / " + action + " · " + measured + " new responses / " + eligible + " candidates" + detail);
    }
    return new Result(candidates.size(), available, accepted, rejected, noResponse, candidates.size() - visited,
        Map.copyOf(reasons), List.copyOf(coverage));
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
