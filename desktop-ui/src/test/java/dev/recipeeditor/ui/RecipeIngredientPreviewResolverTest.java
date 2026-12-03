package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class RecipeIngredientPreviewResolverTest {
  @Test
  void resolvesNestedMembersAndSubtractsTheExcludedTagWithoutChangingTheIngredient() throws Exception {
    final var included = entry("test:ordinary");
    final var excluded = entry("test:trapped");
    final var tags = new TagIndex(List.of(document("c:chests/wooden",
        "{\"values\":[\"#test:nested\",\"test:ordinary\",{\"id\":\"test:absent\",\"required\":false}]}"),
        document("test:nested", "{\"values\":[\"#c:chests/wooden\",\"test:trapped\"]}"),
        document("c:chests/trapped", "{\"values\":[\"test:trapped\"]}")), new ResourceLayout("data", "recipe"));
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(included, excluded)),
        new RecipeIndex(List.of(), tags), List.of(), 0);
    final String json = """
        {"type":"neoforge:difference","base":{"tag":"c:chests/wooden"},"subtracted":{"tag":"c:chests/trapped"}}
        """;
    final var content = RecipeSlotContent.parse(json);
    assertEquals(RecipeSlotContent.Kind.DIFFERENCE, content.kind());
    assertEquals(ResourceLocation.parse("c:chests/wooden"), content.alternatives().getFirst().id());
    final var choice = new RecipeIngredientPreviewResolver().resolve(content, discovery, ResourceKind.ITEM);
    assertTrue(choice.resolved());
    assertEquals(List.of(included), choice.candidates().stream().map(RecipeIngredientPreviewResolver.Candidate::entry).toList());
    assertEquals(new ResourceJsonReader().read(json), new ResourceJsonReader().read(new IngredientSelectionModel(json).json()));
  }

  @Test
  void distinguishesKnownEmptyTagFromMissingTag() {
    final var tags = new TagIndex(List.of(document("test:empty", "{\"values\":[]}")), new ResourceLayout("data", "recipe"));
    final var discovery = new DiscoveryResult(Path.of("."), new RegistryIndex(List.of()),
        new RecipeIndex(List.of(), tags), List.of(), 0);
    final var resolver = new RecipeIngredientPreviewResolver();
    assertTrue(resolver.resolve(RecipeSlotContent.parse("{\"tag\":\"test:empty\"}"), discovery, ResourceKind.ITEM).resolved());
    assertFalse(resolver.resolve(RecipeSlotContent.parse("{\"tag\":\"test:missing\"}"), discovery, ResourceKind.ITEM).resolved());
  }

  private RegistryEntry entry(final String id) {
    return new RegistryEntry(ResourceLocation.parse(id), ResourceKind.ITEM, id, "", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "test");
  }

  private ResourceDocument document(final String id, final String json) {
    final var tag = ResourceLocation.parse(id);
    return new ResourceDocument(new ResourceSource(SourceType.MOD_JAR, List.of(), Path.of("fixtures.jar"),
        "data/" + tag.namespace() + "/tags/item/" + tag.path() + ".json", "fixture"), json);
  }
}
