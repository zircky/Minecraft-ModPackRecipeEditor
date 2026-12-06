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
  void cachesWitnessesAndHidesRejectedQuantityWithoutHidingReplacement() {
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
    assertEquals(Set.of(SlotCapabilityChecks.Action.REPLACE), checks.available("pack", recipe, slot, discovery, validate).join());
    assertEquals(Set.of(SlotCapabilityChecks.Action.REPLACE), checks.available("pack", recipe, slot, discovery, validate).join());
    assertEquals(2, requests.get());

    final String other = raw.replace("unstackable", "stackable_item");
    assertEquals(Set.of(SlotCapabilityChecks.Action.REPLACE, SlotCapabilityChecks.Action.QUANTITY),
        checks.available("pack", recipe(other), slot(other), discovery, validate).join());
    assertEquals(4, requests.get());
    checks.available("different-pack", recipe, slot, discovery, validate).join();
    assertEquals(6, requests.get());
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
