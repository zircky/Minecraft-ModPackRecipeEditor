package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static dev.recipeeditor.recipeengine.RecipeFilterMode.*;
import static org.junit.jupiter.api.Assertions.*;

class RecipeFilterIndexTest {
  private final RegistryIndex empty = new RegistryIndex(List.of());
  private final RecipeIndex originals = new RecipeIndex(List.of(), new TagIndex(List.of()));

  private RecipeDefinition row(String id, String type, SourceType source, String... owners) {
    return new RecipeDefinition(ResourceLocation.parse(id), new RecipeTypeDefinition(type), List.of(), List.of(),
        new RecipeLayout(), List.of(), new RecipeSource(source, List.of(owners), Path.of("fixture"), "", "fixture"),
        "{}", RecipeParseStatus.UNSUPPORTED, List.of());
  }

  private RecipeMergeService.Entry observation(RecipeDefinition recipe, List<RecipeSource> sources) {
    var actual = new RuntimeData.Recipe(recipe.id().toString(), recipe.type().displayId(), "machine:custom",
        "Fixture", "fixture", RuntimeData.Support.SUPPORTED, new JsonObject(), "UNKNOWN", List.of());
    return new RecipeMergeService.Entry(recipe.id(), List.of(), actual, List.of(),
        new RecipeSourceResolver().runtime(recipe.id(), sources, recipe.source()));
  }

  @Test
  void recipeNamespaceWinsOverDifferentSerializerWithoutDoubleCounting() {
    var recipe = row("generated:one", "other:process", SourceType.RUNTIME);
    var index = new RecipeFilterIndex(Stream.of(recipe), empty, originals,
        Map.of(recipe.id(), observation(recipe, List.of())), Set.of("generated", "machine"), id -> false);
    var source = index.select(SOURCE_MOD, "generated", "");
    assertEquals(Set.of("generated"), source.mods().keySet());
    assertEquals("by namespace: serializer machine", source.sourceHint(recipe).strip());
    assertEquals(1, source.bucket().inferred());
    assertTrue(source.bucket().contains(recipe));
    assertEquals(1, index.select(SOURCE_MOD, "", "").bucket().count());
    var namespace = index.select(RECIPE_NAMESPACE, "machine", "");
    assertEquals(Set.of("generated"), namespace.mods().keySet());
    assertEquals("", namespace.mod());
  }

  @Test
  void serializerFallbackUnknownAndMultiModArchivesHaveOneBucketEach() {
    var generated = row("data:one", "other:press", SourceType.RUNTIME);
    var missing = row("unregistered:two", "UNKNOWN", SourceType.RUNTIME);
    var multiple = row("pack:three", "minecraft:crafting_shaped", SourceType.MOD_JAR, "second", "first");
    var matching = row("second:four", "minecraft:crafting_shaped", SourceType.MOD_JAR, "first", "second");
    var index = new RecipeFilterIndex(Stream.of(generated, missing, multiple, matching), empty, originals,
        Map.of(generated.id(), observation(generated, List.of())), Set.of("machine", "first", "second"), id -> false);
    var source = index.select(SOURCE_MOD, "", "");
    assertEquals(4, source.mods().values().stream().mapToInt(RecipeFilterIndex.Bucket::count).sum());
    assertTrue(source.mods().get("machine").contains(generated));
    assertTrue(source.mods().get("UNKNOWN").contains(missing));
    assertTrue(source.mods().get("first").contains(multiple));
    assertTrue(source.mods().get("second").contains(matching));
    assertEquals("", source.sourceHint(generated));
    assertEquals("", source.sourceHint(matching));
  }

  @Test
  void knownProvenanceWinsAndItemOnlyModsHaveNoTypes() {
    var recipe = row("pack:one", "other:process", SourceType.RUNTIME);
    var origin = row("pack:one", "other:process", SourceType.MOD_JAR, "owner");
    var item = new RegistryEntry(ResourceLocation.parse("tools:wrench"), ResourceKind.ITEM, "Wrench", "",
        Map.of(), List.of(), List.of(), DiscoveryConfidence.INFERRED_FROM_RESOURCES, "fixture");
    var index = new RecipeFilterIndex(Stream.of(recipe), new RegistryIndex(List.of(item)), originals,
        Map.of(recipe.id(), observation(recipe, List.of(origin.source()))), Set.of("pack", "machine"), id -> false);
    var selection = index.select(SOURCE_MOD, "tools", "other:process");
    assertEquals(Set.of("tools", "owner"), selection.mods().keySet());
    assertEquals(0, selection.mods().get("owner").inferred());
    assertEquals(0, selection.bucket().count());
    assertTrue(selection.bucket().types().isEmpty());
    assertEquals("", selection.type());
  }

  @Test
  void recalculatesCountsOnRuntimeLoadCreationAndDeletionPreservingValidSelections() {
    var a = row("a:one", "a:mill", SourceType.MOD_JAR, "a");
    var b = row("b:two", "b:press", SourceType.RUNTIME);
    var rows = new PreparedRecipeRows(List.of(a));
    java.util.function.Supplier<RecipeFilterIndex> build = () ->
        new RecipeFilterIndex(rows.candidates("", null), empty, originals, Map.of(), Set.of("a", "b"), id -> false);
    var original = rows.filters(false, build);
    assertSame(original, rows.filters(false, build));
    assertEquals(Set.of("a"), original.select(SOURCE_MOD, "", "").mods().keySet());
    rows.replace(b.id(), List.of(b));
    var merged = rows.filters(false, build);
    assertEquals(2, merged.select(SOURCE_MOD, "", "").bucket().types().size());
    assertEquals("a:mill", merged.select(SOURCE_MOD, "a", "a:mill").type());
    var next = merged.select(SOURCE_MOD, "b", "a:mill");
    assertEquals("", next.type());
    assertEquals(Map.of("b:press", 1), next.bucket().types());
    assertEquals(1, next.bucket().inferred());
    var added = row("b:three", "b:press", SourceType.RUNTIME);
    rows.replace(added.id(), List.of(added));
    assertEquals(2, rows.filters(false, build).select(SOURCE_MOD, "b", "").bucket().count());
    rows.replace(b.id(), List.of());
    assertEquals(1, rows.filters(false, build).select(SOURCE_MOD, "b", "").bucket().count());
  }
}
