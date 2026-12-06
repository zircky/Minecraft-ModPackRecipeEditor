package dev.recipeeditor.integrations;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Slot;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.SlotKind;
import dev.recipeeditor.registry.SourceType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class MachineRecipeAdapterTest {
  private final MachineRecipeAdapter adapter = new MachineRecipeAdapter();

  @Test
  void preservesNuclearCraftFluidTagsAmountsAndModifiers() {
    final var recipe = parse("nuclearcraft:centrifuge", """
        {"type":"nuclearcraft:centrifuge","inputFluids":[{"amount":1000,"tag":"forge:aluminum_slurry"}],
         "outputFluids":[{"amount":800,"tag":"forge:aluminum_clean_slurry"},{"amount":50,"tag":"forge:hydrochloric_acid"}],
         "powerModifier":1.0,"radiation":1.0,"timeModifier":1.0}
        """);
    assertEquals(2, recipe.outputs().size());
    assertEquals(1000, assertInstanceOf(IngredientDefinition.Fluid.class, recipe.inputs().getFirst()).amount());
    assertEquals("1.0", adapter.layout(recipe).properties().get("powerModifier"));
    assertTrue(recipe.rawJson().contains("radiation"));
  }

  @Test
  void arcFurnaceSeparatesCatalystAndChancedOutput() {
    final var recipe = parse("bloodmagic:arc", """
        {"type":"bloodmagic:arc","input":{"tag":"forge:sand"},"tool":{"tag":"bloodmagic:arc/hydrate"},
         "output":{"item":"minecraft:clay_ball"},"addedoutput":[{"type":{"item":"minecraft:clay_ball"},"mainchance":0.25,"chance":0.5}]}
        """);
    final var layout = adapter.layout(recipe);
    assertEquals(2, recipe.outputs().size());
    assertTrue(layout.groups().stream().anyMatch(group -> group.direction() == Direction.AUXILIARY));
    assertTrue(layout.properties().containsValue("0.5"));
    final var extra = layout.groups().stream().filter(group -> group.label().equals("addedoutput")).findFirst().orElseThrow().slots().getFirst();
    assertEquals("75%", extra.chanceOverlay());
    assertTrue(extra.annotation().contains("0.25 + tool multiplier × 0.5"));
  }

  @Test
  void usesSeparateCreateAndMekanismOutputProbabilities() {
    final var create = parse("create:crushing", """
        {"ingredients":[{"item":"minecraft:stone"}],"results":[
         {"item":"minecraft:flint","count":2,"chance":0.25},
         {"item":"minecraft:sand","chance":0.85},
         {"item":"minecraft:cobblestone","count":4}]}
        """);
    assertEquals(List.of("25%", "85%", ""), create.layout().machine().orElseThrow().groups().getLast().slots()
        .stream().map(Slot::chanceOverlay).toList());
    final var mekanism = parse("mekanism:sawing", """
        {"input":{"ingredient":{"item":"minecraft:oak_log"}},
         "mainOutput":{"item":"minecraft:oak_planks","count":6},
         "secondaryOutput":{"item":"mekanism:sawdust"},"secondaryChance":0.125}
        """);
    assertEquals(List.of("", "12.5%"), mekanism.layout().machine().orElseThrow().groups().stream()
        .filter(group -> group.direction() == Direction.OUTPUT).flatMap(group -> group.slots().stream())
        .map(Slot::chanceOverlay).toList());
  }

  @Test
  void farmerDelightSelectorsStayInOneSlotAtTheOriginalIndex() {
    final var recipe = parse("farmersdelight:cooking", """
        {"ingredients":[{"tag":"c:bones"},{"type":"neoforge:compound","children":[
          {"item":"minecraft:glow_berries"},{"tag":"c:mushrooms"}]},
          {"type":"neoforge:difference","base":{"tag":"c:foods/vegetable"},
          "subtracted":{"item":"minecraft:melon_slice"}}],"result":{"id":"farmersdelight:bone_broth"}}
        """);
    final var input = recipe.layout().machine().orElseThrow().groups().getFirst();
    assertEquals(3, input.slots().size());
    assertEquals(1, input.slots().get(1).recipeIndex());
    assertEquals(dev.recipeeditor.recipeengine.RecipeSlotContent.Kind.ALTERNATIVES,
        dev.recipeeditor.recipeengine.RecipeSlotContent.parse(input.slots().get(1).rawJson()).kind());
    assertEquals(2, input.slots().getLast().recipeIndex());
    assertEquals(dev.recipeeditor.recipeengine.RecipeSlotContent.Kind.DIFFERENCE,
        dev.recipeeditor.recipeengine.RecipeSlotContent.parse(input.slots().getLast().rawJson()).kind());
  }

  @Test
  void createCompactingDoesNotClassifyNeoForgeFluidSelectorAsItem() {
    final var recipe = parse("create:compacting", """
        {"ingredients":[{"type":"neoforge:tag","amount":100,"tag":"c:honey"}],
         "results":[{"id":"minecraft:honey_block"}]}
        """);
    final var groups = recipe.layout().machine().orElseThrow().groups();
    assertEquals(SlotKind.FLUID, groups.getFirst().slots().getFirst().kind());
    assertEquals(SlotKind.ITEM, groups.getLast().slots().getFirst().kind());
  }

  @Test
  void explicitChemicalAndStageEvidenceDoesNotInferUnknownRegistry() {
    final var layout = adapter.generic("""
        {"stages":[{"inputs":[{"chemical":"test:oxygen","amount":2}],"outputs":[{"item":"minecraft:stone"}]}],
         "inputs":["test:ambiguous"]}
        """).orElseThrow();
    assertEquals(2, layout.groups().size());
    assertEquals(SlotKind.CHEMICAL, layout.groups().getFirst().slots().getFirst().kind());
    assertTrue(layout.groups().getFirst().label().startsWith("Stage 1"));
    assertTrue(adapter.generic("{\"inputs\":[\"test:ambiguous\"]}").isEmpty());
    assertFalse(adapter.supports(ResourceLocation.parse("gtceu:mixer")));
  }

  private RecipeDefinition parse(final String type, final String raw) {
    return adapter.parse(new RecipeParseContext(ResourceLocation.parse("test:recipe"), new RecipeTypeDefinition(type),
        new RecipeSource(SourceType.MOD_JAR, List.of(), Path.of("test.jar"), "test.json", "fixture"), raw)).recipe();
  }
}
