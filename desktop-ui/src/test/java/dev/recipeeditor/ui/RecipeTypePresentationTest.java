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
