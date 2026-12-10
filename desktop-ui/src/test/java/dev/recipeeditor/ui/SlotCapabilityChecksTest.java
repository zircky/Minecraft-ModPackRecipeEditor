package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class SlotCapabilityChecksTest {
  @Test
  void quantityProbeRespectsRegistryAndVariantStackLimits() {
    final var item = new RegistryEntry(ResourceLocation.parse("fixture:output"), ResourceKind.ITEM, "Output", "",
        Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture", ResourceVisual.legacy(List.of()),
        Map.of(dev.recipeeditor.companionprotocol.RuntimeData.REGISTRY_STACK_LIMIT, "64",
            dev.recipeeditor.companionprotocol.RuntimeData.DEFAULT_STACK_LIMIT, "1",
            dev.recipeeditor.companionprotocol.RuntimeData.COMPONENT_STACK_LIMIT, "true"));
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(item)),
        new RecipeIndex(List.of(), new TagIndex(List.of())), List.of(), 0);
    final String raw = "{\"type\":\"twilightforest:drying\",\"result\":{\"id\":\"fixture:output\",\"count\":1}}";
    final var checks = new SlotCapabilityChecks();
    assertEquals(1, SlotCapabilityChecks.quantityLimit(raw, slot(raw), discovery));
    assertEquals(false, checks.probes(raw, slot(raw), discovery).containsKey(SlotCapabilityChecks.Action.QUANTITY));
    final String variant = raw.replace("\"count\":1", "\"count\":1,\"components\":{\"minecraft:max_stack_size\":8}");
    assertEquals(8, SlotCapabilityChecks.quantityLimit(variant, slot(variant), discovery));
    assertEquals(true, checks.probes(variant, slot(variant), discovery).containsKey(SlotCapabilityChecks.Action.QUANTITY));
  }

  @Test
  void startsRareSerializerActionsBeforeExhaustingTheLargerGroup() {
    final var stone = new RegistryEntry(ResourceLocation.parse("minecraft:stone"), ResourceKind.ITEM, "Stone", "",
        Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(stone)),
        new RecipeIndex(List.of(), new TagIndex(List.of())), List.of(), 0);
    final String raw = "{\"type\":\"twilightforest:drying\",\"result\":{\"id\":\"fixture:output\",\"count\":1}}";
    final var model = recipe(raw);
    final var candidates = new ArrayList<SlotValidationBatch.Candidate>();
    for (int i = 0; i < 8; i++) {
      final var id = ResourceLocation.parse("fixture:" + (i == 7 ? "rare" : "common_" + i));
      final var type = i == 7 ? new RecipeTypeDefinition("fixture:rare") : model.type();
      final var sample = new RecipeDefinition(id, type, model.inputs(), model.outputs(), model.layout(),
          model.properties(), model.source(), model.rawJson(), model.status(), model.diagnostics());
      candidates.add(new SlotValidationBatch.Candidate(sample, slot(raw)));
    }
    final var visited = new LinkedHashSet<String>();
    final var completed = new AtomicInteger();
    final var result = new SlotValidationBatch().run(candidates, "a".repeat(64), discovery, new SlotCapabilityChecks(),
        () -> true, (id, mutated) -> {
          visited.add(id);
          return CompletableFuture.completedFuture("");
        }, () -> completed.get() >= 2, completed::set);
    assertEquals(List.of("fixture:common_0", "fixture:rare"), List.copyOf(visited));
    assertEquals(6, result.notRun());
    assertEquals(true, result.coverage().stream().anyMatch(row -> row.contains("fixture:rare / QUANTITY · 1 new responses / 1 candidates")));
  }

  @Test
  void cancellingBatchStopsBeforeTheNextSlotAndRetainsFinishedProofs() {
    final var alternate = new RegistryEntry(ResourceLocation.parse("minecraft:stone"), ResourceKind.ITEM, "Stone", "",
        Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(alternate)),
        new RecipeIndex(List.of(), new TagIndex(List.of())), List.of(), 0);
    final String raw = """
        {"type":"twilightforest:drying","result":{"id":"fixture:output"}}
        """;
    final var candidate = new SlotValidationBatch.Candidate(recipe(raw), slot(raw));
    final var checks = new SlotCapabilityChecks();
    final var progress = new AtomicInteger();
    final String fingerprint = "a".repeat(64);
    final var result = new SlotValidationBatch().run(List.of(candidate, candidate), fingerprint, discovery, checks,
        () -> true, (id, json) -> CompletableFuture.completedFuture(""), () -> progress.get() > 0, progress::set);
    assertEquals(1, result.available());
    assertEquals(1, result.notRun());
    assertEquals(1, progress.get());
    assertEquals(Set.of(SlotCapabilityChecks.Action.REPLACE),
        new SlotCapabilityChecks(checks.snapshot(), () -> {}).available(fingerprint, recipe(raw), slot(raw), discovery, null).join());
  }

  @Test
  void batchReportsCodecRefusalsAndReusesOnlyExactPersistedResponses() {
    final var alternate = new RegistryEntry(ResourceLocation.parse("minecraft:stone"), ResourceKind.ITEM, "Stone", "",
        Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(alternate)),
        new RecipeIndex(List.of(), new TagIndex(List.of())), List.of(), 0);
    final String raw = """
        {"type":"twilightforest:drying","result":{"id":"fixture:unstackable","count":1}}
        """;
    final var samples = List.of(new SlotValidationBatch.Candidate(recipe(raw), slot(raw)));
    final var batch = new SlotValidationBatch();
    final var checks = new SlotCapabilityChecks();
    final String fingerprint = "e".repeat(64);
    final var incomplete = batch.run(samples, fingerprint, discovery, checks, () -> true,
        (id, json) -> CompletableFuture.completedFuture(json.contains("unstackable")
            ? "TimeoutException: Synchronization failed" : ""));
    assertEquals(1, incomplete.accepted());
    assertEquals(1, incomplete.noResponse());
    assertEquals(1, checks.snapshot().size());

    final var notifications = new AtomicInteger();
    final var restored = new SlotCapabilityChecks(checks.snapshot(), notifications::incrementAndGet);
    final var completed = batch.run(samples, fingerprint, discovery, restored, () -> true,
        (id, json) -> CompletableFuture.completedFuture("Stack size exceeds 1"));
    assertEquals(0, completed.available());
    assertEquals(0, completed.accepted());
    assertEquals(1, completed.rejected());
    assertEquals(Map.of("Stack size exceeds 1", 1), completed.reasons());
    assertEquals(2, restored.snapshot().size());
    batch.run(samples, "f".repeat(64), discovery, restored,
        () -> true, (id, json) -> CompletableFuture.completedFuture(""));
    assertEquals(1, notifications.get());
    assertEquals(4, restored.snapshot().size());
    assertEquals(Set.of(), restored.available(fingerprint, recipe(raw), slot(raw), discovery, null).join());
  }

  @Test
  void cachesWitnessesAndDisablesWholeSlotAfterARejectedProbe() {
    final var alternate = new RegistryEntry(ResourceLocation.parse("minecraft:stone"), ResourceKind.ITEM, "Stone", "",
        Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(alternate)),
        new RecipeIndex(List.of(), new TagIndex(List.of())), List.of(), 0);
    final String raw = "{\"type\":\"twilightforest:drying\",\"result\":{\"id\":\"fixture:unstackable\",\"count\":1}}";
    final var recipe = recipe(raw);
    final var slot = slot(raw);
    final var checks = new SlotCapabilityChecks();
    final var requests = new AtomicInteger();
    final java.util.function.BiFunction<String, String, CompletableFuture<String>> validate = (id, candidate) -> {
      requests.incrementAndGet();
      return CompletableFuture.completedFuture(candidate.contains("unstackable") && candidate.contains("\"count\":2")
          ? "Stack size exceeds 1" : "");
    };
    assertEquals(Set.of(), checks.available("pack", recipe, slot, discovery, validate).join());
    assertEquals(Set.of(), checks.available("pack", recipe, slot, discovery, validate).join());
    assertEquals(2, requests.get());

    final String other = raw.replace("unstackable", "stackable_item");
    assertEquals(Set.of(SlotCapabilityChecks.Action.REPLACE, SlotCapabilityChecks.Action.QUANTITY),
        checks.available("pack", recipe(other), slot(other), discovery, validate).join());
    assertEquals(4, requests.get());
    checks.available("different-pack", recipe, slot, discovery, validate).join();
    assertEquals(6, requests.get());
  }

  @Test
  void keeps5707PreviouslyAcceptedSlotsAvailableAfterReopeningOffline() {
    final var alternate = new RegistryEntry(ResourceLocation.parse("minecraft:stone"), ResourceKind.ITEM, "Stone", "",
        Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(alternate)),
        new RecipeIndex(List.of(), new TagIndex(List.of())), List.of(), 0);
    final String raw = "{\"type\":\"twilightforest:drying\",\"result\":{\"id\":\"fixture:output\"}}";
    final var slot = slot(raw);
    final var model = recipe(raw);
    final String fingerprint = "c".repeat(64);
    final var samples = java.util.stream.IntStream.range(0, 5707)
        .mapToObj(i -> new RecipeDefinition(ResourceLocation.parse("fixture:drying/" + i), model.type(), model.inputs(),
            model.outputs(), model.layout(), model.properties(), model.source(), model.rawJson(), model.status(), model.diagnostics()))
        .toList();
    final var checks = new SlotCapabilityChecks();
    for (final var recipe : samples) {
      assertEquals(Set.of(SlotCapabilityChecks.Action.REPLACE), checks.available(fingerprint, recipe, slot, discovery,
          (id, json) -> CompletableFuture.completedFuture("")).join());
    }
    final var reopened = new SlotCapabilityChecks(checks.snapshot(), () -> {});
    assertEquals(5707, samples.stream().filter(recipe ->
        reopened.available(fingerprint, recipe, slot, discovery, null).join().contains(SlotCapabilityChecks.Action.REPLACE)).count());
  }

  @Test
  void checksReopenOfflineOnlyWithMatchingBuildAndWitness() {
    final var alternate = new RegistryEntry(ResourceLocation.parse("minecraft:stone"), ResourceKind.ITEM, "Stone", "",
        Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(alternate)),
        new RecipeIndex(List.of(), new TagIndex(List.of())), List.of(), 0);
    final String raw = "{\"type\":\"twilightforest:drying\",\"result\":{\"id\":\"fixture:stackable\",\"count\":1}}";
    final String fingerprint = "a".repeat(64);
    final var checks = new SlotCapabilityChecks();
    final var expected = Set.of(SlotCapabilityChecks.Action.REPLACE, SlotCapabilityChecks.Action.QUANTITY);
    assertEquals(expected, checks.available(fingerprint, recipe(raw), slot(raw), discovery,
        (id, json) -> CompletableFuture.completedFuture("")).join());
    final var restored = new SlotCapabilityChecks(checks.snapshot(), () -> {});
    assertEquals(expected, restored.available(fingerprint, recipe(raw), slot(raw), discovery, null).join());
    final var replaceOnly = checks.snapshot().stream().filter(check -> check.action().name().equals("REPLACE")).toList();
    assertEquals(Set.of(SlotCapabilityChecks.Action.REPLACE),
        new SlotCapabilityChecks(replaceOnly, () -> {}).available(fingerprint, recipe(raw), slot(raw), discovery, null).join());
    assertEquals(Set.of(), restored.available("b".repeat(64), recipe(raw), slot(raw), discovery, null).join());
    final String different = raw.replace("stackable", "other");
    assertEquals(Set.of(), restored.available(fingerprint, recipe(different), slot(different), discovery, null).join());
  }

  @Test
  void viewerRoleDoesNotEnableMutationWithoutSuccessfulCodecProbe() {
    final var alternate = new RegistryEntry(ResourceLocation.parse("minecraft:honeycomb"), ResourceKind.ITEM, "Honeycomb", "",
        Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(alternate)),
        new RecipeIndex(List.of(), new TagIndex(List.of())), List.of(), 0);
    final String raw = """
        {"type":"enderio:vat_fermenting","right_reagent":"minecraft:sugar","ticks":600}
        """;
    final var inferred = new InferredRecipeSlots(Map.of()).find(JsonParser.parseString(raw).getAsJsonObject()).getFirst();
    final var slot = inferred.withViewerRole(RecipeMachineLayout.Direction.INPUT, true, "");
    final var checks = new SlotCapabilityChecks();
    final var attempts = new AtomicInteger();
    assertEquals(Set.of(), checks.available("pack", recipe(raw), inferred, discovery, (id, json) -> {
      throw new AssertionError("An unverified role must not be probed");
    }).join());
    assertEquals(Set.of(), checks.available("pack", recipe(raw), slot, discovery, (id, json) -> {
      attempts.incrementAndGet();
      assertEquals(JsonParser.parseString(raw.replace("minecraft:sugar", "minecraft:honeycomb")), JsonParser.parseString(json));
      return CompletableFuture.completedFuture("Rejected by installed codec");
    }).join());
    assertEquals(1, attempts.get());
  }

  private InferredRecipeSlots.Slot slot(final String raw) {
    return new InferredRecipeSlots().find(JsonParser.parseString(raw).getAsJsonObject()).getFirst();
  }

  private RecipeDefinition recipe(final String raw) {
    return new RecipeDefinition(ResourceLocation.parse("twilightforest:stale_bread"), new RecipeTypeDefinition("twilightforest:drying"),
        List.of(), List.of(), new RecipeLayout(), List.of(), new RecipeSource(SourceType.RUNTIME, List.of(), Path.of("."), "", "fixture"),
        raw, RecipeParseStatus.PARTIALLY_PARSED, List.of());
  }
}
