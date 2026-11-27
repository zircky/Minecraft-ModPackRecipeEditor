package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.ProjectRecipeParsers;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

final class GregTechRecipeVisualizationTest {
    @Test void supportsCurrentCapabilityPayloadWithoutMachineRegistryOrKubeJsSchema() {
        final var catalog=catalog("addon:custom", "gtceu-runtime-codec", """
                {"codecPayload":{"duration":120,"outputs":{"gtceu:fluid":[
                  {"content":{"amount":144,"value":[{"fluid":"fixture:molten_result"}]},"chance":5,"maxChance":10}
                ]},"tickInputs":{"gtceu:eu":[{"content":{"voltage":32,"amperage":2}}],
                   "gtceu:item":[{"content":{"tag":"fixture:catalyst"},"chance":0}]},
                   "recipeConditions":[{"type":"fixture:condition"}]},
                 "visualPayload":{"inputs":{"gtceu:item":[
                    {"content":{"type":"gtceu:sized","count":3,"ingredient":{"item":"fixture:input"}}}
                 ],"addon:power":[{"content":{"data":1}}]}}}
                """);
        final var recipe=catalog.visible().recipes().getFirst();
        final var layout=new RecipeLayoutResolver().resolve(recipe).orElseThrow().machine().orElseThrow();
        assertEquals(Set.of("Item inputs","Item Tick inputs","Fluid outputs"),
                new HashSet<>(layout.groups().stream().map(RecipeMachineLayout.Group::label).toList()));
        assertEquals("120",layout.properties().get("Duration (ticks)"));
        assertEquals("64",layout.properties().get("Energy input (EU/t)"));
        assertTrue(layout.properties().containsValue("Non-consumable"));
        assertTrue(layout.properties().containsValue("5 / 10"));
        assertTrue(layout.properties().values().stream().anyMatch(v->v.contains("fixture:condition")));
        assertTrue(layout.properties().containsKey("inputs · addon:power"));
        final var result=new RecipeDisplayNameResolver(new RegistryIndex(List.of()),new RecipeTypeDisplayNameResolver())
                .resolve(recipe,"en_us");
        assertEquals("fixture:molten_result",result.name());
        assertEquals(ResourceKind.FLUID,result.previewOutput().orElseThrow().kind());
        assertEquals(144,result.previewOutput().orElseThrow().amount());
        assertTrue(catalog.authorable().recipes().isEmpty());
    }

    @Test void legacyPayloadRetainsItemStackAndAbsentPayloadStaysUnknown() {
        final var old=catalog("gtceu:assembler","gtceu-7.1.4","""
                {"outputs":{"item":[{"content":{"type":"gtceu:sized","count":2,
                    "ingredient":{"item":"fixture:stack","nbt":"{Damage:1}"}}}]}}
                """).visible().recipes().getFirst();
        final var stack=assertInstanceOf(RecipeOutput.Fixed.class,old.outputs().getFirst());
        assertEquals(2,stack.count());
        assertEquals("{Damage:1}",RecipeSlotContent.parse(stack.rawDetails()).nbt());
        assertTrue(new RecipeLayoutResolver().resolve(old).isPresent());
        final var missing=catalog("gtceu:alloy_blast_smelter","generic","{}").visible().recipes().getFirst();
        assertTrue(new RecipeLayoutResolver().resolve(missing).isEmpty());
        assertEquals("Unknown result",new RecipeDisplayNameResolver(new RegistryIndex(List.of()),new RecipeTypeDisplayNameResolver()).resolve(missing,"en_us").name());
    }

    @Test @org.junit.jupiter.api.Tag("integration")
    void runtimeViewerShowsLocalizedMachineAndSlotsWithoutEditableSelector() throws Exception {
        final var runtime=catalog("gtceu:alloy_blast_smelter","gtceu-runtime-codec","""
                {"codecPayload":{"inputs":{"gtceu:item":[{"content":{"item":"fixture:ore"}}]},
                 "outputs":{"gtceu:fluid":[{"content":{"amount":144,"value":{"fluid":"fixture:result"}}}]},"duration":80}}
                """);
        final var asset=new ResourceDocument(new ResourceSource(SourceType.MOD_JAR,List.of("gtceu"),java.nio.file.Path.of("fixture.jar"),
                "assets/gtceu/lang/en_us.json","fixture"),"{\"gtceu.alloy_blast_smelter\":\"Alloy Blast Smelter\"}");
        final var registry=new RegistryIndex(List.of(),new ResourceScanResult(List.of(asset),List.of(),List.of()));
        final var originals=new RecipeIndex(List.of(),new TagIndex(List.of()));
        final var editor=new dev.recipeeditor.recipeengine.editor.RecipeEditorService(originals,
                new RecipeValidator(new ProjectRecipeParsers().parsers(),registry));
        editor.applyRuntimeCatalog(registry,runtime.visible(),runtime.authorable(),runtime.incompatible(),runtime.evidence().keySet(),"fixture");
        final var discovery=new DiscoveryResult(java.nio.file.Path.of("."),registry,originals,List.of(),0);
        final var type=dev.recipeeditor.core.ResourceLocation.parse("gtceu:alloy_blast_smelter");
        final var machine=new dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine(type,type.toString(),"UNKNOWN","8.0.0",Map.of());
        try(final var tasks=new EditorTasks()) {
            FxLayoutTestSupport.run(()->{
                try(final var view=new RecipeBrowserView(discovery,editor,tasks,(recipe,format)->{},
                        new IntegrationContext("1.20.1",ModLoaderType.FORGE,Map.of("gtceu","8.0.0"),Map.of()))) {
                    new javafx.scene.Scene(view,1350,850);
                    view.runtime(runtime,discovery,List.of(machine));
                    view.showRuntime();
                    view.applyCss();view.layout();
                    final var table=(javafx.scene.control.TableView<?>)view.lookup("#recipe-table");
                    table.getSelectionModel().selectFirst();
                    view.applyCss();view.layout();
                    assertNotNull(view.lookup(".processing-recipe-layout"));
                    assertNull(view.lookup("#gt-machine-type"));
                    assertTrue(view.lookupAll(".label").stream().anyMatch(node->node instanceof javafx.scene.control.Label label
                            && label.getText().equals("Machine: Alloy Blast Smelter")));
                }
            });
        }
    }

    private RuntimeRecipeCatalog.Catalog catalog(final String type,final String adapter,final String payload) {
        final var recipes=List.of(new RuntimeData.Recipe("fixture:codec_sample",type,"gtceu:machine",
                "com.gregtechceu.gtceu.api.recipe.GTRecipe",adapter,RuntimeData.Support.PARTIALLY_SUPPORTED,
                JsonParser.parseString(payload).getAsJsonObject(),"fixture",List.of()));
        final var snapshot=new RuntimeData.Snapshot(2,"fixture",true,new RuntimeData.Environment("test","fixture","1.20.1",
                "FORGE","47","0.1",0,"now"),List.of(),List.of(),recipes,List.of(),List.of());
        final var tags=new TagIndex(List.of());
        final var originals=new RecipeIndex(List.of(),tags);
        final var registry=new RegistryIndex(List.of());
        return new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals,snapshot),snapshot,tags,
                new RecipeValidator(new ProjectRecipeParsers().parsers(),registry),
                new IntegrationContext("1.20.1",ModLoaderType.FORGE,Map.of(),Map.of()));
    }
}
