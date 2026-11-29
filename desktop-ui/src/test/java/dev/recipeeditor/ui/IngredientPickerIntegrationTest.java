package dev.recipeeditor.ui;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.registry.*;
import java.util.List;
import java.util.Map;
import javafx.css.PseudoClass;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextField;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
@Tag("integration") final class IngredientPickerIntegrationTest {
    @Test void largeCatalogMountsOnlyViewportTilesAndSupportsEndNavigation() throws Exception {
        final var base=FxLayoutTestSupport.discovery();
        final var rows=java.util.stream.IntStream.range(0,5000)
                .mapToObj(index->entry("test:item_%05d".formatted(index))).toList();
        final var context=new DiscoveryResult(base.selectedRoot(),new RegistryIndex(rows),base.recipes(),List.of(),0);
        FxLayoutTestSupport.run(()->{
            javafx.application.Platform.setImplicitExit(false);
            final var picker=new IngredientPicker(null,context,ResourceKind.ITEM,false,false);
            try {
                picker.show();
                final var pane=picker.getDialogPane();
                pane.applyCss();pane.layout();
                final var grid=(IngredientGrid)pane.lookup("#ingredient-grid");
                assertTrue(grid.getItems().size()>100);
                final int mounted=grid.lookupAll(".ingredient-picker-entry").size();
                assertTrue(mounted>0&&mounted<200,"Mounted tiles: "+mounted);
                javafx.event.Event.fireEvent(grid,new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                        "", "", javafx.scene.input.KeyCode.END,false,false,false,false));
                assertEquals("test:item_04999",((TextField)pane.lookup("#ingredient-id")).getText());
                ((javafx.scene.control.Button)pane.lookupButton(ButtonType.OK)).fire();
                assertEquals(ResourceLocation.parse("test:item_04999"),picker.getResult().id());
            } finally {picker.hide();}
        });
    }
    @Test void gregTechPickerConfiguresChanceAndKeepsInputOnlyModesOutOfResults() throws Exception {
        FxLayoutTestSupport.run(()->{
            javafx.application.Platform.setImplicitExit(false);
            final var initial=new dev.recipeeditor.integrations.gregtech.GregTechSlotChance(false,2500,10000,0);
            final var picker=new IngredientPicker(null,FxLayoutTestSupport.discovery(),ResourceKind.ITEM,false,true,
                    "{\"item\":\"test:crystal\",\"count\":2}","en_us",initial);
            try {
                picker.show();
                final var pane=picker.getDialogPane();
                final var mode=(javafx.scene.control.ComboBox<?>)pane.lookup("#gt-slot-chance-mode");
                assertEquals(2,mode.getItems().size());
                final var amount=(TextField)pane.lookup("#gt-slot-chance");
                assertEquals("25",amount.getText());
                amount.setText("50");
                ((javafx.scene.control.Button)pane.lookupButton(ButtonType.OK)).fire();
                assertEquals(5000,picker.getResult().chance().chance());
                assertEquals(2,picker.getResult().amount());
            } finally {picker.hide();}
        });
    }
    @Test void selectsExactFormationPlaneAndLeavesAnEmptySlotUnselected() throws Exception {
        FxLayoutTestSupport.run(()->{
            javafx.application.Platform.setImplicitExit(false);
            final var base=FxLayoutTestSupport.discovery();
            final var current=ResourceLocation.parse("ae2:formation_plane");
            final var registry=new RegistryIndex(List.of(entry("minecraft:air"),entry("another:formation_plane"),
                    entry("expatternprovider:active_formation_plane"),entry(current.toString())));
            final var context=new DiscoveryResult(base.selectedRoot(),registry,base.recipes(),List.of(),0);
            final var chosen=new IngredientPicker(null,context,ResourceKind.ITEM,true,false,
                    "{\"item\":\"ae2:formation_plane\",\"nbt\":\"{test:1}\"}");
            try {
                chosen.show();
                final var root=chosen.getDialogPane();
                assertEquals("formation_plane",((TextField)root.lookup("#ingredient-search")).getText());
                final var selected=root.lookupAll(".ingredient-picker-entry").stream()
                        .filter(card->card.getPseudoClassStates().contains(PseudoClass.getPseudoClass("selected"))).toList();
                assertEquals(List.of(current),selected.stream().map(javafx.scene.Node::getUserData).toList());
                ((javafx.scene.control.Button)root.lookupButton(ButtonType.OK)).fire();
                assertEquals(current,chosen.getResult().id());
                assertTrue(chosen.getResult().json().contains("{test:1}"));
            } finally { chosen.hide(); }
            final var empty=new IngredientPicker(null,context,ResourceKind.ITEM,true,false);
            try {
                empty.show();
                final var root=empty.getDialogPane();
                assertTrue(((TextField)root.lookup("#ingredient-search")).getText().isEmpty());
                assertTrue(root.lookupButton(ButtonType.OK).isDisabled());
                assertNotNull(root.lookup("#ingredient-grid"));
                assertNull(root.lookup(".pagination-view"));
                assertTrue(root.lookupAll(".ingredient-picker-entry").stream()
                        .noneMatch(card->ResourceLocation.parse("minecraft:air").equals(card.getUserData())));
            } finally { empty.hide(); }
        });
    }

    private RegistryEntry entry(final String id) {
        return new RegistryEntry(ResourceLocation.parse(id),ResourceKind.ITEM,id,"",Map.of(),List.of(),List.of(),
                DiscoveryConfidence.CONFIRMED_BY_RUNTIME,"fixture");
    }
    @Test void acceptingExistingAlternativesDoesNotFlattenOrAppendDuplicateChoices()throws Exception {
        FxLayoutTestSupport.run(()->{
            javafx.application.Platform.setImplicitExit(false);
            final String json="[{\"item\":\"test:a\",\"custom\":true},{\"tag\":\"forge:ingots\"}]";
            final var picker=new IngredientPicker(null,FxLayoutTestSupport.discovery(),dev.recipeeditor.registry.ResourceKind.ITEM,true,false,json);
            try{picker.show();((javafx.scene.control.Button)picker.getDialogPane().lookupButton(javafx.scene.control.ButtonType.OK)).fire();assertNotNull(picker.getResult());assertEquals(json,picker.getResult().json());}
            finally{picker.hide();}
        });
    }
    @Test void removingLastAlternativeDoesNotReinsertItOnOk()throws Exception {
        FxLayoutTestSupport.run(()->{
            javafx.application.Platform.setImplicitExit(false);
            final var picker=new IngredientPicker(null,FxLayoutTestSupport.discovery(),dev.recipeeditor.registry.ResourceKind.ITEM,true,false,"[{\"item\":\"test:a\"}]");
            try{picker.show();final var remove=picker.getDialogPane().lookupAll(".button").stream().filter(node->node instanceof javafx.scene.control.Button button&&button.getText().equals("Remove selected alternative")).map(node->(javafx.scene.control.Button)node).findFirst().orElseThrow();remove.fire();((javafx.scene.control.Button)picker.getDialogPane().lookupButton(javafx.scene.control.ButtonType.OK)).fire();assertNull(picker.getResult());assertTrue(picker.isShowing());}
            finally{picker.hide();}
        });
    }

}
