package dev.recipeeditor.ui;

import java.util.concurrent.CompletableFuture;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.exporters.*;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeSet;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import dev.recipeeditor.recipeengine.editor.SourceConflict;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.DirectoryChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Presents saved changes and immutable previews; export services own all I/O.
 */
public final class ExportWizard {
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(ExportWizard.class);
  private final Stage stage = new Stage();
  private final RecipeExportService service;
  private final ModpackDefinition modpack;
  private final RecipeIndex originals;
  private RecipeChangeSet saved;
  private Set<ResourceLocation> acceptedUnverifiedJson = Set.of();
  private java.util.function.BooleanSupplier canValidateBatch = () -> false;
  private java.util.function.BiFunction<String, String, CompletableFuture<String>> validateBatch;
  private final Path project;
  private final Set<ResourceLocation> blocked;
  private final List<RecipeDefinition> copies;
  private final Consumer<Path> openDirectory;
  private final Map<String, String> gregTechSchemas;
  private ExportWorkspace workspace;
  private final ComboBox<ExportProfile> profiles = new ComboBox<>();
  private final TextField name = new TextField("Development"), target = new TextField(), namespace = new TextField();
  private final ComboBox<ExportFormat> format = new ComboBox<>(FXCollections.observableArrayList(
      ExportFormat.AUTO, ExportFormat.DATAPACK, ExportFormat.KUBEJS_JSON, ExportFormat.KUBEJS_JAVASCRIPT, ExportFormat.CRAFTTWEAKER));
  private final ComboBox<KubeJsExportMode> kubeJsMode = new ComboBox<>(FXCollections.observableArrayList(KubeJsExportMode.values()));
  private final ComboBox<OverwritePolicy> overwrite = new ComboBox<>(FXCollections.observableArrayList(OverwritePolicy.values()));
  private final ComboBox<ScriptWriteMode> scriptMode = new ComboBox<>(FXCollections.observableArrayList(ScriptWriteMode.values()));
  private final CheckBox adoptScript = new CheckBox("Adopt existing script for this export");
  private final HBox scriptSettings = new HBox(8, new Label("Script write mode"), scriptMode, adoptScript);
  private final CheckBox sourceConsent = new CheckBox("Allow writing into the imported modpack for this export"), reviewed = new CheckBox("I reviewed generated files, replacements and removals");
  private final CheckBox stageKubeJs = new CheckBox("Prepare files for a future KubeJS installation (staging only)");
  private final TableView<RecipeChange> changes = new TableView<>();
  private final CheckBox showExported = new CheckBox("Include exported revisions");
  private final CheckBox showDismissed = new CheckBox("Show excluded changes");
  private Set<ResourceLocation> acknowledged = Set.of();
  private Runnable filterChanges = () -> {};
  private ExportProfile pendingProfile;
  private ExportFormat pendingFormat;
  private long pendingRevision;
  private final TableView<PlannedRecipe> planned = new TableView<>();
  private final TextArea diagnostics = area();
  private final TextArea provenanceDetails = area();
  private final ExportSourceMapping sourceMapping = new ExportSourceMapping();
  private final Label counts = new Label(), status = new Label("Select saved changes to prepare the export plan.");
  private final NotificationBanner notifications = new NotificationBanner();
  private final Button dryRun = new Button("Dry Run"), preview = new Button("Preview"), export = new Button("Export"), cancel = new Button("Cancel"), saveProfile = new Button("Save Profile");
  private final MenuButton open = new MenuButton("Open export folder");
  private final Button verifyRuntime = new Button("Verify in Minecraft");
  private ExportPlan lastSuccessfulExport;
  private java.util.function.Supplier<CompletableFuture<dev.recipeeditor.companionprotocol.RuntimeData.Snapshot>> collectForVerification;
  private final ProgressBar progress = new ProgressBar(0);

  private enum TargetKind {
    SCRIPT("KubeJS JavaScript", ExportFormat.KUBEJS, false),
    DATA("KubeJS JSON", ExportFormat.KUBEJS, true),
    DATAPACK("Datapack JSON", ExportFormat.DATAPACK, true),
    ZEN("CraftTweaker", ExportFormat.CRAFTTWEAKER, false);
    private final String text;
    private final ExportFormat format;
    private final boolean json;

    TargetKind(final String text, final ExportFormat format, final boolean json) {
      this.text = text;
      this.format = format;
      this.json = json;
    }

    @Override
    public String toString() {
      return text;
    }
  }

  private record SuggestionsKey(Path root, String profileId, String namespace, TargetKind kind, String folder) {
  }

  private final ComboBox<TargetKind> targetKind = new ComboBox<>(FXCollections.observableArrayList(TargetKind.values()));
  private final HBox mixedTargets = new HBox(8, new Label("Configure destination"), targetKind);
  private final Button migrateDatapack = new Button("Use custom_recipes and keep the previous datapack");
  private ExportFormat profilePreference = ExportFormat.AUTO;
  private final Map<TargetKind, ExportTarget> defaults = new EnumMap<>(TargetKind.class);
  private final Map<ResourceLocation, ExportTargetOverride> overrides = new HashMap<>();
  private Set<ResourceLocation> blockedRows = Set.of();
  private Set<String> conflictedTargets = Set.of();
  private Map<ResourceLocation, PlannedRecipe> plannedById = Map.of();
  private Map<ResourceLocation, List<ExportDiagnostic>> recipeDiagnostics = Map.of();
  private boolean globallyBlocked;
  private final javafx.beans.property.BooleanProperty planReady = new javafx.beans.property.SimpleBooleanProperty();
  private final ExportTargetResolver resolver = new ExportTargetResolver();
  private final ExportTargetFields targetFields = new ExportTargetFields();
  private final PauseTransition foldersDelay = new PauseTransition(Duration.millis(280));
  private final PauseTransition planDelay = new PauseTransition(Duration.millis(350));
  private java.util.concurrent.CompletableFuture<ExportPlan> pendingPlan;
  private long planRevision;
  private SuggestionsKey requestedFolders;
  private final ExportTargetPreview targetPreview;
  private final Label destination = new Label();
  private final Button resolveSource = new Button("Resolve source conflict");
  private Map<ResourceLocation, SourceConflict> sourceConflicts = Map.of();
  private Map<String, String> generatedRecipeWarnings = Map.of();
  private Consumer<ResourceLocation> reviewSource = id -> {
  };

  private enum DatapackDestination {
    STAGING("Staging folder"), WORLD("World datapack");
    private final String label;

    DatapackDestination(final String label) {
      this.label = label;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  private final ComboBox<DatapackDestination> datapackDestination = new ComboBox<>(
      FXCollections.observableArrayList(DatapackDestination.values()));
  private final HBox datapackDestinationRow = new HBox(8, new Label("Destination"), datapackDestination);
  private boolean refreshingDestination;
  private Path worldRoot;
  private final Button removeProfile = new Button("Delete");
  private final Button duplicateProfile = new Button("Duplicate");
  private String profileMinecraft, profileLoader;
  private final Label version = new Label();
  private String profileId = UUID.randomUUID().toString().replace("-", "");
  private ExportPlan plan;
  private ExportOperation operation;
  private boolean busy, loading;
  private final VBox settings = new VBox(8);
  private final TabPane tabs = new TabPane();
  private RecipeDisplayNameResolver displayNames = new RecipeDisplayNameResolver(
      new dev.recipeeditor.registry.RegistryIndex(List.of()), new RecipeTypeDisplayNameResolver());
  private DiscoveryResult discovery;
  private dev.recipeeditor.registry.TextureResourceService textures;
  private String language = Locale.getDefault().getLanguage().equals("ru") ? "ru_ru" : "en_us";

  public ExportWizard(final Window owner, final RecipeExportService service, final ModpackDefinition modpack,
                      final RecipeIndex originals, final RecipeChangeSet saved, final Path project, final Set<ResourceLocation> blocked,
                      final ExportWorkspace workspace, final Set<ResourceLocation> selection, final ExportFormat initialFormat,
                      final List<RecipeDefinition> copies, final Consumer<Path> openDirectory) {
    this(owner, service, modpack, originals, saved, project, blocked, workspace, selection, initialFormat, copies, openDirectory, Map.of());
  }

  public ExportWizard(final Window owner, final RecipeExportService service, final ModpackDefinition modpack,
                      final RecipeIndex originals, final RecipeChangeSet saved, final Path project, final Set<ResourceLocation> blocked,
                      final ExportWorkspace workspace, final Set<ResourceLocation> selection, final ExportFormat initialFormat,
                      final List<RecipeDefinition> copies, final Consumer<Path> openDirectory, final Map<String, String> gregTechSchemas) {
    this.service = service;
    this.modpack = modpack;
    this.originals = originals;
    this.saved = saved;
    this.project = project;
    profileMinecraft = modpack.minecraftVersion().value();
    profileLoader = modpack.loader().type().name();
    updateVersion();
    this.blocked = Set.copyOf(blocked);
    this.workspace = workspace;
    this.copies = List.copyOf(copies);
    this.openDirectory = openDirectory;
    this.gregTechSchemas = Map.copyOf(gregTechSchemas);
    targetPreview = new ExportTargetPreview();
    stage.initOwner(owner);
    stage.initModality(Modality.WINDOW_MODAL);
    stage.setTitle("Recipe Export Wizard — saved project changes");
    kubeJsMode.setValue(KubeJsExportMode.AUTO);
    format.setValue(displayChoice(initialFormat));
    overwrite.setValue(OverwritePolicy.REFUSE);
    format.setId("export-format");
    profiles.setCellFactory(list -> profileCell());
    profiles.setButtonCell(profileCell());
    profiles.getItems().setAll(workspace.profiles());
    profiles.setPromptText("New profile");
    profiles.valueProperty().addListener((o, a, b) -> {
      if (loading || b == null) return;
      loadProfile(b);
      service.selectProfile(project, b.id()).whenComplete((ignored, error) -> {
        if (error != null) Platform.runLater(() -> failed(error));
      });
    });
    final var fresh = new Button("Create");
    fresh.setOnAction(e -> newProfile(initialFormat));
    removeProfile.setOnAction(e -> deleteProfile());
    duplicateProfile.setOnAction(e -> duplicateProfile());
    final var browse = new Button("Browse…");
    browse.setOnAction(e -> {
      final var chooser = new DirectoryChooser();
      chooser.setTitle("Select an existing export output directory");
      try {
        final var folder = Path.of(target.getText());
        if (java.nio.file.Files.isDirectory(folder)) chooser.setInitialDirectory(folder.toFile());
      } catch (IllegalArgumentException ignored) {
      }
      final var folder = chooser.showDialog(stage);
      if (folder != null) target.setText(folder.toString());
    });
    target.setId("export-root-directory");
    target.setText(project.toAbsolutePath().normalize().getParent().toString());
    datapackDestinationRow.managedProperty().bind(datapackDestinationRow.visibleProperty());
    datapackDestination.setOnAction(event -> changeDatapackDestination());
    namespace.setPromptText("Suggestion only");
    namespace.setPrefColumnCount(12);
    targetKind.setValue(kindFor(initialFormat));
    targetKind.setAccessibleText("Destination format in this mixed plan");
    mixedTargets.setVisible(false);
    mixedTargets.managedProperty().bind(mixedTargets.visibleProperty());
    migrateDatapack.managedProperty().bind(migrateDatapack.visibleProperty());
    migrateDatapack.setVisible(false);
    migrateDatapack.setOnAction(event -> migrateDatapack());
    targetFields.onChange(this::targetEdited);
    foldersDelay.setOnFinished(event -> refreshSuggestions());
    planDelay.setOnFinished(event -> buildPreview(false, false));
    HBox.setHgrow(target, Priority.ALWAYS);
    final var kubeSettings = new HBox(8, new Label("KubeJS mode"), kubeJsMode);
    if (KubeJsCompatibility.supportsPlatform(modpack)) {
      kubeSettings.visibleProperty().bind(format.valueProperty().isEqualTo(ExportFormat.AUTO)
          .or(format.valueProperty().isEqualTo(ExportFormat.KUBEJS)));
    } else kubeSettings.setVisible(false);
    kubeSettings.managedProperty().bind(kubeSettings.visibleProperty());
    final var namespaceSettings = new HBox(8, new Label("Namespace suggestion"), namespace);
    namespaceSettings.visibleProperty().bind(targetKind.valueProperty().isEqualTo(TargetKind.DATAPACK)
        .or(targetKind.valueProperty().isEqualTo(TargetKind.DATA)));
    namespaceSettings.managedProperty().bind(namespaceSettings.visibleProperty());
    final var advanced = new TitledPane("Advanced", new FlowPane(8, 6, kubeSettings, namespaceSettings, version));
    advanced.setExpanded(false);
    stageKubeJs.managedProperty().bind(stageKubeJs.visibleProperty());
    scriptSettings.managedProperty().bind(scriptSettings.visibleProperty());
    scriptMode.setId("script-write-mode");
    scriptMode.setValue(ScriptWriteMode.PROFILE_DEFAULT);
    scriptMode.valueProperty().addListener((o, a, b) -> invalidate());
    adoptScript.selectedProperty().addListener((o, a, b) -> invalidate());
    resolveSource.managedProperty().bind(resolveSource.visibleProperty());
    resolveSource.setVisible(false);
    resolveSource.setOnAction(event -> {
      final var id = selectedConflict();
      if (id != null) {
        stage.close();
        reviewSource.accept(id);
      }
    });
    settings.getChildren().addAll(new HBox(8, new Label("Profile"), profiles, fresh, duplicateProfile, removeProfile, new Label("Name"), name),
        new HBox(8, new Label("Root folder"), target, browse),
        new FlowPane(8, 6, new Label("Export format"), format, new Label("Overwrite"), overwrite),
        mixedTargets, datapackDestinationRow, targetFields, scriptSettings, migrateDatapack, targetPreview, resolveSource, destination, sourceConsent, stageKubeJs, advanced);
    name.textProperty().addListener((o, a, b) -> invalidate());
    target.textProperty().addListener((o, a, b) -> {
      invalidate();
      rescheduleFolders();
    });
    namespace.textProperty().addListener((o, a, b) -> {
      invalidate();
      rescheduleFolders();
    });
    targetKind.valueProperty().addListener((o, a, b) -> showDefaults());
    format.valueProperty().addListener((o, a, b) -> {
      if (!loading && b != null) {
        invalidate();
        updateFormatRoot(a, b);
        mixedTargets.setVisible(false);
        targetKind.setValue(kindFor(b));
        showDefaults();
        updateDestination();
      }
    });
    overwrite.valueProperty().addListener((o, a, b) -> invalidate());
    sourceConsent.selectedProperty().addListener((o, a, b) -> invalidate());
    stageKubeJs.selectedProperty().addListener((o, a, b) -> invalidate());
    kubeJsMode.valueProperty().addListener((o, a, b) -> {
      if (!loading && format.getValue() == ExportFormat.KUBEJS) targetKind.setValue(kindFor(format.getValue()));
      invalidate();
    });
    tabs.getTabs().addAll(tab("Changes", changeSelection(selection)), tab("Export Plan", planTable()), tab("Diagnostics", diagnostics));
    tabs.getTabs().add(tab("Sources / provenance", provenanceDetails));
    changes.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
      provenanceDetails.setText(b == null ? "Select a change to inspect all definitions" : provenance(b).describe());
      showTarget();
    });
    planned.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
      if (b != null) provenanceDetails.setText(b.provenance().describe());
      showTarget();
    });
    tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> showTarget());
    if (changes.getSelectionModel().getSelectedItem() != null)
      provenanceDetails.setText(provenance(changes.getSelectionModel().getSelectedItem()).describe());
    dryRun.setOnAction(e -> buildPreview(true, false));
    preview.setOnAction(e -> buildPreview(true, true));
    export.setOnAction(e -> apply());
    saveProfile.setOnAction(e -> saveProfile());
    open.setDisable(true);
    cancel.setOnAction(e -> {
      if (operation != null) {
        if (operation.cancel()) status.setText("Cancellation requested before file application");
      } else if (!busy) stage.close();
    });
    reviewed.selectedProperty().addListener((o, a, b) -> updateButtons());
    progress.setMaxWidth(Double.MAX_VALUE);
    status.setWrapText(true);
    final var unverified = new Button("Review unverified drafts");
    unverified.setOnAction(event -> reviewUnverified());
    verifyRuntime.setOnAction(event -> verifyRuntimeExport());
    final var actions = new FlowPane(dryRun, preview, export, verifyRuntime, unverified, saveProfile, open, cancel);
    actions.getStyleClass().add("filter-row");
    final var bottom = new VBox(8, notifications, reviewed, progress, status, actions);
    final var root = new BorderPane(tabs, settings, null, bottom, null);
    root.getStyleClass().add("workspace-view");
    BorderPane.setMargin(tabs, new Insets(12, 0, 12, 0));
    final var scene = new Scene(root, 1120, 780);
    new UiTheme().apply(scene);
    stage.setScene(scene);
    stage.setOnCloseRequest(e -> {
      if (busy) {
        e.consume();
        if (operation != null && !operation.applying()) operation.cancel();
        status.setText("Wait for the active operation to finish; cancellation is disabled during file application.");
      }
    });
    stage.setOnHidden(event -> {
      cancelPlan();
      foldersDelay.stop();
      requestedFolders = null;
    });
    stage.setMinWidth(900);
    stage.setMinHeight(600);
    workspace.profiles().stream().filter(profile -> profile.id().equals(workspace.selectedProfileId()))
        .findFirst().ifPresent(profile -> selectLoaded(profile, initialFormat));
    showDefaults();
    updateDestination();
    updateButtons();
  }

  ExportWizard presentation(final DiscoveryResult discovery, final RecipeDisplayNameResolver displayNames,
                            final String language, final dev.recipeeditor.registry.TextureResourceService textures) {
    this.discovery = discovery;
    this.displayNames = displayNames;
    this.language = language;
    this.textures = textures;
    changes.refresh();
    return this;
  }

  public void show() {
    stage.show();
    invalidate();
    foldersDelay.playFromStart();
  }

  void sourceConflicts(final List<SourceConflict> conflicts, final Consumer<ResourceLocation> review) {
    sourceConflicts = conflicts.stream().collect(Collectors.toUnmodifiableMap(SourceConflict::recipeId, value -> value));
    reviewSource = review;
    showTarget();
  }

  void generatedRecipeWarnings(final List<dev.recipeeditor.companionprotocol.RuntimeData.Recipe> recipes) {
    final var warnings = new java.util.HashMap<String, String>();
    for (final var recipe : recipes)
      GregTechConcreteRecipeWarning.describe(recipe).ifPresent(message -> warnings.put(recipe.id(), message));
    generatedRecipeWarnings = Map.copyOf(warnings);
  }

  private ResourceLocation selectedConflict() {
    final var row = planned.getSelectionModel().getSelectedItem();
    final var change = changes.getSelectionModel().getSelectedItem();
    final var id = tabs.getSelectionModel().getSelectedIndex() == 1 && row != null ? row.change().id() : change == null ? null : change.id();
    return id != null && sourceConflicts.containsKey(id) ? id : sourceConflicts.keySet().stream()
        .filter(blockedId -> changes.getSelectionModel().getSelectedItems().stream().anyMatch(selected -> selected.id().equals(blockedId)))
        .findFirst().orElse(null);
  }

  private VBox changeSelection(final Set<ResourceLocation> selection) {
    final var rows = FXCollections.observableArrayList(saved.changes().values());
    final var visible = new FilteredList<>(rows);
    changes.setItems(visible);
    changes.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
    changes.getColumns().add(column("Recipe ID", c -> c.id().toString(), 330));
    changes.getColumns().add(column("Operation", c -> c.type().name(), 100));
    changes.getColumns().add(column("Recipe Namespace", c -> c.id().namespace(), 170));
    changes.getColumns().add(column("Source Mod IDs (container metadata)", this::sourceMods, 250));
    final var typeColumn = column("Recipe type", this::recipeTypes, 280);
    typeColumn.setCellFactory(view -> new TableCell<>() {
      @Override protected void updateItem(final String value, final boolean empty) {
        super.updateItem(value, empty);
        final var row = getTableRow() == null ? null : getTableRow().getItem();
        setText(empty ? null : value);
        setTooltip(empty || row == null ? null : new Tooltip(recipeTypeIds(row).collect(Collectors.joining("\n"))));
      }
    });
    changes.getColumns().add(typeColumn);
    changes.getColumns().add(column("Active Source", c -> provenance(c).activeSource(), 300));
    changes.getColumns().add(column("Physical Source", c -> provenance(c).discoveredDefinitions().stream().map(RecipeSource::physicalSource).distinct().collect(Collectors.joining("; ")), 300));
    changes.getColumns().add(column("Original File", c -> provenance(c).discoveredDefinitions().stream().map(RecipeSource::originalFile).distinct().collect(Collectors.joining("; ")), 300));
    if (selection.isEmpty() && copies.isEmpty()) changes.getSelectionModel().selectAll();
    else for (final var row : rows) if (selection.contains(row.id())) changes.getSelectionModel().select(row);
    final var mode = new ComboBox<RecipeFilterMode>(FXCollections.observableArrayList(RecipeFilterMode.values()));
    mode.setValue(RecipeFilterMode.SOURCE_MOD);
    final var mod = new ComboBox<String>();
    final Runnable options = () -> {
      mod.getItems().clear();
      mod.getItems().add("All");
      if (mode.getValue() == RecipeFilterMode.RECIPE_NAMESPACE)
        rows.stream().map(c -> c.id().namespace()).distinct().sorted().forEach(mod.getItems()::add);
      else {
        mod.getItems().add("UNKNOWN");
        rows.stream().flatMap(c -> mods(c).stream()).distinct().sorted().forEach(mod.getItems()::add);
      }
      mod.getSelectionModel().selectFirst();
    };
    options.run();
    final var type = new ComboBox<String>();
    type.setCellFactory(view -> recipeTypeCell());
    type.setButtonCell(recipeTypeCell());
    type.getItems().add("All recipe types");
    rows.stream().flatMap(c -> definitions(c).stream()).map(r -> r.type().displayId()).distinct().sorted().forEach(type.getItems()::add);
    type.getSelectionModel().selectFirst();
    final Runnable filter = () -> {
      visible.setPredicate(c -> (showDismissed.isSelected() || !dismissed(c))
          && (showExported.isSelected() || !acknowledged.contains(c.id()))
          && (mod.getSelectionModel().getSelectedIndex() <= 0 || (mode.getValue() == RecipeFilterMode.RECIPE_NAMESPACE ? c.id().namespace().equals(mod.getValue()) : mods(c).contains(mod.getValue()) || (mod.getValue().equals("UNKNOWN") && mods(c).isEmpty()))) && (type.getSelectionModel().getSelectedIndex() == 0 || definitions(c).stream().anyMatch(r -> r.type().displayId().equals(type.getValue()))));
    };
    filterChanges = filter;
    final Runnable selectFiltered = () -> {
      filter.run();
      changes.getSelectionModel().selectAll();
      invalidate();
      updateCounts();
    };
    mod.valueProperty().addListener((o, a, b) -> selectFiltered.run());
    type.valueProperty().addListener((o, a, b) -> selectFiltered.run());
    showExported.selectedProperty().addListener((o, a, b) -> selectFiltered.run());
    showDismissed.selectedProperty().addListener((o, a, b) -> selectFiltered.run());
    mode.valueProperty().addListener((o, a, b) -> {
      options.run();
      selectFiltered.run();
    });
    final var all = new Button("Select all visible");
    all.setOnAction(e -> changes.getSelectionModel().selectAll());
    final var none = new Button("Clear selection");
    none.setOnAction(e -> changes.getSelectionModel().clearSelection());
    final var dismiss = new Button("Exclude selected");
    dismiss.setOnAction(e -> setDismissed(true));
    final var restore = new Button("Restore selected");
    restore.setOnAction(e -> setDismissed(false));
    changes.getColumns().add(column("Queue status", c -> blocked.contains(c.id()) ? "Conflict" : dismissed(c) ? "Excluded"
        : acknowledged.contains(c.id()) ? "Exported" : "Pending", 110));
    changes.getSelectionModel().getSelectedItems().addListener((javafx.collections.ListChangeListener<RecipeChange>) c -> {
      invalidate();
      updateCounts();
    });
    updateCounts();
    VBox.setVgrow(changes, Priority.ALWAYS);
    return new VBox(8, new Label("Inspect original definitions in Sources / provenance."),
        new HBox(10, mode, mod, type, all, none, showExported),
        new HBox(10, showDismissed, dismiss, restore), counts, changes);
  }

  private boolean dismissed(final RecipeChange change) {
    return !blocked.contains(change.id()) && workspace.dismissed(change);
  }

  private void setDismissed(final boolean dismiss) {
    final var selected = changes.getSelectionModel().getSelectedItems().stream()
        .filter(change -> workspace.dismissed(change) != dismiss)
        .filter(change -> !dismiss || !acknowledged.contains(change.id())).toList();
    if (selected.isEmpty()) return;
    if (dismiss && selected.stream().anyMatch(change -> blocked.contains(change.id())
        || change.metadata().containsKey(dev.recipeeditor.recipeengine.editor.RecipeMigrationLink.PEER))) {
      status.setText("Resolve source conflicts and linked recipe migrations before excluding those rows.");
      return;
    }
    if (dismiss) {
      final var confirmation = new Alert(Alert.AlertType.CONFIRMATION,
          "Exclude " + selected.size() + " selected revisions from the export queue? "
              + "Recipes and their saved changes stay in the project. You can restore the revisions here.");
      confirmation.initOwner(stage);
      if (confirmation.showAndWait().filter(ButtonType.OK::equals).isEmpty()) return;
    }
    setBusy(true);
    service.setDismissed(project, selected, dismiss).whenComplete((result, error) -> Platform.runLater(() -> {
      setBusy(false);
      if (error != null) {
        failed(error);
        return;
      }
      workspace = result;
      filterChanges.run();
      changes.refresh();
      invalidate();
      updateCounts();
    }));
  }

  private List<RecipeDefinition> definitions(final RecipeChange change) {
    return change.replacement().isEmpty() ? originals.findById(change.id()) : change.replacement();
  }

  private RecipeProvenance provenance(final RecipeChange change) {
    return sourceMapping.resolve(change, originals, project, blocked.contains(change.id()));
  }

  private Set<String> mods(final RecipeChange change) {
    return provenance(change).sourceModIds();
  }

  private String sourceMods(final RecipeChange c) {
    return mods(c).isEmpty() ? "UNKNOWN" : String.join(", ", mods(c));
  }

  private String recipeTypes(final RecipeChange c) {
    return recipeTypeIds(c).map(type -> displayNames.categoryName(type, language)).collect(Collectors.joining(", "));
  }

  private java.util.stream.Stream<String> recipeTypeIds(final RecipeChange change) {
    return definitions(change).stream().map(recipe -> recipe.type().displayId()).distinct();
  }

  private ListCell<String> recipeTypeCell() {
    return new ListCell<>() {
      @Override protected void updateItem(final String id, final boolean empty) {
        super.updateItem(id, empty);
        final boolean resourceId = !empty && id != null && id.contains(":");
        setText(empty ? null : resourceId ? displayNames.categoryName(id, language) : id);
        setTooltip(resourceId ? new Tooltip(id) : null);
      }
    };
  }

  private void updateCounts() {
    final var selected = changes.getSelectionModel().getSelectedItems().stream().filter(c -> !dismissed(c)).toList();
    counts.setText("Created: " + selected.stream().filter(c -> c.type() == RecipeChangeType.CREATE).count() + "   Modified: " + selected.stream().filter(c -> c.type() == RecipeChangeType.UPDATE).count() + "   Deleted: " + selected.stream().filter(c -> c.type() == RecipeChangeType.DELETE).count() + "   Explicit unchanged copies: " + copies.size());
  }

  private VBox planTable() {
    planned.setId("export-plan-table");
    planned.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
    planned.getColumns().add(resultColumn());
    planned.getColumns().add(column("Recipe ID", p -> p.change().id().toString(), 200));
    planned.getColumns().add(column("Change", p -> p.change().type().name(), 80));
    planned.getColumns().add(column("Script action", row -> recipeDiagnostics.getOrDefault(row.change().id(), List.of()).stream()
        .filter(diagnostic -> diagnostic.code() == ExportDiagnostic.Code.KUBEJS_SCRIPT_ACTION).map(ExportDiagnostic::message)
        .findFirst().orElse(""), 125));
    planned.getColumns().add(column("Requested Format", row -> row.requestedFormat().toString(), 128));
    planned.getColumns().add(column("Resolved Format", ExportWizard::formatName, 138));
    final var targetColumn = column("Target File", (PlannedRecipe row) -> row.targetFiles().isEmpty() ? "Unavailable" : String.join("; ", row.targetFiles()), 307);
    targetColumn.setCellValueFactory(value -> javafx.beans.binding.Bindings.createStringBinding(
        () -> !planReady.get() ? "Checking…" : value.getValue().targetFiles().isEmpty() ? "Unavailable" :
            String.join("; ", value.getValue().targetFiles()), planReady));
    targetColumn.setCellFactory(view -> new TableCell<>() {
      private final Tooltip targetTip = new Tooltip();

      {
        setOnMouseClicked(event -> {
          if (event.getButton() == javafx.scene.input.MouseButton.PRIMARY && event.getClickCount() == 2
              && getTableRow() != null && getTableRow().getItem() != null)
            editTargets(List.of(getTableRow().getItem()));
        });
      }

      @Override
      protected void updateItem(final String value, final boolean empty) {
        super.updateItem(value, empty);
        setText(empty ? null : value);
        final var row = getIndex() >= 0 && getIndex() < planned.getItems().size() ? planned.getItems().get(getIndex()) : null;
        final String absolute = row == null || plan == null || !planReady.get() || row.targetFiles().isEmpty() ? value :
            row.targetFiles().stream().map(path -> plan.request().context().profile().targetDirectory().resolve(path).toString())
                .collect(Collectors.joining("\n"));
        targetTip.setText(row == null ? absolute : absolute + "\n" + details(row));
        setTooltip(empty || value == null ? null : targetTip);
      }
    });
    planned.getColumns().add(targetColumn);
    final var plannedStatus = column("Status", this::rowStatus, 103);
    plannedStatus.setCellValueFactory(value -> javafx.beans.binding.Bindings.createStringBinding(
        () -> rowStatus(value.getValue()), planReady));
    plannedStatus.setCellFactory(view -> new TableCell<>() {
      private final StatusBadge badge = new StatusBadge();

      {
        setOnMouseClicked(event -> {
          if (event.getClickCount() == 2 && getTableRow() != null && getTableRow().getItem() != null
              && Set.of("BLOCKED", "CONFLICT").contains(rowStatus(getTableRow().getItem()))) {
            final var selected = getTableRow().getItem();
            tabs.getSelectionModel().select(2);
            final int offset = diagnostics.getText().indexOf(selected.change().id().toString());
            if (offset >= 0) diagnostics.positionCaret(offset);
          }
        });
      }

      @Override
      protected void updateItem(final String value, final boolean empty) {
        super.updateItem(value, empty);
        if (empty || value == null) {
          setGraphic(null);
          return;
        }
        final var row = getIndex() >= 0 && getIndex() < planned.getItems().size() ? planned.getItems().get(getIndex()) : null;
        badge.update("Export status", value, row == null ? "" : details(row));
        setGraphic(badge);
      }
    });
    planned.getColumns().add(plannedStatus);
    final var edit = new Button("Configure selected targets");
    final var reset = new Button("Reset to profile defaults");
    edit.disableProperty().bind(planned.getSelectionModel().selectedItemProperty().isNull()
        .or(format.valueProperty().isNotEqualTo(ExportFormat.AUTO)));
    reset.disableProperty().bind(edit.disableProperty());
    edit.setOnAction(event -> editTargets(List.copyOf(planned.getSelectionModel().getSelectedItems())));
    reset.setOnAction(event -> {
      planned.getSelectionModel().getSelectedItems().forEach(row -> overrides.remove(row.change().id()));
      invalidate();
    });
    VBox.setVgrow(planned, Priority.ALWAYS);
    return new VBox(6, new HBox(8, edit, reset), planned);
  }

  private TableColumn<PlannedRecipe, PlannedRecipe> resultColumn() {
    final var column = new TableColumn<PlannedRecipe, PlannedRecipe>("Result");
    column.setPrefWidth(155);
    column.setCellValueFactory(value -> new javafx.beans.property.ReadOnlyObjectWrapper<>(value.getValue()));
    column.setCellFactory(view -> new TableCell<>() {
      private final Label name = new Label();

      @Override
      protected void updateItem(final PlannedRecipe row, final boolean empty) {
        super.updateItem(row, empty);
        setGraphic(null);
        if (empty || row == null) return;
        final var recipes = definitions(row.change());
        if (recipes.isEmpty()) {
          name.setText("Unknown result");
          setGraphic(name);
          return;
        }
        final var display = displayNames.resolve(recipes.getFirst(), language);
        name.setText(display.name());
        setGraphic(name);
        if (discovery == null || display.previewOutput().isEmpty()) return;
        final var output = display.previewOutput().orElseThrow();
        discovery.registry().find(output.id()).stream().filter(entry -> entry.kind() == output.kind()).findFirst().ifPresent(entry -> {
          final var label = new Label(display.name());
          final var picture = new ResourcePreview(entry, discovery, textures, 24, () -> getItem() == row, ignored -> {
          }, output.nbt(), false);
          picture.localize(label, language, "");
          setGraphic(new HBox(6, picture, label));
        });
      }
    });
    return column;
  }

  private String details(final PlannedRecipe row) {
    final String formats = "Requested: " + row.requestedFormat() + " · Resolved: " + formatName(row);
    final var issues = recipeDiagnostics.getOrDefault(row.change().id(), List.of());
    return formats + "\nAvailable formats: " + row.alternatives() + revisionDetails(row) + "\n" + (issues.isEmpty() ? row.capability().reason() : describe(issues));
  }

  private String revisionDetails(final PlannedRecipe row) {
    if (plan == null || row.targetFiles().isEmpty()) return "";
    final var profile = plan.request().context().profile();
    final String target = row.targetFiles().getFirst();
    final String id = row.change().id().toString();
    final String current = ExportManifest.revision(row.change());
    return workspace.manifests().stream().filter(manifest -> manifest.profileId().equals(profile.id())
            && manifest.targetDirectory().equals(profile.targetDirectory().normalize()))
        .filter(manifest -> manifest.revisions().getOrDefault(target, Map.of()).containsKey(id))
        .map(manifest -> {
          final String last = manifest.revisions().get(target).get(id);
          return "\nExport status: " + (last.equals(current) ? "Exported" : "Outdated") + " · " + manifest.timestamp()
              + "\nTarget: " + target + "\nCurrent revision: " + current + "\nLast exported revision: " + last;
        }).findFirst().orElse("");
  }

  static String formatName(final PlannedRecipe row) {
    return switch (row.exportMode()) {
      case "KUBEJS_DATA" -> "KubeJS JSON";
      case "KUBEJS_JAVASCRIPT" -> "KubeJS JavaScript";
      case "DATAPACK" -> "Datapack JSON";
      case "CRAFTTWEAKER" -> "CraftTweaker";
      default -> row.resolvedFormat().map(ExportFormat::toString).orElse("Unavailable");
    };
  }

  private String rowStatus(final PlannedRecipe row) {
    if (plan == null) return "PENDING";
    if (row.targetFiles().stream().anyMatch(conflictedTargets::contains)) return "CONFLICT";
    if (globallyBlocked || recipeBlocked(row)) return "BLOCKED";
    return row.targetFiles().stream().anyMatch(file -> !plan.expectedHashes().getOrDefault(file, "").isEmpty())
        ? "FILE_EXISTS" : "READY";
  }

  private boolean recipeBlocked(final PlannedRecipe row) {
    return !row.capability().supported() || row.targetFiles().isEmpty() || blockedRows.contains(row.change().id());
  }

  private void editTargets(final List<PlannedRecipe> rows) {
    if (busy || rows.isEmpty() || format.getValue() != ExportFormat.AUTO) return;
    final var first = rows.getFirst();
    final var dialog = new Dialog<ButtonType>();
    dialog.initOwner(stage);
    dialog.setTitle(rows.size() == 1 ? "Target File · " + first.change().id() : "Configure " + rows.size() + " recipe targets");
    final var compatible = EnumSet.allOf(ExportFormat.class);
    compatible.remove(ExportFormat.AUTO);
    rows.forEach(row -> compatible.retainAll(row.alternatives()));
    final var formats = new ComboBox<ExportFormat>(FXCollections.observableArrayList(compatible));
    formats.getItems().addFirst(ExportFormat.AUTO);
    final var initial = overrides.get(first.change().id());
    formats.setValue(rows.size() == 1 && initial != null && formats.getItems().contains(initial.format())
        ? initial.format() : ExportFormat.AUTO);
    final var fields = new ExportTargetFields();
    fields.target(rows.size() == 1 && initial != null ? initial.target() : new ExportTarget());
    final var live = new ExportTargetPreview(service, () -> {
      final var replacement = new HashMap<>(overrides);
      final var override = overrideFor(first, formats.getValue(), fields.target(), rows.size() > 1);
      replacement.put(first.change().id(), override);
      return new ExportTargetPreview.Probe(request(replacement), first.change());
    });
    final Runnable selectFormat = () -> {
      final var kind = overrideKind(formats.getValue(), first);
      fields.configure(false, kind == TargetKind.DATA);
      fields.extension(resolver.extension(kind.format, kind.json));
      updateDefaultHints(fields, kind, first.change().id());
      live.refresh();
      try {
        final var current = profile();
        service.targetFolders(current, kind.format, kind.json, modpack.gameDirectory())
            .whenComplete((found, error) -> Platform.runLater(() -> {
              if (error == null && dialog.isShowing() && kind == overrideKind(formats.getValue(), first))
                fields.suggestions(found);
            }));
      } catch (IllegalArgumentException invalid) {
        fields.suggestions(List.of());
      }
    };
    fields.onChange(live::refresh);
    formats.valueProperty().addListener((o, a, b) -> selectFormat.run());
    final var explanation = new Label(rows.size() == 1 ? "AUTO uses the profile format. Empty fields use profile defaults."
        : "AUTO keeps each recipe’s current format. Empty fields keep its current setting. Preview uses the first selected recipe.");
    explanation.setWrapText(true);
    final var pane = dialog.getDialogPane();
    new UiTheme().apply(pane);
    pane.setContent(new VBox(8, new HBox(8, new Label("Format"), formats), fields, live, explanation));
    pane.setPrefWidth(690);
    pane.getButtonTypes().addAll(ButtonType.APPLY, ButtonType.CANCEL);
    dialog.setResizable(true);
    dialog.setOnShown(event -> selectFormat.run());
    dialog.setOnHidden(event -> live.stop());
    if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.APPLY) return;
    rows.forEach(row -> overrides.put(row.change().id(), overrideFor(row, formats.getValue(), fields.target(), rows.size() > 1)));
    org.slf4j.LoggerFactory.getLogger(ExportWizard.class).debug("Export target overrides updated: {} recipes", rows.size());
    invalidate();
  }

  private TargetKind overrideKind(final ExportFormat choice, final PlannedRecipe row) {
    final var format = choice == ExportFormat.AUTO ? row.resolvedFormat().orElse(row.requestedFormat()) : choice;
    if (format == ExportFormat.KUBEJS && row.resolvedFormat().orElse(null) == ExportFormat.KUBEJS)
      return row.exportMode().equals(KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name()) ? TargetKind.DATA : TargetKind.SCRIPT;
    return kindFor(format);
  }

  private ExportTargetOverride overrideFor(final PlannedRecipe row, final ExportFormat choice,
                                           final ExportTarget target, final boolean bulk) {
    final var previous = overrides.get(row.change().id());
    if (!bulk || previous == null) return new ExportTargetOverride(choice, target);
    final var retained = new ExportTarget(target.folder().isEmpty() ? previous.target().folder() : target.folder(),
        target.fileName().isEmpty() ? previous.target().fileName() : target.fileName());
    return new ExportTargetOverride(choice == ExportFormat.AUTO ? previous.format() : choice, retained);
  }

  private ExportTarget defaultTarget(final TargetKind kind) {
    return defaults.getOrDefault(kind, new ExportTarget());
  }

  private ExportProfile profile() {
    return profile(overrides);
  }

  private ExportProfile profile(final Map<ResourceLocation, ExportTargetOverride> selectedOverrides) {
    final var targets = new ExportTargetSettings(defaultTarget(TargetKind.SCRIPT), defaultTarget(TargetKind.DATA),
        defaultTarget(TargetKind.DATAPACK), defaultTarget(TargetKind.ZEN), namespace.getText(), selectedOverrides);
    final var preferred = format.getValue() == ExportFormat.AUTO ? profilePreference : format.getValue();
    return new ExportProfile(profileId, name.getText(), Path.of(target.getText()), preferred,
        overwrite.getValue(), true, profileMinecraft, profileLoader, kubeJsMode.getValue(), targets);
  }

  private void loadProfile(final ExportProfile profile) {
    loading = true;
    profileMinecraft = profile.minecraftVersion();
    profileLoader = profile.loader();
    updateVersion();
    profileId = profile.id();
    name.setText(profile.name());
    target.setText(profile.targetDirectory().toString());
    profilePreference = profile.preferredFormat();
    worldRoot = null;
    format.setValue(ExportFormat.AUTO);
    kubeJsMode.setValue(profile.kubeJsMode());
    overwrite.setValue(profile.overwritePolicy());
    namespace.setText(profile.targets().namespace());
    for (final var kind : TargetKind.values()) defaults.put(kind, profile.targets().target(kind.format, kind.json));
    overrides.clear();
    overrides.putAll(profile.targets().overrides());
    sourceConsent.setSelected(false);
    stageKubeJs.setSelected(false);
    scriptMode.setValue(ScriptWriteMode.PROFILE_DEFAULT);
    adoptScript.setSelected(false);
    targetKind.setValue(kindFor(format.getValue()));
    loading = false;
    showDefaults();
    invalidate();
  }

  private void selectLoaded(final ExportProfile profile, final ExportFormat initialFormat) {
    loading = true;
    profiles.setValue(profile);
    loading = false;
    loadProfile(profile);
    if (initialFormat != ExportFormat.AUTO) format.setValue(displayChoice(initialFormat));
  }

  private void updateVersion() {
    version.setText(profileMinecraft + " / " + profileLoader);
  }

  private void newProfile(final ExportFormat initialFormat) {
    final String id = UUID.randomUUID().toString().replace("-", "");
    loading = true;
    profiles.setValue(null);
    loading = false;
    loadProfile(new ExportProfile(id, "Development", project.toAbsolutePath().normalize().getParent(), initialFormat,
        OverwritePolicy.REFUSE, true, modpack.minecraftVersion().value(), modpack.loader().type().name(), KubeJsExportMode.AUTO));
  }

  private void duplicateProfile() {
    try {
      final var current = profile();
      loading = true;
      profiles.setValue(null);
      loading = false;
      final String id = UUID.randomUUID().toString().replace("-", "");
      final String copyName = current.name().substring(0, Math.min(current.name().length(), 113)) + " copy";
      loadProfile(new ExportProfile(id, copyName, current.targetDirectory(), current.preferredFormat(), current.overwritePolicy(),
          current.backups(), current.minecraftVersion(), current.loader(), current.kubeJsMode(), current.targets()));
      name.requestFocus();
      name.selectAll();
    } catch (RuntimeException invalid) {
      failed(invalid);
    }
  }

  private void deleteProfile() {
    final var profile = profiles.getValue();
    if (profile == null) return;
    final var confirmation = new Alert(Alert.AlertType.CONFIRMATION, "Delete profile “" + profile.name() + "” from this project?",
        ButtonType.OK, ButtonType.CANCEL);
    confirmation.initOwner(stage);
    new UiTheme().apply(confirmation.getDialogPane());
    if (confirmation.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
    setBusy(true);
    service.deleteProfile(project, profile.id()).thenCompose(ignored -> service.workspace(project))
        .whenComplete((result, error) -> Platform.runLater(() -> {
          setBusy(false);
          if (error != null) {
            failed(error);
            return;
          }
          workspace = result;
          loading = true;
          profiles.getItems().setAll(result.profiles());
          loading = false;
          newProfile(ExportFormat.AUTO);
          status.setText("Profile removed. Existing exports were preserved.");
        }));
  }

  private TargetKind kindFor(final ExportFormat choice) {
    return switch (choice) {
      case AUTO, DATAPACK -> TargetKind.DATAPACK;
      case CRAFTTWEAKER -> TargetKind.ZEN;
      case KUBEJS -> kubeJsMode.getValue() == KubeJsExportMode.DATA_JSON ? TargetKind.DATA : TargetKind.SCRIPT;
      case KUBEJS_JSON -> TargetKind.DATA;
      case KUBEJS_JAVASCRIPT -> TargetKind.SCRIPT;
    };
  }

  private ExportFormat displayChoice(final ExportFormat choice) {
    if (choice != ExportFormat.KUBEJS) return choice;
    return kubeJsMode.getValue() == KubeJsExportMode.DATA_JSON ? ExportFormat.KUBEJS_JSON : ExportFormat.KUBEJS_JAVASCRIPT;
  }

  private void showDefaults() {
    if (loading || targetKind.getValue() == null) return;
    final var kind = targetKind.getValue();
    scriptSettings.setVisible(kind == TargetKind.SCRIPT || format.getValue() == ExportFormat.AUTO);
    datapackDestinationRow.setVisible(kind == TargetKind.DATAPACK);
    targetFields.configure(kind == TargetKind.DATAPACK, kind.json);
    targetFields.target(defaultTarget(kind));
    targetFields.extension(resolver.extension(kind.format, kind.json));
    migrateDatapack.setVisible(kind == TargetKind.DATAPACK && legacyDatapack());
    stageKubeJs.setVisible((format.getValue() == ExportFormat.AUTO || kind == TargetKind.SCRIPT || kind == TargetKind.DATA)
        && KubeJsCompatibility.supportsPlatform(modpack)
        && modpack.mods().stream().noneMatch(mod -> mod.metadata().id().equals("kubejs")));
    showTarget();
    foldersDelay.playFromStart();
  }

  private void targetEdited() {
    defaults.put(targetKind.getValue(), targetFields.target());
    foldersDelay.playFromStart();
    migrateDatapack.setVisible(targetKind.getValue() == TargetKind.DATAPACK && legacyDatapack());
    invalidate();
  }

  private boolean legacyDatapack() {
    final String folder = defaultTarget(TargetKind.DATAPACK).folder();
    final String legacy = "recipe_editor_" + profileId;
    if (!folder.isEmpty()) return folder.equals(legacy) || folder.endsWith("/" + legacy);
    return workspace.manifests().stream().filter(manifest -> manifest.profileId().equals(profileId))
        .anyMatch(manifest -> manifest.fileHashes().containsKey("datapacks/" + legacy + "/pack.mcmeta"));
  }

  private void migrateDatapack() {
    final String folder = defaultTarget(TargetKind.DATAPACK).folder();
    final String location = folder.isEmpty() ? "" : folder.substring(0, folder.lastIndexOf('/') + 1);
    defaults.put(TargetKind.DATAPACK, new ExportTarget(location + "custom_recipes", ""));
    showDefaults();
    invalidate();
  }

  private void refreshSuggestions() {
    try {
      final var current = profile();
      final var kind = targetKind.getValue();
      final var key = new SuggestionsKey(current.targetDirectory(), profileId, namespace.getText(), kind, targetFields.target().folder());
      if (key.equals(requestedFolders)) return;
      requestedFolders = key;
      if (kind == TargetKind.SCRIPT)
        service.scriptFiles(key.root(), key.folder()).whenComplete((files, error) -> Platform.runLater(() -> {
          if (error == null && key.equals(requestedFolders)) targetFields.scripts(files);
        }));
      else targetFields.scripts(List.of());
      service.targetFolders(current, kind.format, kind.json, modpack.gameDirectory())
          .whenComplete((folders, error) -> Platform.runLater(() -> {
            if (error == null && key.equals(requestedFolders)) targetFields.suggestions(folders);
          }));
    } catch (IllegalArgumentException invalid) {
      requestedFolders = null;
      targetFields.suggestions(List.of());
    }
  }

  private void rescheduleFolders() {
    requestedFolders = null;
    foldersDelay.playFromStart();
  }

  private void updateDestination() {
    try {
      final Path chosen = Path.of(target.getText()).normalize();
      final boolean direct = chosen.startsWith(modpack.gameDirectory().normalize()) || chosen.startsWith(modpack.selectedDirectory().normalize());
      refreshingDestination = true;
      try {
        datapackDestination.setValue(direct ? DatapackDestination.WORLD : DatapackDestination.STAGING);
      } finally {
        refreshingDestination = false;
      }
      if (direct) {
        destination.setText(targetKind.getValue() == TargetKind.DATAPACK
            ? "Direct export into the imported instance. Choose a world’s datapacks folder for world installation."
            : targetKind.getValue() == TargetKind.DATA ? "Target directory: kubejs/data/ · Direct export requires permission."
            : "Direct export into the imported instance. Confirm permission to write the selected files.");
      } else {
        destination.setText(switch (targetKind.getValue()) {
          case DATAPACK -> "Staging directory. Install the generated pack into the selected world separately.";
          case SCRIPT -> "Staging directory. Install the script under kubejs/server_scripts.";
          case DATA -> "Target directory: kubejs/data/ · Staging directory.";
          case ZEN -> "Staging directory. Install the generated CraftTweaker script separately.";
        });
      }
    } catch (IllegalArgumentException invalid) {
      destination.setText("Choose a valid absolute root directory.");
    }
  }

  private void updateFormatRoot(final ExportFormat previous, final ExportFormat selected) {
    try {
      final var game = modpack.gameDirectory().toAbsolutePath().normalize();
      final var current = Path.of(target.getText()).normalize();
      final boolean kube = selected == ExportFormat.KUBEJS_JAVASCRIPT || selected == ExportFormat.KUBEJS_JSON;
      if (kube && current.startsWith(game.resolve("saves"))) {
        worldRoot = current;
        target.setText(game.toString());
      } else if (selected == ExportFormat.DATAPACK && previous != null && worldRoot != null && current.equals(game)) {
        target.setText(worldRoot.toString());
      }
    } catch (IllegalArgumentException invalid) {
      // The plan reports invalid user-entered directories.
    }
  }

  private void changeDatapackDestination() {
    if (refreshingDestination || loading || datapackDestination.getValue() == null) return;
    if (datapackDestination.getValue() == DatapackDestination.WORLD) {
      target.setText(modpack.gameDirectory().toAbsolutePath().normalize().toString());
      return;
    }
    final var chooser = new DirectoryChooser();
    chooser.setTitle("Select an existing staging directory outside the imported modpack");
    final var parent = project.toAbsolutePath().normalize().getParent();
    if (java.nio.file.Files.isDirectory(parent)) chooser.setInitialDirectory(parent.toFile());
    final var folder = chooser.showDialog(stage);
    if (folder != null) target.setText(folder.toString());
    else updateDestination();
  }

  private void showTarget() {
    resolveSource.setVisible(selectedConflict() != null);
    final var plannedSelection = planned.getSelectionModel().getSelectedItem();
    final var selected = changes.getSelectionModel().getSelectedItem();
    final var row = tabs.getSelectionModel().getSelectedIndex() == 1 ? plannedSelection :
        selected == null ? plannedSelection : plannedById.get(selected.id());
    final var id = row != null ? row.change().id() : selected != null ? selected.id() : null;
    updateDefaultHints(targetFields, targetKind.getValue(), id);
    if (plan == null) return;
    if (row == null) {
      final boolean blockedPlan = plan.diagnostics().stream().anyMatch(d -> d.level() == ExportDiagnostic.Level.ERROR);
      targetPreview.show(blockedPlan ? "BLOCKED" : "UNKNOWN",
          blockedPlan ? "Target file unavailable" : "Select a recipe to see its target.");
      return;
    }
    final String state = rowStatus(row);
    if (row.targetFiles().isEmpty()) {
      targetPreview.show("BLOCKED", "Target file unavailable");
      return;
    }
    final var path = plan.request().context().profile().targetDirectory().resolve(row.targetFiles().getFirst()).normalize();
    targetPreview.show(state, path.toString());
  }

  private void updateDefaultHints(final ExportTargetFields fields, final TargetKind kind, final ResourceLocation id) {
    try {
      fields.defaults(id == null || kind == null ? "" : resolver.defaultPath(profile(), id, kind.format, kind.json));
    } catch (IllegalArgumentException invalid) {
      fields.defaults("");
    }
  }

  private ExportRequest request(final Map<ResourceLocation, ExportTargetOverride> selectedOverrides) {
    final var selected = format.getValue();
    final boolean prepareKubeJs = stageKubeJs.isSelected()
        && (selected == ExportFormat.AUTO || selected == ExportFormat.KUBEJS_JAVASCRIPT || selected == ExportFormat.KUBEJS_JSON);
    final var context = new ExportContext(modpack, originals, saved, project, profile(selectedOverrides),
        workspace.manifests(), blocked, sourceConsent.isSelected(), gregTechSchemas, prepareKubeJs, acceptedUnverifiedJson);
    return new ExportRequest(context, changes.getSelectionModel().getSelectedItems().stream().filter(c -> !dismissed(c)).map(RecipeChange::id)
        .collect(Collectors.toSet()), Map.of(), copies, selected, scriptMode.getValue(), adoptScript.isSelected());
  }

  void unverifiedValidation(final java.util.function.BooleanSupplier available,
      final java.util.function.BiFunction<String, String, CompletableFuture<String>> validate) {
    canValidateBatch = available;
    validateBatch = validate;
  }

  void runtimeVerification(final java.util.function.Supplier<CompletableFuture<dev.recipeeditor.companionprotocol.RuntimeData.Snapshot>> collect) {
    collectForVerification = collect;
  }

  private void verifyRuntimeExport() {
    final var exported = lastSuccessfulExport;
    if (exported == null || busy || collectForVerification == null) return;
    if (!canValidateBatch.getAsBoolean()) {
      status.setText("Connect to Minecraft in Runtime, then retry verification.");
      return;
    }
    setBusy(true);
    status.setText("Reading the current Minecraft recipe manager…");
    collectForVerification.get().thenApply(snapshot -> new ExportRuntimeCheck().describe(exported, snapshot))
        .whenComplete((result, failure) -> Platform.runLater(() -> {
          setBusy(false);
          if (failure != null) {
            failed(failure);
            return;
          }
          diagnostics.setText(result);
          tabs.getSelectionModel().select(2);
          status.setText("Minecraft verification completed for " + exported.recipes().size() + " recipes. See Diagnostics.");
        }));
  }

  private void reviewUnverified() {
    if (busy) return;
    final var dynamic = new dev.recipeeditor.recipeengine.editor.DynamicRecipeSource();
    final var pending = changes.getSelectionModel().getSelectedItems().stream()
        .map(row -> saved.changes().get(row.id())).filter(java.util.Objects::nonNull)
        .filter(row -> row.replacement().stream().anyMatch(recipe -> dynamic.isPending(recipe.source(), modpack))).toList();
    if (pending.isEmpty()) {
      status.setText("Select saved unverified recipe drafts.");
      return;
    }
    final var details = new TextArea();
    final var diff = new dev.recipeeditor.recipeengine.editor.RecipeDiffService();
    final var listing = new ArrayList<String>();
    for (final var change : pending) {
      final var recipe = change.replacement().getFirst();
      final var bases = originals.findById(change.id());
      if (bases.size() != 1 || change.type() == dev.recipeeditor.recipeengine.editor.RecipeChangeType.CREATE) {
        listing.add(change.id() + " · $ · " + change.type());
        continue;
      }
      final var paths = diff.compare(bases.getFirst().rawJson(), recipe.rawJson());
      if (paths.isEmpty()) listing.add(change.id() + " · $ · saved revision");
      for (final var path : paths) listing.add(change.id() + " · " + path.path() + " · "
          + (path.before().equals("<absent>") ? "add" : path.after().equals("<absent>") ? "remove"
              : path.path().matches(".*\\/(count|amount)$") ? "change quantity" : "replace"));
    }
    details.setText(String.join("\n", listing));
    details.setEditable(false);
    final var allow = new ButtonType("Allow unverified JSON for this selection");
    final var batch = new ButtonType("Validate selected drafts in Minecraft");
    final var dialog = new Alert(Alert.AlertType.WARNING);
    dialog.setTitle("Unverified serializer changes");
    dialog.setHeaderText("Review recipe, slot path and action before exporting.");
    dialog.initOwner(stage);
    dialog.getDialogPane().setContent(details);
    dialog.getButtonTypes().setAll(allow, ButtonType.CANCEL);
    if (canValidateBatch.getAsBoolean()) dialog.getButtonTypes().addFirst(batch);
    final var result = new UiTheme().apply(dialog).showAndWait().orElse(ButtonType.CANCEL);
    if (result == allow) {
      acceptedUnverifiedJson = pending.stream().map(RecipeChange::id).collect(Collectors.toUnmodifiableSet());
      invalidate();
      status.setText("Unverified JSON allowed for the reviewed selection. Build a new preview.");
    } else if (result == batch) {
      setBusy(true);
      final var updated = new java.util.LinkedHashMap<>(saved.changes());
      final var failures = new ArrayList<String>();
      CompletableFuture<Void> work = CompletableFuture.completedFuture(null);
      for (final var change : pending) {
        final var recipe = change.replacement().getFirst();
        work = work.thenCompose(ignored -> validateBatch.apply(recipe.id().toString(), recipe.rawJson())
            .orTimeout(12, java.util.concurrent.TimeUnit.SECONDS).handle((message, error) -> {
              if (error != null || !message.isEmpty())
                failures.add(recipe.id() + " · " + (error != null ? error.getMessage() : message));
              else {
                final var verified = new RecipeDefinition(recipe.id(), recipe.type(), recipe.inputs(), recipe.outputs(),
                    recipe.layout(), recipe.properties(), dynamic.validated(recipe.source(), recipe.id(), recipe.rawJson()),
                    recipe.rawJson(), recipe.status(), recipe.diagnostics());
                updated.put(change.id(), new RecipeChange(change.id(), change.type(), change.originals(),
                    List.of(verified), change.timestamp(), change.metadata()));
              }
              return null;
            }));
      }
      work.whenComplete((ignored, error) -> Platform.runLater(() -> {
        saved = new RecipeChangeSet(updated);
        acceptedUnverifiedJson = Set.of();
        setBusy(false);
        invalidate();
        status.setText((pending.size() - failures.size()) + " drafts validated for this export preview. "
            + (failures.isEmpty() ? "" : String.join("\n", failures)));
      }));
    }
  }

  private record Preview(ExportPlan plan, long creates, long updates, long unchanged, long conflicts,
                         Set<ResourceLocation> blocked, Set<String> conflictedTargets, String formats,
                         Map<ResourceLocation, List<ExportDiagnostic>> recipeDiagnostics, boolean globallyBlocked) {
    private Preview(final ExportPlan plan) {
      this(plan, plan.newFileCount(), plan.updatedFileCount(), plan.unchangedFileCount(),
          plan.diagnostics().stream().filter(d -> d.level() == ExportDiagnostic.Level.ERROR
              && conflict(d)).count(),
          plan.diagnostics().stream().filter(d -> d.level() == ExportDiagnostic.Level.ERROR)
              .flatMap(d -> d.recipeIds().stream()).collect(Collectors.toUnmodifiableSet()),
          plan.diagnostics().stream().filter(d -> d.level() == ExportDiagnostic.Level.ERROR
                  && conflict(d))
              .map(ExportDiagnostic::target).filter(path -> !path.isEmpty()).collect(Collectors.toUnmodifiableSet()),
          plan.recipes().stream().filter(row -> row.resolvedFormat().isPresent())
              .collect(Collectors.groupingBy(ExportWizard::formatName, TreeMap::new, Collectors.counting()))
              .entrySet().stream().map(entry -> entry.getKey() + " (" + entry.getValue() + ")").collect(Collectors.joining(", ")),
          plan.diagnostics().stream().flatMap(diagnostic -> diagnostic.recipeIds().stream().map(id -> Map.entry(id, diagnostic)))
              .collect(Collectors.groupingBy(Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toList()))),
          plan.diagnostics().stream().anyMatch(diagnostic -> diagnostic.level() == ExportDiagnostic.Level.ERROR
              && diagnostic.recipeIds().isEmpty() && diagnostic.target().isEmpty()));
    }

    private static boolean conflict(final ExportDiagnostic diagnostic) {
      return diagnostic.code() == ExportDiagnostic.Code.EXPORT_FILE_CONFLICT
          || diagnostic.code() == ExportDiagnostic.Code.FILE_ALREADY_EXISTS;
    }
  }

  private void buildPreview(final boolean manual, final boolean showFiles) {
    if (busy) return;
    cancelPlan();
    if (noExportSelection()) {
      showEmpty();
      return;
    }
    final long revision = planRevision;
    try {
      final var request = request(overrides);
      if (manual) {
        setBusy(true);
        progress.setProgress(-1);
      }
      status.setText("Checking the export plan…");
      pendingPlan = service.dryRun(request);
      pendingPlan.thenApply(Preview::new).whenComplete((result, error) -> Platform.runLater(() -> {
        if (revision != planRevision) {
          logger.debug("Ignoring obsolete export plan revision {} (current {})", revision, planRevision);
          return;
        }
        pendingPlan = null;
        if (manual) setBusy(false);
        progress.setProgress(0);
        if (error != null) {
          previewFailed(error, manual);
          return;
        }
        showPlan(result, manual);
        if (showFiles && !result.plan().files().isEmpty())
          new ExportPreviewDialog(stage, result.plan(), planned.getSelectionModel().getSelectedItem(), service).show();
      }));
    } catch (RuntimeException invalid) {
      previewFailed(invalid, manual);
    }
  }

  private void previewFailed(final Throwable error, final boolean manual) {
    plan = null;
    planReady.set(false);
    reviewed.setSelected(false);
    Throwable cause = error;
    while (cause.getCause() != null) cause = cause.getCause();
    final var message = Objects.toString(cause.getMessage(), "Invalid export settings");
    targetPreview.show("BLOCKED", message);
    status.setText("Export settings need attention · " + message);
    diagnostics.setText(message);
    if (manual) tabs.getSelectionModel().select(2);
    updateButtons();
  }

  private void showEmpty() {
    final boolean noChanges = saved.changes().values().stream().allMatch(c -> acknowledged.contains(c.id()) || dismissed(c));
    final String title = noChanges ? "No pending recipe changes." : "No recipes selected";
    final String detail = noChanges ? "0 recipes · 0 updates · 0 created · 0 deleted · 0 blocked"
        : "Select one or more saved changes in Changes.";
    planned.getItems().clear();
    diagnostics.clear();
    targetPreview.show("EMPTY", title);
    status.setText(title + "\n" + detail);
    updateButtons();
  }

  private void cancelPlan() {
    planDelay.stop();
    planRevision++;
    if (pendingPlan != null) {
      pendingPlan.cancel(false);
      pendingPlan = null;
    }
  }

  private void showPlan(final Preview preview, final boolean manual) {
    final var before = plan;
    plan = preview.plan();
    final var kinds = plan.recipes().stream().filter(row -> row.resolvedFormat().isPresent())
        .map(row -> overrideKind(ExportFormat.AUTO, row)).distinct().toList();
    final boolean mixed = kinds.size() > 1;
    mixedTargets.setVisible(mixed);
    if (!kinds.isEmpty() && (mixed || format.getValue() == ExportFormat.AUTO)) {
      if (mixed) targetKind.getItems().setAll(kinds);
      if (!mixed || !kinds.contains(targetKind.getValue())) targetKind.setValue(kinds.getFirst());
    }
    updateDestination();
    if (before == null || !before.request().equals(plan.request()) || !before.files().equals(plan.files())
        || !before.expectedHashes().equals(plan.expectedHashes()) || !before.obsoleteFiles().equals(plan.obsoleteFiles()))
      reviewed.setSelected(false);
    blockedRows = preview.blocked();
    conflictedTargets = preview.conflictedTargets();
    recipeDiagnostics = preview.recipeDiagnostics();
    globallyBlocked = preview.globallyBlocked();
    plannedById = plan.recipes().stream().collect(Collectors.toMap(row -> row.change().id(), row -> row));
    final var oldSelection = planned.getSelectionModel().getSelectedItems().stream()
        .map(row -> row.change().id()).collect(Collectors.toSet());
    planReady.set(true);
    planned.getItems().setAll(plan.recipes());
    planned.getSelectionModel().clearSelection();
    for (int index = 0; index < planned.getItems().size(); index++)
      if (oldSelection.contains(planned.getItems().get(index).change().id())) planned.getSelectionModel().select(index);
    if (planned.getSelectionModel().isEmpty()) planned.getSelectionModel().selectFirst();
    final String unresolved = plan.recipes().stream().filter(row -> row.resolvedFormat().isEmpty())
        .map(row -> row.change().id() + " · Requested: " + row.requestedFormat() + " · Resolved: Unresolved")
        .collect(Collectors.joining("\n"));
    final String sourceDetails = plan.recipes().stream().map(row -> sourceConflicts.get(row.change().id()))
        .filter(Objects::nonNull).map(conflict -> conflict.recipeId() + " · " + conflict.kind() + " · " + conflict.message()).collect(Collectors.joining("\n"));
    final var generated = plan.recipes().stream().map(row -> row.change().id().toString()).distinct()
        .filter(generatedRecipeWarnings::containsKey).map(id -> id + " · " + generatedRecipeWarnings.get(id)).toList();
    diagnostics.setText((generated.isEmpty() ? "" : String.join("\n", generated) + "\n\n")
        + (sourceDetails.isEmpty() ? "" : sourceDetails + "\n\n") + (unresolved.isEmpty() ? "" : unresolved + "\n\n") + describe(plan.diagnostics())
        + "\n\nValidated paths:\n" + String.join("\n", plan.expectedHashes().keySet()) + "\n\nRemovals:\n" + plan.obsoleteFiles());
    final long blockedCount = plan.recipes().stream().filter(row -> recipeBlocked(row)
        || row.targetFiles().stream().anyMatch(conflictedTargets::contains)).count();
    final var errors = plan.diagnostics().stream().filter(d -> d.level() == ExportDiagnostic.Level.ERROR).toList();
    final long configurationErrors = errors.stream().filter(d -> d.recipeIds().isEmpty() && d.target().isEmpty()).count();
    final long updates = plan.recipes().stream().filter(row -> row.change().type() == RecipeChangeType.UPDATE).count();
    final long sourceCount = errors.stream().filter(d -> d.code() == ExportDiagnostic.Code.EXPORT_SOURCE_CONFLICT)
        .flatMap(d -> d.recipeIds().stream()).distinct().count();
    final long quarantined = plan.recipes().stream().filter(row -> blocked.contains(row.change().id())).count();
    final long unsupported = plan.recipes().stream().filter(row -> row.resolvedFormat().isEmpty()
        && !blocked.contains(row.change().id())).count();
    final long loadOrderWarnings = plan.diagnostics().stream().filter(d -> d.code() == ExportDiagnostic.Code.RECIPE_LOAD_ORDER).count();
    status.setText(plan.recipes().size() + " recipes · " + updates + " updates · " + plan.files().size() + " target files · "
        + preview.creates() + " new · " + preview.updates() + " replaced · " + preview.unchanged() + " unchanged · "
        + plan.obsoleteFiles().size() + " to remove · " + preview.conflicts() + " file conflicts · " + sourceCount + " source conflicts · "
        + quarantined + " quarantined · " + unsupported + " unavailable formats · " + blockedCount + " blocked\n"
        + (preview.formats().isEmpty() ? "" : preview.formats() + " · ") + "Overwrite: " + plan.request().context().profile().overwritePolicy()
        + (plan.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.EXPORT_MISSING_DEPENDENCY)
        ? " · GENERATED — DEPENDENCY REQUIRED" : "")
        + (configurationErrors == 0 ? "" : " · " + configurationErrors + " configuration error(s)")
        + (loadOrderWarnings == 0 ? "" : " · " + loadOrderWarnings + " recipe load-order warning(s) · See Diagnostics")
        + (generated.isEmpty() ? "" : " · " + generated.size() + " GregTech generated recipe warning(s) · See Diagnostics")
        + (plan.valid() ? " · Review generated files before Export." : errors.isEmpty() ? "" : "\n"
        + errors.stream().map(ExportDiagnostic::message).distinct().limit(4).collect(Collectors.joining("\n• ", "• ", ""))));
    if (manual) tabs.getSelectionModel().select(1);
    showTarget();
    updateButtons();
  }

  private void saveProfile() {
    try {
      final var current = profile();
      setBusy(true);
      service.saveProfile(project, current).thenCompose(ignored -> service.workspace(project))
          .whenComplete((result, error) -> Platform.runLater(() -> {
            setBusy(false);
            if (error != null) {
              failed(error);
              return;
            }
            workspace = result;
            loading = true;
            profiles.getItems().setAll(result.profiles());
            profiles.getSelectionModel().select(current);
            loading = false;
            updateButtons();
            status.setText("Profile saved beside the project.");
          }));
    } catch (RuntimeException error) {
      failed(error);
    }
  }

  private void apply() {
    if (plan == null || !plan.valid() || !reviewed.isSelected()) return;
    try {
      if (!plan.request().equals(request(overrides))) {
        invalidate();
        return;
      }
    } catch (IllegalArgumentException invalid) {
      invalidate();
      return;
    }
    final var lastPreview = new Preview(plan);
    final var replacements = plan.diagnostics().stream().filter(diagnostic -> diagnostic.level() == ExportDiagnostic.Level.WARNING
        && diagnostic.code() == ExportDiagnostic.Code.FILE_ALREADY_EXISTS).map(ExportDiagnostic::target).toList();
    if (!replacements.isEmpty()) {
      final var confirmation = new Alert(Alert.AlertType.CONFIRMATION,
          "Confirm the reviewed script or file changes. Existing files will be backed up.\n" + String.join("\n", replacements), ButtonType.YES, ButtonType.NO);
      confirmation.initOwner(stage);
      if (new UiTheme().apply(confirmation).showAndWait().orElse(ButtonType.NO) != ButtonType.YES) return;
      if (plan != lastPreview.plan()) return;
    }
    setBusy(true);
    operation = service.export(lastPreview.plan(), value -> Platform.runLater(() -> {
      progress.setProgress(value.fraction());
      status.setText(value.stage());
      cancel.setDisable(value.applying());
    }));
    operation.result().whenComplete((result, error) -> Platform.runLater(() -> {
      operation = null;
      if (error != null) {
        setBusy(false);
        failed(error);
        return;
      }
      diagnostics.appendText("\n\nRESULT: " + result.status() + "\n" + describe(result.diagnostics()));
      status.setText(result.status() == ExportResult.Status.SUCCESS
          ? "Export completed · " + lastPreview.plan().recipes().size() + " recipes · " + lastPreview.creates() + " files created · "
          + lastPreview.updates() + " updated · " + lastPreview.unchanged() + " unchanged"
          + (result.manifests().stream().anyMatch(manifest -> manifest.status().equals("GENERATED_DEPENDENCY_REQUIRED"))
          ? " · GENERATED — DEPENDENCY REQUIRED" : "")
          : result.status() + " — see Diagnostics for the write or recovery report.");
      progress.setProgress(result.status() == ExportResult.Status.SUCCESS ? 1 : 0);
      open.setDisable(result.status() != ExportResult.Status.SUCCESS);
      reviewed.setSelected(false);
      export.setDisable(true);
      tabs.getSelectionModel().select(2);
      if (result.status() == ExportResult.Status.SUCCESS) {
        lastSuccessfulExport = lastPreview.plan();
        showResultDirectories(lastPreview.plan());
      }
      // Ownership information must be refreshed before the next export in this window.
      notifications.show(result.status() == ExportResult.Status.SUCCESS ? NotificationBanner.Kind.SUCCESS : result.status() == ExportResult.Status.CANCELLED ? NotificationBanner.Kind.INFO : NotificationBanner.Kind.ERROR, status.getText());
      service.workspace(project).whenComplete((fresh, failure) -> Platform.runLater(() -> {
        if (failure == null) workspace = fresh;
        else failed(failure);
        plan = null;
        planReady.set(false);
        setBusy(false);
        updateButtons();
        if (failure == null && result.status() == ExportResult.Status.SUCCESS) {
          pendingProfile = null;
          showExported.setSelected(false);
          refreshAcknowledged();
          tabs.getSelectionModel().selectFirst();
        }
      }));
    }));
  }

  private void showResultDirectories(final ExportPlan exported) {
    final var root = exported.request().context().profile().targetDirectory();
    final var directories = new TreeSet<Path>();
    directories.add(root);
    exported.files().keySet().forEach(file -> directories.add(root.resolve(file).getParent()));
    open.getItems().setAll(directories.stream().limit(64).map(path -> {
      final var entry = new MenuItem(path.equals(root) ? "Export root" : root.relativize(path).toString());
      entry.setOnAction(event -> openDirectory.accept(path));
      return entry;
    }).toList());
  }

  private String describe(final List<ExportDiagnostic> entries) {
    return entries.stream().map(d -> d.level() + " " + d.code() + " " + d.recipeIds() + " [" + d.format() + "]\n" + d.message() + "\nAction: " + d.suggestedAction()).collect(Collectors.joining("\n\n"));
  }

  private void invalidate() {
    if (loading) return;
    refreshAcknowledged();
    if (plan != null || pendingPlan != null)
      logger.debug("Previous export plan invalidated; global format {}", format.getValue());
    cancelPlan();
    notifications.dismiss();
    plan = null;
    planReady.set(false);
    planned.getItems().clear();
    plannedById = Map.of();
    diagnostics.clear();
    reviewed.setSelected(false);
    open.setDisable(true);
    if (changes.getSelectionModel().isEmpty() && copies.isEmpty()) {
      showEmpty();
      return;
    }
    status.setText("Checking the export plan…");
    updateDestination();
    targetPreview.show("PENDING", "Checking target path…");
    if (stage.isShowing() && !busy) planDelay.playFromStart();
    updateButtons();
  }

  private void refreshAcknowledged() {
    if (!stage.isShowing()) return;
    final ExportRequest query;
    try {
      query = request(overrides);
    } catch (IllegalArgumentException invalid) {
      pendingProfile = null;
      pendingRevision++;
      updateAcknowledged(Set.of());
      return;
    }
    if (query.context().profile().equals(pendingProfile) && query.globalFormat() == pendingFormat) return;
    pendingProfile = query.context().profile();
    pendingFormat = query.globalFormat();
    final long revision = ++pendingRevision;
    service.acknowledged(query).whenComplete((result, error) -> Platform.runLater(() -> {
      if (stage.isShowing() && revision == pendingRevision)
        updateAcknowledged(error == null ? result : Set.of());
    }));
  }

  private void updateAcknowledged(final Set<ResourceLocation> result) {
    if (acknowledged.equals(result)) return;
    final var selected = changes.getSelectionModel().getSelectedItems().stream().map(RecipeChange::id).collect(Collectors.toSet());
    final boolean allSelected = selected.size() == changes.getItems().size();
    acknowledged = result;
    filterChanges.run();
    if (allSelected) changes.getSelectionModel().selectAll();
    else changes.getItems().stream().filter(c -> selected.contains(c.id())).forEach(changes.getSelectionModel()::select);
    updateCounts();
    invalidate();
  }

  private void setBusy(final boolean value) {
    busy = value;
    settings.setDisable(value);
    tabs.getTabs().getFirst().getContent().setDisable(value);
    planned.setDisable(value);
    updateButtons();
  }

  private void updateButtons() {
    final boolean noInput = noExportSelection();
    dryRun.setDisable(busy || noInput);
    preview.setDisable(busy || noInput);
    saveProfile.setDisable(busy);
    removeProfile.setDisable(busy || profiles.getValue() == null);
    duplicateProfile.setDisable(busy);
    export.setDisable(busy || plan == null || !plan.valid() || !reviewed.isSelected());
    reviewed.setDisable(busy || plan == null || !plan.valid());
    cancel.setDisable(busy && operation == null);
    verifyRuntime.setDisable(busy || lastSuccessfulExport == null || collectForVerification == null);
  }

  private boolean noExportSelection() {
    return copies.isEmpty() && changes.getSelectionModel().getSelectedItems().stream().allMatch(this::dismissed);
  }

  private void failed(final Throwable error) {
    Throwable root = error;
    while (root.getCause() != null) root = root.getCause();
    status.setText("Export operation failed: " + root.getMessage());
    diagnostics.setText(root.toString());
    notifications.show(NotificationBanner.Kind.ERROR, "Export operation failed. Review Diagnostics before retrying.");
    tabs.getSelectionModel().select(2);
  }

  private <T> TableColumn<T, String> column(final String title, final java.util.function.Function<T, String> text, final int width) {
    final var c = new TableColumn<T, String>(title);
    c.setCellValueFactory(value -> new ReadOnlyStringWrapper(text.apply(value.getValue())));
    c.setPrefWidth(width);
    return c;
  }

  private ListCell<ExportProfile> profileCell() {
    return new ListCell<>() {
      @Override
      protected void updateItem(final ExportProfile p, final boolean empty) {
        super.updateItem(p, empty);
        setText(empty || p == null ? null : p.name());
      }
    };
  }

  private TextArea area() {
    final var result = new TextArea();
    result.setEditable(false);
    return result;
  }

  private Tab tab(final String title, final javafx.scene.Node node) {
    final var tab = new Tab(title, node);
    tab.setClosable(false);
    return tab;
  }
}
