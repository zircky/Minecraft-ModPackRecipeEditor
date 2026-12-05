package dev.recipeeditor.recipeengine;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.SourceType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class RecipeGroupingServiceTest {
  private final RecipeGroupingService grouping = new RecipeGroupingService();

  @Test
  void groupsStorageCellDisassemblyByTypeAndRetainsIndividualRecipes() {
    final String type = RecipeTypeDefinition.STORAGE_CELL_DISASSEMBLY;
    final var itemCell = recipe("ae2:item_cell", type, item("item_cell_housing", 1, ""));
    final var portable = recipe("ae2:portable_cell", type, item("chest", 1, ""), item("fluid_cell_housing", 1, ""));
    final var unrelated = recipe("test:unrelated", "test:other", portable.outputs().getFirst());
    final var groups = grouping.group(List.of(portable, itemCell, unrelated), true);
    assertEquals(2, groups.size());
    assertTrue(groups.getFirst().groupedByType());
    assertEquals(List.of(itemCell, portable), groups.getFirst().recipes());
    assertEquals(3, grouping.group(List.of(portable, itemCell, unrelated), false).size());
  }

  @Test
  void separatesMachineAndStackIdentityAndOrdersByRecipeId() {
    final var a = recipe("test:a", "test:autoclave", item("chip", 1, ""));
    final var b = recipe("test:b", "test:autoclave", item("chip", 2, "{\"item\":\"test:chip\",\"count\":2}"));
    final var otherMachine = recipe("test:c", "test:assembler", item("chip", 1, ""));
    final var otherItem = recipe("test:d", "test:autoclave", item("same_name", 1, ""));
    final var variants = grouping.group(List.of(b, otherMachine, otherItem, a), true);
    assertEquals(3, variants.size());
    assertEquals(List.of(a, b), variants.getFirst().recipes());
    assertEquals(4, grouping.group(List.of(b, otherMachine, otherItem, a), false).size());
    assertEquals(1, grouping.group(List.of(b), true).getFirst().size());
  }

  @Test
  void groupsByPrimaryOutputAndDistinguishesComponentsAndDynamicResults() {
    final var cobre = item("copper", 1, "");
    final var gold = item("gold", 1, "");
    final var iron = item("iron", 1, "");
    final var a = recipe("test:a", "test:mixer", cobre, gold);
    final var reordered = recipe("test:b", "test:mixer", gold, cobre);
    final var b = recipe("test:c", "test:mixer", cobre, iron);
    final var nbt = recipe("test:d", "test:mixer", item("copper", 1, "{\"nbt\":{\"configuration\":1}}"), gold);
    final var component = recipe("test:e", "test:mixer", item("copper", 1, "{\"components\":{\"test:configuration\":1}}"), gold);
    final var chance = recipe("test:f", "test:mixer", item("copper", 1, "{\"chance\":50,\"maxChance\":100}"), gold);
    final var dynamic = recipe("test:g", "test:mixer", new RecipeOutput.Dynamic("changes with input"));
    final var moreDynamic = recipe("test:h", "test:mixer", new RecipeOutput.Dynamic("changes with input"));
    assertEquals(grouping.key(a), grouping.key(chance));
    assertEquals(grouping.key(a), grouping.key(b));
    assertNotEquals(grouping.key(a), grouping.key(reordered));
    assertEquals(6, grouping.group(List.of(a, reordered, b, nbt, component, chance, dynamic, moreDynamic), true).size());
  }

  @Test
  void ignoresChanceBoostAndAmountAcrossFlatAndWrappedOutputs() {
    final var a = recipe("test:a", "test:autoclave", item("chip", 1,
        "{\"item\":\"test:chip\",\"chance\":2500}"));
    final var b = recipe("test:b", "test:autoclave", item("chip", 4,
        "{\"content\":{\"type\":\"gtceu:sized\",\"count\":4,\"ingredient\":{\"item\":\"test:chip\"}},\"chance\":8500,\"tierChanceBoost\":100}"));
    final var guaranteed = recipe("test:c", "test:autoclave", item("chip", 8, "{\"item\":\"test:chip\",\"count\":8}"));
    final var c = new RecipeDefinition(guaranteed.id(), guaranteed.type(), List.of(new IngredientDefinition.Item(ResourceLocation.parse("test:ore"))),
        guaranteed.outputs(), guaranteed.layout(), List.of(new RecipeProperty("EU/t", "512"), new RecipeProperty("Duration", "500")),
        guaranteed.source(), "{\"duration\":500}", guaranteed.status(), List.of());
    final var groups = grouping.group(List.of(c, b, a), true);
    assertEquals(1, groups.size());
    assertEquals(List.of(a, b, c), groups.getFirst().recipes());
    assertTrue(((RecipeOutput.Fixed) groups.getFirst().recipes().get(1).outputs().getFirst()).rawDetails().contains("8500"));
    assertEquals(grouping.key(a), grouping.key(b));
    assertEquals(grouping.key(a), grouping.key(c));
  }

  @Test
  void groupsMultipleOutputsAndFluidAmountsWhileKeepingNestedVariantFields() {
    final var a = recipe("test:a", "test:mixer", fluid(144), item("dust", 1, "{\"chance\":1000}"));
    final var b = recipe("test:b", "test:mixer", fluid(576), item("dust", 2, "{\"chance\":5000}"), item("byproduct", 3, ""));
    final var nbt = recipe("test:c", "test:mixer", fluid(288), item("dust", 1, "{\"nbt\":{\"chance\":1000}}"));
    final var otherNbt = recipe("test:d", "test:mixer", fluid(288), item("dust", 1, "{\"nbt\":{\"chance\":5000}}"));
    assertEquals(grouping.key(a), grouping.key(b));
    assertNotEquals(grouping.key(nbt), grouping.key(otherNbt));
    assertEquals(3, grouping.group(List.of(a, b, nbt, otherNbt), true).size());
    final var old = grouping.group(List.of(a, nbt), true);
    final var after = grouping.group(List.of(b, nbt), true);
    assertSame(old.get(1), after.get(1));
  }

  private RecipeOutput fluid(final int amount) {
    final var id = ResourceLocation.parse("test:molten_steel");
    return new RecipeOutput.Capability("fluid", new IngredientDefinition.Fluid(id, false, amount, ""),
        "{\"content\":{\"amount\":" + amount + ",\"value\":[{\"fluid\":\"" + id + "\"}]}}");
  }

  private RecipeDefinition recipe(final String id, final String type, final RecipeOutput... results) {
    return new RecipeDefinition(ResourceLocation.parse(id), new RecipeTypeDefinition(type), List.of(), List.of(results),
        new RecipeLayout(), List.of(), new RecipeSource(SourceType.MOD_JAR, List.of("test"), Path.of("test.jar"), id, "fixture"),
        "{}", RecipeParseStatus.PARSED, List.of());
  }

  private RecipeOutput item(final String id, final int amount, final String details) {
    return new RecipeOutput.Fixed(ResourceLocation.parse("test:" + id), amount, false, details);
  }
}
