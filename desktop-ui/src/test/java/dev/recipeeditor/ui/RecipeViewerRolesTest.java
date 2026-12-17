package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.recipeeditor.companionclient.RecipeViewerHistory;
import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.RecipeViewSlots.*;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class RecipeViewerRolesTest {
  private static final String SERIALIZER = "fixture:reverse";
  private static final String RAW = """
      {"type":"fixture:reverse","input":{"item":"fixture:part","count":2}}
      """;
  private final InferredRecipeSlots inferred = new InferredRecipeSlots(Map.of());

  @Test
  void truncatedViewerVariantsSurviveTransportWithoutConfirmingRole() {
    final var truncated = Slot.of(Role.INPUT, Kind.ITEM, List.of(new Variant("fixture:part", 2, false)), true);
    final var encoded = ProtocolCodec.GSON.toJson(truncated);
    final var decoded = ProtocolCodec.GSON.fromJson(encoded, Slot.class);
    assertTrue(decoded.hasTruncatedVariants());
    assertEquals(truncated.variants(), decoded.variants());
    assertEquals(0, decoded.amount());
    assertFalse(ProtocolCodec.GSON.toJson(slot(Role.INPUT, 2)).contains("variantsTruncated"));
    assertFalse(slot(snapshot(List.of(recipe(0, RAW, decoded))), RAW).editable());
  }

  @Test
  void singleWitnessConfirmsExistingRecipeButTenAreRequiredForCreation() {
    final var recipes = IntStream.range(0, 10).mapToObj(i -> recipe(i, RAW, slot(Role.INPUT, 2))).toList();
    final var insufficient = new ArrayList<>(recipes.subList(0, 9));
    assertEquals(Direction.INPUT, slot(snapshot(insufficient), RAW).role());
    assertFalse(template(snapshot(insufficient)).editable());
    assertTrue(template(snapshot(recipes)).editable());
    final var slot = slot(snapshot(recipes), RAW);
    assertEquals(Direction.INPUT, slot.role());
    assertEquals(InferredRecipeSlots.RoleSource.EMI_OR_CODEC, slot.roleSource());
    assertTrue(slot.editable());
  }

  @Test
  void twoIndependentViewersMustMatchAndDisagreementDemotesEvenAContract() {
    final var contract = new InferredRecipeSlots(Map.of(SERIALIZER, Map.of("input",
        new RecipeRoleContracts.Rule(Direction.INPUT, null, null, false, Map.of()))));
    final var contradict = recipe(0, RAW, slot(Role.OUTPUT, 2), Source.emi, Role.INPUT);
    final var roles = RecipeViewerRoles.from(snapshot(List.of(contradict)), inferred);
    final var conflict = contract.find(payload(RAW), roles, "fixture:recipe_0").getFirst();
    assertFalse(conflict.editable());
    assertTrue(conflict.diagnostic().contains("EMI and JEI disagree"));

    final var agree = recipe(0, RAW, slot(Role.INPUT, 2), Source.emi, Role.INPUT);
    final var agreed = slot(snapshot(List.of(agree)), RAW);
    assertEquals(Direction.INPUT, agreed.role());
    assertTrue(agreed.editable());
    final var outputOnly = recipe(0, RAW, slot(Role.OUTPUT, 2));
    final var mismatchingContract = contract.find(payload(RAW), RecipeViewerRoles.from(snapshot(List.of(outputOnly)), inferred),
        "fixture:recipe_0").getFirst();
    assertFalse(mismatchingContract.editable());
    assertTrue(mismatchingContract.diagnostic().contains("contradicts serializer contract"));
  }

  @Test
  void viewerCannotOverrideAnExplicitAuxiliaryFieldRole() {
    final var raw = """
        {"type":"fixture:reverse","soil":{"item":"fixture:part","count":2}}
        """;
    final var conflicting = slot(snapshot(List.of(recipe(0, raw, slot(Role.INPUT, 2)))), raw);
    assertEquals(Direction.AUXILIARY, conflicting.role());
    assertFalse(conflicting.editable());
    final var confirmed = slot(snapshot(List.of(recipe(0, raw, slot(Role.CATALYST, 2)))), raw);
    assertTrue(confirmed.editable());
  }

  @Test
  void successiveCollectionsRetainBothSourcesAndRejectStalePayload() {
    final var emi = snapshot(List.of(recipe(0, RAW, slot(Role.INPUT, 2))));
    final var jei = snapshot(List.of(recipe(0, RAW, slot(Role.OUTPUT, 2), Source.jei, null)));
    final var merged = RecipeViewerHistory.merge(emi, jei);
    final var rows = merged.recipes().getFirst().properties().getAsJsonArray(RecipeViewSlots.CAPABILITY);
    assertEquals(2, rows.size());
    final var conflicting = slot(merged, RAW);
    assertFalse(conflicting.editable());
    assertFalse(conflicting.pickable());
    assertFalse(conflicting.withUserRole(Direction.INPUT).pickable());
    assertTrue(conflicting.diagnostic().contains("emi=[INPUT]"));
    assertTrue(conflicting.diagnostic().contains("jei=[OUTPUT]"));
    assertTrue(slot(emi, RAW).pickable());
    assertEquals(2, RecipeViewerHistory.merge(merged, jei).recipes().getFirst().properties()
        .getAsJsonArray(RecipeViewSlots.CAPABILITY).size());

    final var changed = RAW.replace("fixture:part", "fixture:other");
    final var changedJei = snapshot(List.of(recipe(0, changed, slot(Role.OUTPUT, 2), Source.jei, null)));
    assertEquals(1, RecipeViewerHistory.merge(emi, changedJei).recipes().getFirst().properties()
        .getAsJsonArray(RecipeViewSlots.CAPABILITY).size());
  }

  @Test
  void staleViewerHistoryExpiresWhileRecentUnrefreshedEvidenceKeepsItsCaptureTime() {
    final var row = recipe(0, RAW, slot(Role.INPUT, 2), Source.emi, null);
    final var now = java.time.Instant.now();
    final var fresh = snapshot(List.of(row), now.minus(java.time.Duration.ofDays(5)).toString());
    final var stale = snapshot(List.of(row), now.minus(java.time.Duration.ofDays(31)).toString());
    final var next = snapshot(List.of(recipe(0, RAW, List.of())), now.toString());
    final var retained = RecipeViewerHistory.merge(fresh, next);
    final var repeated = RecipeViewerHistory.merge(retained, next);
    final var observations = repeated.recipes().getFirst().property(RecipeViewSlots.CAPABILITY).getAsJsonArray();
    assertEquals(1, observations.size());
    assertEquals(fresh.environment().collectedAt(), observations.get(0).getAsJsonObject().get("historyCapturedAt").getAsString());
    assertEquals(next, RecipeViewerHistory.merge(stale, next));
  }

  @Test
  void coverageCountsSourcesAndMissingRecipesByRuntimeType() {
    final var withBoth = recipe(0, RAW, slot(Role.INPUT, 2), Source.emi, Role.INPUT);
    final var without = recipe(1, RAW, List.of());
    final var row = RecipeViewerCoverage.count(snapshot(List.of(withBoth, without))).getFirst();
    assertEquals(SERIALIZER, row.type());
    assertEquals("EMI + JEI", row.sources());
    assertEquals(1, row.emi());
    assertEquals(1, row.jei());
    assertEquals(1, row.both());
    assertEquals(1, row.missing());
    assertEquals(1, row.either());
    final var summary = RecipeViewerCoverage.summarize(List.of(new RecipeViewerCoverage.Row("fixture:press", 9, 4, 3, 0)), 10);
    assertTrue(summary.contains("With EMI alone · 9 / 10 recipes (90.0%)"));
    assertTrue(summary.contains("With JEI alone · 4 / 10 recipes (40.0%)"));
    assertTrue(summary.contains("Accumulated EMI or JEI · 10 / 10 recipes (100.0%)"));
  }

  @Test
  void anUnrelatedRecipeCannotVetoOrConfirmTheCurrentValue() {
    final var snapshot = snapshot(List.of(recipe(0, RAW, slot(Role.INPUT, 2)), recipe(1, RAW, slot(Role.OUTPUT, 2))));
    assertTrue(slot(snapshot, RAW).editable());
    assertFalse(slot(snapshot(List.of(recipe(0, RAW, slot(Role.OUTPUT, 2)))), RAW).editable());
    assertFalse(slot(snapshot, RAW.replace("fixture:part", "fixture:new_part")).editable());
    assertFalse(template(snapshot).editable());
  }

  @Test
  void explicitFieldNamesResolveResourcesUsedOnBothSidesByOneViewer() {
    final var raw = RAW.replace("\"input\"", "\"output\":{\"item\":\"fixture:part\",\"count\":2},\"input\"");
    final var recipe = recipe(0, raw, List.of(new RecipeViewSlots(Source.jei, "fixture:category", "fixture:recipe_0",
        List.of(slot(Role.INPUT, 2), slot(Role.OUTPUT, 2)))));
    final var projected = inferred.find(payload(raw), RecipeViewerRoles.from(snapshot(List.of(recipe)), inferred), recipe.id());
    assertEquals(List.of(Direction.OUTPUT, Direction.INPUT), projected.stream().map(InferredRecipeSlots.Slot::role).toList());
    assertTrue(projected.stream().allMatch(InferredRecipeSlots.Slot::editable));
  }

  @Test
  void uncraftingKeyCannotBecomeAnInputFromViewerEvidence() {
    final var raw = """
        {"type":"twilightforest:uncrafting","pattern":["A"],"key":{"A":{"item":"fixture:part"}}}
        """;
    final var recipe = recipe(0, raw, slot(Role.INPUT, 1));
    final var contracts = new InferredRecipeSlots();
    final var projected = contracts.find(payload(raw), RecipeViewerRoles.from(snapshot(List.of(recipe)), contracts), recipe.id()).getFirst();
    assertEquals(Direction.OUTPUT, projected.role());
    assertFalse(projected.editable());
    assertFalse(projected.pickable());
    assertEquals(InferredRecipeSlots.Confidence.LOW, projected.confidence());
    final var shape = contracts.find(payload(raw)).getFirst();
    final var key = ProjectSlotRoles.key(recipe.serializer(),shape,payload(raw));
    final var review = RoleConfirmationReview.inspect(key, List.of(recipe), RecipeViewerRoles.from(snapshot(List.of(recipe)), contracts));
    assertEquals(List.of(recipe.id()), review.conflicts(Direction.INPUT));
    assertEquals(List.of(recipe.id()), review.conflicts(Direction.OUTPUT));
  }

  @Test
  void roleConfirmationReviewsOppositeViewerRoleInAnotherRecipeAndWarnsAboutModes() {
    final var press = RAW.replace("fixture:reverse", "ae2:inscriber").replaceFirst("\\{", "{\"mode\":\"press\",");
    final var inscribe = press.replace("\"press\"", "\"inscribe\"");
    final var a = recipe(0, press, slot(Role.INPUT, 2));
    final var b = recipe(1, inscribe, slot(Role.OUTPUT, 2));
    final var captured = snapshot(List.of(a,b));
    final var slot = inferred.find(payload(press)).getFirst();
    final var key = ProjectSlotRoles.key(a.serializer(),slot,payload(press));
    final var review = RoleConfirmationReview.inspect(key,captured.recipes(),RecipeViewerRoles.from(captured,inferred));
    assertEquals(Set.of("mode \"press\"", "mode \"inscribe\""),review.modes());
    assertEquals(List.of(b.id()),review.conflicts(Direction.INPUT));
    assertTrue(review.recipes().getFirst().slots().getFirst().affected());
    assertFalse(review.recipes().getLast().slots().getFirst().affected());
  }

  @Test
  void namedIngredientPositionsAreProjectedWithoutSerializerContracts() {
    final var raw = """
        {"type":"fixture:reverse","ingredients":{"top":{"item":"fixture:part","count":2}}}
        """;
    final var projected = slot(snapshot(List.of(recipe(0, raw, slot(Role.CATALYST, 2)))), raw);
    assertEquals("/ingredients/top", projected.pointer());
    assertEquals(Direction.AUXILIARY, projected.role());
    assertTrue(projected.editable());
  }

  @Test
  void matchesAnExactCompoundSetAndKeepsItsStructureReadOnly() {
    final String raw = """
        {"type":"fixture:reverse","ingredient":{"type":"neoforge:intersection",
          "children":[{"tag":"fixture:ores"},{"tag":"fixture:vein"}]}}
        """;
    final var base = snapshot(List.of(recipe(0, raw, slot(Role.INPUT, 1))));
    final var tags = List.of(
        new RuntimeData.Tag(RuntimeData.Kind.ITEM, "fixture:ores", List.of("fixture:part", "fixture:other")),
        new RuntimeData.Tag(RuntimeData.Kind.ITEM, "fixture:vein", List.of("fixture:part", "fixture:unrelated")));
    final var tagged = new RuntimeData.Snapshot(2, base.snapshotId(), true, base.environment(),
        base.registries(), tags, base.recipes(), base.mods(), base.diagnostics());
    final var projected = slot(tagged, raw);
    assertEquals("/ingredient", projected.pointer());
    assertEquals(InferredRecipeSlots.Confidence.HIGH, projected.confidence());
    assertFalse(projected.editable());
    assertEquals(payload(raw).get("ingredient"), projected.display());
    assertEquals(InferredRecipeSlots.Confidence.LOW, slot(base, raw).confidence());
  }

  @Test
  void mismatchedQuantityAndAmbiguousResourcesRemainReadOnly() {
    final var wrongCount = IntStream.range(0, 10).mapToObj(i -> recipe(i, RAW, slot(Role.INPUT, 1))).toList();
    assertFalse(slot(snapshot(wrongCount), RAW).editable());
    final var doubled = RAW.replace("\"input\"", "\"output\":{\"item\":\"fixture:part\",\"count\":2},\"input\"");
    final var ambiguous = IntStream.range(0, 10).mapToObj(i -> recipe(i, doubled, slot(Role.INPUT, 2))).toList();
    assertFalse(slot(snapshot(ambiguous), doubled).editable());
  }

  private InferredRecipeSlots.Slot slot(final RuntimeData.Snapshot snapshot, final String raw) {
    return inferred.find(payload(raw), RecipeViewerRoles.from(snapshot, inferred), "fixture:recipe_0").getFirst();
  }

  private InferredRecipeSlots.Slot template(final RuntimeData.Snapshot snapshot) {
    return inferred.find(payload(RAW), RecipeViewerRoles.from(snapshot, inferred), "fixture:new_recipe", true).getFirst();
  }

  private static Slot slot(final Role role, final int amount) {
    return Slot.of(role, Kind.ITEM, List.of(new Variant("fixture:part", amount, false)));
  }

  private static RuntimeData.Recipe recipe(final int index, final String raw, final Slot slot) {
    return recipe(index, raw, slot, Source.emi, null);
  }

  private static RuntimeData.Recipe recipe(final int index, final String raw, final Slot slot, final Source source, final Role other) {
    final String id = "fixture:recipe_" + index;
    final var rows = new ArrayList<RecipeViewSlots>();
    rows.add(new RecipeViewSlots(source, "fixture:category", id, List.of(slot)));
    if (other != null) rows.add(new RecipeViewSlots(Source.jei, "fixture:category", id,
        List.of(new Slot(other, slot.kind(), slot.amount(), slot.variants()))));
    return recipe(index, raw, rows);
  }

  private static RuntimeData.Recipe recipe(final int index, final String raw, final List<RecipeViewSlots> rows) {
    final String id = "fixture:recipe_" + index;
    final var properties = new JsonObject();
    properties.add("codecPayload", payload(raw));
    properties.add(RecipeViewSlots.CAPABILITY, ProtocolCodec.GSON.toJsonTree(rows));
    final var serializer = payload(raw).get("type").getAsString();
    return new RuntimeData.Recipe(id, serializer, serializer, "fixture", "fixture",
        RuntimeData.Support.PARTIALLY_SUPPORTED, properties, "fixture", List.of());
  }

  private static JsonObject payload(final String raw) { return JsonParser.parseString(raw).getAsJsonObject(); }

  private static RuntimeData.Snapshot snapshot(final List<RuntimeData.Recipe> recipes) {
    return snapshot(recipes, "test");
  }

  private static RuntimeData.Snapshot snapshot(final List<RuntimeData.Recipe> recipes, final String collectedAt) {
    return new RuntimeData.Snapshot(2, "viewer-tests", true,
        new RuntimeData.Environment("test", "test", "1.21.1", "NEOFORGE", "test", "test", 0, collectedAt),
        List.of(), List.of(), recipes, List.of(), List.of());
  }
}
