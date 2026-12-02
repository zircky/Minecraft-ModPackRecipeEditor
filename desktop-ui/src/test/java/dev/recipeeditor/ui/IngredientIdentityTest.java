package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class IngredientIdentityTest {
  @Test
  void preservesCompatibleChoiceAndResetsIncompatibleChoice() {
    final var state = new IngredientIdentity(discovery(), ResourceKind.ITEM, true);
    state.selectItem(id("test:a"));
    state.tagMode(true);
    assertEquals(2, state.matching().size());
    assertNull(state.location());
    state.selectTag(id("test:a"));
    assertNull(state.location());
    state.selectTag(id("test:shared"));
    state.selectItem(id("test:b"));
    assertEquals(id("test:shared"), state.location());
    state.tagMode(false);
    assertEquals(id("test:b"), state.location());
    state.selectItem(id("test:c"));
    state.tagMode(true);
    assertFalse(state.tagMode());
    assertEquals(id("test:c"), state.location());
  }

  @Test
  void isolatesFluidTagsFromItemTagsAndChecksProjectMembership() {
    final var state = new IngredientIdentity(discovery(), ResourceKind.FLUID, true);
    state.selectItem(id("test:a"));
    state.tagMode(true);
    assertEquals(List.of(id("test:fluids")), state.matching());
    assertEquals(id("test:fluids"), state.location());
    assertFalse(state.validTag(id("test:shared")));
    final var first = discovery();
    final var second = new DiscoveryResult(Path.of("another-project"), first.registry(),
        new RecipeIndex(List.of(), new TagIndex(List.of())), List.of(), 0);
    final var isolated = new IngredientIdentity(second, ResourceKind.FLUID, true);
    isolated.selectItem(id("test:a"));
    assertFalse(isolated.canSelectTag());
    assertFalse(isolated.validTag(id("test:fluids")));
    final var output = new IngredientIdentity(discovery(), ResourceKind.ITEM, false);
    output.selectItem(id("test:a"));
    output.global(true);
    output.tagMode(true);
    assertEquals(id("test:a"), output.location());
  }

  private DiscoveryResult discovery() {
    final var tags = new TagIndex(List.of(
        tag("items/shared", "test:a", "test:b"),
        tag("items/first", "test:a"),
        tag("fluids/fluids", "test:a")));
    return new DiscoveryResult(Path.of("."), new RegistryIndex(List.of(entry("test:a", ResourceKind.ITEM),
        entry("test:b", ResourceKind.ITEM), entry("test:c", ResourceKind.ITEM), entry("test:a", ResourceKind.FLUID))),
        new RecipeIndex(List.of(), tags), List.of(), 0);
  }

  private ResourceDocument tag(final String path, final String... members) {
    final var source = new ResourceSource(SourceType.RUNTIME, List.of(), Path.of("snapshot"),
        "data/test/tags/" + path + ".json", "fixture");
    return new ResourceDocument(source, "{\"values\":[\"" + String.join("\",\"", members) + "\"]}");
  }

  private RegistryEntry entry(final String key, final ResourceKind kind) {
    return new RegistryEntry(id(key), kind, key, "", Map.of(), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
  }

  private ResourceLocation id(final String key) {
    return ResourceLocation.parse(key);
  }
}
