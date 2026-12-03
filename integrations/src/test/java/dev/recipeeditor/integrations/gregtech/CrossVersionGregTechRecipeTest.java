package dev.recipeeditor.integrations.gregtech;

import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.registry.SourceType;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class CrossVersionGregTechRecipeTest {
  private final GregTechRecipeVisualization adapter = new GregTechRecipeVisualization();
  private final RecipeGroupingService grouping = new RecipeGroupingService();

  @Test
  void batteryAlloyUsesTheSameCanonicalResultAndCircuitAcrossVersions() throws IOException {
    final var legacy = project("forge-1.20.1", "alloy_blast_smelter/battery_alloy", "7.5.3");
    final var modern = project("neoforge-1.21.1", "alloy_blast_smelter/battery_alloy", "8.0.0-SNAPSHOT+57bb1ec");
    for (final var recipe : List.of(legacy, modern)) {
      final var fluid = assertInstanceOf(IngredientDefinition.Fluid.class,
          assertInstanceOf(RecipeOutput.Capability.class, recipe.outputs().getFirst()).ingredient());
      assertEquals(ResourceLocation.parse("gtceu:battery_alloy"), fluid.id());
      assertEquals(720, fluid.amount());
      final var layout = recipe.layout().machine().orElseThrow();
      final var inputs = layout.groups().getFirst().slots();
      assertEquals(3, inputs.size());
      assertEquals(4, RecipeSlotContent.parse(inputs.getFirst().rawJson()).amount());
      assertEquals(RecipeSlotContent.Kind.TAG, RecipeSlotContent.parse(inputs.getFirst().rawJson()).kind());
      final var circuit = inputs.get(2);
      assertEquals("5", circuit.badge());
      assertEquals("NC", circuit.chanceOverlay());
      assertEquals("9.35 s", layout.properties().get("Duration"));
      assertEquals("2,992 EU", layout.properties().get("Total energy"));
      assertEquals("660 K", layout.properties().get("Temperature"));
    }
    assertEquals(grouping.key(legacy).orElseThrow(), grouping.key(modern).orElseThrow());
    final var modernCircuit = modern.layout().machine().orElseThrow().groups().getFirst().slots().get(2);
    assertEquals("{\"gtceu:circuit_config\":5}", RecipeSlotContent.parse(modernCircuit.rawJson()).components());
  }

  @Test
  void modernPredicatesAndComponentsRemainVisibleWithoutChangingTheSerializerPayload() throws IOException {
    final var hammer = project("neoforge-1.21.1", "forge_hammer/hammer_basalt_pyrite_ore_to_crushed_ore", "8.0.0-SNAPSHOT+57bb1ec");
    final var predicate = RecipeSlotContent.parse(hammer.layout().machine().orElseThrow().groups().getFirst().slots().getFirst().rawJson());
    assertEquals(RecipeSlotContent.Kind.INTERSECTION, predicate.kind());
    assertEquals(List.of(ResourceLocation.parse("c:ores/pyrite"), ResourceLocation.parse("c:ores_in_ground/basalt")),
        predicate.alternatives().stream().map(RecipeSlotContent::id).toList());
    final var assembler = project("neoforge-1.21.1", "assembler/assemble_sterling_silver_turbine_blade", "8.0.0-SNAPSHOT+57bb1ec");
    assertTrue(assembler.layout().machine().orElseThrow().groups().stream().flatMap(group -> group.slots().stream())
        .map(slot -> RecipeSlotContent.parse(slot.rawJson()))
        .anyMatch(value -> value.components().contains("\"gtceu:item_material\":\"gtceu:sterling_silver\"")));
    assertTrue(assembler.rawJson().contains("\"strict\""));
  }

  @Test
  void modernAutoclaveKeepsFluidTagsResultsChancesAndOriginalConditions() throws IOException {
    final var recipe = project("neoforge-1.21.1", "autoclave/raw_crystal_chip_emerald", "8.0.0-SNAPSHOT+57bb1ec");
    final var fluid = assertInstanceOf(IngredientDefinition.Fluid.class, recipe.inputs().getFirst());
    assertTrue(fluid.tag());
    assertEquals(ResourceLocation.parse("c:europium"), fluid.id());
    assertEquals(16, fluid.amount());
    assertEquals(ResourceLocation.parse("gtceu:raw_crystal_chip"),
        assertInstanceOf(RecipeOutput.Fixed.class, recipe.outputs().getFirst()).id());
    final var layout = recipe.layout().machine().orElseThrow();
    assertEquals("25%", layout.groups().stream().filter(group -> group.direction() == RecipeMachineLayout.Direction.OUTPUT)
        .findFirst().orElseThrow().slots().getFirst().chanceOverlay());
    assertEquals("gtceu:cleanroom", layout.properties().get("Cleanroom"));
    assertTrue(recipe.rawJson().contains("\"cleanroom\":\"cleanroom\""));
  }

  private RecipeDefinition project(final String fixture, final String suffix, final String version) throws IOException {
    try (final var resource = getClass().getResourceAsStream("/gregtech/test-ai-" + fixture + ".json")) {
      assertNotNull(resource);
      final var json = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
      final var row = Arrays.stream(ProtocolCodec.GSON.fromJson(json, RuntimeData.Recipe[].class))
          .filter(value -> value.id().equals("gtceu:" + suffix)).findFirst().orElseThrow();
      final var source = new RecipeSource(SourceType.RUNTIME, List.of(), Path.of("."), row.id(), "Captured recipe");
      return adapter.project(ResourceLocation.parse(row.id()), row, row.properties(), source, new GregTechPresentation(Map.of(), version))
          .orElseThrow();
    }
  }
}
