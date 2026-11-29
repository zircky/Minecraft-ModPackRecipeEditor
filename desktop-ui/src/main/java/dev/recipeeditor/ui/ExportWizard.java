package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.exporters.*;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.*;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javafx.application.Platform;
import javafx.animation.PauseTransition;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.*;
import javafx.util.Duration;

/** Presents saved changes and immutable previews; export services own all I/O. */
public final class ExportWizard {
    private final Stage stage = new Stage();
    private final RecipeExportService service;
    private final ModpackDefinition modpack;
    private final RecipeIndex originals;
    private final RecipeChangeSet saved;
    private final Path project;
    private final Set<ResourceLocation> blocked;
    private final List<RecipeDefinition> copies;
    private final Consumer<Path> openDirectory;
    private final Map<String,String> gregTechSchemas;
    private ExportWorkspace workspace;
    private final ComboBox<ExportProfile> profiles = new ComboBox<>();
    private final TextField name = new TextField("Development"), target = new TextField(), namespace = new TextField();
    private final ComboBox<ExportFormat> format = new ComboBox<>(FXCollections.observableArrayList(ExportFormat.values()));
    private final ComboBox<KubeJsExportMode> kubeJsMode=new ComboBox<>(FXCollections.observableArrayList(KubeJsExportMode.values()));
    private final ComboBox<OverwritePolicy> overwrite = new ComboBox<>(FXCollections.observableArrayList(OverwritePolicy.values()));
    private final CheckBox sourceConsent = new CheckBox("Allow writing into the imported modpack for this export"), reviewed = new CheckBox("I reviewed generated files, replacements and removals");
    private final TableView<RecipeChange> changes = new TableView<>();
    private final TableView<PlannedRecipe> planned = new TableView<>();
    private final ListView<String> files = new ListView<>();
    private final TextArea content = area(), diagnostics = area();
    private final TextArea provenanceDetails=area();
    private final ExportSourceMapping sourceMapping=new ExportSourceMapping();
    private final Label counts = new Label(), status = new Label("Select saved changes, then build a preview. Unsaved edits are excluded.");
    private final NotificationBanner notifications=new NotificationBanner();
    private final Button dryRun = new Button("Dry Run"), preview = new Button("Preview"), export = new Button("Export"), cancel = new Button("Cancel"), saveProfile = new Button("Save Profile");
    private final MenuButton open = new MenuButton("Open export folder");
    private final ProgressBar progress = new ProgressBar(0);
    private enum TargetKind {
        SCRIPT("KubeJS JavaScript",ExportFormat.KUBEJS,false),
        DATA("KubeJS JSON",ExportFormat.KUBEJS,true),
        DATAPACK("Datapack JSON",ExportFormat.DATAPACK,true),
        ZEN("CraftTweaker",ExportFormat.CRAFTTWEAKER,false);
        private final String text;
        private final ExportFormat format;
        private final boolean json;
        TargetKind(final String text,final ExportFormat format,final boolean json){this.text=text;this.format=format;this.json=json;}
        @Override public String toString(){return text;}
    }
    private record SuggestionsKey(Path root,String profileId,String namespace,TargetKind kind) {}
    private final ComboBox<TargetKind> targetKind=new ComboBox<>(FXCollections.observableArrayList(TargetKind.values()));
    private final Map<TargetKind,ExportTarget> defaults=new EnumMap<>(TargetKind.class);
    private final Map<ResourceLocation,ExportTargetOverride> overrides=new HashMap<>();
    private Set<ResourceLocation> blockedRows=Set.of();
    private Set<String> conflictedTargets=Set.of();
    private final javafx.beans.property.BooleanProperty planReady=new javafx.beans.property.SimpleBooleanProperty();
    private final ExportTargetResolver resolver=new ExportTargetResolver();
    private final ExportTargetFields targetFields=new ExportTargetFields();
    private final PauseTransition foldersDelay=new PauseTransition(Duration.millis(280));
    private SuggestionsKey requestedFolders;
    private final ExportTargetPreview targetPreview;
    private final Label destination = new Label();
    private final Button removeProfile=new Button("Delete");
    private final Button duplicateProfile=new Button("Duplicate");
    private String profileMinecraft,profileLoader;
    private final Label version = new Label();
    private String profileId = UUID.randomUUID().toString().replace("-", "");
    private ExportPlan plan;
    private ExportOperation operation;
    private boolean busy, loading;
    private final VBox settings = new VBox(8);
    private final TabPane tabs = new TabPane();

    public ExportWizard(final Window owner, final RecipeExportService service, final ModpackDefinition modpack,
            final RecipeIndex originals, final RecipeChangeSet saved, final Path project, final Set<ResourceLocation> blocked,
            final ExportWorkspace workspace, final Set<ResourceLocation> selection, final ExportFormat initialFormat,
            final List<RecipeDefinition> copies, final Consumer<Path> openDirectory) {
        this(owner,service,modpack,originals,saved,project,blocked,workspace,selection,initialFormat,copies,openDirectory,Map.of());
    }

    public ExportWizard(final Window owner, final RecipeExportService service, final ModpackDefinition modpack,
            final RecipeIndex originals, final RecipeChangeSet saved, final Path project, final Set<ResourceLocation> blocked,
            final ExportWorkspace workspace, final Set<ResourceLocation> selection, final ExportFormat initialFormat,
            final List<RecipeDefinition> copies, final Consumer<Path> openDirectory,final Map<String,String> gregTechSchemas) {
        this.service=service; this.modpack=modpack; this.originals=originals; this.saved=saved; this.project=project;
        profileMinecraft=modpack.minecraftVersion().value();profileLoader=modpack.loader().type().name();
        updateVersion();
        this.blocked=Set.copyOf(blocked); this.workspace=workspace; this.copies=List.copyOf(copies); this.openDirectory=openDirectory;
        this.gregTechSchemas=Map.copyOf(gregTechSchemas);
        targetPreview=new ExportTargetPreview(service,this::probe);
        stage.initOwner(owner); stage.initModality(Modality.WINDOW_MODAL); stage.setTitle("Recipe Export Wizard — saved project changes");
        kubeJsMode.setValue(KubeJsExportMode.AUTO);format.setValue(initialFormat); overwrite.setValue(OverwritePolicy.REFUSE);
        profiles.setCellFactory(list -> profileCell()); profiles.setButtonCell(profileCell());
        profiles.getItems().setAll(workspace.profiles()); profiles.setPromptText("New profile");
        profiles.valueProperty().addListener((o,a,b)->{
            if(loading||b==null)return;
            loadProfile(b);
            service.selectProfile(project,b.id()).whenComplete((ignored,error)->{
                if(error!=null)Platform.runLater(()->failed(error));
            });
        });
        final var fresh = new Button("Create"); fresh.setOnAction(e->newProfile(initialFormat));
        removeProfile.setOnAction(e->deleteProfile());
        duplicateProfile.setOnAction(e->duplicateProfile());
        final var browse = new Button("Browse…"); browse.setOnAction(e->{final var chooser=new DirectoryChooser(); chooser.setTitle("Select an existing export output directory"); final var folder=chooser.showDialog(stage); if(folder!=null) target.setText(folder.toString());});
        target.setId("export-root-directory");
        target.setText(modpack.gameDirectory().toAbsolutePath().normalize().toString());
        namespace.setPromptText("Suggestion only");
        namespace.setPrefColumnCount(12);
        targetKind.setValue(kindFor(initialFormat));
        targetKind.setAccessibleText("Default target format");
        targetFields.extension(resolver.extension(targetKind.getValue().format,targetKind.getValue().json));
        targetFields.onChange(this::targetEdited);
        foldersDelay.setOnFinished(event->refreshSuggestions());
        HBox.setHgrow(target,Priority.ALWAYS);
        settings.getChildren().addAll(new HBox(8,new Label("Profile"),profiles,fresh,duplicateProfile,removeProfile,new Label("Name"),name),
                new HBox(8,new Label("Root folder"),target,browse),
                new FlowPane(8,6,new Label("Format"),format,new Label("KubeJS mode"),kubeJsMode,new Label("Overwrite"),overwrite),
                new FlowPane(8,6,new Label("Target defaults"),targetKind,new Label("Datapack namespace"),namespace,version),
                targetFields,targetPreview,destination,sourceConsent);
        name.textProperty().addListener((o,a,b)->invalidate());
        target.textProperty().addListener((o,a,b)->{invalidate();rescheduleFolders();});
        namespace.textProperty().addListener((o,a,b)->{invalidate();rescheduleFolders();});
        targetKind.valueProperty().addListener((o,a,b)->showDefaults());
        format.valueProperty().addListener((o,a,b)->{if(!loading&&b!=null)targetKind.setValue(kindFor(b));invalidate();});
        overwrite.valueProperty().addListener((o,a,b)->invalidate());
        sourceConsent.selectedProperty().addListener((o,a,b)->invalidate());
        kubeJsMode.valueProperty().addListener((o,a,b)->{
            if(!loading&&(format.getValue()==ExportFormat.KUBEJS||format.getValue()==ExportFormat.AUTO))targetKind.setValue(kindFor(format.getValue()));
            invalidate();
        });
        tabs.getTabs().addAll(tab("Changes",changeSelection(selection)),tab("Plan / format choice",planTable()),tab("Generated files",filePreview()),tab("Diagnostics",diagnostics));
        tabs.getTabs().add(tab("Sources / provenance",provenanceDetails));
        changes.getSelectionModel().selectedItemProperty().addListener((o,a,b)->{
            provenanceDetails.setText(b==null?"Select a change to inspect all definitions":provenance(b).describe());
            targetPreview.refresh();
        });
        planned.getSelectionModel().selectedItemProperty().addListener((o,a,b)->{
            if(b!=null)provenanceDetails.setText(b.provenance().describe());
            targetPreview.refresh();
        });
        tabs.getSelectionModel().selectedIndexProperty().addListener((o,a,b)->targetPreview.refresh());
        if(changes.getSelectionModel().getSelectedItem()!=null)provenanceDetails.setText(provenance(changes.getSelectionModel().getSelectedItem()).describe());
        dryRun.setOnAction(e->buildPreview(false)); preview.setOnAction(e->buildPreview(true)); export.setOnAction(e->apply());
        saveProfile.setOnAction(e->saveProfile()); open.setDisable(true);
        cancel.setOnAction(e->{if(operation!=null) {if(operation.cancel()) status.setText("Cancellation requested before file application");} else if(!busy) stage.close();});
        reviewed.selectedProperty().addListener((o,a,b)->updateButtons()); progress.setMaxWidth(Double.MAX_VALUE);
        status.setWrapText(true);
        final var actions=new FlowPane(dryRun,preview,export,saveProfile,open,cancel);actions.getStyleClass().add("filter-row");
        final var bottom = new VBox(8,notifications,reviewed,progress,status,actions);
        final var root = new BorderPane(tabs,settings,null,bottom,null); root.getStyleClass().add("workspace-view"); BorderPane.setMargin(tabs,new Insets(12,0,12,0));
        final var scene = new Scene(root,1120,780); new UiTheme().apply(scene); stage.setScene(scene);
        stage.setOnCloseRequest(e->{if(busy) {e.consume(); if(operation!=null&&!operation.applying()) operation.cancel(); status.setText("Wait for the active operation to finish; cancellation is disabled during file application.");}});
        stage.setOnHidden(event->{targetPreview.stop();foldersDelay.stop();requestedFolders=null;});
        stage.setMinWidth(900); stage.setMinHeight(600);
        workspace.profiles().stream().filter(profile->profile.id().equals(workspace.selectedProfileId()))
            .findFirst().ifPresent(profile->selectLoaded(profile,initialFormat));
        updateDestination();
        updateButtons();
    }
    public void show() { stage.show(); targetPreview.refresh();foldersDelay.playFromStart(); }
    private VBox changeSelection(final Set<ResourceLocation> selection) {
        final var rows = FXCollections.observableArrayList(saved.changes().values()); final var visible = new FilteredList<>(rows);
        changes.setItems(visible); changes.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        changes.getColumns().add(column("Recipe ID",c->c.id().toString(),330)); changes.getColumns().add(column("Operation",c->c.type().name(),100));
        changes.getColumns().add(column("Recipe Namespace",c->c.id().namespace(),170));
        changes.getColumns().add(column("Source Mod IDs (container metadata)",this::sourceMods,250)); changes.getColumns().add(column("Recipe type",this::recipeTypes,280));
        changes.getColumns().add(column("Active Source",c->provenance(c).activeSource(),300));
        changes.getColumns().add(column("Physical Source",c->provenance(c).discoveredDefinitions().stream().map(RecipeSource::physicalSource).distinct().collect(Collectors.joining("; ")),300));
        changes.getColumns().add(column("Original File",c->provenance(c).discoveredDefinitions().stream().map(RecipeSource::originalFile).distinct().collect(Collectors.joining("; ")),300));
        if(selection.isEmpty()&&copies.isEmpty()) changes.getSelectionModel().selectAll(); else for(final var row:rows) if(selection.contains(row.id())) changes.getSelectionModel().select(row);
        final var mode=new ComboBox<RecipeFilterMode>(FXCollections.observableArrayList(RecipeFilterMode.values()));mode.setValue(RecipeFilterMode.SOURCE_MOD);
        final var mod = new ComboBox<String>();
        final Runnable options=()->{mod.getItems().clear();mod.getItems().add("All");if(mode.getValue()==RecipeFilterMode.RECIPE_NAMESPACE)rows.stream().map(c->c.id().namespace()).distinct().sorted().forEach(mod.getItems()::add);else {mod.getItems().add("UNKNOWN");rows.stream().flatMap(c->mods(c).stream()).distinct().sorted().forEach(mod.getItems()::add);}mod.getSelectionModel().selectFirst();};options.run();
        final var type = new ComboBox<String>(); type.getItems().add("All recipe types"); rows.stream().flatMap(c->definitions(c).stream()).map(r->r.type().displayId()).distinct().sorted().forEach(type.getItems()::add); type.getSelectionModel().selectFirst();
        final Runnable filter=()->{visible.setPredicate(c->(mod.getSelectionModel().getSelectedIndex()<=0||(mode.getValue()==RecipeFilterMode.RECIPE_NAMESPACE?c.id().namespace().equals(mod.getValue()):mods(c).contains(mod.getValue())||(mod.getValue().equals("UNKNOWN")&&mods(c).isEmpty())))&&(type.getSelectionModel().getSelectedIndex()==0||definitions(c).stream().anyMatch(r->r.type().displayId().equals(type.getValue())))); changes.getSelectionModel().selectAll(); invalidate(); updateCounts();};
        mod.valueProperty().addListener((o,a,b)->filter.run()); type.valueProperty().addListener((o,a,b)->filter.run());
        mode.valueProperty().addListener((o,a,b)->{options.run();filter.run();});
        final var all = new Button("Select all visible"); all.setOnAction(e->changes.getSelectionModel().selectAll()); final var none = new Button("Clear selection"); none.setOnAction(e->changes.getSelectionModel().clearSelection());
        changes.getSelectionModel().getSelectedItems().addListener((javafx.collections.ListChangeListener<RecipeChange>)c->{invalidate();updateCounts();});
        updateCounts(); VBox.setVgrow(changes,Priority.ALWAYS);
        return new VBox(8,new Label("Source Mod uses container metadata, not authorship. Namespace is independent. Inspect every source in Sources / provenance; runtime winner remains UNKNOWN."),new HBox(10,mode,mod,type,all,none),counts,changes);
    }
    private List<RecipeDefinition> definitions(final RecipeChange change) {return change.replacement().isEmpty()?originals.findById(change.id()):change.replacement();}
    private RecipeProvenance provenance(final RecipeChange change) {return sourceMapping.resolve(change,originals,project,blocked.contains(change.id()));}
    private Set<String> mods(final RecipeChange change) {return provenance(change).sourceModIds();}
    private String sourceMods(final RecipeChange c) {return mods(c).isEmpty()?"UNKNOWN":String.join(", ",mods(c));}
    private String recipeTypes(final RecipeChange c) {return definitions(c).stream().map(r->r.type().displayId()).distinct().collect(Collectors.joining(", "));}
    private void updateCounts() {final var selected=changes.getSelectionModel().getSelectedItems(); counts.setText("Created: "+selected.stream().filter(c->c.type()==RecipeChangeType.CREATE).count()+"   Modified: "+selected.stream().filter(c->c.type()==RecipeChangeType.UPDATE).count()+"   Deleted: "+selected.stream().filter(c->c.type()==RecipeChangeType.DELETE).count()+"   Explicit unchanged copies: "+copies.size());}
    private SplitPane filePreview() {files.getSelectionModel().selectedItemProperty().addListener((o,a,b)->{content.setText(plan==null||b==null?"":plan.files().getOrDefault(b,"This previously generated file will be removed after its ownership hash is rechecked."));content.positionCaret(0);}); return new SplitPane(files,content);}
    private VBox planTable() {
        planned.setId("export-plan-table");
        planned.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        planned.getColumns().add(column("Result",this::resultName,138));
        planned.getColumns().add(column("Recipe ID",p->p.change().id().toString(),200));
        planned.getColumns().add(column("Change",p->p.change().type().name(),80));
        planned.getColumns().add(column("Format",this::formatName,132));
        final var targetColumn=column("Target File",(PlannedRecipe row)->String.join("; ",row.targetFiles()),307);
        targetColumn.setCellFactory(view->new TableCell<>() {
            private final Tooltip targetTip=new Tooltip();
            {
                setOnMouseClicked(event->{
                    if(event.getButton()==javafx.scene.input.MouseButton.PRIMARY&&event.getClickCount()==2
                        &&getTableRow()!=null&&getTableRow().getItem()!=null)editTargets(List.of(getTableRow().getItem()));
                });
            }
            @Override protected void updateItem(final String value,final boolean empty) {
                super.updateItem(value,empty);
                setText(empty?null:value);
                targetTip.setText(value);
                setTooltip(empty||value==null?null:targetTip);
            }
        });
        planned.getColumns().add(targetColumn);
        final var plannedStatus=column("Status",this::rowStatus,103);
        plannedStatus.setCellValueFactory(value->javafx.beans.binding.Bindings.createStringBinding(
            ()->rowStatus(value.getValue()),planReady));
        plannedStatus.setCellFactory(view->new TableCell<>() {
            private final StatusBadge badge=new StatusBadge();
            @Override protected void updateItem(final String value,final boolean empty) {
                super.updateItem(value,empty);
                if(empty||value==null){setGraphic(null);return;}
                final var row=getIndex()>=0&&getIndex()<planned.getItems().size()?planned.getItems().get(getIndex()):null;
                badge.update("Export status",value,row==null?"":row.capability().reason());
                setGraphic(badge);
            }
        });
        planned.getColumns().add(plannedStatus);
        final var edit=new Button("Configure selected targets");
        final var reset=new Button("Reset to profile defaults");
        edit.disableProperty().bind(planned.getSelectionModel().selectedItemProperty().isNull());
        reset.disableProperty().bind(edit.disableProperty());
        edit.setOnAction(event->editTargets(List.copyOf(planned.getSelectionModel().getSelectedItems())));
        reset.setOnAction(event->{
            planned.getSelectionModel().getSelectedItems().forEach(row->overrides.remove(row.change().id()));
            invalidate();
        });
        VBox.setVgrow(planned,Priority.ALWAYS);
        return new VBox(6,new HBox(8,edit,reset),planned);
    }

    private String resultName(final PlannedRecipe row) {
        return definitions(row.change()).stream().flatMap(recipe->recipe.outputs().stream())
            .filter(RecipeOutput.Fixed.class::isInstance).map(RecipeOutput.Fixed.class::cast)
            .map(output->output.id().toString()).distinct().limit(2).collect(Collectors.joining(", "));
    }

    private String formatName(final PlannedRecipe row) {
        return switch(row.exportMode()) {
            case "KUBEJS_DATA" -> "KubeJS JSON";
            case "KUBEJS_JAVASCRIPT" -> "KubeJS JavaScript";
            case "DATAPACK" -> "Datapack JSON";
            case "CRAFTTWEAKER" -> "CraftTweaker";
            default -> row.format().name();
        };
    }

    private String rowStatus(final PlannedRecipe row) {
        if(plan==null)return "PENDING";
        if(row.targetFiles().stream().anyMatch(conflictedTargets::contains))return "CONFLICT";
        if(!row.capability().supported()||row.targetFiles().isEmpty()||blockedRows.contains(row.change().id()))return "BLOCKED";
        return row.targetFiles().stream().anyMatch(file->!plan.expectedHashes().getOrDefault(file,"").isEmpty())
            ?"FILE_EXISTS":"READY";
    }

    private void editTargets(final List<PlannedRecipe> rows) {
        if(busy||rows.isEmpty())return;
        final var first=rows.getFirst();
        final var dialog=new Dialog<ButtonType>();
        dialog.initOwner(stage);
        dialog.setTitle(rows.size()==1?"Target File · "+first.change().id():"Configure "+rows.size()+" recipe targets");
        final var compatible=EnumSet.allOf(ExportFormat.class);
        compatible.remove(ExportFormat.AUTO);
        rows.forEach(row->compatible.retainAll(row.alternatives()));
        final var formats=new ComboBox<ExportFormat>(FXCollections.observableArrayList(compatible));
        formats.getItems().addFirst(ExportFormat.AUTO);
        final var initial=overrides.get(first.change().id());
        formats.setValue(rows.size()==1&&initial!=null&&formats.getItems().contains(initial.format())
            ?initial.format():ExportFormat.AUTO);
        final var fields=new ExportTargetFields();
        fields.target(rows.size()==1&&initial!=null?initial.target():new ExportTarget());
        final var live=new ExportTargetPreview(service,()->{
            final var replacement=new HashMap<>(overrides);
            final var override=overrideFor(first,formats.getValue(),fields.target(),rows.size()>1);
            replacement.put(first.change().id(),override);
            final var kind=overrideKind(override.format(),first);
            return new ExportTargetPreview.Probe(profile(replacement),first.change(),kind.format,kind.json);
        });
        final Runnable selectFormat=()->{
            final var kind=overrideKind(formats.getValue(),first);
            fields.extension(resolver.extension(kind.format,kind.json));
            live.refresh();
            try {
                final var current=profile();
                service.targetFolders(current,kind.format,kind.json,modpack.gameDirectory())
                    .whenComplete((found,error)->Platform.runLater(()->{
                        if(error==null&&dialog.isShowing()&&kind==overrideKind(formats.getValue(),first))fields.suggestions(found);
                    }));
            }catch(IllegalArgumentException invalid){fields.suggestions(List.of());}
        };
        fields.onChange(live::refresh);
        formats.valueProperty().addListener((o,a,b)->selectFormat.run());
        final var explanation=new Label(rows.size()==1?"AUTO uses the profile format. Empty fields use profile defaults."
            :"AUTO keeps each recipe’s current format. Empty fields keep its current setting. Preview uses the first selected recipe.");
        explanation.setWrapText(true);
        final var pane=dialog.getDialogPane();
        new UiTheme().apply(pane);
        pane.setContent(new VBox(8,new HBox(8,new Label("Format"),formats),fields,live,explanation));
        pane.setPrefWidth(690);
        pane.getButtonTypes().addAll(ButtonType.APPLY,ButtonType.CANCEL);
        dialog.setResizable(true);
        dialog.setOnShown(event->selectFormat.run());
        dialog.setOnHidden(event->live.stop());
        if(dialog.showAndWait().orElse(ButtonType.CANCEL)!=ButtonType.APPLY)return;
        rows.forEach(row->overrides.put(row.change().id(),overrideFor(row,formats.getValue(),fields.target(),rows.size()>1)));
        org.slf4j.LoggerFactory.getLogger(ExportWizard.class).debug("Export target overrides updated: {} recipes",rows.size());
        invalidate();
    }

    private TargetKind overrideKind(final ExportFormat choice,final PlannedRecipe row) {
        final var format=choice==ExportFormat.AUTO?row.format():choice;
        if(format==ExportFormat.KUBEJS&&row.format()==ExportFormat.KUBEJS)
            return row.exportMode().equals(KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name())?TargetKind.DATA:TargetKind.SCRIPT;
        return kindFor(format);
    }

    private ExportTargetOverride overrideFor(final PlannedRecipe row,final ExportFormat choice,
            final ExportTarget target,final boolean bulk) {
        final var previous=overrides.get(row.change().id());
        if(!bulk||previous==null)return new ExportTargetOverride(choice,target);
        final var retained=new ExportTarget(target.folder().isEmpty()?previous.target().folder():target.folder(),
            target.fileName().isEmpty()?previous.target().fileName():target.fileName());
        return new ExportTargetOverride(choice==ExportFormat.AUTO?previous.format():choice,retained);
    }

    private ExportTarget defaultTarget(final TargetKind kind) {
        return defaults.getOrDefault(kind,new ExportTarget());
    }

    private ExportProfile profile() {return profile(overrides);}

    private ExportProfile profile(final Map<ResourceLocation,ExportTargetOverride> selectedOverrides) {
        final var targets=new ExportTargetSettings(defaultTarget(TargetKind.SCRIPT),defaultTarget(TargetKind.DATA),
            defaultTarget(TargetKind.DATAPACK),defaultTarget(TargetKind.ZEN),namespace.getText(),selectedOverrides);
        return new ExportProfile(profileId,name.getText(),Path.of(target.getText()),format.getValue(),
            overwrite.getValue(),true,profileMinecraft,profileLoader,kubeJsMode.getValue(),targets);
    }

    private void loadProfile(final ExportProfile profile) {
        loading=true;
        profileMinecraft=profile.minecraftVersion();
        profileLoader=profile.loader();
        updateVersion();
        profileId=profile.id();
        name.setText(profile.name());
        target.setText(profile.targetDirectory().toString());
        format.setValue(profile.preferredFormat());
        kubeJsMode.setValue(profile.kubeJsMode());
        overwrite.setValue(profile.overwritePolicy());
        namespace.setText(profile.targets().namespace());
        for(final var kind:TargetKind.values())defaults.put(kind,profile.targets().target(kind.format,kind.json));
        overrides.clear();
        overrides.putAll(profile.targets().overrides());
        sourceConsent.setSelected(false);
        targetKind.setValue(kindFor(format.getValue()));
        loading=false;
        showDefaults();
        invalidate();
    }

    private void selectLoaded(final ExportProfile profile,final ExportFormat initialFormat) {
        loading=true;
        profiles.setValue(profile);
        loading=false;
        loadProfile(profile);
        if(initialFormat!=ExportFormat.AUTO)format.setValue(initialFormat);
    }

    private void updateVersion() {version.setText(profileMinecraft+" / "+profileLoader);}

    private void newProfile(final ExportFormat initialFormat) {
        final String id=UUID.randomUUID().toString().replace("-","");
        loading=true;
        profiles.setValue(null);
        loading=false;
        loadProfile(new ExportProfile(id,"Development",modpack.gameDirectory().toAbsolutePath().normalize(),initialFormat,
            OverwritePolicy.REFUSE,true,modpack.minecraftVersion().value(),modpack.loader().type().name(),KubeJsExportMode.AUTO));
    }

    private void duplicateProfile() {
        try {
            final var current=profile();
            loading=true;
            profiles.setValue(null);
            loading=false;
            final String id=UUID.randomUUID().toString().replace("-","");
            final String copyName=current.name().substring(0,Math.min(current.name().length(),113))+" copy";
            loadProfile(new ExportProfile(id,copyName,current.targetDirectory(),current.preferredFormat(),current.overwritePolicy(),
                current.backups(),current.minecraftVersion(),current.loader(),current.kubeJsMode(),current.targets()));
            name.requestFocus();
            name.selectAll();
        }catch(RuntimeException invalid){failed(invalid);}
    }

    private void deleteProfile() {
        final var profile=profiles.getValue();
        if(profile==null)return;
        final var confirmation=new Alert(Alert.AlertType.CONFIRMATION,"Delete profile “"+profile.name()+"” from this project?",
            ButtonType.OK,ButtonType.CANCEL);
        confirmation.initOwner(stage);
        new UiTheme().apply(confirmation.getDialogPane());
        if(confirmation.showAndWait().orElse(ButtonType.CANCEL)!=ButtonType.OK)return;
        setBusy(true);
        service.deleteProfile(project,profile.id()).thenCompose(ignored->service.workspace(project))
            .whenComplete((result,error)->Platform.runLater(()->{
                setBusy(false);
                if(error!=null){failed(error);return;}
                workspace=result;
                loading=true;
                profiles.getItems().setAll(result.profiles());
                loading=false;
                newProfile(ExportFormat.AUTO);
                status.setText("Profile removed. Existing exports were preserved.");
            }));
    }

    private TargetKind kindFor(final ExportFormat choice) {
        return switch(choice) {
            case DATAPACK -> TargetKind.DATAPACK;
            case CRAFTTWEAKER -> TargetKind.ZEN;
            case AUTO, KUBEJS -> kubeJsMode.getValue()==KubeJsExportMode.DATA_JSON?TargetKind.DATA:TargetKind.SCRIPT;
        };
    }

    private void showDefaults() {
        if(loading||targetKind.getValue()==null)return;
        final var kind=targetKind.getValue();
        targetFields.target(defaultTarget(kind));
        targetFields.extension(resolver.extension(kind.format,kind.json));
        targetPreview.refresh();
        foldersDelay.playFromStart();
    }

    private void targetEdited() {
        defaults.put(targetKind.getValue(),targetFields.target());
        invalidate();
    }

    private void refreshSuggestions() {
        try {
            final var current=profile();
            final var kind=targetKind.getValue();
            final var key=new SuggestionsKey(current.targetDirectory(),profileId,namespace.getText(),kind);
            if(key.equals(requestedFolders))return;
            requestedFolders=key;
            service.targetFolders(current,kind.format,kind.json,modpack.gameDirectory())
                .whenComplete((folders,error)->Platform.runLater(()->{
                    if(error==null&&key.equals(requestedFolders))targetFields.suggestions(folders);
                }));
        } catch(IllegalArgumentException invalid) {requestedFolders=null;targetFields.suggestions(List.of());}
    }

    private void rescheduleFolders() {
        requestedFolders=null;
        foldersDelay.playFromStart();
    }

    private void updateDestination() {
        try {
            final Path chosen=Path.of(target.getText()).normalize();
            if(chosen.startsWith(modpack.gameDirectory().normalize())||chosen.startsWith(modpack.selectedDirectory().normalize())) {
                destination.setText("Direct export into the imported instance. Choose a world’s datapacks folder for world installation.");
            } else {
                destination.setText("Staging directory. Install generated scripts or packs into Minecraft separately.");
            }
        } catch (IllegalArgumentException invalid) {destination.setText("Choose a valid absolute root directory.");}
    }

    private ExportTargetPreview.Probe probe() {
        final var selected=planned.getSelectionModel().getSelectedItem();
        if(tabs.getSelectionModel().getSelectedIndex()==1&&selected!=null) {
            final var override=overrides.get(selected.change().id());
            final var choice=override==null||override.format()==ExportFormat.AUTO?selected.format():override.format();
            final boolean json=choice==ExportFormat.DATAPACK||choice==ExportFormat.KUBEJS
                &&selected.exportMode().equals(KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name());
            return new ExportTargetPreview.Probe(profile(),selected.change(),choice,json);
        }
        final var change=changes.getSelectionModel().getSelectedItem();
        final var sample=change!=null?change:copies.isEmpty()?null:copyChange(copies.getFirst());
        final var kind=targetKind.getValue();
        return sample==null?null:new ExportTargetPreview.Probe(profile(),sample,kind.format,kind.json);
    }

    private RecipeChange copyChange(final RecipeDefinition copy) {
        return new RecipeChange(copy.id(),RecipeChangeType.CREATE,List.of(),List.of(copy),java.time.Instant.EPOCH,Map.of());
    }

    private ExportRequest request() {final var context=new ExportContext(modpack,originals,saved,project,profile(),workspace.manifests(),blocked,sourceConsent.isSelected(),gregTechSchemas);return new ExportRequest(context,changes.getSelectionModel().getSelectedItems().stream().map(RecipeChange::id).collect(Collectors.toSet()),Map.of(),copies);}
    private record Preview(ExportPlan plan,long creates,long updates,long unchanged,long conflicts,
                           Set<ResourceLocation> blocked,Set<String> conflictedTargets,String formats) {
        private Preview(final ExportPlan plan) {
            this(plan,plan.newFileCount(),plan.updatedFileCount(),plan.unchangedFileCount(),
                plan.diagnostics().stream().filter(d->d.level()==ExportDiagnostic.Level.ERROR
                    &&d.code()==ExportDiagnostic.Code.EXPORT_FILE_CONFLICT).count(),
                plan.diagnostics().stream().filter(d->d.level()==ExportDiagnostic.Level.ERROR)
                    .flatMap(d->d.recipeIds().stream()).collect(Collectors.toUnmodifiableSet()),
                plan.diagnostics().stream().filter(d->d.level()==ExportDiagnostic.Level.ERROR
                    &&d.code()==ExportDiagnostic.Code.EXPORT_FILE_CONFLICT)
                    .map(ExportDiagnostic::target).filter(path->!path.isEmpty()).collect(Collectors.toUnmodifiableSet()),
                plan.recipes().stream().collect(Collectors.groupingBy(PlannedRecipe::exportMode,TreeMap::new,Collectors.counting())).toString());
        }
    }

    private Preview lastPreview;

    private void buildPreview(final boolean showFiles) {
        try {
            final var request=request();
            setBusy(true);
            status.setText("Validating saved changes and generating preview…");
            progress.setProgress(-1);
            service.dryRun(request).thenApply(Preview::new).whenComplete((result,error)->Platform.runLater(()->{
                setBusy(false);
                progress.setProgress(0);
                if(error!=null){failed(error);return;}
                showPlan(result,showFiles);
            }));
        }catch(RuntimeException invalid){failed(invalid);}
    }

    private void showPlan(final Preview preview,final boolean showFiles) {
        lastPreview=preview;
        plan=preview.plan();
        blockedRows=preview.blocked();
        conflictedTargets=preview.conflictedTargets();
        reviewed.setSelected(false);
        planReady.set(true);
        planned.getItems().setAll(plan.recipes());
        planned.getSelectionModel().selectFirst();
        files.getItems().setAll(plan.files().keySet());
        files.getItems().addAll(plan.obsoleteFiles().stream().sorted().toList());
        files.getSelectionModel().selectFirst();
        if(files.getItems().isEmpty())content.setText("No generated files. See Diagnostics.");
        diagnostics.setText(describe(plan.diagnostics())+"\n\nValidated file hashes:\n"+plan.expectedHashes()+"\n\nRemovals:\n"+plan.obsoleteFiles());
        final long blockedCount=plan.recipes().stream().filter(row->Set.of("BLOCKED","CONFLICT").contains(rowStatus(row))).count();
        status.setText(plan.recipes().size()+" recipes · "+preview.creates()+" new · "+preview.updates()+" to update · "
            +preview.unchanged()+" unchanged · "+plan.obsoleteFiles().size()+" to remove · "+preview.conflicts()+" conflicts · "
            +blockedCount+" blocked\n"+preview.formats()+" · "+plan.request().context().profile().overwritePolicy()
            +(plan.valid()?" · Review generated files before Export.":" · Resolve errors in Diagnostics."));
        tabs.getSelectionModel().select(showFiles?2:1);
        updateButtons();
    }

    private void saveProfile() {
        try{
            final var current=profile();
            setBusy(true);
            service.saveProfile(project,current).thenCompose(ignored->service.workspace(project))
                .whenComplete((result,error)->Platform.runLater(()->{
                    setBusy(false);
                    if(error!=null){failed(error);return;}
                    workspace=result;
                    loading=true;
                    profiles.getItems().setAll(result.profiles());
                    profiles.getSelectionModel().select(current);
                    loading=false;
                    updateButtons();
                    status.setText("Profile saved beside the project.");
                }));
        }catch(RuntimeException error){failed(error);}
    }

    private void apply() {
        if(plan==null||!plan.valid()||!reviewed.isSelected())return;
        setBusy(true);operation=service.export(plan,value->Platform.runLater(()->{progress.setProgress(value.fraction());status.setText(value.stage());cancel.setDisable(value.applying());}));
        operation.result().whenComplete((result,error)->Platform.runLater(()->{operation=null;if(error!=null){setBusy(false);failed(error);return;}diagnostics.appendText("\n\nRESULT: "+result.status()+"\n"+describe(result.diagnostics()));status.setText(result.status()==ExportResult.Status.SUCCESS
            ?"Export completed · "+lastPreview.plan().recipes().size()+" recipes · "+lastPreview.creates()+" files created · "
                +lastPreview.updates()+" updated · "+lastPreview.unchanged()+" unchanged"
            :result.status()+" — see Diagnostics for the write or recovery report.");progress.setProgress(result.status()==ExportResult.Status.SUCCESS?1:0);open.setDisable(result.status()!=ExportResult.Status.SUCCESS);reviewed.setSelected(false);export.setDisable(true);tabs.getSelectionModel().select(3);
            if(result.status()==ExportResult.Status.SUCCESS)showResultDirectories(lastPreview.plan());
            // Ownership information must be refreshed before the next export in this window.
            notifications.show(result.status()==ExportResult.Status.SUCCESS?NotificationBanner.Kind.SUCCESS:result.status()==ExportResult.Status.CANCELLED?NotificationBanner.Kind.INFO:NotificationBanner.Kind.ERROR,status.getText());
            service.workspace(project).whenComplete((fresh,failure)->Platform.runLater(()->{if(failure==null)workspace=fresh;else failed(failure);plan=null;planReady.set(false);setBusy(false);updateButtons();}));}));
    }
    private void showResultDirectories(final ExportPlan exported) {
        final var root=exported.request().context().profile().targetDirectory();
        final var directories=new TreeSet<Path>();
        directories.add(root);
        exported.files().keySet().forEach(file->directories.add(root.resolve(file).getParent()));
        open.getItems().setAll(directories.stream().limit(64).map(path->{
            final var entry=new MenuItem(path.equals(root)?"Export root":root.relativize(path).toString());
            entry.setOnAction(event->openDirectory.accept(path));
            return entry;
        }).toList());
    }
    private String describe(final List<ExportDiagnostic> entries) {return entries.stream().map(d->d.level()+" "+d.code()+" "+d.recipeIds()+" ["+d.format()+"]\n"+d.message()+"\nAction: "+d.suggestedAction()).collect(Collectors.joining("\n\n"));}
    private void invalidate() {
        if(loading)return;
        plan=null;
        planReady.set(false);
        reviewed.setSelected(false);
        open.setDisable(true);
        status.setText("Settings or selection changed. Rebuild Preview before Export.");
        updateDestination();
        targetPreview.refresh();
        updateButtons();
    }
    private void setBusy(final boolean value) {busy=value;settings.setDisable(value);tabs.getTabs().getFirst().getContent().setDisable(value);planned.setDisable(value);updateButtons();}
    private void updateButtons() {dryRun.setDisable(busy);preview.setDisable(busy);saveProfile.setDisable(busy);removeProfile.setDisable(busy||profiles.getValue()==null);duplicateProfile.setDisable(busy);export.setDisable(busy||plan==null||!plan.valid()||!reviewed.isSelected());reviewed.setDisable(busy||plan==null);cancel.setDisable(busy&&operation==null);}
    private void failed(final Throwable error) {Throwable root=error;while(root.getCause()!=null)root=root.getCause();status.setText("Export operation failed: "+root.getMessage());diagnostics.setText(root.toString());notifications.show(NotificationBanner.Kind.ERROR,"Export operation failed. Review Diagnostics before retrying.");tabs.getSelectionModel().select(3);}
    private <T> TableColumn<T,String> column(final String title,final java.util.function.Function<T,String> text,final int width) {final var c=new TableColumn<T,String>(title);c.setCellValueFactory(value->new ReadOnlyStringWrapper(text.apply(value.getValue())));c.setPrefWidth(width);return c;}
    private ListCell<ExportProfile> profileCell() {return new ListCell<>() {@Override protected void updateItem(final ExportProfile p,final boolean empty){super.updateItem(p,empty);setText(empty||p==null?null:p.name());}};}
    private TextArea area() {final var result=new TextArea();result.setEditable(false);return result;}
    private Tab tab(final String title,final javafx.scene.Node node) {final var tab=new Tab(title,node);tab.setClosable(false);return tab;}
}
