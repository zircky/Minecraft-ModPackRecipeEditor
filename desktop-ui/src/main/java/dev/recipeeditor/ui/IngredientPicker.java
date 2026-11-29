package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.GregTechSlotChance;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.editor.RecipeFormService;
import dev.recipeeditor.registry.*;
import java.util.*;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Window;

/** Resource evidence picker; Vanilla inputs have one item per occupied slot, not a made-up count field. */
public final class IngredientPicker extends Dialog<IngredientPicker.Selection> {
    public record Selection(ResourceLocation id,boolean tag,int amount,String json,GregTechSlotChance chance) { }
    public IngredientPicker(final Window owner,final DiscoveryResult result,final ResourceKind kind,final boolean allowTag,final boolean allowAmount) {
        this(owner,result,kind,allowTag,allowAmount,"");
    }
    public IngredientPicker(final Window owner,final DiscoveryResult result,final ResourceKind kind,final boolean allowTag,final boolean allowAmount,final String initialJson) {
        this(owner,result,kind,allowTag,allowAmount,initialJson,Locale.getDefault().getLanguage().equals("ru")?"ru_ru":"en_us");
    }
    IngredientPicker(final Window owner,final DiscoveryResult result,final ResourceKind kind,final boolean allowTag,final boolean allowAmount,final String initialJson,final String language) {
        this(owner,result,kind,allowTag,allowAmount,initialJson,language,null);
    }
    IngredientPicker(final Window owner,final DiscoveryResult result,final ResourceKind kind,final boolean allowTag,
                     final boolean allowAmount,final String initialJson,final String language,final GregTechSlotChance chance) {
        initOwner(owner); new UiTheme().apply(getDialogPane());
        setTitle(chance!=null&&!chance.input()?(kind==ResourceKind.FLUID?"Pick fluid result":"Pick result")
                :kind==ResourceKind.FLUID?"Pick fluid reference":"Pick ingredient");
        setResizable(true);
        final var search=new TextField(); search.setPromptText("Search name / ID");
        search.setId("ingredient-search");
        final var mods=new ComboBox<String>();mods.setAccessibleText("Installed mod filter");mods.getItems().add("All mods");
        mods.getItems().addAll(result.installedMods().filterIds());new ModFilterCells().install(mods,result.installedMods(),()->true);mods.getSelectionModel().selectFirst();
        final var textures=new TextureResourceService();
        final var resourceNames=new ResourceBrowserViewModel(result.registry());
        addEventHandler(javafx.scene.control.DialogEvent.DIALOG_HIDDEN,event->textures.close());
        final var entries=new ArrayList<RegistryEntry>();
        final var list=new PaginationView();list.setPrefHeight(420);
        final var id=new TextField(); id.setPromptText("namespace:path");
        final var knownTags=new ComboBox<String>(); knownTags.setPromptText("Known tags"); knownTags.setDisable(!allowTag);
        result.recipes().tagIndex().definitions().stream().filter(value->value.kind()==kind).map(value->value.id().toString()).distinct().sorted().forEach(knownTags.getItems()::add);
        final String exactMode=kind==ResourceKind.FLUID?"Exact Fluid":"Exact Item";
        final var mode=new ComboBox<String>();mode.getItems().add(exactMode);if(allowTag)mode.getItems().add("Tag");mode.getSelectionModel().selectFirst();
        final var tag=new CheckBox();tag.selectedProperty().bind(mode.valueProperty().isEqualTo("Tag"));
        final var variants=new FlowPane(6,6);variants.setPrefWrapLength(500);
        final var suggestions=new ComboBox<String>();suggestions.setPromptText("Tags containing this item");suggestions.setDisable(!allowTag);
        final var amount=new Spinner<Integer>(1,1000000,1); amount.setEditable(true); amount.setDisable(!allowAmount);
        final var warning=new Label("Registry confidence is shown for each resource. Missing IDs may still exist in game. Tags remain references, not a single item."); warning.setWrapText(true);
        final var selection=new IngredientSelectionModel(initialJson);
        final var choices=new ListView<String>(FXCollections.observableArrayList(selection.choices()));choices.setPrefHeight(85);
        final boolean[] changed={false};final boolean[] loading={false};
        final var applyChoice=new Button("Replace selected alternative");applyChoice.setDisable(!allowTag);
        final var removeChoice=new Button("Remove selected alternative");removeChoice.setDisable(!allowTag);
        final var addChoice=new Button("Add current ID as an alternative"); addChoice.setDisable(!allowTag);
        final var error=new Label(); error.getStyleClass().add("validation-error");
        final var chanceControls=chance==null?null:new ChanceControls(chance);
        final String amountLabel=allowAmount?(kind==ResourceKind.FLUID?"Amount (mB)":"Amount")
                :"Vanilla input: one item per slot; repeat slots to require more";
        final var box=new VBox(10,search,mods,list,new Label("Ingredient mode"),mode,new Label("Resource Location"),id,new Label(amountLabel),amount,knownTags,suggestions,variants,choices,new HBox(8,applyChoice,addChoice,removeChoice),warning,error); box.setPadding(new Insets(16)); box.setPrefWidth(560); final var contentScroll=new ScrollPane(box);contentScroll.setFitToWidth(true);contentScroll.setPrefViewportHeight(690);getDialogPane().setContent(contentScroll);
        if(chanceControls!=null) {
            box.getChildren().add(2,chanceControls);
            box.getChildren().remove(error);
            chanceControls.getChildren().add(error);
            list.setPrefHeight(300);
        }
        getDialogPane().getButtonTypes().addAll(ButtonType.OK,ButtonType.CANCEL);
        final javafx.util.Callback<Integer,javafx.scene.Node> page=number->{
            final var grid=new TilePane(8,8);grid.setPrefColumns(3);
            final var variant=pickerContent(Objects.toString(choices.getSelectionModel().getSelectedItem(),""));
            for(int index=number*30;index<Math.min(entries.size(),number*30+30);index++) {
                final var entry=entries.get(index);final var button=new Button();button.setPrefSize(150,115);
                button.setUserData(entry.id());
                button.getStyleClass().add("ingredient-picker-entry");
                final var selected=id.textProperty().isEqualTo(entry.id().toString()).and(tag.selectedProperty().not());
                final var selectedClass=javafx.css.PseudoClass.getPseudoClass("selected");
                selected.addListener((property,before,after)->button.pseudoClassStateChanged(selectedClass,after));
                button.getProperties().put("picker-selection",selected);
                button.pseudoClassStateChanged(selectedClass,selected.get());
                final var name=new Label(resourceNames.displayName(entry,language));name.setMaxWidth(125);name.setTextOverrun(OverrunStyle.ELLIPSIS);
                final var image=new ResourcePreview(entry,result,textures,40,()->button.getScene()!=null,preview->{},
                        entry.id().equals(variant.id())&&!tag.isSelected()?variant.nbt():"");
                image.localize(name,language,"");
                button.setGraphic(new VBox(5,image,name,new Label(entry.confidence()==DiscoveryConfidence.CONFIRMED_BY_RUNTIME?"Runtime confirmed":"Static candidate")));
                button.setTooltip(new Tooltip(resourceNames.tooltip(entry,language)));button.setOnAction(event->{id.setText(entry.id().toString());mode.setValue(exactMode);});grid.getChildren().add(button);
            }
            final var scroll=new ScrollPane(grid);scroll.setFitToWidth(true);return scroll;
        };
        final var resourceSearch=new RegistrySearchService(result.registry());
        final Runnable filter=()->{
            entries.clear();
            final String mod=mods.getSelectionModel().getSelectedIndex()<=0?"":mods.getValue();
            final var matches=search.getText().isBlank()&&mod.isEmpty()
                    ?result.registry().entries(kind):resourceSearch.search(kind,search.getText(),mod);
            matches.stream().filter(entry->!isAir(entry.id())).forEach(entries::add);
            int selectedPage=0;
            if(!tag.isSelected()&&!id.getText().isBlank()) {
                for(int index=0;index<entries.size();index++) {
                    if(entries.get(index).id().toString().equals(id.getText())) {selectedPage=index/30;break;}
                }
            }
            list.showPages(Math.max(1,(entries.size()+29)/30),selectedPage,page);
        };
        knownTags.setOnAction(e->{ if(knownTags.getValue()!=null) { id.setText(knownTags.getValue()); mode.setValue("Tag"); } });
        final Runnable refreshChoices=()->choices.getItems().setAll(selection.choices());
        final java.util.function.Supplier<String> current=()->{
            final var chosen=ResourceLocation.parse(id.getText());
            if(!tag.isSelected())requireSelectable(result,kind,chosen);
            return new RecipeFormService().ingredient(chosen,tag.isSelected());
        };
        final Runnable preview=()->{
            variants.getChildren().clear();suggestions.getItems().clear();
            try {
                final var location=ResourceLocation.parse(id.getText());
                if(tag.isSelected()) {
                    final var members=result.recipes().tagIndex().members(kind,location).stream().sorted().toList();
                    variants.getChildren().add(new Label("Indexed tag members: "+members.size()+" (static load order may be unresolved)"));
                    members.stream().limit(8).forEach(member->variants.getChildren().add(new RecipeSlotView(RecipeSlotContent.parse(new RecipeFormService().ingredient(member,false)),result,textures,40)));
                } else result.recipes().tagIndex().containing(kind,location).stream().sorted().map(Object::toString).forEach(suggestions.getItems()::add);
            } catch(IllegalArgumentException invalid) {variants.getChildren().add(new Label("Select a valid item or tag ID"));}
        };
        id.textProperty().addListener((o,a,b)->{if(!loading[0])changed[0]=true;preview.run();});
        mode.valueProperty().addListener((o,a,b)->{if(!loading[0])changed[0]=true;preview.run();});
        suggestions.setOnAction(event->{if(suggestions.getValue()!=null){final String value=suggestions.getValue();mode.setValue("Tag");id.setText(value);}});
        choices.getSelectionModel().selectedItemProperty().addListener((o,a,b)->{
            if(b==null)return;loading[0]=true;
            try{final var content=pickerContent(b);id.setText(content.id()==null?"":content.id().toString());mode.setValue(content.kind()==RecipeSlotContent.Kind.TAG?"Tag":exactMode);if(content.kind()==RecipeSlotContent.Kind.TAG)knownTags.setValue(id.getText());if(allowAmount&&content.amount()>0&&content.amount()<=1000000)amount.getValueFactory().setValue((int)content.amount());changed[0]=false;}
            finally{loading[0]=false;}
        });
        addChoice.setOnAction(event->{try{selection.add(current.get());refreshChoices.run();choices.getSelectionModel().selectLast();changed[0]=false;error.setText("");}catch(RuntimeException invalid){error.setText(invalid.getMessage());}});
        applyChoice.setOnAction(event->{try{final int index=choices.getSelectionModel().getSelectedIndex();selection.replace(index,current.get());refreshChoices.run();choices.getSelectionModel().select(Math.max(0,index));changed[0]=false;error.setText("");}catch(RuntimeException invalid){error.setText(invalid.getMessage());}});
        removeChoice.setOnAction(event->{final int index=choices.getSelectionModel().getSelectedIndex();if(index>=0){selection.remove(index);refreshChoices.run();choices.getSelectionModel().selectFirst();if(choices.getItems().isEmpty())id.clear();changed[0]=false;}});
        if(!choices.getItems().isEmpty())choices.getSelectionModel().selectFirst();
        if(!tag.isSelected()&&!id.getText().isBlank())search.setText(ResourceLocation.parse(id.getText()).path());
        search.textProperty().addListener((o,a,b)->filter.run());
        mods.valueProperty().addListener((o,a,b)->filter.run());
        filter.run();
        final var ok=getDialogPane().lookupButton(ButtonType.OK);
        ok.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->{
            try {
                final var location=ResourceLocation.parse(id.getText());
                if(!tag.isSelected())requireSelectable(result,kind,location);
                return false;
            } catch(IllegalArgumentException invalid) { return true; }
        },id.textProperty(),tag.selectedProperty()));
        getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION,event->{try{
            if(chanceControls!=null)chanceControls.edited();
            if(changed[0]||selection.choices().isEmpty())selection.replace(choices.getSelectionModel().getSelectedIndex(),current.get());
            selection.json();
            final int value=Integer.parseInt(amount.getEditor().getText());if(value<1||value>1000000)throw new IllegalArgumentException("Amount must be 1..1000000");amount.getValueFactory().setValue(value);
            if(!allowTag)ResourceLocation.parse(id.getText());
        }catch(RuntimeException invalid){error.setText(invalid.getMessage());event.consume();}});
        setResultConverter(button->{if(button!=ButtonType.OK)return null;final var content=pickerContent(selection.json());return new Selection(content.id(),content.kind()==RecipeSlotContent.Kind.TAG,amount.getValue(),selection.json(),chanceControls==null?null:chanceControls.edited());});
    }

    private static final class ChanceControls extends VBox {
        private final GregTechSlotChance initial;
        private final ComboBox<GregTechSlotChance.Mode> mode=new ComboBox<>();
        private final TextField percent;
        private final TextField boost;

        private ChanceControls(final GregTechSlotChance initial) {
            super(6);
            this.initial=initial;
            percent=new TextField(initial.mode()==GregTechSlotChance.Mode.CHANCED?initial.percent():"25");
            boost=new TextField(Integer.toString(initial.boost()));
            percent.setId("gt-slot-chance");
            boost.setId("gt-slot-chance-boost");
            mode.setId("gt-slot-chance-mode");
            mode.getItems().addAll(GregTechSlotChance.Mode.ALWAYS,GregTechSlotChance.Mode.CHANCED);
            if(initial.input())mode.getItems().add(GregTechSlotChance.Mode.NON_CONSUMABLE);
            mode.setConverter(new javafx.util.StringConverter<>() {
                @Override public String toString(final GregTechSlotChance.Mode value) {
                    if(value==null)return "";
                    return switch(value) {
                        case ALWAYS -> initial.input()?"Always consumed":"Guaranteed output";
                        case CHANCED -> initial.input()?"Chance-based consumption":"Chance-based output";
                        case NON_CONSUMABLE -> "Non-consumable";
                    };
                }
                @Override public GregTechSlotChance.Mode fromString(final String value){return mode.getValue();}
            });
            mode.setValue(initial.mode());
            final var fields=new HBox(8,new VBox(4,new Label(initial.input()?"Consumption chance (%)":"Output chance (%)"),percent),
                    new VBox(4,new Label("Chance boost"),boost));
            fields.visibleProperty().bind(mode.valueProperty().isEqualTo(GregTechSlotChance.Mode.CHANCED));
            fields.managedProperty().bind(fields.visibleProperty());
            getChildren().addAll(new HBox(8,new Label(initial.input()?"Consumption mode":"Output mode"),mode),fields);
        }

        private GregTechSlotChance edited() {
            if(mode.getValue()==initial.mode()&&(mode.getValue()!=GregTechSlotChance.Mode.CHANCED
                    ||initial.percent().equals(percent.getText())&&Integer.toString(initial.boost()).equals(boost.getText())))return null;
            final int newBoost=mode.getValue()==GregTechSlotChance.Mode.CHANCED?Integer.parseInt(boost.getText().strip()):0;
            return initial.change(mode.getValue(),percent.getText(),newBoost);
        }
    }

    private RecipeSlotContent pickerContent(final String value) {
        final var content=RecipeSlotContent.parse(value);
        if(content.kind()!=RecipeSlotContent.Kind.UNKNOWN)return content;
        try {
            final var node=new ResourceJsonReader().read(value);
            if(node instanceof com.fasterxml.jackson.databind.node.ObjectNode object&&object.has("components")){
                object.remove("components");
                return RecipeSlotContent.parse(object.toString());
            }
        } catch(java.io.IOException ignored) { }
        return content;
    }

    private void requireSelectable(final DiscoveryResult result,final ResourceKind kind,final ResourceLocation id){
        if(isAir(id))throw new IllegalArgumentException("An empty slot cannot contain air");
        final var known=result.registry().find(id);
        if(known.stream().anyMatch(entry->entry.kind()==kind))return;
        if(kind==ResourceKind.ITEM&&known.stream().anyMatch(entry->entry.kind()==ResourceKind.BLOCK
                &&entry.confidence()==DiscoveryConfidence.CONFIRMED_BY_RUNTIME))
            throw new IllegalArgumentException("The registry ID belongs to a block without a registered item of this ID");
        if(!result.installedMods().contains(id.namespace())&&result.registry().references().stream()
                .anyMatch(reference->reference.kind()==kind&&reference.id().equals(id)))
            throw new IllegalArgumentException("This ID is only referenced by a recipe or tag for an absent mod");
    }
    private boolean isAir(final ResourceLocation id) {
        return id.namespace().equals("minecraft")&&Set.of("air","cave_air","void_air").contains(id.path());
    }
}
