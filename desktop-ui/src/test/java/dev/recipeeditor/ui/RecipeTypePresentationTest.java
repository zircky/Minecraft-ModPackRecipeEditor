package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.JsonParser;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import dev.recipeeditor.registry.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RecipeTypePresentationTest {
  @Test void bundledMachinesKeepLayoutsTierIconsAndScales() throws Exception {
    try (var stream = RecipeTypePresentation.class.getResourceAsStream("recipe-type-presentation.json")) {
      assertNotNull(stream);
      var root = new ObjectMapper().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(stream);
      var catalog = RecipeTypePresentation.parse(root, warning -> fail(warning));
      var machines = new HashMap<String, Set<String>>();
      catalog.forEach((type, row) -> {
        if (row.icon() != null) machines.computeIfAbsent(row.icon().toString(), ignored -> new HashSet<>()).add(type);
      });
      assertEquals(Set.of("astralsorcery:liquid_interaction"), machines.get("astralsorcery:chalice"));
      assertEquals("weight", catalog.get("astralsorcery:liquid_interaction").chanceScale());
      assertEquals(144, machines.values().stream().mapToInt(Set::size).sum());
      assertEquals(139, machines.size());
      machines.values().removeIf(types -> types.size() == 1);
      assertEquals(Map.of(
          "create:deployer", Set.of("create:deploying", "create:sequenced_assembly"),
          "create:mechanical_press", Set.of("create:compacting", "create:pressing"),
          "create:encased_fan", Set.of("create:haunting", "create:splashing"),
          "immersiveengineering:blast_furnace", Set.of("immersiveengineering:blast_furnace", "immersiveengineering:blast_furnace_fuel"),
          "mekanism:chemical_oxidizer", Set.of("mekanism:chemical_conversion", "mekanism:oxidizing")), machines);
      assertEquals(List.of("/left_reagent", "/input", "/right_reagent", "->", "/output"),
          catalog.get("enderio:vat_fermenting").layout());
      assertEquals("immersiveengineering:creosote",
          catalog.get("immersiveengineering:coke_oven").implicitFluids().get("/creosote").id().toString());
      assertEquals("weight", catalog.get("create:sequenced_assembly").chanceScale());
      assertEquals(3, catalog.get("immersiveengineering:bottling_machine").capacity().get("/results"));
      assertTrue(catalog.entrySet().stream().filter(e -> e.getKey().startsWith("gtceu:"))
          .allMatch(e -> "gtDivide".equals(e.getValue().chanceScale())));
      for (String tier : List.of("illumination", "resonance", "luminance", "radiance"))
        assertEquals("astralsorcery:altar_" + tier, catalog.get("astralsorcery:altar_crafting").tierIcons().get(tier).toString());
    }
  }

  @Test void validatesSchemaAndWarnsOnUnknownProperties() throws Exception {
    final var warnings = new ArrayList<String>();
    final var mapper = new ObjectMapper();
    final var data = RecipeTypePresentation.parse(mapper.readTree("""
        {"test:a":{"icon":"test:oven","unknown":1,"chanceScale":"percent","capacity":{"/inputs":3},
          "layout":["/input","->","/output"],"implicitFluids":{"/nested/0":{"id":"test:steam","role":"input"}}}}
        """), warnings::add);
    assertEquals(1, warnings.size());
    assertTrue(warnings.getFirst().contains("unknown"));
    final var value = data.get("test:a");
    assertEquals(Direction.INPUT, value.implicitFluids().get("/nested/0").role());
    final var bundled = RecipeTypePresentation.get("immersiveengineering:coke_oven", "");
    assertSame(value, RecipeTypePresentation.resolve(data, Map.of("test:serializer", bundled), "test:serializer", "test:a"));
    assertSame(bundled, RecipeTypePresentation.resolve(Map.of(), Map.of("test:serializer", bundled, "test:a", value),
        "test:serializer", "test:a"));
    assertEquals(3, value.capacity().get("/inputs"));
    for (String field : List.of("\"capacity\":{\"/input\":0}", "\"layout\":[\"/input\"]",
        "\"chanceScale\":\"bad\"", "\"implicitFluids\":{\"/a\":{\"role\":\"other\"}}", "\"icon\":\"Bad ID\"")) {
      final var root = mapper.readTree("{\"test:a\":{" + field + "}}");
      assertTrue(assertThrows(IllegalArgumentException.class, () -> RecipeTypePresentation.parse(root, warnings::add))
          .getMessage().contains("test:a"));
    }
  }

  @Test void explicitFluidWinsOverAmbiguousRegistryAndChangesOnlyAmount() {
    final var root = JsonParser.parseString("""
        {"type":"immersiveengineering:coke_oven","creosote":500,"time":6000,"other":{"keep":1}}
        """).getAsJsonObject();
    final var registry = new RegistryIndex(List.of(fluid("immersiveengineering:creosote"), fluid("gtceu:creosote")));
    final var slot = ImplicitFluidSlots.project(root, "", registry, List.of()).getFirst();
    assertTrue(slot.amountOnly());
    assertEquals("immersiveengineering:creosote", slot.reference().toString());
    assertEquals(Direction.OUTPUT, slot.role());
    assertThrows(IllegalArgumentException.class, () -> slot.replace(root.toString(), ResourceLocation.parse("gtceu:creosote"), 250, false));
    assertThrows(IllegalArgumentException.class, () -> slot.replace(root.toString(), slot.reference(), 0, false));
    final var expected = root.deepCopy();
    expected.addProperty("creosote", 750);
    assertEquals(expected, JsonParser.parseString(slot.replace(root.toString(), slot.reference(), 750, false)));
    root.addProperty("type", "test:unknown");
    assertTrue(ImplicitFluidSlots.project(root, "", registry, List.of()).isEmpty());
    assertEquals(1, ImplicitFluidSlots.project(root, "immersiveengineering:coke_oven", registry, List.of()).size());
  }

  @Test void autoDetectionRequiresUniqueRegisteredPositiveIntegerAndDoesNotConfirmRole() {
    final var registry = new RegistryIndex(List.of(fluid("test:steam")));
    final var root = JsonParser.parseString("{\"steam\":250,\"steam_time\":1}").getAsJsonObject();
    final var slots = ImplicitFluidSlots.project(root, "", registry, List.of());
    assertEquals(1, slots.size());
    assertEquals(InferredRecipeSlots.Confidence.LOW, slots.getFirst().confidence());
    assertTrue(slots.getFirst().pickable());
    assertEquals("", new InferredRecipeSlots().layout(slots).orElseThrow().groups().getFirst().slots().getFirst().chanceOverlay());
    for (String invalid : List.of("0", "-1", "0.5", "2147483648", "\"1\"", "true")) {
      root.add("steam", JsonParser.parseString(invalid));
      assertTrue(ImplicitFluidSlots.project(root, "", registry, List.of()).isEmpty());
    }
  }

  private RegistryEntry fluid(String id) {
    return new RegistryEntry(ResourceLocation.parse(id), ResourceKind.FLUID, id, "", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "fixture");
  }
}
