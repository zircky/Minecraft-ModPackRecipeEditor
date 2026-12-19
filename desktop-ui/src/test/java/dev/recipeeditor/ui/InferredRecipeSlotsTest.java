package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.SlotKind;
import dev.recipeeditor.recipeengine.RecipeSlotContent;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeLayout;
import dev.recipeeditor.recipeengine.RecipeParseStatus;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.RecipeTypeDefinition;
import dev.recipeeditor.recipeengine.RecipeMachineLayout;
import dev.recipeeditor.registry.SourceType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class InferredRecipeSlotsTest {
  private final InferredRecipeSlots inference = new InferredRecipeSlots();

  @Test
  void projectsMekanismChemicalTagsAndStacksWithoutTreatingThemAsFluids() {
    final var root = JsonParser.parseString("""
        {"type":"mekanism:rotary","chemical_input":{"amount":1,"tag":"mekanism:bio"},
         "chemical_output":{"amount":2,"id":"mekanism:brine"},"fluid_input":{"amount":4,"tag":"c:brine"}}
        """).getAsJsonObject();
    final var slots = new InferredRecipeSlots(Map.of()).find(root);
    assertEquals(List.of(SlotKind.CHEMICAL, SlotKind.CHEMICAL, SlotKind.FLUID),
        slots.stream().map(InferredRecipeSlots.Slot::kind).toList());
    assertEquals(List.of(Direction.INPUT, Direction.OUTPUT, Direction.INPUT), slots.stream().map(InferredRecipeSlots.Slot::role).toList());
    assertTrue(slots.getFirst().isTag());
    assertFalse(slots.getFirst().editable());
    final var changed = JsonParser.parseString(slots.getFirst().withUserRole(Direction.INPUT)
        .replace(root.toString(), ResourceLocation.parse("mekanism:diamond"), 7, true));
    final var expected = root.deepCopy();
    expected.getAsJsonObject("chemical_input").addProperty("tag", "mekanism:diamond");
    expected.getAsJsonObject("chemical_input").addProperty("amount", 7);
    assertEquals(expected, changed);
  }

  private InferredRecipeSlots withFixtureContract(final String raw) {
    final var type = JsonParser.parseString(raw).getAsJsonObject().get("type").getAsString();
    final var input = new RecipeRoleContracts.Rule(Direction.INPUT, null, null, false, Map.of());
    final var output = new RecipeRoleContracts.Rule(Direction.OUTPUT, null, null, false, Map.of());
    return new InferredRecipeSlots(Map.of(type, Map.of(
        "input", input, "inputs", input, "ingredients", input, "result", output, "results", output, "tickOutputs", output)));
  }

  @Test
  void mineralSlotsReplaceOnlyTheNestedReferenceAndKeepChance() {
    final var root = JsonParser.parseString("""
        {"type":"immersiveengineering:mineral_mix","ores":[{"chance":0.3,"output":{"tag":"c:ores/tin"}}],
         "spoils":[{"chance":0.7,"output":{"id":"minecraft:gravel"}}],"weight":15}
        """).getAsJsonObject();
    final var slots = inference.find(root);
    assertEquals(List.of("/ores/0", "/spoils/0"), slots.stream().map(InferredRecipeSlots.Slot::pointer).toList());
    assertTrue(slots.stream().allMatch(slot -> slot.role() == Direction.OUTPUT && slot.kind() == SlotKind.ITEM));
    assertTrue(DynamicRecipeEditor.structureOnly("immersiveengineering:mineral_mix", slots.getFirst()));
    assertFalse(DynamicRecipeEditor.structureOnly("immersiveengineering:mineral_mix", slots.getLast()));
    assertTrue(new InferredRecipeSlots(Map.of()).find(root).stream().noneMatch(InferredRecipeSlots.Slot::editable));
    final var replacement = JsonParser.parseString(slots.get(1)
        .replace(root.toString(), ResourceLocation.parse("minecraft:sand"), 1, false)).getAsJsonObject();
    final var expected = root.deepCopy();
    expected.getAsJsonArray("spoils").get(0).getAsJsonObject().getAsJsonObject("output").addProperty("id", "minecraft:sand");
    assertEquals(expected, replacement);
    assertTrue(inference.find(JsonParser.parseString("""
        {"type":"other:recipe","ores":[{"tag":"c:ores/tin"}],"spoils":{"id":"minecraft:gravel"}}
        """).getAsJsonObject()).isEmpty());
  }

  @Test
  void generatorFuelKeepsTheScalarTagAndHasNoQuantityAction() {
    final var root = JsonParser.parseString("""
        {"type":"immersiveengineering:generator_fuel","fluidTag":"c:biodiesel","burnTime":250}
        """).getAsJsonObject();
    final var slot = inference.find(root).getFirst();
    assertEquals("/fluidTag", slot.pointer());
    assertEquals(Direction.INPUT, slot.role());
    assertEquals(SlotKind.FLUID, slot.kind());
    assertTrue(slot.isTag());
    assertTrue(DynamicRecipeEditor.structureOnly("immersiveengineering:generator_fuel", slot));
    assertTrue(DynamicRecipeEditor.structureOnlyMessage("ru_ru").startsWith("Проверено только по структуре"));
    assertEquals("c:biodiesel", slot.reference().toString());
    assertTrue(slot.amountKey().isEmpty());
    final var expected = root.deepCopy();
    expected.addProperty("fluidTag", "c:creosote");
    assertEquals(expected, JsonParser.parseString(slot.replace(root.toString(), ResourceLocation.parse("c:creosote"), 1, true)));
    assertThrows(IllegalArgumentException.class, () -> slot.replace(root.toString(), ResourceLocation.parse("minecraft:water"), 1, false));
  }

  @Test
  void generalNamesAreReadOnlyWithoutRoleEvidence() {
    final var root = JsonParser.parseString("""
        {"type":"fixture:processor","result":{"id":"fixture:result","count":2}}
        """).getAsJsonObject();
    final var result = inference.find(root).getFirst();
    assertEquals(Direction.OUTPUT, result.role());
    assertEquals(InferredRecipeSlots.RoleSource.GENERAL_RULE, result.roleSource());
    assertEquals(InferredRecipeSlots.Confidence.LOW, result.confidence());
    assertFalse(result.editable());
  }

  @Test
  void backpackContractsResolveShapedSymbolsAndCanBeWithheld() {
    final var root = JsonParser.parseString("""
        {"type":"sophisticatedbackpacks:backpack_upgrade","pattern":["A"],
         "key":{"A":{"tag":"fixture:bag"}},"result":{"id":"fixture:upgraded"}}
        """).getAsJsonObject();
    final var confirmed = inference.find(root);
    final var generic = new InferredRecipeSlots(Map.of()).find(root);
    assertEquals(List.of("/key/A", "/result"), confirmed.stream().map(InferredRecipeSlots.Slot::pointer).toList());
    assertEquals(confirmed.stream().map(InferredRecipeSlots.Slot::pointer).toList(),
        generic.stream().map(InferredRecipeSlots.Slot::pointer).toList());
    assertTrue(confirmed.stream().allMatch(slot -> slot.editable()
        && slot.roleSource() == InferredRecipeSlots.RoleSource.SERIALIZER_CONTRACT));
    assertTrue(generic.stream().noneMatch(InferredRecipeSlots.Slot::editable));
  }

  @Test
  void updatesAnIndexedReferenceWithoutRebuildingTheRecipe() {
    final String raw = """
        {"type":"fixture:machine","ingredients":[{"ignored":true},{"tag":"fixture:powders"}],
         "results":[{"id":"fixture:liquid","amount":50,"opaque":{"extra":[1,2]}},
                    {"id":"fixture:solid","count":2,"components":{"fixture:data":true}}]}
        """;
    final var slots = withFixtureContract(raw).find(JsonParser.parseString(raw).getAsJsonObject());
    assertEquals(3, slots.size());
    assertEquals("/ingredients/1", slots.getFirst().pointer());
    assertEquals(Direction.INPUT, slots.getFirst().role());
    final var fluid = slots.get(1);
    assertEquals("/results/0", fluid.pointer());
    assertEquals(Direction.OUTPUT, fluid.role());
    assertEquals(SlotKind.FLUID, fluid.kind());
    assertEquals(SlotKind.ITEM, slots.getLast().kind());
    final var expected = JsonParser.parseString(raw.replace("fixture:liquid", "fixture:replacement").replace("50", "75"));
    assertEquals(expected, JsonParser.parseString(fluid.replace(raw, ResourceLocation.parse("fixture:replacement"), 75, false)));
  }

  @Test
  void preservesAlternativeSlotsAndLeavesAmbiguousAmountsUnmapped() {
    final var raw = JsonParser.parseString("""
        {"input":[[{"item":"fixture:a"},{"item":"fixture:b"}]],
         "output":{"id":"fixture:unknown","amount":100},"settings":{"item":"fixture:metadata"}}
        """).getAsJsonObject();
    final var slots = inference.find(raw);
    assertEquals(1, slots.size());
    assertEquals("/input/0", slots.getFirst().pointer());
    assertFalse(slots.getFirst().editable());
  }

  @Test
  void identifiesTheCodecWrapperAndMutatesOnlyItsInnerValue() {
    final String raw = """
        {"type":"fixture:processor","input":{"ingredient":{"tag":"fixture:oil"},"millibuckets":5},
         "result":[{"item":{"id":"fixture:part","count":2},"chance":0.5}]}
        """;
    final var slots = withFixtureContract(raw).find(JsonParser.parseString(raw).getAsJsonObject());
    final var input = slots.getFirst();
    assertEquals("/input", input.pointer());
    assertEquals("/input/ingredient", input.valuePointer());
    assertEquals(SlotKind.FLUID, input.kind());
    final var result = slots.getLast();
    assertEquals("/result/0", result.pointer());
    assertEquals("/result/0/item", result.valuePointer());
    final var updated = result.replace(raw, ResourceLocation.parse("fixture:replacement"), 3, false);
    assertEquals(JsonParser.parseString(raw.replace("fixture:part", "fixture:replacement").replace("2", "3")),
        JsonParser.parseString(updated));
  }

  @Test
  void ambiguousPatternRemainsPickableAndVerifiedUncraftingPatternProducesOutputs() {
    final String shape = "{\"type\":\"fixture:press\",\"key\":{\"A\":{\"item\":\"fixture:part\"}},\"pattern\":[\"A\"]}";
    final var ambiguous = inference.find(JsonParser.parseString(shape).getAsJsonObject()).getFirst();
    assertEquals(InferredRecipeSlots.Confidence.LOW, ambiguous.confidence());
    assertFalse(ambiguous.editable());
    assertTrue(ambiguous.pickable());
    assertEquals(shape.replace("fixture:part", "fixture:other"),
        ambiguous.replace(shape, ResourceLocation.parse("fixture:other"), 1, false));
    final var uncrafting = inference.find(JsonParser.parseString(shape.replace("fixture:press", "twilightforest:uncrafting")).getAsJsonObject()).getFirst();
    assertEquals(InferredRecipeSlots.Confidence.HIGH, uncrafting.confidence());
    assertEquals(Direction.OUTPUT, uncrafting.role());
    assertTrue(uncrafting.editable());
  }

  @Test
  void namedMachineFieldsKeepCanonicalPathsWithoutGuessingControls() {
    final var entropy = inference.find(JsonParser.parseString("""
        {"type":"ae2:entropy","input":{"fluid":{"id":"minecraft:water"}},
         "output":{"drops":[{"id":"minecraft:snowball"}]}}
        """).getAsJsonObject());
    assertEquals(List.of("/input/fluid", "/output/drops/0"), entropy.stream().map(InferredRecipeSlots.Slot::pointer).toList());
    assertEquals(SlotKind.FLUID, entropy.getFirst().kind());
    final var press = inference.find(JsonParser.parseString("""
        {"type":"ae2:inscriber","ingredients":{"top":{"item":"ae2:logic_processor_press"}}}
        """).getAsJsonObject()).getFirst();
    assertEquals("/ingredients/top", press.pointer());
    assertFalse(press.editable());
  }

  @Test
  void changesSimpleItemInputToTagWithoutRebuildingItsParent() {
    final String raw = "{\"type\":\"fixture:processor\",\"ingredients\":[{\"item\":\"fixture:old\",\"unknown\":true}]}";
    final var slot = withFixtureContract(raw).find(JsonParser.parseString(raw).getAsJsonObject()).getFirst();
    assertTrue(slot.allowsTag());
    assertEquals(JsonParser.parseString("{\"type\":\"fixture:processor\",\"ingredients\":[{\"tag\":\"fixture:replacement\",\"unknown\":true}]}"),
        JsonParser.parseString(slot.replace(raw, ResourceLocation.parse("fixture:replacement"), 1, true)));
  }

  @Test
  void wrappedSlotsKeepSeparateCanonicalReferenceAndQuantityAddresses() {
    final String raw = """
        {"type":"fixture:processor","inputs":{"fixture:item":[
          {"content":{"ingredient":{"item":"fixture:ore"},"count":2,"unknown":true},"chance":0},
          {"content":{"ingredient":{"tag":"fixture:ores"},"count":1}}]},
         "tickOutputs":{"fixture:fluid":[{"content":{"ingredient":{"fluid":"fixture:water"},"amount":15}}]},
         "result":{"id":"fixture:part","count":1}}
        """;
    final var slots = withFixtureContract(raw).find(JsonParser.parseString(raw).getAsJsonObject());
    assertEquals(4, slots.size());
    final var wrapped = slots.getFirst();
    assertEquals("/inputs/fixture:item/0", wrapped.pointer());
    assertEquals("/inputs/fixture:item/0/content/ingredient", wrapped.valuePointer());
    assertEquals(2, wrapped.amount());
    assertEquals(Direction.OUTPUT, slots.get(2).role());
    assertEquals(SlotKind.FLUID, slots.get(2).kind());
    assertEquals("/tickOutputs/fixture:fluid/0", slots.get(2).pointer());
    assertEquals("/result", slots.getLast().pointer());
    final var expected = JsonParser.parseString(raw.replace("fixture:ore\"", "fixture:new_ore\"").replace("\"count\":2", "\"count\":3"));
    assertEquals(expected, JsonParser.parseString(wrapped.replace(raw, ResourceLocation.parse("fixture:new_ore"), 3, false)));
  }

  @Test
  void compositeSelectorsRetainTheirCompleteJsonAndOfferNoUntestedMutation() {
    final var root = JsonParser.parseString("""
        {"ingredients":[
          {"type":"neoforge:intersection","children":[{"item":"fixture:part"},{"tag":"fixture:allowed"}],"unknown":true},
          {"type":"neoforge:components","items":"fixture:part","components":{"fixture:data":{"a":1}},"strict":true},
          {"type":"neoforge:difference","base":{"tag":"fixture:allowed"},"subtracted":{"item":"fixture:part"}},
          {"type":"neoforge:compound","children":[{"item":"fixture:part"},{"item":"fixture:other"}]}]}
        """).getAsJsonObject();
    final var slots = inference.find(root);
    assertEquals(4, slots.size());
    final var kinds = List.of(RecipeSlotContent.Kind.INTERSECTION, RecipeSlotContent.Kind.ITEM,
        RecipeSlotContent.Kind.DIFFERENCE, RecipeSlotContent.Kind.ALTERNATIVES);
    for (int index = 0; index < slots.size(); index++) {
      final var slot = slots.get(index);
      assertFalse(slot.editable());
      assertEquals(root.getAsJsonArray("ingredients").get(index), slot.display());
      assertEquals(kinds.get(index), RecipeSlotContent.parse(slot.display().toString()).kind());
    }
    final var wrapper = new com.google.gson.JsonObject();
    final var content = new com.google.gson.JsonObject();
    content.add("ingredient", slots.getFirst().display());
    wrapper.add("content", content);
    assertTrue(InferredRecipeSlots.containsCompositeSelector(wrapper));
  }

  @Test
  void projectsEnderIoOutputAndFermentationShapesWithoutContracts() {
    final var generic = new InferredRecipeSlots(Map.of());
    final var mill = generic.find(JsonParser.parseString("""
        {"type":"enderio:sag_milling","input":{"item":"minecraft:lapis_ore"},
         "outputs":[{"item":{"id":"minecraft:lapis_lazuli","count":2},"chance":0.5}]}
        """).getAsJsonObject()).getLast();
    assertEquals("/outputs/0", mill.pointer());
    assertEquals("/outputs/0/item", mill.valuePointer());
    assertEquals(2, mill.amount());

    final String vat = """
        {"type":"enderio:vat_fermenting","input":{"tag":"minecraft:water","amount":1000},
         "output":{"id":"enderio:fluid_cloud_seed_still","amount":500},
         "left_reagent":"minecraft:nether_wart","right_reagent":"minecraft:sugar","ticks":600}
        """;
    final var slots = generic.find(JsonParser.parseString(vat).getAsJsonObject());
    assertEquals(List.of(SlotKind.FLUID, SlotKind.FLUID, SlotKind.ITEM, SlotKind.ITEM),
        slots.stream().map(InferredRecipeSlots.Slot::kind).toList());
    assertTrue(slots.stream().noneMatch(InferredRecipeSlots.Slot::editable));
    final var reagent = slots.getLast().withViewerRole(Direction.INPUT, true, "");
    assertEquals(JsonParser.parseString(vat.replace("minecraft:sugar", "minecraft:honeycomb")),
        JsonParser.parseString(reagent.replace(vat, ResourceLocation.parse("minecraft:honeycomb"), 1, false)));
  }

  @Test
  void projectsEngineeringPredicatesFluidTagsAndExplicitByproducts() {
    final String raw = """
        {"type":"immersiveengineering:arc_furnace","input":{"basePredicate":{"tag":"c:ingots/copper"},"count":3},
         "fluid":{"tag":"minecraft:water","amount":125},
         "secondaries":[{"output":{"tag":"c:dusts/wood"},"chance":0.4}],
         "additives":[{"tag":"c:dusts/nickel"}],"slag":{"tag":"c:slag"}}
        """;
    final var slots = new InferredRecipeSlots(Map.of()).find(JsonParser.parseString(raw).getAsJsonObject());
    assertEquals(List.of("/input", "/fluid", "/secondaries/0", "/additives/0", "/slag"),
        slots.stream().map(InferredRecipeSlots.Slot::pointer).toList());
    assertEquals(List.of(Direction.INPUT, Direction.INPUT, Direction.OUTPUT, Direction.INPUT, Direction.OUTPUT),
        slots.stream().map(InferredRecipeSlots.Slot::role).toList());
    assertEquals(SlotKind.FLUID, slots.get(1).kind());
    assertEquals("/secondaries/0/output", slots.get(2).valuePointer());
    final var wrapped = slots.getFirst().withViewerRole(Direction.INPUT, true, "");
    final var updated = wrapped.replace(raw, ResourceLocation.parse("c:ingots/tin"), 5, true);
    assertEquals(JsonParser.parseString(raw.replace("c:ingots/copper", "c:ingots/tin").replace("\"count\":3", "\"count\":5")),
        JsonParser.parseString(updated));
  }

  @Test
  void recognizesFluidExtractorStacksAndKeepsBlockStatesAndAirReadOnly() {
    final String raw = """
        {"type":"industrialforegoing:fluid_extractor","input":{"item":"minecraft:oak_log"},
         "output":{"id":"industrialforegoing:latex","amount":4},
         "result":{"Name":"minecraft:stripped_oak_log","Properties":{"axis":"y"}}}
        """;
    final var projected = new InferredRecipeSlots(Map.of()).find(JsonParser.parseString(raw).getAsJsonObject());
    final var fluid = projected.get(1).withViewerRole(Direction.OUTPUT, true, "");
    assertEquals("/output", fluid.pointer());
    assertEquals(SlotKind.FLUID, fluid.kind());
    assertEquals(4, fluid.amount());
    assertEquals(JsonParser.parseString(raw.replace("industrialforegoing:latex", "minecraft:water").replace(":4", ":8")),
        JsonParser.parseString(fluid.replace(raw, ResourceLocation.parse("minecraft:water"), 8, false)));
    final var block = projected.getLast();
    assertEquals("/result", block.pointer());
    assertEquals(SlotKind.BLOCK, block.kind());
    assertEquals("y", block.display().getAsJsonObject().getAsJsonObject("Properties").get("axis").getAsString());
    assertFalse(block.editable());
    final var air = inference.find(JsonParser.parseString("""
        {"type":"industrialforegoing:fluid_extractor","output":{"id":"industrialforegoing:latex","amount":1},
         "result":{"Name":"minecraft:air"}}
        """).getAsJsonObject()).getLast();
    assertEquals(SlotKind.BLOCK, air.kind());
    assertTrue(air.diagnostic().contains("no replacement block"));
    assertFalse(air.editable());
  }

  @Test
  void projectsToolSoilAndSecondaryOutputsWithTheirCodecAddresses() {
    final String raw = """
        {"type":"fixture:processor","mold":"fixture:mold_rod","soil":{"item":"minecraft:dirt"},
         "strippingSecondaries":[{"tag":"c:dusts/wood"}],
         "secondaries":[{"output":{"id":"minecraft:iron_nugget","count":2},"chance":0.3}]}
        """;
    final var slots = new InferredRecipeSlots(Map.of()).find(JsonParser.parseString(raw).getAsJsonObject());
    assertEquals(List.of("/mold", "/soil", "/strippingSecondaries/0", "/secondaries/0"),
        slots.stream().map(InferredRecipeSlots.Slot::pointer).toList());
    assertEquals(List.of(Direction.AUXILIARY, Direction.AUXILIARY, Direction.OUTPUT, Direction.OUTPUT),
        slots.stream().map(InferredRecipeSlots.Slot::role).toList());
    assertTrue(slots.stream().noneMatch(InferredRecipeSlots.Slot::editable));
    final var mold = slots.getFirst().withViewerRole(Direction.AUXILIARY, true, "");
    assertEquals(JsonParser.parseString(raw.replace("fixture:mold_rod", "fixture:mold_plate")),
        JsonParser.parseString(mold.replace(raw, ResourceLocation.parse("fixture:mold_plate"), 1, false)));
    final var secondary = slots.getLast().withViewerRole(Direction.OUTPUT, true, "");
    assertEquals("/secondaries/0/output", secondary.valuePointer());
    assertEquals(JsonParser.parseString(raw.replace("minecraft:iron_nugget", "minecraft:gold_nugget").replace(":2", ":3")),
        JsonParser.parseString(secondary.replace(raw, ResourceLocation.parse("minecraft:gold_nugget"), 3, false)));
  }

  @Test
  void wrappedViewerUsesNativeLayoutWhenAvailableAndCanFallBackToCodecObservation() {
    final String raw = """
        {"codecPayload":{"type":"gtceu:assembler","inputs":{"gtceu:item":[
          {"content":{"ingredient":{"item":"fixture:part"},"count":1}}]}}}
        """;
    final var id = ResourceLocation.parse("fixture:assembly");
    final var type = new RecipeTypeDefinition("gtceu:assembler");
    final var source = new RecipeSource(SourceType.RUNTIME, List.of(), Path.of("."), "", "fixture");
    final var resolver = new RecipeLayoutResolver();
    final var fallback = new RecipeDefinition(id, type, List.of(), List.of(), new RecipeLayout(), List.of(), source, raw,
        RecipeParseStatus.PARTIALLY_PARSED, List.of());
    assertEquals("inputs · gtceu:item", resolver.resolve(fallback).orElseThrow().machine().orElseThrow().groups().getFirst().label());
    final var nativeLayout = new RecipeMachineLayout(RecipeMachineLayout.Style.BATCH, List.of(), Map.of("fixture", "native"), Optional.empty());
    final var specialized = new RecipeDefinition(id, type, List.of(), List.of(), new RecipeLayout(List.of(), Map.of(), Optional.of(nativeLayout)),
        List.of(), source, raw, RecipeParseStatus.PARTIALLY_PARSED, List.of());
    assertSame(nativeLayout, resolver.resolve(specialized).orElseThrow().machine().orElseThrow());
  }
}
