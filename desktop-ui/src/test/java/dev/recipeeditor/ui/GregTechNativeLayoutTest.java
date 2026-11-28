package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.companionclient.RuntimeSnapshotService;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.RuntimeRecipeBase;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

final class GregTechNativeLayoutTest {
    @TempDir Path temp;

    @Test void alloyBlastSmelterKeepsCircuitSelectorsThermalDataAndExactEnergyOffline() throws Exception {
        final String type="gtceu:alloy_blast_smelter";
        final var observed=new RuntimeData.Recipe("gtceu:alloy_blast_smelter/hastelloy_x",type,"gtceu:machine",
                "com.gregtechceu.gtceu.api.recipe.GTRecipe","gtceu-runtime-codec",RuntimeData.Support.PARTIALLY_SUPPORTED,
                JsonParser.parseString("""
                        {"codecPayload":{"duration":12825,"data":{"ebf_temp":4200,"unknown":1},
                          "inputs":{"item":[
                            {"content":{"type":"gtceu:circuit","configuration":6},"chance":0,"maxChance":10000},
                            {"content":{"item":"test:a"}},{"content":{"item":"test:b"}},
                            {"content":{"item":"test:c"}},{"content":{"item":"test:d"}},{"content":{"item":"test:e"}}]},
                          "outputs":{"fluid":[{"content":{"amount":2736,"value":{"fluid":"gtceu:molten_hastelloy_x"}}}]},
                          "tickInputs":{"eu":[{"content":1920}]}}}
                        """).getAsJsonObject(),"Regression reference fixture",List.of());
        final var row=new RuntimeData.Registry(RuntimeData.Kind.RECIPE_TYPE,type,"Alloy Blast Smelter","GTRecipeType",Map.of(
                "gt.presentation.layout","""
                        {"slots":[{"group":"Item inputs","index":0,"column":0,"row":0},
                                  {"group":"Item inputs","index":5,"column":2,"row":1},
                                  {"group":"Fluid outputs","index":0,"column":4,"row":0}],
                         "arrowColumn":3,"arrowRow":0,"source":"test captured layout"}
                        """,
                "gt.presentation.tiers","""
                        [{"name":"HV","voltage":512},{"name":"EV","voltage":2048,"rgb":5592575}]
                        """,
                "gt.presentation.coils","""
                        [{"name":"Lower coil","temperature":3600,"item":"test:lower"},
                         {"name":"RTM Alloy","temperature":4500,"item":"test:rtm"}]
                        """),Map.of());
        final var snapshot=new RuntimeData.Snapshot(2,"fixture",true,new RuntimeData.Environment("test",temp.toString(),
                "1.20.1","FORGE","47","0.1",0,"now"),List.of(row),List.of(),List.of(observed),List.of(),List.of());
        final var saved=temp.resolve("fixture.mresnapshot");
        new RuntimeSnapshotService().save(saved,snapshot);
        final var restored=new RuntimeSnapshotService().load(saved);
        final var recipe=restored.recipes().getFirst();
        final var view=new GregTechRecipeVisualization().project(ResourceLocation.parse(recipe.id()),recipe,recipe.properties(),
                new RuntimeRecipeBase().source(temp,recipe.adapter(),type,recipe.serializer()),
                new GregTechPresentation(restored.registries().getFirst().metadata())).orElseThrow();
        final var layout=view.layout().machine().orElseThrow();
        assertEquals(3,layout.geometry().orElseThrow().slots().size());
        assertEquals(6,view.inputs().size());
        assertEquals("gtceu:circuit",assertInstanceOf(IngredientDefinition.Custom.class,view.inputs().getFirst()).type());
        final var circuit=layout.groups().getFirst().slots().getFirst();
        assertEquals("6",circuit.badge());
        assertTrue(circuit.annotation().contains("Non-consumable"));
        final var preview=RecipeSlotContent.parse(circuit.rawJson());
        assertEquals("gtceu:programmed_circuit",preview.id().toString());
        assertEquals("{Configuration:6}",preview.nbt());
        assertEquals(2736,RecipeSlotContent.parse(layout.groups().get(1).slots().getFirst().rawJson()).amount());
        assertEquals("641.25 s",layout.properties().get("Duration"));
        assertEquals("24,624,000 EU",layout.properties().get("Total energy"));
        assertEquals("1,920 EU/t",layout.properties().get("Energy usage"));
        assertEquals("EV",layout.properties().get("Voltage tier"));
        assertEquals(5592575,layout.colors().get("Voltage tier"));
        assertEquals("4,200 K",layout.properties().get("Temperature"));
        assertEquals("RTM Alloy",layout.properties().get("Minimum coil"));
        assertEquals("test:rtm",layout.icons().get("Minimum coil"));
        assertEquals(1,JsonParser.parseString(view.rawJson()).getAsJsonObject().getAsJsonObject("codecPayload")
                .getAsJsonObject("data").get("unknown").getAsInt());
    }

    @Test void generatorAndChanceDependentEnergyDoNotClaimConstantTotal() {
        final var presentation=new GregTechPresentation(Map.of());
        final var fields=new HashMap<String,String>();
        presentation.describe(fields,new HashMap<>(),new HashMap<>(),JsonParser.parseString("""
                {"duration":64,"tickOutputs":{"eu":[{"content":{"voltage":32,"amperage":8}}]}}
                """).getAsJsonObject(),new com.google.gson.JsonObject());
        assertEquals("3.2 s",fields.get("Duration"));
        assertEquals("256 EU/t",fields.get("Energy generation"));
        assertEquals("8 A",fields.get("Amperage"));
        assertFalse(fields.containsKey("Total energy"));
        fields.clear();
        presentation.describe(fields,new HashMap<>(),new HashMap<>(),JsonParser.parseString("""
                {"duration":64,"tickInputs":{"eu":[{"content":7,"chance":50,"maxChance":100}]}}
                """).getAsJsonObject(),new com.google.gson.JsonObject());
        assertFalse(fields.containsKey("Total energy"));
    }

    @Test void rejectsGeometryThatOverlapsTheArrowInsteadOfHidingRecipeInputs() {
        final var metadata=Map.of("gt.presentation.layout","""
                {"slots":[{"group":"Item inputs","index":0,"column":0,"row":0}],
                  "arrowColumn":0,"arrowRow":0,"source":"test"}
                """);
        assertTrue(new GregTechPresentation(metadata).geometry().isEmpty());
    }

    @Test void chanceUsesEachOutputsScaleAndLeavesUnknownOrMalformedDataUndecided() {
        final String type="gtceu:autoclave";
        final var source=new RuntimeRecipeBase().source(temp,"gtceu-runtime-codec",type,"gtceu:machine");
        final var definition=JsonParser.parseString("""
                {"outputs":{"item":[
                  {"content":{"item":"test:a"},"chance":2500},
                  {"content":{"item":"test:b"},"chance":85,"maxChance":100,"tierChanceBoost":3},
                  {"content":{"item":"test:c"},"chance":10,"maxChance":10},
                  {"content":{"item":"test:d"},"chance":[10],"maxChance":10}]}}
                """).getAsJsonObject();
        final var visualization=new GregTechRecipeVisualization();
        final var known=visualization.project(ResourceLocation.parse("test:recipe"),type,definition,source,
                new GregTechPresentation(Map.of(),"8.0.0-SNAPSHOT+20261104-224207-e24b238")).orElseThrow();
        final var slots=known.layout().machine().orElseThrow().groups().getLast().slots();
        assertEquals(List.of("25%","85%","100%",""),slots.stream().map(RecipeMachineLayout.Slot::chanceOverlay).toList());
        assertTrue(slots.get(1).annotation().contains("effective chance depends on machine tier"));
        final var unknown=visualization.project(ResourceLocation.parse("test:recipe"),type,definition,source,
                new GregTechPresentation(Map.of(),"8.0.0-SNAPSHOT")).orElseThrow();
        assertEquals("",unknown.layout().machine().orElseThrow().groups().getLast().slots().getFirst().chanceOverlay());
    }
}
