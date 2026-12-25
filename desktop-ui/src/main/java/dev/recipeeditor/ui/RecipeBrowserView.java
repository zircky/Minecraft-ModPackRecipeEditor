package dev.recipeeditor.ui;

import dev.recipeeditor.integrations.gregtech.GregTechRecipeVisualization;
import dev.recipeeditor.integrations.gregtech.GregTechPresentation;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.DynamicRecipeSource;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.SourceType;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.*;

public final class RecipeBrowserView extends BorderPane implements AutoCloseable {
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(RecipeBrowserView.class);
  private final org.slf4j.Logger performance = org.slf4j.LoggerFactory.getLogger("dev.recipeeditor.performance.Recipes");
  private final java.util.function.BiConsumer<RecipeDefinition, dev.recipeeditor.exporters.ExportFormat> exportRecipe;
  private DiscoveryResult editorDiscovery;
  private List<dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine> machines = List.of();
  private java.util.function.BiConsumer<dev.recipeeditor.registry.ResourceKind, ResourceLocation> resourceNavigation = (kind, id) -> {
  };

  public void resourceNavigation(final java.util.function.BiConsumer<dev.recipeeditor.registry.ResourceKind, ResourceLocation> action) {
    resourceNavigation = Objects.requireNonNull(action);
  }

  private final dev.recipeeditor.registry.TextureResourceService textures = new dev.recipeeditor.registry.TextureResourceService();
  private final dev.recipeeditor.integrations.api.IntegrationContext integration;
  private final boolean authoringSupported;
  private final dev.recipeeditor.integrations.api.ModdedRecipeAdapterRegistry moddedAdapters = new dev.recipeeditor.integrations.ProjectRecipeAdapters().registry();
  private final RecipeTypeDisplayNameResolver typeNames = new RecipeTypeDisplayNameResolver();
  private RecipeDisplayNameResolver displayNames;
  private final Map<RecipeDefinition, RecipeDisplayNameResolver.Display> displayCache = new IdentityHashMap<>();

  ExportWizard exportPresentation(final ExportWizard wizard, final dev.recipeeditor.registry.TextureResourceService textures) {
    return wizard.presentation(editorDiscovery, displayNames, language.getValue(), textures);
  }

  private final ComboBox<String> language = new ComboBox<>();
  private Set<ResourceLocation> runtimeIds = Set.of();
  private final TextField search = new TextField();
  private final ComboBox<String> mod = new ComboBox<>(), type = new ComboBox<>();
  private final ComboBox<RecipeFilterMode> modMode = new ComboBox<>(FXCollections.observableArrayList(RecipeFilterMode.values()));
  private final TableView<RecipeGroupingService.Group> table = new TableView<>();
  private final RecipeGroupingService grouping = new RecipeGroupingService();
  private final javafx.collections.ObservableList<RecipeGroupingService.Group> groups = FXCollections.observableArrayList();
  private final ComboBox<String> groupingMode = new ComboBox<>(FXCollections.observableArrayList("Grouped", "Individual Recipes"));
  private RecipeDefinition currentPage;
  private int pageIndex;
  private final VBox viewer = new VBox(10);
  private final ScrollPane recipeScroll = new ScrollPane(viewer);
  private final TextArea json = area(), source = area(), diagnostics = area();
  private final ComboBox<String> jsonVersion = new ComboBox<>();
  private final Map<String, String> jsonPayloads = new LinkedHashMap<>();
  private final javafx.beans.property.StringProperty scope = new javafx.beans.property.SimpleStringProperty("");
  private final RecipeEditorService editor;
  private final EditorTasks tasks;
  private final ComboBox<String> modification = new ComboBox<>();
  private final javafx.beans.property.ReadOnlyStringWrapper statusSummary = new javafx.beans.property.ReadOnlyStringWrapper("");
  private final javafx.beans.property.ReadOnlyStringWrapper statusDetails = new javafx.beans.property.ReadOnlyStringWrapper("");
  private int filteredRecipes;
  private final java.util.function.Consumer<ResourceLocation> listener;
  private final java.util.List<Button> historyButtons = new ArrayList<>();
  private final Button editButton = new Button("Edit"), duplicateButton = new Button("Duplicate"), deleteButton = new Button("Delete"),
      resetButton = new Button("Reset changes");
  private ResourceLocation scopeItem;
  private dev.recipeeditor.registry.ResourceKind scopeKind = dev.recipeeditor.registry.ResourceKind.ITEM;
  private boolean scopeUses, closed;
  private TabPane detailTabs;

  private record Details(RecipeDefinition recipe, RecipeDefinition visual,
                         dev.recipeeditor.companionclient.RecipeMergeService.Entry evidence,
                         Optional<dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine> machine,
                         boolean gregTech) {
  }

  private Details details;
  private final BitSet loadedDetails = new BitSet(4);
  private final ComboBox<String> sourceFilter = new ComboBox<>();
  private SplitPane split;
  private RuntimeRecipeCatalog.Catalog runtime;
  private RecipeEditorSidebar staticDraft;
  private boolean runtimePreparing;
  private boolean restoringSelection;
  private long filterRevision;
  private long catalogRevision;
  private long preparedRevision = -1;
  private boolean backgroundCatalog;
  private final Map<String, PreparedRecipeRows> preparedSources = new HashMap<>();
  private final java.util.concurrent.ConcurrentLinkedQueue<ResourceLocation> changedRows = new java.util.concurrent.ConcurrentLinkedQueue<>();

  private record Query(long catalog, String source, RecipeFilterState filter, ResourceLocation scope,
                       dev.recipeeditor.registry.ResourceKind kind, boolean uses, boolean grouped,
                       List<SortColumn> sort) {
  }

  private record SortColumn(String name, boolean descending) {
  }

  private record BadgeData(String value, String details) {
  }

  private record Projection(List<RecipeGroupingService.Group> groups, RecipeFilterIndex.Selection options,
                            Map<RecipeDefinition, RecipeGroupingService.Group> selection,
                            Map<RecipeGroupingService.Group, BadgeData> badges) {
  }

  private final LinkedHashMap<Query, Projection> projections = new LinkedHashMap<>(4, 0.75f, true);
  private Map<RecipeDefinition, RecipeGroupingService.Group> selectionGroups = Map.of();
  private Map<RecipeGroupingService.Group, BadgeData> groupBadges = Map.of();
  private final javafx.animation.PauseTransition searchDelay = new javafx.animation.PauseTransition(javafx.util.Duration.millis(200));
  private String appliedLanguage;
  private String appliedSource;
  private final Label preparingRecipes = new Label("Preparing recipes…");
  private RecipeDisplayNameResolver indexedNames;
  private String indexedLanguage;
  private final Map<RecipeDefinition, String> searchIndex = new IdentityHashMap<>();
  private java.util.concurrent.Future<?> pendingFilter;
  private final java.util.concurrent.ThreadPoolExecutor filterWorker = new java.util.concurrent.ThreadPoolExecutor(
      1, 1, 0, java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.ArrayBlockingQueue<>(1),
      Thread.ofVirtual().name("recipe-catalog-filter").factory());
  private java.nio.file.Path projectFile;
  private ProjectSlotRoles projectSlotRoles;

  void projectSlotRoles(final ProjectSlotRoles roles) {
    projectSlotRoles = roles;
  }
  private final java.util.prefs.Preferences viewPreferences;
  private boolean explicitViewMode, applyingViewMode;

  public void projectFile(final java.nio.file.Path file) {
    if (Objects.equals(projectFile, file)) return;
    projectFile = file;
    if (file != null) {
      if (explicitViewMode) viewPreferences.put(viewModeKey(file), groupingMode.getValue());
      else {
        final String savedMode = viewPreferences.get(viewModeKey(file), "");
        applyingViewMode = true;
        try {
          groupingMode.setValue("Individual Recipes".equals(savedMode) ? "Individual Recipes" : "Grouped");
          explicitViewMode = !savedMode.isEmpty();
        } finally {
          applyingViewMode = false;
        }
      }
    }
    updateTracking();
  }

  private String viewModeKey(final java.nio.file.Path file) {
    final String normalized = file.toAbsolutePath().normalize().toString();
    return "viewMode-" + UUID.nameUUIDFromBytes(normalized.getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  public RecipeBrowserView(final DiscoveryResult result, final RecipeEditorService editor, final EditorTasks tasks, final java.util.function.BiConsumer<RecipeDefinition, dev.recipeeditor.exporters.ExportFormat> exportRecipe, final dev.recipeeditor.integrations.api.IntegrationContext integration) {
    this(result, editor, tasks, exportRecipe, integration, java.util.prefs.Preferences.userNodeForPackage(RecipeBrowserView.class));
  }

  RecipeBrowserView(final DiscoveryResult result, final RecipeEditorService editor, final EditorTasks tasks,
                    final java.util.function.BiConsumer<RecipeDefinition, dev.recipeeditor.exporters.ExportFormat> exportRecipe,
                    final dev.recipeeditor.integrations.api.IntegrationContext integration, final java.util.prefs.Preferences preferences) {
    viewPreferences = preferences;
    this.integration = integration;
    authoringSupported = new dev.recipeeditor.integrations.MinecraftCompatibilityRegistry().find(integration.minecraftVersion())
        .map(dev.recipeeditor.integrations.RecipeFormatAdapter::editingSupported).orElse(false);
    this.exportRecipe = exportRecipe;
    editorDiscovery = result;
    displayNames = new RecipeDisplayNameResolver(result.registry(), typeNames);
    this.editor = editor;
    this.tasks = tasks;
    getStyleClass().addAll("workspace-view", "compact-recipe-workspace");
    backgroundCatalog = result.recipes().recipes().size() > 128;
    listener = id -> Platform.runLater(() -> refresh(id));
    editor.addListener(listener);
    search.setPromptText("Search result name, Recipe ID, type, machine or source");
    search.setId("recipe-search");
    language.getItems().setAll("en_us", "ru_ru");
    language.setValue(Locale.getDefault().getLanguage().equals("ru") ? "ru_ru" : "en_us");
    language.setAccessibleText("Recipe display language");
    HBox.setHgrow(search, Priority.ALWAYS);
    modMode.setValue(RecipeFilterMode.SOURCE_MOD);
    mod.getItems().add("All");
    mod.getSelectionModel().selectFirst();
    type.getItems().add("All types");
    type.getSelectionModel().selectFirst();
    final var reset = new Button("All recipes");
    reset.setOnAction(e -> all());
    modification.getItems().addAll("All changes", "UNCHANGED", "CREATED", "MODIFIED", "DELETED", "Conflicts");
    modification.getSelectionModel().selectFirst();
    final var more = new MenuButton("⋯");
    more.setAccessibleText("More recipe actions");
    more.setTooltip(new Tooltip("More recipe actions"));
    final var editActions = actions(more);
    sourceFilter.setId("recipe-source-filter");
    sourceFilter.getItems().addAll("All", "Static", "Runtime", "Project", "Effective");
    sourceFilter.setValue("All");
    groupingMode.setId("recipe-grouping-mode");
    groupingMode.setValue("Grouped");
    search.setPrefWidth(155);
    search.setPromptText("Search recipes");
    sourceFilter.setPrefWidth(83);
    sourceFilter.setAccessibleText("Recipe source");
    mod.setPrefWidth(258);
    mod.setAccessibleText("Source mod or namespace");
    type.setPrefWidth(268);
    type.setAccessibleText("Recipe type or machine");
    groupingMode.setPrefWidth(113);
    groupingMode.setAccessibleText("Recipe view");
    final var filters = new MenuButton("Filters", null,
        new CustomMenuItem(new VBox(8, new Label("Filter by"), modMode, new Label("Change status"), modification,
            new Label("Language"), language, reset), false));
    filters.setAccessibleText("Additional recipe filters");
    final var header = new ToolBar(search, sourceFilter, mod, type, groupingMode);
    header.getItems().addAll(editActions);
    header.getStyleClass().add("recipe-context-toolbar");
    header.setMaxWidth(Double.MAX_VALUE);
    HBox.setHgrow(header, Priority.ALWAYS);
    final var context = new HBox(4, header, filters, more);
    context.getStyleClass().add("recipe-context");
    final var warning = new Label();
    warning.setWrapText(true);
    warning.managedProperty().bind(warning.visibleProperty());
    final Runnable refreshWarning = () -> {
      warning.setText(RecipeTypePresentation.warning());
      warning.setVisible(!warning.getText().isEmpty());
    };
    refreshWarning.run();
    final var reload = new MenuItem("Перечитать описания");
    reload.setOnAction(event -> {
      RecipeTypePresentation.reload();
      refreshWarning.run();
      displayCache.clear();
      table.refresh();
      if (staticDraft != null) staticDraft.language(language.getValue());
      else if (currentPage != null) select(currentPage);
    });
    more.getItems().add(reload);
    setTop(new VBox(context, warning));
    statusDetails.bind(javafx.beans.binding.Bindings.concat(statusSummary, "\n", scope,
        "\nExport uses saved project changes."));
    table.setId("recipe-table");
    table.getColumns().add(resultColumn());
    table.getColumns().add(column("Type", group -> display(group.first()).type(), 125));
    final var count = new TableColumn<RecipeGroupingService.Group, Number>("Recipes");
    count.setCellValueFactory(cell -> new javafx.beans.property.ReadOnlyIntegerWrapper(cell.getValue().size()));
    count.setPrefWidth(65);
    table.getColumns().add(count);
    table.getColumns().add(badgeColumn("Editing", false));
    table.getColumns().add(badgeColumn("Change", true));
    table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    table.setItems(groups);
    table.setFixedCellSize(56);
    table.setSortPolicy(view -> {
      if (detailTabs != null) filter();
      return true;
    });
    final var emptyRecipes = new EmptyStateView("No matching recipes", "Clear the search or adjust the filters. A static index may not contain recipes created by scripts.", "Show all recipes", () -> {
      search.clear();
      mod.getSelectionModel().selectFirst();
      type.getSelectionModel().selectFirst();
      modification.getSelectionModel().selectFirst();
      all();
    });
    table.setPlaceholder(preparingRecipes);
    preparingRecipes.visibleProperty().addListener((o, a, b) -> table.setPlaceholder(b ? preparingRecipes : emptyRecipes));
    table.setRowFactory(view -> {
      final var row = new TableRow<RecipeGroupingService.Group>();
      row.setOnMouseClicked(e -> {
        if (e.getClickCount() == 2 && !row.isEmpty()) selected().ifPresent(this::edit);
      });
      return row;
    });
    table.setContextMenu(contextMenu());
    table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
      if (restoringSelection) return;
      if (staticDraft != null && a != b) {
        restoringSelection = true;
        try {
          table.getSelectionModel().select(a);
        } finally {
          restoringSelection = false;
        }
        if (b != null) leaveFor(b.first());
        return;
      }
      if (b != null) detailTabs.getSelectionModel().selectFirst();
      showPage(b, 0);
    });
    viewer.setPadding(new Insets(16));
    final var scroll = recipeScroll;
    scroll.setFitToWidth(true);
    final var copyJson = new Button("Copy JSON");
    copyJson.setOnAction(event -> copy(json.getSelectedText().isEmpty() ? json.getText() : json.getSelectedText()));
    copyJson.disableProperty().bind(json.textProperty().isEmpty());
    jsonVersion.valueProperty().addListener((o, a, b) -> {
      json.setText(b == null ? "" : pretty(jsonPayloads.get(b)));
      json.positionCaret(0);
    });
    final var tabs = new TabPane(tab("Recipe", scroll), tab("Raw JSON", new BorderPane(json, new HBox(8, jsonVersion, copyJson), null, null, null)),
        tab("Source", source), tab("Diagnostics", diagnostics));
    tabs.setId("recipe-details");
    detailTabs = tabs;
    tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> loadDetails(b.intValue()));
    split = new SplitPane(table, tabs);
    split.setDividerPositions(0.48);
    setCenter(split);
    searchDelay.setOnFinished(event -> filter());
    search.textProperty().addListener((o, a, b) -> {
      if (!backgroundCatalog) {
        filter();
        return;
      }
      if (restoringSelection || closed) return;
      filterRevision++;
      if (pendingFilter != null) pendingFilter.cancel(true);
      searchDelay.playFromStart();
    });
    groupingMode.valueProperty().addListener((o, a, b) -> {
      if (!applyingViewMode) {
        explicitViewMode = true;
        if (projectFile != null) viewPreferences.put(viewModeKey(projectFile), b);
      }
      filter();
    });
    mod.valueProperty().addListener((o, a, b) -> filter());
    type.valueProperty().addListener((o, a, b) -> filter());
    modMode.valueProperty().addListener((o, a, b) -> filter());
    modification.valueProperty().addListener((o, a, b) -> filter());
    sourceFilter.valueProperty().addListener((o, a, b) -> {
      if (restoringSelection || b == null) return;
      if (staticDraft != null) {
        restoringSelection = true;
        try {
          sourceFilter.setValue(a);
        } finally {
          restoringSelection = false;
        }
        leaveDraftFor(() -> {
          restoringSelection = true;
          try {
            sourceFilter.setValue(b);
          } finally {
            restoringSelection = false;
          }
          filter();
        });
        return;
      }
      filter();
    });
    language.valueProperty().addListener((o, a, b) -> {
      if (staticDraft != null) staticDraft.language(b);
      displayCache.clear();
      filter();
    });
    tasks.submit(() -> WorldRegistryIndex.build(result.registry(), null, Locale.getDefault().getLanguage().equals("ru") ? "ru_ru" : "en_us"),
        index -> { if (!closed && runtime == null) worldRegistry = index; }, this::error);
    all();
  }

  private WorldRegistryIndex worldRegistry = WorldRegistryIndex.empty();
  private List<dev.recipeeditor.companionclient.RecipeTypeRegistry.Descriptor> registeredTypes = List.of();
  private dev.recipeeditor.core.importing.ModpackDefinition creationPack;
  private java.util.function.BiFunction<String, String, java.util.concurrent.CompletableFuture<String>> dynamicValidation;
  private java.util.function.BooleanSupplier dynamicValidationAvailable = () -> false;
  private SlotCapabilityChecks inferredCapabilities = new SlotCapabilityChecks();
  private String inferredModsHash = "";
  private Map<String, DynamicRecipeSchemas.Example> dynamicTemplates = Map.of();

  void dynamicValidation(final java.util.function.BiFunction<String, String, java.util.concurrent.CompletableFuture<String>> validation,
                         final java.util.function.BooleanSupplier available, final String modsHash) {
    dynamicValidation = validation;
    dynamicValidationAvailable = available;
    inferredModsHash = modsHash;
  }

  void slotCapabilities(final SlotCapabilityChecks capabilities) {
    inferredCapabilities = capabilities;
  }

  private boolean dynamicRecipe(final RecipeDefinition recipe) {
    final var source = new DynamicRecipeSource();
    return source.isBase(recipe.source(), recipe.type().displayId()) || source.isDraft(recipe.source())
        || runtime != null && runtime.visible().findById(recipe.id()).stream()
            .anyMatch(base -> source.isBase(base.source(), recipe.type().displayId()));
  }

  void creationPack(final dev.recipeeditor.core.importing.ModpackDefinition pack) {
    creationPack = pack;
  }

  void runtimeRegistries(final WorldRegistryIndex index,
                         final List<dev.recipeeditor.companionclient.RecipeTypeRegistry.Descriptor> types) {
    worldRegistry = index;
    registeredTypes = types;
  }

  void runtime(final RuntimeRecipeCatalog.Catalog catalog,
               final DiscoveryResult unified,
               final List<dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine> machines) {
    runtime(catalog, unified, machines, names(unified, machines));
  }

  void runtime(final RuntimeRecipeCatalog.Catalog catalog,
               final DiscoveryResult unified,
               final List<dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine> machines,
               final RecipeDisplayNameResolver preparedNames) {
    closeStaticDraft();
    runtime = catalog;
    dynamicTemplates = catalog.dynamicSchemas();
    editorDiscovery = unified;
    displayNames = preparedNames;
    displayCache.clear();
    this.machines = List.copyOf(machines);
    runtimeIds = catalog.evidence().keySet();
    backgroundCatalog |= runtimeIds.size() > 128;
    catalogRevision++;
    filter();
  }

  void runtimePreparing(final boolean active) {
    runtimePreparing = active;
    if (active) scope.set("Preparing runtime recipes… Showing the current catalog");
    else scope.set(scopeItem == null ? "All recipe definitions; imported conflicting sources are retained" :
        (scopeUses ? "Effective uses (possible tag membership): " : "Effective declared outputs: ") + scopeItem);
    updateButtons();
  }

  static RecipeDisplayNameResolver names(final DiscoveryResult unified,
                                         final List<dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine> machines) {
    return names(unified, machines, List.of());
  }

  static RecipeDisplayNameResolver names(final DiscoveryResult unified,
                                         final List<dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine> machines,
                                         final List<dev.recipeeditor.companionprotocol.RuntimeData.Registry> registries) {
    final var labels = new HashMap<String, String>();
    for (final var row : registries) if (row.kind() == dev.recipeeditor.companionprotocol.RuntimeData.Kind.RECIPE_TYPE
        && !row.displayName().isBlank() && !row.displayName().equals(row.id())) labels.put(row.id(), row.displayName());
    machines.forEach(machine -> labels.putIfAbsent(machine.id().toString(), machine.label()));
    return new RecipeDisplayNameResolver(unified.registry(), new RecipeTypeDisplayNameResolver(), labels);
  }

  boolean allowLeaveDraft() {
    return staticDraft == null || staticDraft.allowClose();
  }

  boolean hasUncommittedDraft() {
    return staticDraft != null && staticDraft.hasPendingChanges();
  }

  void leaveDraftFor(final Runnable continuation) {
    if (staticDraft == null) {
      continuation.run();
      return;
    }
    staticDraft.leaveFor(() -> {
      closeStaticDraft();
      continuation.run();
    });
  }

  boolean canSaveDraftForExport() {
    return staticDraft != null && staticDraft.canSaveForExport();
  }

  void saveDraftForExport(final Runnable continuation) {
    if (staticDraft != null) staticDraft.saveForExport(() -> {
      closeStaticDraft();
      continuation.run();
    });
  }

  boolean undoDraft(final boolean redo) {
    if (staticDraft == null) return false;
    staticDraft.undoDraft(redo);
    return true;
  }

  boolean showRuntime() {
    if (runtime == null) return false;
    sourceFilter.setValue("Runtime");
    return sourceFilter.getValue().equals("Runtime");
  }

  private void closeStaticDraft() {
    if (staticDraft == null) return;
    staticDraft.close();
    staticDraft = null;
    detailTabs.getTabs().getFirst().setContent(recipeScroll);
  }

  private void showDraft(final RecipeEditSession session, final boolean creating, final Runnable deleteAction) {
    showDraft(session, creating, deleteAction, draft -> {
    });
  }

  private void showDraft(final RecipeEditSession session, final boolean creating, final Runnable deleteAction,
                         final java.util.function.Consumer<RecipeEditorSidebar> action) {
    if (closed || runtimePreparing || !allowLeaveDraft()) return;
    final var next = new RecipeEditorSidebar(editorDiscovery, editor, tasks, session, creating, integration);
    next.dynamicValidation(dynamicValidation, dynamicValidationAvailable);
    next.projectSlotRoles(projectSlotRoles);
    if (runtime != null) {
      next.viewerRoles(runtime.viewerRoles());
      next.runtimeType(runtimeType(session.id()), runtime.visible());
    }
    next.machines(machines);
    next.worldRegistry(worldRegistry);
    next.language(language.getValue());
    final var origins = editor.authoringBases().findById(session.id()).stream()
        .flatMap(recipe -> recipe.source().sourceModIds().stream()).distinct().sorted().toList();
    next.sourceMod(origins.isEmpty() ? "UNKNOWN" : String.join(", ", origins));
    if (deleteAction != null) {
      final var remove = new Button("Delete recipe");
      remove.setOnAction(event -> deleteAction.run());
      next.action(remove);
    }
    closeStaticDraft();
    staticDraft = next;
    final Runnable returnToRecipe = () -> {
      closeStaticDraft();
      final var group = table.getSelectionModel().getSelectedItem();
      final int retained = group == null ? -1 : findPage(group, currentPage);
      showPage(group, retained >= 0 ? retained : pageIndex);
    };
    next.afterSave(returnToRecipe);
    next.afterCancel(returnToRecipe);
    if (!creating) pagination(table.getSelectionModel().getSelectedItem()).ifPresent(next::action);
    detailTabs.getTabs().getFirst().setContent(next);
    detailTabs.getSelectionModel().selectFirst();
    action.accept(next);
  }

  private List<RecipeDefinition> catalogRows(final String mode, final boolean runtimeAvailable, final Set<ResourceLocation> capturedIds) {
    if (mode.equals("Static")) return editor.originals().recipes();
    if (mode.equals("Runtime") && !runtimeAvailable) return List.of();
    final var changes = editor.snapshot().changes();
    if (mode.equals("Project")) return changes.keySet().stream().flatMap(id -> editor.displayed(id).stream()).toList();
    if (changes.isEmpty() && !mode.equals("Runtime")) return editor.effective().recipes();
    final var values = new ArrayList<>(editor.effective().recipes());
    if (mode.equals("Runtime")) values.removeIf(recipe -> !capturedIds.contains(recipe.id()));
    if (!mode.equals("Effective")) changes.values().stream().filter(change -> change.type() == RecipeChangeType.DELETE)
        .filter(change -> !mode.equals("Runtime") || capturedIds.contains(change.id()))
        .forEach(change -> values.addAll(editor.displayed(change.id())));
    return values;
  }

  public void all() {
    scopeItem = null;
    scope.set("All recipe definitions; imported conflicting sources are retained");
    filter();
    updateTracking();
  }

  public void forItem(final ResourceLocation item, final boolean uses) {
    forResource(dev.recipeeditor.registry.ResourceKind.ITEM, item, uses);
  }

  public void forResource(final dev.recipeeditor.registry.ResourceKind kind, final ResourceLocation item, final boolean uses) {
    scopeKind = kind;
    sourceFilter.setValue("All");
    scopeItem = item;
    scopeUses = uses;
    search.clear();
    mod.getSelectionModel().selectFirst();
    type.getSelectionModel().selectFirst();
    scope.set((uses ? "Effective uses (possible tag membership): " : "Effective declared outputs: ") + item);
    filter();
  }

  private void filter() {
    if (restoringSelection || closed) return;
    searchDelay.stop();
    final long revision = ++filterRevision;
    if (pendingFilter != null) pendingFilter.cancel(true);
    filterWorker.getQueue().clear();
    final var state = new RecipeFilterState(search.getText(), modMode.getValue(), value(mod), value(type), value(modification), language.getValue());
    final String mode = sourceFilter.getValue();
    final boolean grouped = "Grouped".equals(groupingMode.getValue());
    final var sort = table.getSortOrder().stream()
        .map(column -> new SortColumn(column.getText(), column.getSortType() == TableColumn.SortType.DESCENDING)).toList();
    final var query = new Query(catalogRevision, mode, state, scopeItem, scopeKind, scopeUses, grouped, sort);
    final var registry = editorDiscovery.registry();
    final var knownMods = new HashSet<>(editorDiscovery.installedMods().ids());
    if (runtime != null) knownMods.addAll(runtime.modNames().keySet());
    final var ids = runtimeIds;
    final boolean runtimeAvailable = runtime != null;
    final var evidence = runtime == null ? Map.<ResourceLocation, dev.recipeeditor.companionclient.RecipeMergeService.Entry>of() : runtime.evidence();
    final var names = displayNames;
    final boolean hideDeleted = grouped && state.change().isEmpty()
        && Set.of("All", "Runtime", "Effective").contains(mode);
    final boolean background = backgroundCatalog;
    if (groups.isEmpty()) preparingRecipes.setVisible(true);
    final long started = System.nanoTime();
    final Runnable evaluate = () -> {
      try {
        final var previous = preparedRevision == query.catalog() ? projections.get(query) : null;
        final var edits = prepareRevision(query, ids, names);
        final var prepared = preparedSources.computeIfAbsent(mode, source -> new PreparedRecipeRows(catalogRows(source, runtimeAvailable, ids)));
        final var options = prepared.filters(hideDeleted, () -> new RecipeFilterIndex(prepared.candidates("", null),
            registry, editor.originals(), evidence, knownMods, id -> hideDeleted && editor.status(id) == RecipeModificationStatus.DELETED))
            .select(state.modMode(), state.mod(), state.type());
        final var cached = projections.get(query);
        final boolean incremental = cached == null && previous != null && !edits.isEmpty() && query.scope() == null && query.sort().isEmpty()
            && state.type().equals(options.type()) && state.mod().equals(options.mod());
        final var result = cached != null ? cached : incremental ? updateProjection(query, previous, prepared, edits, names, evidence, options)
            : project(query, prepared, names, evidence, options);
        dev.recipeeditor.core.io.SafeFiles.checkCancelled();
        if (cached == null) {
          projections.put(query, result);
          if (projections.size() > 3) projections.pollFirstEntry();
        }
        performance.debug("Recipe projection {}: source={}, rows={}, elapsedMs={}, queue={}",
            cached != null ? "cache hit" : incremental ? "updated incrementally" : "prepared", mode, result.groups().size(), elapsed(started), filterWorker.getQueue().size());
        final Runnable apply = () -> applyProjection(revision, query, result, started);
        if (background) Platform.runLater(apply);
        else apply.run();
        if (background && cached == null && mode.equals("All") && state.query().isEmpty() && state.mod().isEmpty()
            && state.type().isEmpty() && state.change().isEmpty() && query.scope() == null) {
          final long warming = System.nanoTime();
          prepared.candidates("", null).forEach(recipe -> {
            dev.recipeeditor.core.io.SafeFiles.checkCancelled();
            searchTerms(recipe, names, state.language(), evidence.get(recipe.id()), true);
          });
          performance.debug("Recipe search index ready: entries={}, elapsedMs={}", searchIndex.size(), elapsed(warming));
        }
      } catch (java.util.concurrent.CancellationException cancelled) {
        performance.debug("Recipe projection cancelled: source={}, elapsedMs={}", mode, elapsed(started));
      } catch (RuntimeException failure) {
        logger.warn("Recipe catalog preparation failed", failure);
        final Runnable show = () -> {
          if (!closed && filterRevision == revision) preparingRecipes.setText("Recipe catalog preparation failed");
        };
        if (background) Platform.runLater(show);
        else show.run();
      }
    };
    if (background) pendingFilter = filterWorker.submit(evaluate);
    else evaluate.run();
  }

  private Set<ResourceLocation> prepareRevision(final Query query, final Set<ResourceLocation> ids, final RecipeDisplayNameResolver names) {
    if (preparedRevision != query.catalog()) {
      preparedSources.clear();
      projections.clear();
      grouping.clear();
      preparedRevision = query.catalog();
    }
    final var changed = new LinkedHashSet<ResourceLocation>();
    for (ResourceLocation id; (id = changedRows.poll()) != null; ) {
      changed.add(id);
      projections.clear();
      for (final var entry : preparedSources.entrySet()) {
        final var old = entry.getValue().replace(id, rowsForChange(entry.getKey(), id, ids));
        for (final var recipe : old) {
          searchIndex.remove(recipe);
          grouping.forget(recipe);
        }
      }
    }
    if (indexedNames != names || !Objects.equals(indexedLanguage, query.filter().language())) {
      searchIndex.clear();
      indexedNames = names;
      indexedLanguage = query.filter().language();
    }
    return changed;
  }

  private List<RecipeDefinition> rowsForChange(final String mode, final ResourceLocation id, final Set<ResourceLocation> ids) {
    if (mode.equals("Static")) return editor.originals().findById(id);
    if (mode.equals("Effective")) return editor.effective().findById(id);
    if (mode.equals("Runtime") && !ids.contains(id) || mode.equals("Project") && editor.status(id) == RecipeModificationStatus.UNCHANGED)
      return List.of();
    return editor.displayed(id);
  }

  private Projection project(final Query query, final PreparedRecipeRows prepared, final RecipeDisplayNameResolver names,
                             final Map<ResourceLocation, dev.recipeeditor.companionclient.RecipeMergeService.Entry> evidence, final RecipeFilterIndex.Selection options) {
    final long started = System.nanoTime();
    final var state = query.filter();
    final var item = query.scope();
    final var scopeIds = item == null ? null : (query.uses() ? editor.effective().findRecipesUsing(query.kind(), item)
        : editor.effective().findRecipesProducing(query.kind(), item)).stream().map(RecipeDefinition::id)
        .collect(java.util.stream.Collectors.toSet());
    final var accepted = prepared.candidates(options.type(), scopeIds)
        .filter(recipe -> options.bucket().contains(recipe))
        .filter(recipe -> matches(recipe, state, names, evidence.get(recipe.id()))).toList();
    final long groupingStarted = System.nanoTime();
    final var grouped = grouping.group(accepted, query.grouped());
    performance.debug("Recipe grouping: recipes={}, groups={}, filterMs={}, groupingMs={}", accepted.size(), grouped.size(),
        java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(groupingStarted - started), elapsed(groupingStarted));
    if (query.sort().isEmpty()) return projection(grouped, options, Map.of());
    final var ordered = new ArrayList<>(grouped);
    ordered.sort(groupOrder(query, names, evidence));
    return projection(List.copyOf(ordered), options, Map.of());
  }

  private boolean matches(final RecipeDefinition recipe, final RecipeFilterState state, final RecipeDisplayNameResolver names,
                          final dev.recipeeditor.companionclient.RecipeMergeService.Entry observed) {
    dev.recipeeditor.core.io.SafeFiles.checkCancelled();
    return (state.change().isEmpty() || (state.change().equals("Conflicts") ? editor.hasConflict(recipe.id()) : editor.status(recipe.id()).name().equals(state.change())))
        && (state.query().isEmpty() || searchTerms(recipe, names, state.language(), observed, true).contains(state.query()));
  }

  private Projection projection(final List<RecipeGroupingService.Group> values, final RecipeFilterIndex.Selection options,
                                final Map<RecipeGroupingService.Group, BadgeData> previous) {
    final var selection = new IdentityHashMap<RecipeDefinition, RecipeGroupingService.Group>();
    final var badges = new IdentityHashMap<RecipeGroupingService.Group, BadgeData>();
    for (final var group : values) {
      dev.recipeeditor.core.io.SafeFiles.checkCancelled();
      group.recipes().forEach(recipe -> selection.put(recipe, group));
      if (group.size() < 2) continue;
      final var retained = previous.get(group);
      badges.put(group, retained != null ? retained : groupBadge(group, this::changeStatus));
    }
    return new Projection(values, options, selection, badges);
  }

  private Projection updateProjection(final Query query, final Projection previous, final PreparedRecipeRows prepared,
                                      final Set<ResourceLocation> edited, final RecipeDisplayNameResolver names,
                                      final Map<ResourceLocation, dev.recipeeditor.companionclient.RecipeMergeService.Entry> evidence, final RecipeFilterIndex.Selection options) {
    final var replacements = new LinkedHashMap<RecipeGroupingService.Key, List<RecipeDefinition>>();
    final var individual = new ArrayList<RecipeGroupingService.Group>();
    final var state = query.filter();
    for (final var id : edited)
      for (final var recipe : prepared.find(id)) {
        if (!state.type().isEmpty() && !state.type().equals(recipe.type().displayId()) ||
            !options.bucket().contains(recipe) || !matches(recipe, state, names, evidence.get(id))) continue;
        final var key = query.grouped() ? grouping.key(recipe) : Optional.<RecipeGroupingService.Key>empty();
        if (key.isPresent()) replacements.computeIfAbsent(key.get(), ignored -> new ArrayList<>()).add(recipe);
        else individual.add(new RecipeGroupingService.Group(Optional.empty(), List.of(recipe)));
      }
    final var values = new ArrayList<RecipeGroupingService.Group>();
    for (final var group : previous.groups()) {
      dev.recipeeditor.core.io.SafeFiles.checkCancelled();
      if (group.key().isEmpty()) {
        if (!edited.contains(group.first().id())) values.add(group);
        continue;
      }
      final var key = group.key().orElseThrow();
      final var added = replacements.remove(key);
      if (added == null && group.recipes().stream().noneMatch(recipe -> edited.contains(recipe.id())))
        values.add(group);
      else {
        final var members = new ArrayList<RecipeDefinition>();
        for (final var recipe : group.recipes()) if (!edited.contains(recipe.id())) members.add(recipe);
        if (added != null) members.addAll(added);
        if (!members.isEmpty()) values.add(grouping.orderedGroup(key, members));
      }
    }
    replacements.forEach((key, members) -> values.add(grouping.orderedGroup(key, members)));
    values.addAll(individual);
    return projection(List.copyOf(values), options,
        previous.badges());
  }

  private Comparator<RecipeGroupingService.Group> groupOrder(final Query query, final RecipeDisplayNameResolver names,
                                                             final Map<ResourceLocation, dev.recipeeditor.companionclient.RecipeMergeService.Entry> evidence) {
    Comparator<RecipeGroupingService.Group> result = (left, right) -> 0;
    final var displays = new IdentityHashMap<RecipeDefinition, RecipeDisplayNameResolver.Display>();
    for (final var order : query.sort()) {
      final Comparator<RecipeGroupingService.Group> next;
      if (order.name().equals("Recipes")) next = Comparator.comparingInt(RecipeGroupingService.Group::size);
      else {
        final var values = new IdentityHashMap<RecipeGroupingService.Group, String>();
        next = Comparator.comparing(group -> values.computeIfAbsent(group, key -> switch (order.name()) {
          case "Result" ->
              key.groupedByType() ? names.categoryName(key.first().type().displayId(), query.filter().language())
                  : displays.computeIfAbsent(key.first(), recipe -> names.resolve(recipe, query.filter().language())).name();
          case "Type" ->
              displays.computeIfAbsent(key.first(), recipe -> names.resolve(recipe, query.filter().language())).type();
          case "Change" -> aggregate(key, this::changeStatus);
          default -> "";
        }), String.CASE_INSENSITIVE_ORDER);
      }
      result = result.thenComparing(order.descending() ? next.reversed() : next);
    }
    final var order = result;
    return (left, right) -> {
      dev.recipeeditor.core.io.SafeFiles.checkCancelled();
      return order.compare(left, right);
    };
  }

  private void applyProjection(final long revision, final Query query, final Projection result, final long started) {
    if (closed || filterRevision != revision) return;
    final var previous = table.getSelectionModel().getSelectedItem();
    final var anchor = currentPage;
    final int previousIndex = pageIndex;
    final var projected = result.groups();
    restoringSelection = true;
    try {
      applyChoices(result.options(), query.filter().language());
      groupBadges = result.badges();
      updateGroups(projected);
      selectionGroups = result.selection();
      final var match = findGroup(anchor).or(() -> previous == null || previous.key().isEmpty() ? Optional.empty() :
          projected.stream().filter(group -> group.key().equals(previous.key())).findFirst());
      if (match.isPresent()) table.getSelectionModel().select(match.orElseThrow());
      else table.getSelectionModel().selectFirst();
    } finally {
      restoringSelection = false;
    }
    preparingRecipes.setVisible(false);
    filteredRecipes = result.selection().size();
    updateTracking();
    final boolean presentationChanged = !Objects.equals(appliedLanguage, query.filter().language()) || !Objects.equals(appliedSource, query.source());
    appliedLanguage = query.filter().language();
    appliedSource = query.source();
    if (presentationChanged) table.refresh();
    if (staticDraft == null) {
      final var retained = table.getSelectionModel().getSelectedItem();
      final int index = retained == null ? -1 : findPage(retained, anchor);
      if (retained != previous || presentationChanged || anchor == null)
        showPage(retained, index >= 0 ? index : previous != null && retained != null && previous.key().isPresent() && previous.key().equals(retained.key()) ? previousIndex : 0);
    }
    performance.debug("Recipe projection visible: rows={}, elapsedMs={}", projected.size(), elapsed(started));
  }

  private long elapsed(final long started) {
    return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
  }

  private void updateGroups(final List<RecipeGroupingService.Group> projected) {
    int first = 0;
    final int common = Math.min(groups.size(), projected.size());
    while (first < common && groups.get(first) == projected.get(first)) first++;
    int oldEnd = groups.size(), newEnd = projected.size();
    while (oldEnd > first && newEnd > first && groups.get(oldEnd - 1) == projected.get(newEnd - 1)) {
      oldEnd--;
      newEnd--;
    }
    if (oldEnd - first == newEnd - first && oldEnd - first <= 16) {
      for (int index = first; index < oldEnd; index++)
        if (groups.get(index) != projected.get(index)) groups.set(index, projected.get(index));
    } else {
      groups.setAll(projected);
    }
  }

  private Optional<RecipeGroupingService.Group> findGroup(final RecipeDefinition recipe) {
    if (recipe == null) return Optional.empty();
    final var indexed = selectionGroups.get(recipe);
    if (indexed != null) return Optional.of(indexed);
    RecipeGroupingService.Group byId = null;
    boolean ambiguous = false;
    for (final var group : groups)
      for (final var candidate : group.recipes()) {
        if (!candidate.id().equals(recipe.id())) continue;
        if (candidate.source().equals(recipe.source())) return Optional.of(group);
        if (byId != null) ambiguous = true;
        byId = group;
      }
    return ambiguous ? Optional.empty() : Optional.ofNullable(byId);
  }

  private int findPage(final RecipeGroupingService.Group group, final RecipeDefinition recipe) {
    if (recipe == null) return -1;
    int byId = -1;
    boolean ambiguous = false;
    for (int index = 0; index < group.size(); index++) {
      final var candidate = group.recipes().get(index);
      if (!candidate.id().equals(recipe.id())) continue;
      if (candidate.source().equals(recipe.source())) return index;
      if (byId >= 0) ambiguous = true;
      byId = index;
    }
    return ambiguous ? -1 : byId;
  }

  private void showPage(final RecipeGroupingService.Group group, final int index) {
    pageIndex = group == null ? 0 : Math.clamp(index, 0, group.size() - 1);
    currentPage = group == null ? null : group.recipes().get(pageIndex);
    select(currentPage);
    updateButtons();
  }

  private void leaveFor(final RecipeDefinition recipe) {
    final Runnable show = () -> {
      closeStaticDraft();
      final var selected = table.getSelectionModel().getSelectedItem();
      final var group = selected != null && findPage(selected, recipe) >= 0 ? selected : findGroup(recipe).orElse(selected);
      restoringSelection = true;
      try {
        table.getSelectionModel().select(group);
      } finally {
        restoringSelection = false;
      }
      showPage(group, group == null ? 0 : findPage(group, recipe));
    };
    if (staticDraft == null) show.run();
    else staticDraft.leaveFor(show);
  }

  private Optional<HBox> pagination(final RecipeGroupingService.Group group) {
    if (group == null || group.size() < 2) return Optional.empty();
    final var previous = new Button("◀");
    final var next = new Button("▶");
    previous.setId("recipe-previous-page");
    next.setId("recipe-next-page");
    previous.setAccessibleText("Previous recipe");
    next.setAccessibleText("Next recipe");
    previous.setDisable(pageIndex == 0);
    next.setDisable(pageIndex == group.size() - 1);
    final int index = pageIndex;
    previous.setOnAction(event -> {
      if (index > 0) leaveFor(group.recipes().get(index - 1));
    });
    next.setOnAction(event -> {
      if (index + 1 < group.size()) leaveFor(group.recipes().get(index + 1));
    });
    final var status = new Label((pageIndex + 1) + " / " + group.size());
    status.setAccessibleText("Page " + (pageIndex + 1) + " of " + group.size());
    status.setId("recipe-page-status");
    status.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
    final var row = new HBox(8, previous, status, next);
    row.setAlignment(javafx.geometry.Pos.CENTER);
    if (group.size() > 10) {
      final var jump = new TextField();
      jump.setPromptText("Page #");
      jump.setPrefColumnCount(5);
      jump.setAccessibleText("Go to recipe page");
      jump.setOnAction(event -> {
        try {
          final int number = Integer.parseInt(jump.getText().strip());
          if (number >= 1 && number <= group.size()) leaveFor(group.recipes().get(number - 1));
        } catch (NumberFormatException ignored) {
          jump.selectAll();
        }
      });
      row.getChildren().add(jump);
    }
    return Optional.of(row);
  }

  private String value(final ComboBox<String> box) {
    return box.getSelectionModel().getSelectedIndex() <= 0 ? "" : box.getValue();
  }

  private RecipeFilterIndex.Selection displayedChoices;
  private String choiceLanguage;

  private String sourceHint(RecipeDefinition recipe) {
    return displayedChoices == null ? "" : displayedChoices.sourceHint(recipe);
  }

  private void applyChoices(RecipeFilterIndex.Selection options, String locale) {
    var old = displayedChoices;
    boolean languageChanged = !Objects.equals(choiceLanguage, locale);
    if (old == null || !old.mods().equals(options.mods()) || languageChanged) {
      var installed = editorDiscovery.installedMods();
      var labels = new LinkedHashMap<String, String>();
      options.mods().forEach((id, bucket) -> {
        String name = installed.label(id);
        if (name.equals(id) && runtime != null) name = runtime.modNames().getOrDefault(id, id);
        if (name.isBlank() || name.equalsIgnoreCase("UNKNOWN")) name = id;
        String hint = bucket.inferred() == 0 ? "" : locale.equals("ru_ru") ? " · по пространству имён" : " · by namespace";
        labels.put(id, name + " (" + bucket.count() + (bucket.count() == 0 ? " recipes" : "") + ")" + hint);
      });
      filterChoices(mod, "All", labels, id -> options.mods().containsKey(id) && options.mods().get(id).count() == 0);
    }
    if (old == null || old.bucket() != options.bucket() || languageChanged) {
      var labels = new LinkedHashMap<String, String>();
      options.bucket().types().forEach((id, count) -> labels.put(id, displayNames.categoryName(id, locale) + " (" + count + ")"));
      filterChoices(type, "All types", labels, id -> false);
    }
    mod.setValue(options.mod().isEmpty() ? "All" : options.mod());
    type.setValue(options.type().isEmpty() ? "All types" : options.type());
    displayedChoices = options;
    choiceLanguage = locale;
  }

  private static void filterChoices(ComboBox<String> box, String all, Map<String, String> labels,
                                    java.util.function.Predicate<String> emptyMod) {
    var ids = new ArrayList<String>();
    ids.add(all);
    ids.addAll(labels.keySet());
    if (!ids.equals(box.getItems())) box.getItems().setAll(ids);
    var measure = new javafx.scene.text.Text();
    double width = 180;
    for (String label : labels.values()) {
      measure.setText(label);
      width = Math.max(width, measure.getLayoutBounds().getWidth() + 64);
    }
    box.setPrefWidth(Math.min(width, 410));
    box.setCellFactory(list -> filterCell(labels, emptyMod));
    box.setButtonCell(filterCell(labels, emptyMod));
  }

  private static ListCell<String> filterCell(Map<String, String> labels, java.util.function.Predicate<String> emptyMod) {
    return new ListCell<>() {
      @Override
      protected void updateItem(String id, boolean empty) {
        super.updateItem(id, empty);
        boolean present = !empty && id != null;
        String label = present ? labels.getOrDefault(id, id) : null;
        setText(label);
        setOpacity(present && emptyMod.test(id) ? 0.55 : 1);
        setTooltip(present && labels.containsKey(id) ? new Tooltip(label + "\n" + id) : null);
      }
    };
  }

  private void refresh(final ResourceLocation id) {
    if (closed) return;
    changedRows.add(id);
    displayCache.keySet().removeIf(recipe -> recipe.id().equals(id));
    filter();
    table.refresh();
    updateTracking();
  }

  public void updateTracking() {
    final var values = editor.snapshot().changes().values();
    final var counts = new EnumMap<RecipeChangeType, Integer>(RecipeChangeType.class);
    values.forEach(change -> counts.merge(change.type(), 1, Integer::sum));
    statusSummary.set(String.format(Locale.getDefault(), "%,d / %,d recipes · %d modified · %d created · %d deleted · %d conflicts · %s%s",
        filteredRecipes, editor.effective().recipes().size(), counts.getOrDefault(RecipeChangeType.UPDATE, 0),
        counts.getOrDefault(RecipeChangeType.CREATE, 0), counts.getOrDefault(RecipeChangeType.DELETE, 0), editor.conflicts().size(),
        editor.dirty() || projectFile == null || projectSlotRoles != null && projectSlotRoles.dirty() || inferredCapabilities.dirty()
            ? "Project unsaved" : "Project saved", runtime == null ? "" : " · Offline ready"));
    if (historyButtons.size() == 2) {
      availability(historyButtons.get(0), editor.canUndo(), "No project change to undo");
      availability(historyButtons.get(1), editor.canRedo(), "No project change to redo");
    }
    updateButtons();
  }

  javafx.beans.property.ReadOnlyStringProperty statusSummaryProperty() {
    return statusSummary.getReadOnlyProperty();
  }

  javafx.beans.property.ReadOnlyStringProperty statusDetailsProperty() {
    return statusDetails.getReadOnlyProperty();
  }

  private List<javafx.scene.Node> actions(final MenuButton more) {
    final var create = new Button("+ Create");
    availability(create, authoringSupported, "No verified authoring adapter for this Minecraft release");
    create.setOnAction(e -> create());
    editButton.setOnAction(e -> selected().ifPresent(this::edit));
    duplicateButton.setOnAction(e -> selected().ifPresent(this::duplicate));
    deleteButton.setOnAction(e -> selected().ifPresent(this::delete));
    resetButton.setOnAction(e -> selected().ifPresent(this::reset));
    table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> updateButtons());
    final var undo = historyButton("↶", "Undo");
    undo.setOnAction(e -> perform(() -> editor.undo()));
    final var redo = historyButton("↷", "Redo");
    redo.setOnAction(e -> perform(() -> editor.redo()));
    historyButtons.addAll(List.of(undo, redo));
    addEventFilter(KeyEvent.KEY_PRESSED, event -> {
      if (event.getTarget() instanceof TextInputControl || !event.isControlDown()) return;
      if (event.getCode() == KeyCode.Z) {
        perform(event.isShiftDown() ? () -> editor.redo() : () -> editor.undo());
        event.consume();
      } else if (event.getCode() == KeyCode.Y) {
        perform(() -> editor.redo());
        event.consume();
      }
    });
    final var conflicts = new Button("Source conflicts");
    conflicts.setOnAction(e -> {
      final var ids = editor.conflicts().stream().map(SourceConflict::recipeId).toList();
      if (ids.isEmpty()) {
        new UiTheme().apply(new Alert(Alert.AlertType.INFORMATION, "No blocked source changes", ButtonType.OK)).showAndWait();
        return;
      }
      final var choice = new ChoiceDialog<ResourceLocation>(ids.getFirst(), ids);
      choice.setTitle("Blocked source changes");
      choice.setHeaderText("Review a saved change whose original source changed/disappeared");
      choice.showAndWait().ifPresent(this::reviewConflict);
    });
    final var validateSlots = new MenuItem("Validate all dynamic slots");
    validateSlots.setOnAction(event -> validateAllDynamicSlots(validateSlots));
    more.getItems().setAll(actionItem(editButton), actionItem(resetButton), actionItem(conflicts), validateSlots);
    return List.of(create, duplicateButton, deleteButton, undo, redo);
  }

  private void validateAllDynamicSlots(final MenuItem action) {
    if (runtime == null || !dynamicValidationAvailable.getAsBoolean() || inferredModsHash.isBlank()) {
      new UiTheme().apply(new Alert(Alert.AlertType.INFORMATION,
          "Connect Minecraft and collect a matching runtime snapshot before validating slots.", ButtonType.OK)).showAndWait();
      return;
    }
    final var recipes = editor.effective().recipes().stream().filter(this::canEdit).filter(this::dynamicRecipe).toList();
    final var observedSerializers = new java.util.TreeSet<String>();
    runtime.evidence().values().forEach(entry -> observedSerializers.add(entry.runtime().serializer()));
    final var dynamicSerializers = new java.util.HashSet<String>();
    recipes.forEach(recipe -> dynamicSerializers.add(recipe.type().displayId()));
    final var roles = runtime.viewerRoles();
    final var discovery = editorDiscovery;
    final var checks = inferredCapabilities;
    final var fingerprint = inferredModsHash;
    final var validate = dynamicValidation;
    final var connected = dynamicValidationAvailable;
    final var confirmed = projectSlotRoles == null ? List.<dev.recipeeditor.recipeengine.editor.StoredSlotRole>of() : projectSlotRoles.values();
    final var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
    final var cancelButton = new ButtonType("Cancel validation", ButtonBar.ButtonData.CANCEL_CLOSE);
    final var progress = new ProgressBar();
    progress.setMaxWidth(Double.MAX_VALUE);
    final var status = new Label("Finding dynamic slots…");
    final var working = new UiTheme().apply(new Alert(Alert.AlertType.NONE, "", cancelButton));
    working.initOwner(getScene().getWindow());
    working.setTitle("Validating dynamic slots");
    working.getDialogPane().setContent(new VBox(8, status, progress));
    final var cancelControl = working.getDialogPane().lookupButton(cancelButton);
    final Runnable requestCancellation = () -> {
      cancelled.set(true);
      cancelControl.setDisable(true);
      status.setText("Cancelling after the current slot…");
    };
    cancelControl.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
      event.consume();
      requestCancellation.run();
    });
    working.setOnCloseRequest(event -> {
      event.consume();
      requestCancellation.run();
    });
    action.setDisable(true);
    working.show();
    tasks.submit(() -> {
      final var candidates = new ArrayList<SlotValidationBatch.Candidate>();
      final var inference = new InferredRecipeSlots();
      final var decisions = confirmed.stream().collect(java.util.stream.Collectors.toMap(
          dev.recipeeditor.recipeengine.editor.StoredSlotRole::key, role -> role));
      for (final var recipe : recipes) {
        if (cancelled.get()) break;
        dev.recipeeditor.core.io.SafeFiles.checkCancelled();
        final var raw = com.google.gson.JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
        for (final var inferred : inference.find(raw, roles, recipe.id().toString())) {
          var slot = inferred;
          if (!slot.editable() && !slot.referenceKey().isEmpty() && !decisions.isEmpty()) {
            final var role = decisions.get(ProjectSlotRoles.key(recipe.type().displayId(), slot, raw));
            if (role != null) slot = slot.withUserRole(role.role());
          }
          if (slot.editable())
            candidates.add(new SlotValidationBatch.Candidate(recipe, slot));
        }
      }
      final int total = candidates.size();
      final var report = new SlotValidationBatch().run(candidates, fingerprint, discovery, checks, connected, validate, cancelled::get, completed -> {
        if (completed == 1 || completed % 25 == 0 || completed == total) Platform.runLater(() -> {
          if (!working.isShowing() || cancelled.get()) return;
          status.setText("Checked " + completed + " of " + total + " slots");
          progress.setProgress((double) completed / total);
        });
      });
      final var projected = new java.util.HashSet<String>();
      candidates.forEach(candidate -> projected.add(candidate.recipe().type().displayId()));
      final var coverage = new ArrayList<>(report.coverage());
      observedSerializers.removeAll(projected);
      observedSerializers.forEach(serializer -> coverage.add(serializer + " · 0 probes · "
          + (cancelled.get() ? "stopped before completion" : dynamicSerializers.contains(serializer)
              ? "no editable visual slot" : "no editable dynamic route in this project")));
      return new SlotValidationBatch.Result(report.slots(), report.available(), report.accepted(), report.rejected(),
          report.noResponse(), report.notRun(), report.reasons(), List.copyOf(coverage));
    }, result -> {
      working.setOnCloseRequest(null);
      working.close();
      action.setDisable(false);
      if (closed) return;
      final var detail = new TextArea((cancelled.get() ? "Cancelled. Completed results are retained.\n\n" : "")
          + "Candidate slots: " + result.slots() + "\nAvailable slots: " + result.available()
          + "\nAccepted new probes: " + result.accepted() + "\nRejected new probes: " + result.rejected()
          + "\nSlots without an exact response: " + result.noResponse() + "\nSlots not run: " + result.notRun()
          + "\n\n" + result.reasons().entrySet().stream().map(entry -> entry.getValue() + " · " + entry.getKey())
              .collect(java.util.stream.Collectors.joining("\n")) + "\n\nSerializer/action coverage\n"
          + String.join("\n", result.coverage()) + "\n\nSave Project to retain the slot-check cache.");
      detail.setEditable(false);
      detail.setWrapText(true);
      final var dialog = new Alert(Alert.AlertType.INFORMATION);
      dialog.setTitle("Dynamic slot validation");
      dialog.getDialogPane().setContent(detail);
      new UiTheme().apply(dialog).showAndWait();
    }, failure -> {
      working.setOnCloseRequest(null);
      working.close();
      action.setDisable(false);
      if (!closed) error(failure);
    });
  }

  private Button historyButton(final String icon, final String name) {
    final var button = new Button(icon);
    button.setAccessibleText(name);
    return button;
  }

  private MenuItem actionItem(final Button source) {
    final var action = new MenuItem(source.getText());
    action.disableProperty().bind(source.disableProperty());
    action.setOnAction(event -> source.fire());
    return action;
  }

  private void updateButtons() {
    final var recipe = currentPage;
    final boolean edit = recipe != null && canEdit(recipe);
    final String reason = recipe == null ? "Select a recipe" : "No verified editable base, or this change is blocked, deleted or linked";
    availability(editButton, edit, reason);
    availability(duplicateButton, recipe != null && canDuplicate(recipe), "Select a recipe with a verified copy adapter");
    availability(deleteButton, recipe != null && canDelete(recipe), recipe == null ? "Select a recipe" : "No verified removal strategy for this instance");
    availability(resetButton, recipe != null && editor.canReset(recipe.id()), "No independent change to reset");
  }

  private void availability(final Button button, final boolean enabled, final String reason) {
    button.setDisable(!enabled);
    final String description = button.getAccessibleText();
    button.setTooltip(enabled ? (description == null ? null : new Tooltip(description)) : new Tooltip(reason));
    button.setAccessibleHelp(enabled ? null : reason);
  }

  private Optional<RecipeDefinition> selected() {
    return Optional.ofNullable(currentPage);
  }

  private void perform(final Runnable work) {
    if (runtimePreparing || !allowLeaveDraft()) return;
    closeStaticDraft();
    tasks.submit(() -> {
      work.run();
      return true;
    }, done -> updateTracking(), this::error);
  }

  private void error(final Throwable error) {
    logger.warn("Recipe operation failed", error);
    if (!closed) new UiTheme().apply(new Alert(Alert.AlertType.ERROR, error.getMessage(), ButtonType.OK)).showAndWait();
  }

  private Optional<ResourceLocation> newId(final String title) {
    final var dialog = new TextInputDialog();
    dialog.initOwner(getScene().getWindow());
    new UiTheme().apply(dialog.getDialogPane());
    dialog.setTitle(title);
    dialog.setHeaderText("Unique Recipe ID: namespace:path");
    final var error = new Label();
    final var content = (javafx.scene.layout.GridPane) dialog.getDialogPane().getContent();
    content.add(error, 0, 2, 2, 1);
    dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
      try {
        validateNewId(dialog.getEditor().getText());
      } catch (RuntimeException invalid) {
        error.setText(invalid.getMessage());
        event.consume();
      }
    });
    return dialog.showAndWait().map(this::validateNewId);
  }

  private ResourceLocation validateNewId(final String value) {
    final var id = ResourceLocation.parse(value.strip());
    if (!value.strip().contains(":")) throw new IllegalArgumentException("Use an explicit namespace:path.");
    if (java.util.Arrays.stream(id.path().split("/", -1)).anyMatch(part -> part.isBlank() || part.equals(".") || part.equals("..")))
      throw new IllegalArgumentException("Recipe ID contains an invalid path segment.");
    if (runtimeIds.contains(id) || editor.hasConflict(id) || !editor.originals().findById(id).isEmpty() || !editor.effective().findById(id).isEmpty())
      throw new IllegalArgumentException("Recipe ID already exists.");
    return id;
  }

  private record CreationType(String id, String source, String template, String reason) {
    boolean supported() { return !template.isBlank(); }
  }

  private void create() {
    create("");
  }

  private void create(final String initialType) {
    if (!authoringSupported) return;
    final var source = new ComboBox<String>();
    source.getItems().add("All sources");
    source.getSelectionModel().selectFirst();
    final var search = new TextField();
    search.setPromptText("Search recipe type, namespace or ID");
    final var entries = FXCollections.<CreationType>observableArrayList();
    final var rows = new javafx.collections.transformation.FilteredList<>(entries);
    final var types = new ListView<>(rows);
    types.setId("recipe-creation-types");
    types.setAccessibleText("Discovered recipe types");
    types.setPrefHeight(340);
    types.setCellFactory(list -> new ListCell<>() {
      @Override protected void updateItem(final CreationType row, final boolean empty) {
        super.updateItem(row, empty);
        setText(empty || row == null ? null : displayNames.categoryName(row.id(), language.getValue())
            + (row.supported() ? "" : " · unavailable"));
        setTooltip(empty || row == null ? null : new Tooltip(row.id() + "\n" + row.reason()));
      }
    });
    final var id = new TextField();
    id.setPromptText("namespace:path");
    final var detail = new Label("Select a recipe type");
    detail.setWrapText(true);
    final var templates = new ComboBox<String>();
    templates.setId("astral-template");
    templates.setMaxWidth(Double.MAX_VALUE);
    templates.setVisible(false);
    templates.managedProperty().bind(templates.visibleProperty());
    final var examples = new TreeMap<String,String>();
    final var confirmTemplate = new CheckBox("Use the existing recipe with all its fields and conditions");
    confirmTemplate.setVisible(false);
    confirmTemplate.managedProperty().bind(confirmTemplate.visibleProperty());
    final var error = new Label();
    error.getStyleClass().add("validation-error");
    final var dialog = new Dialog<CreationType>();
    dialog.initOwner(getScene().getWindow());
    new UiTheme().apply(dialog.getDialogPane());
    dialog.setTitle("Create Recipe");
    final var create = new ButtonType("Create", ButtonBar.ButtonData.OK_DONE);
    dialog.getDialogPane().getButtonTypes().addAll(create, ButtonType.CANCEL);
    final var action = dialog.getDialogPane().lookupButton(create);
    action.setDisable(true);
    final Runnable validate = () -> {
      final var type = types.getSelectionModel().getSelectedItem();
      detail.setText(type == null ? "Select a recipe type" : type.id() + "\n" + type.reason());
      final boolean copy = type != null && type.reason().startsWith("Template:");
      confirmTemplate.setVisible(copy);
      if (templates.isVisible() && type != null)
        detail.setText(type.id() + "\nChoose a recipe to copy. Offline drafts need validation before export.");
      String failure = "";
      if (!id.getText().isBlank()) try {
        final var location = validateNewId(id.getText());
        if (type != null && (type.id().startsWith("gtceu:") || isGt8Machine(type.id())) && (location.namespace().equals("minecraft")
            || !location.path().startsWith(ResourceLocation.parse(type.id()).path() + "/")))
          throw new IllegalArgumentException("Use a non-Minecraft namespace and a path starting with "
              + ResourceLocation.parse(type.id()).path() + "/.");
      } catch (IllegalArgumentException invalid) {
        failure = invalid.getMessage();
      }
      error.setText(failure);
      action.setDisable(type == null || !type.supported() || id.getText().isBlank() || !failure.isEmpty()
          || copy && !confirmTemplate.isSelected());
    };
    types.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
      templates.setVisible(false);
      examples.clear();
      if (b != null && b.supported() && runtime != null && AstralRecipeView.supports(b.id())) {
        for (var base : runtime.visible().findRecipesByType(ResourceLocation.parse(b.id())))
          if (new DynamicRecipeSource().isBase(base.source(), b.id()))
            examples.put(base.id().toString(), base.rawJson());
        templates.getItems().setAll(examples.keySet());
        templates.setVisible(!examples.isEmpty());
        templates.getSelectionModel().selectFirst();
      }
      confirmTemplate.setSelected(false);
      validate.run();
    });
    id.textProperty().addListener((o, a, b) -> validate.run());
    templates.valueProperty().addListener((o, a, b) -> confirmTemplate.setSelected(false));
    confirmTemplate.selectedProperty().addListener((o, a, b) -> validate.run());
    final Runnable filter = () -> {
      final String query = search.getText().strip().toLowerCase(Locale.ROOT);
      rows.setPredicate(type -> (source.getSelectionModel().getSelectedIndex() <= 0 || type.source().equals(source.getValue()))
          && (type.id() + " " + displayNames.categoryName(type.id(), language.getValue())).toLowerCase(Locale.ROOT).contains(query));
    };
    search.textProperty().addListener((o, a, b) -> filter.run());
    source.valueProperty().addListener((o, a, b) -> filter.run());
    search.setText(initialType);
    final var content = new VBox(8, new HBox(8, search, source), types, detail, templates, confirmTemplate, id, error);
    content.setPrefWidth(580);
    dialog.getDialogPane().setContent(content);
    final var candidates = editor.effective().recipes();
    final var originals = editor.originals().recipes();
    final var nativeBases = editor.authoringBases().recipes();
    final var evidence = registeredTypes;
    final var dynamic = dynamicTemplates;
    tasks.submit(() -> creationTypes(candidates, originals, nativeBases, evidence, dynamic), options -> {
      if (closed || !dialog.isShowing()) return;
      entries.setAll(options);
      options.stream().map(CreationType::source).distinct().sorted().forEach(source.getItems()::add);
      rows.stream().filter(option -> option.id().equals(initialType)).findFirst().ifPresent(types.getSelectionModel()::select);
    }, this::error);
    dialog.setResultConverter(button -> button == create ? types.getSelectionModel().getSelectedItem() : null);
    dialog.showAndWait().ifPresent(type -> openNewRecipe(validateNewId(id.getText()),
        templates.isVisible() && templates.getValue() != null ? examples.get(templates.getValue()) : type.template()));
  }

  private List<CreationType> creationTypes(final List<RecipeDefinition> recipes, final List<RecipeDefinition> staticRecipes,
      final List<RecipeDefinition> nativeBases,
      final List<dev.recipeeditor.companionclient.RecipeTypeRegistry.Descriptor> evidence,
      final Map<String, DynamicRecipeSchemas.Example> dynamic) {
    final var result = new TreeMap<String, CreationType>();
    final var forms = new RecipeFormService(new dev.recipeeditor.integrations.MinecraftCompatibilityRegistry()
        .find(integration.minecraftVersion()).orElseThrow().vanillaSchema());
    forms.types().forEach(id -> result.put(id, new CreationType(id, "minecraft", forms.template(id), "Verified Minecraft serializer template")));
    for (final var type : evidence) {
      if (!RecipeTypeDefinition.isRecipe(type.type())) continue;
      final var source = type.sourceMod().equals("UNKNOWN") ? "Unknown source" : type.sourceMod();
      result.putIfAbsent(type.type(), new CreationType(type.type(), source, "", type.reason()));
      for (final String id : type.serializers()) if (!id.equals("UNKNOWN") && RecipeTypeDefinition.isRecipe(id))
        result.putIfAbsent(id, new CreationType(id, source, "", "Registered or observed serializer without a verified creation template."));
    }
    final var declared = dev.recipeeditor.integrations.ModdedRecipeSchema.available(integration);
    declared.forEach(schema -> schema.emptyDraft().ifPresent(template ->
        result.put(schema.type(), new CreationType(schema.type(), schema.modId(), template, "Verified serializer template"))));
    for (final var recipe : java.util.stream.Stream.concat(recipes.stream(), staticRecipes.stream()).toList()) {
      final String id = recipe.type().displayId();
      if (recipe.type().location().isEmpty() || !RecipeTypeDefinition.isRecipe(id)) continue;
      final String source = recipe.source().sourceModIds().size() == 1 ? recipe.source().sourceModIds().getFirst() : "Unknown source";
      final var previous = result.get(id);
      if (previous != null && previous.supported()) continue;
      final boolean template = declared.stream().anyMatch(schema -> schema.type().equals(id))
          && recipe.source().type() != SourceType.RUNTIME
          && dev.recipeeditor.integrations.ModdedRecipeSchema.find(id, recipe.rawJson()).isPresent();
      if (template) result.put(id, new CreationType(id, source, recipe.rawJson(), "Template: " + recipe.id()
          + ". Review inputs, outputs and all copied conditions before saving."));
      else result.putIfAbsent(id, new CreationType(id, source, "", "No verified template for this recipe type."));
    }
    dynamic.forEach((serializer, example) -> result.compute(serializer, (id, current) ->
        current != null && current.supported() ? current : new CreationType(id, AstralRecipeView.supports(id) ? "Astral Sorcery" : "Runtime", example.json(),
            "Template: " + example.recipeId() + ". " + example.evidence()
                + " Review copied fields. Save requires validation in the synchronized game.")));
    if (integration.minecraftVersion().equals("1.21.1")
        && dynamic.containsKey(dev.recipeeditor.integrations.MachineRecipeAdapter.CREATE_MIXING)) {
      final String mixing = dev.recipeeditor.integrations.MachineRecipeAdapter.CREATE_MIXING;
      result.put(mixing, new CreationType(mixing, "Create", "{\"type\":\"create:mixing\",\"ingredients\":[],\"results\":[]}",
          "Add inputs and outputs in the visual editor."));
    }
    addNativeGregTechTemplates(result, nativeBases);
    final var gt8 = new dev.recipeeditor.integrations.gregtech.GregTech8Profile();
    if (gt8.matches(integration)) machines.stream().filter(this::supportsGt8Machine).forEach(machine -> {
      final String type = machine.id().toString();
      result.put(type, new CreationType(type, machine.sourceMod(), gt8.emptyDraft(type,
          machine.limits().getOrDefault("inputs.eu", 0) > 0, machine.limits().getOrDefault("outputs.eu", 0) > 0),
          "GregTech 8 machine draft with captured slot limits"));
    });
    if ("7.1.4".equals(integration.mods().get("gtceu"))
        && new dev.recipeeditor.integrations.gregtech.GregTechIntegration().capabilities(integration).enabled("Visual Editing")
        && "2001.6.4-build.120".equals(integration.mods().get("kubejs"))) {
      final var exporter = new dev.recipeeditor.integrations.gregtech.GregTechRecipeExporter();
      machines.stream().filter(machine -> !machine.limits().isEmpty() && exporter.supportsMachine(machine.id().toString()))
          .map(machine -> machine.id().toString()).forEach(id -> result.put(id, new CreationType(id, "gtceu",
              "{\"type\":\"" + id + "\",\"duration\":1,\"inputs\":{},\"outputs\":{}}", "Verified GregTech machine draft")));
    }
    return List.copyOf(result.values());
  }

  private void addNativeGregTechTemplates(final Map<String, CreationType> types, final List<RecipeDefinition> bases) {
    final var pack = creationPack;
    if (pack == null || !"7.5.3".equals(integration.mods().get("gtceu"))
        || !"2001.6.5-build.26".equals(integration.mods().get("kubejs"))) return;
    final var observed = new HashMap<String, dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine>();
    final var schemas = new HashMap<String, String>();
    machines.forEach(machine -> {
      final String id = machine.id().toString();
      if ("7.5.3".equals(machine.observedVersion()) && !machine.limits().isEmpty()) observed.put(id, machine);
      if (machine.metadata().containsKey("gt.schemaStatus"))
        schemas.put(id, machine.metadata().get("gt.schemaStatus"));
    });
    final var profile = new dev.recipeeditor.exporters.ExportProfile("phase43qa", "Creation capability check",
        pack.gameDirectory(), dev.recipeeditor.exporters.ExportFormat.KUBEJS_JAVASCRIPT,
        dev.recipeeditor.exporters.OverwritePolicy.REFUSE, true, pack.minecraftVersion().value(), pack.loader().type().name());
    final var context = new dev.recipeeditor.exporters.ExportContext(pack, editor.originals(), new RecipeChangeSet(), projectFile,
        profile, List.of(), Set.of(), false, schemas);
    final var exporter = new dev.recipeeditor.exporters.Gtceu714Adapter();
    final var attempts = new HashMap<String, Integer>();
    for (final var base : bases) {
      final String type = base.type().displayId();
      final var machine = observed.get(type);
      if (!type.startsWith("gtceu:") || machine == null || base.status() == RecipeParseStatus.INVALID
          || types.get(type) != null && types.get(type).supported()
          || attempts.merge(type, 1, Integer::sum) > 12) continue;
      final var raw = new dev.recipeeditor.integrations.gregtech.GregTechRecipeMapper().object(base.rawJson());
      if (!new GregTechMachineSlots().violations(machine, raw).isEmpty()) continue;
      final var id = new ResourceLocation("mre_template", machine.id().path() + "/draft");
      final var draft = new RecipeDefinition(id, base.type(), base.inputs(), base.outputs(), base.layout(),
          base.properties(), base.source(), base.rawJson(), base.status(), base.diagnostics());
      final var change = new RecipeChange(id, RecipeChangeType.CREATE, List.of(), List.of(draft), java.time.Instant.EPOCH, Map.of());
      final var capability = exporter.check(change, context);
      if (capability.supported()) types.put(type, new CreationType(type, machine.sourceMod(), base.rawJson(),
          "Template: " + base.id() + ". Existing machine recipe verified for native KubeJS generation."));
    }
  }

  void createFromRuntime(final String serializer) {
    create(serializer);
  }

  private void openNewRecipe(final ResourceLocation id, final String template) {
    final String type = new RecipeFormService().type(template);
    showDraft(new RecipeEditSession(id, draftSource(id, type, "Unsaved project overlay (logical path)"), template), true, null);
  }

  private boolean supportsGt8Machine(final dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine machine) {
    return machine.confirmed() && dev.recipeeditor.integrations.gregtech.GregTech8Profile.VERSION.equals(machine.observedVersion())
        && !machine.limits().isEmpty();
  }

  private boolean isGt8Machine(final String type) {
    return new dev.recipeeditor.integrations.gregtech.GregTech8Profile().matches(integration)
        && machines.stream().anyMatch(machine -> machine.id().toString().equals(type) && supportsGt8Machine(machine));
  }

  private RecipeSource draftSource(final ResourceLocation id, final String type, final String description) {
    if (creationPack != null && dynamicTemplates.containsKey(type)
        && !new RecipeFormService().types().contains(type)) return new DynamicRecipeSource().draft(creationPack, id);
    if (isGt8Machine(type)) return new dev.recipeeditor.integrations.gregtech.GregTech8Profile().draftSource(id.toString(), type);
    return new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), java.nio.file.Path.of("unsaved-project.json"),
        "changes/" + id, description);
  }

  private boolean readOnlyModRecipe(final RecipeDefinition recipe) {
    if (!authoringSupported) return true;
    if (dynamicRecipe(recipe)) return creationPack == null;
    if (recipe.status() == RecipeParseStatus.UNSUPPORTED && !recipe.type().displayId().startsWith("gtceu:"))
      return true;
    if (recipe.type().displayId().startsWith("gtceu:") &&
        !new dev.recipeeditor.integrations.gregtech.GregTechIntegration().capabilities(integration).enabled("Visual Editing"))
      return true;
    if (dev.recipeeditor.integrations.ModdedRecipeSchema.declared(recipe.type().displayId()))
      return dev.recipeeditor.integrations.ModdedRecipeSchema.editable(recipe, integration).isEmpty();
    return recipe.type().location().flatMap(moddedAdapters::find).map(adapter -> !adapter.capabilities(recipe).supports(dev.recipeeditor.integrations.api.RecipeTypeCapabilities.Feature.CAN_EDIT)).orElse(false);
  }

  private String missingRequiredMod(final RecipeDefinition recipe) {
    if (runtime == null) return "";
    final var entry = runtime.evidence().get(recipe.id());
    final var source = entry != null && entry.staticDefinitions().size() == 1 ? entry.staticDefinitions().getFirst() : recipe;
    return RecipeSourceComparison.missingMod(source.rawJson(), runtime.modNames().keySet());
  }

  private boolean canEdit(final RecipeDefinition recipe) {
    return !runtimePreparing && editor.canChange(recipe.id()) && !readOnlyModRecipe(recipe) && missingRequiredMod(recipe).isEmpty();
  }

  String editorUnavailableReason(final RecipeDefinition recipe) {
    if (canEdit(recipe)) return "";
    if (runtimePreparing) return "Waiting for the runtime catalog.";
    if (!authoringSupported) return "The selected Minecraft version has no authoring support.";
    final var missing = missingRequiredMod(recipe);
    if (!missing.isEmpty()) return "Disabled by condition: mod " + missing + " is not installed.";
    if (editor.hasConflict(recipe.id())) return "Resolve the source conflict before editing.";
    if (runtime != null) {
      final var observed = runtime.evidence().get(recipe.id());
      if (observed != null) {
        final var state = observed.runtime().properties();
        if (state.has("runtimeVariants")) return "Several runtime variants share this ID.";
        if (!state.has("codecPayload") && editor.authoringBases().findById(recipe.id()).isEmpty())
          return "The snapshot has no serializer JSON for a verified editing base.";
        if (runtime.incompatible().contains(recipe.id())) {
          if (observed.staticDefinitions().size() > 1) {
            final var differences = observed.staticDefinitions().stream().map(base -> {
              final var diff = RecipeSourceComparison.difference(base.rawJson(), state.get("codecPayload"));
              return base.source().archivePath().getFileName() + " — " + (diff.isEmpty() ? "matches" : diff);
            }).collect(java.util.stream.Collectors.joining("\n"));
            return "Several source files define this ID. The winning file is unknown.\n" + differences;
          }
          if (observed.staticDefinitions().size() == 1) {
            final var diff = RecipeSourceComparison.difference(observed.staticDefinitions().getFirst().rawJson(), state.get("codecPayload"));
            if (!diff.isEmpty()) return "Editing blocked. The game recipe differs from the source. " + diff;
          }
          return "The active recipe could not be matched to a verified source.";
        }
        if (!observed.runtime().diagnostics().isEmpty() && editor.authoringBases().findById(recipe.id()).isEmpty())
          return "The game reported serializer errors. Open Diagnostics for the details.";
        if (observed.runtime().serializer().startsWith("gtceu:") && editor.authoringBases().findById(recipe.id()).isEmpty())
          return "This GregTech serializer needs a verified adapter. Its runtime JSON is available for inspection.";
      }
    }
    if (readOnlyModRecipe(recipe)) return "No verified authoring adapter for this recipe in the current build.";
    return "No verified original or dynamic editing base for this recipe.";
  }

  private BadgeData editingStatus(final RecipeDefinition recipe) {
    final boolean canOpen = canEdit(recipe);
    final boolean dynamic = dynamicRecipe(recipe);
    if (canOpen && !dynamic)
      return new BadgeData("SPECIALIZED_EDITOR", "This recipe opens in its dedicated editor.");
    if (recipe.status() == RecipeParseStatus.INVALID)
      return new BadgeData("NO_EDITOR", "The recipe JSON is invalid. See Diagnostics.");
    final var observed = observation(recipe);
    final var parsed = dynamic ? com.google.gson.JsonParser.parseString(recipe.rawJson())
        : observed == null ? null : observed.runtime().property("codecPayload");
    if (parsed instanceof com.google.gson.JsonObject root) {
      if (!DynamicRecipeEditor.hasEditableFields(root))
        return new BadgeData("NOTHING_TO_EDIT", "The serializer exposes no editable fields for this recipe.");
      if (canOpen && dynamic) {
        final var roles = runtime == null ? RecipeViewerRoles.EMPTY : runtime.viewerRoles();
        final var slots = ImplicitFluidSlots.project(root, runtimeType(recipe.id()), editorDiscovery.registry(),
            new InferredRecipeSlots().find(root, roles, recipe.id().toString()));
        if (slots.isEmpty() && !AstralRecipeView.supports(recipe.type().displayId()))
          return new BadgeData("FIELDS_ONLY", "This recipe opens in a structured editor. No visual slot shape was identified.");
        if (AstralRecipeView.supports(recipe.type().displayId()) || slots.stream().anyMatch(slot -> slot.pickable() || slot.structuredEditable()))
          return new BadgeData("DYNAMIC_EDITABLE", "Select a visual slot to edit. Offline edits need serializer validation before export.");
        return new BadgeData("DYNAMIC_READ_ONLY", "Structured fields are available. See each slot for its restriction.");
      }
    }
    return new BadgeData("NO_EDITOR", editorUnavailableReason(recipe));
  }

  private boolean canDuplicate(final RecipeDefinition recipe) {
    if (runtimePreparing || readOnlyModRecipe(recipe) || !missingRequiredMod(recipe).isEmpty() || editor.hasConflict(recipe.id()) || editor.status(recipe.id()) == RecipeModificationStatus.DELETED
        || recipe.status() == RecipeParseStatus.INVALID) return false;
    return recipe.source().type() != SourceType.RUNTIME || new RuntimeRecipeBase().matches(recipe.source());
  }

  private boolean canDelete(final RecipeDefinition recipe) {
    if (!authoringSupported || runtimePreparing || !editor.canChange(recipe.id())) return false;
    final boolean runtimeBase = editor.authoringBases().findById(recipe.id()).stream().anyMatch(base -> base.source().type() == SourceType.RUNTIME);
    if (!runtimeBase) return !readOnlyModRecipe(recipe);
    final String kubejs = integration.mods().getOrDefault("kubejs", "");
    return !dynamicRecipe(recipe) && Set.of("2001.6.4-build.120", "2001.6.5-build.26").contains(kubejs);
  }

  private void edit(final RecipeDefinition recipe) {
    edit(recipe, draft -> {
    });
  }

  private void edit(final RecipeDefinition recipe, final java.util.function.Consumer<RecipeEditorSidebar> action) {
    if (!canEdit(recipe)) return;
    final var active = editor.effective().findById(recipe.id());
    final var editable = active.stream().filter(definition -> definition.equals(recipe)).findFirst().orElse(active.getFirst());
    if (editor.hasConflict(recipe.id())) {
      reviewConflict(recipe.id());
      return;
    }
    if (editor.status(recipe.id()) == RecipeModificationStatus.DELETED) {
      error(new IllegalStateException("Recipe is deleted. Reset Changes restores it."));
      return;
    }
    final var bases = editor.authoringBases().findById(recipe.id());
    if (bases.size() > 1 && new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION, "This ID has " + bases.size() + " original sources. Saving creates one project override for all candidates; the runtime winner is unknown. Continue?", ButtonType.YES, ButtonType.NO)).showAndWait().orElse(ButtonType.NO) != ButtonType.YES)
      return;
    final String baseline = bases.isEmpty() ? editable.rawJson() : bases.stream().filter(base -> base.source().equals(editable.source())).findFirst().orElse(bases.getFirst()).rawJson();
    final var source = dynamicRecipe(editable) && creationPack != null
        ? new DynamicRecipeSource().draft(creationPack, recipe.id())
        : draftSource(recipe.id(), recipe.type().displayId(), "Unsaved project overlay (logical path)");
    showDraft(new RecipeEditSession(recipe.id(), source, editable.rawJson(), baseline), false, canDelete(recipe) ? () -> delete(recipe) : null, action);
  }

  private void duplicate(final RecipeDefinition recipe) {
    if (!canDuplicate(recipe)) return;
    newId("Duplicate Recipe").ifPresent(id -> {
      final var source = dynamicRecipe(recipe) && creationPack != null
          ? new DynamicRecipeSource().draft(creationPack, id)
          : draftSource(id, recipe.type().displayId(), "Project copy of " + recipe.id());
      showDraft(new RecipeEditSession(id, source, recipe.rawJson()), true, null);
    });
  }

  private void delete(final RecipeDefinition recipe) {
    if (!canDelete(recipe)) return;
    if (new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION, "Logically delete " + recipe.id() + " from the project? Original JAR files will not change.", ButtonType.YES, ButtonType.NO)).showAndWait().orElse(ButtonType.NO) == ButtonType.YES)
      perform(() -> editor.delete(recipe.id()));
  }

  private void reset(final RecipeDefinition recipe) {
    if (!editor.canReset(recipe.id())) return;
    if (editor.hasConflict(recipe.id())) reviewConflict(recipe.id());
    else perform(() -> editor.reset(recipe.id()));
  }

  private void reviewConflict(final ResourceLocation id) {
    reviewConflict(id, getScene().getWindow());
  }

  boolean reviewConflict(final ResourceLocation id, final javafx.stage.Window owner) {
    final var conflict = editor.conflicts().stream().filter(c -> c.recipeId().equals(id)).findFirst().orElse(null);
    if (conflict == null) return false;
    final var bases = editor.authoringBases().findById(id);
    final var verified = bases.stream().filter(base -> conflict.savedChange().originals().contains(OriginalRecipeReference.from(base))).toList();
    final var savedBase = area();
    savedBase.setText(conflict.savedChange().originals() + "\n\n" + (verified.isEmpty()
        ? "This project stores source references and hashes. The saved original JSON is unavailable from the current sources."
        : conflictJson(verified)));
    final var currentBase = area();
    currentBase.setText(conflictJson(bases));
    final var replacement = area();
    replacement.setText(conflictJson(conflict.savedChange().replacement()));
    final var tabs = new TabPane(new Tab("Saved original", savedBase), new Tab("Current definitions", currentBase), new Tab("Saved change", replacement));
    tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
    final var dialog = new Dialog<ButtonType>();
    dialog.setTitle("Resolve source conflict · " + id);
    dialog.initOwner(owner);
    dialog.getDialogPane().setHeaderText(conflict.message());
    dialog.getDialogPane().setContent(tabs);
    dialog.getDialogPane().setPrefSize(850, 600);
    final var reapply = new ButtonType("Reapply saved change", ButtonBar.ButtonData.APPLY);
    dialog.getDialogPane().getButtonTypes().addAll(reapply, ButtonType.CANCEL);
    dialog.getDialogPane().lookupButton(reapply).setDisable(!editor.canReapplyConflict(id));
    new UiTheme().apply(dialog.getDialogPane());
    if (dialog.showAndWait().orElse(ButtonType.CANCEL) != reapply) return false;
    final var confirmation = new Alert(Alert.AlertType.CONFIRMATION,
        "Rebind the saved replacement to all " + bases.size() + " current definitions of " + id + "? This keeps the saved JSON unchanged.",
        ButtonType.YES, ButtonType.NO);
    confirmation.initOwner(owner);
    if (new UiTheme().apply(confirmation).showAndWait().orElse(ButtonType.NO) != ButtonType.YES) return false;
    perform(() -> editor.reapplyConflict(id, bases.stream().map(OriginalRecipeReference::from).toList()));
    return !editor.hasConflict(id);
  }

  private String conflictJson(final List<RecipeDefinition> definitions) {
    return definitions.stream().map(base -> base.source().physicalSource() + "!" + base.source().internalPath() + "\n" + base.rawJson())
        .collect(java.util.stream.Collectors.joining("\n\n"));
  }

  private ContextMenu contextMenu() {
    final var menu = new ContextMenu();
    final var export = new Menu("Export Recipe");
    for (final var format : dev.recipeeditor.exporters.ExportFormat.values())
      export.getItems().add(item(format.name(), recipe -> exportRecipe.accept(recipe, format)));
    menu.getItems().add(export);
    final MenuItem open = item("Open Recipe", recipe -> select(recipe)), edit = item("Edit Recipe", this::edit), duplicate = item("Duplicate Recipe", this::duplicate), delete = item("Delete Recipe", this::delete), reset = item("Reset Changes", this::reset);
    menu.getItems().addAll(open, edit, duplicate, delete, reset, item("Copy Recipe ID", r -> copy(r.id().toString())), item("Copy Recipe JSON", r -> copy(r.rawJson())), item("Show Source", r -> {
      select(r);
      detailTabs.getSelectionModel().select(2);
    }));
    menu.setOnShowing(event -> {
      final var chosen = selected();
      final boolean unavailable = chosen.isEmpty();
      menu.getItems().forEach(action -> action.setDisable(unavailable));
      if (chosen.isPresent()) {
        final var id = chosen.get().id();
        duplicate.setDisable(!canDuplicate(chosen.get()));
        delete.setDisable(!canDelete(chosen.get()));
        edit.setDisable(!canEdit(chosen.get()));
        export.setDisable(readOnlyModRecipe(chosen.get()) || editor.hasConflict(id)
            || chosen.get().source().type() == SourceType.RUNTIME && !editor.snapshot().changes().containsKey(id));
        edit.setText(editor.status(id) == RecipeModificationStatus.DELETED ? "Edit Recipe (Reset Changes restores deleted recipe)" : "Edit Recipe");
        reset.setDisable(!editor.canReset(id));
        reset.setText(editor.status(id) == RecipeModificationStatus.UNCHANGED && !editor.hasConflict(id) ? "Reset Changes (no saved project change)" : "Reset Changes");
      }
    });
    return menu;
  }

  private MenuItem item(final String title, final java.util.function.Consumer<RecipeDefinition> action) {
    final var item = new MenuItem(title);
    item.setOnAction(e -> selected().ifPresent(action));
    return item;
  }

  private void copy(final String value) {
    final var content = new ClipboardContent();
    content.putString(value);
    Clipboard.getSystemClipboard().setContent(content);
  }

  @Override
  public void close() {
    closeStaticDraft();
    closed = true;
    searchDelay.stop();
    filterWorker.shutdownNow();
    textures.close();
    displayCache.clear();
    editor.removeListener(listener);
  }

  private RecipeDisplayNameResolver.Display display(final RecipeDefinition recipe) {
    if (displayCache.size() >= 512 && !displayCache.containsKey(recipe)) displayCache.clear();
    return displayCache.computeIfAbsent(recipe, r -> {
      if (!dynamicRecipe(r) || r.status() == RecipeParseStatus.INVALID) return displayNames.resolve(r, language.getValue());
      final var root = com.google.gson.JsonParser.parseString(r.rawJson()).getAsJsonObject();
      final var slots = new InferredRecipeSlots().find(root, runtime == null ? RecipeViewerRoles.EMPTY : runtime.viewerRoles(),
          r.id().toString());
      return displayNames.dynamic(r, language.getValue(), editorDiscovery,
          ImplicitFluidSlots.project(root, runtimeType(r.id()), editorDiscovery.registry(), slots));
    });
  }

  private String parseStatus(final RecipeDefinition recipe) {
    return parseStatus(recipe, sourceFilter.getValue(), observation(recipe));
  }

  private String parseStatus(final RecipeDefinition recipe, final String mode, final dev.recipeeditor.companionclient.RecipeMergeService.Entry observed) {
    return observed != null && (recipe.source().type() == SourceType.RUNTIME || mode.equals("Runtime"))
        ? observed.runtime().status().name() : recipe.status().name();
  }

  private String runtimeType(final ResourceLocation id) {
    final var entry = runtime == null ? null : runtime.evidence().get(id);
    return entry == null || entry.runtime() == null ? "" : entry.runtime().type();
  }

  private dev.recipeeditor.companionclient.RecipeMergeService.Entry observation(final RecipeDefinition recipe) {
    return runtime == null ? null : runtime.evidence().get(recipe.id());
  }

  private String searchTerms(final RecipeDefinition recipe, final RecipeDisplayNameResolver names, final String locale,
                             final dev.recipeeditor.companionclient.RecipeMergeService.Entry observed, final boolean indexed) {
    if (indexed) {
      final var cached = searchIndex.get(recipe);
      if (cached != null) return cached;
    }
    final var value = names.resolve(recipe, locale);
    final var tokens = new ArrayList<>(List.of(recipe.id().toString(), recipe.type().displayId(), value.name(), value.type(), value.machine()));
    if (observed != null) tokens.addAll(List.of(observed.runtime().serializer(), observed.runtime().type()));
    tokens.addAll(RecipeFilterIndex.owners(recipe, observed, editor.originals()));
    recipe.inputs().forEach(input -> tokens.add(describe(input)));
    for (final var output : recipe.outputs()) {
      if (output instanceof RecipeOutput.Fixed fixed) tokens.add(fixed.id().toString());
      if (output instanceof RecipeOutput.Capability capability) tokens.add(describe(capability.ingredient()));
    }
    final var terms = String.join("\n", tokens).toLowerCase(Locale.ROOT);
    if (indexed) searchIndex.put(recipe, terms);
    return terms;
  }

  private TableColumn<RecipeGroupingService.Group, RecipeGroupingService.Group> resultColumn() {
    final var column = new TableColumn<RecipeGroupingService.Group, RecipeGroupingService.Group>("Result");
    column.setPrefWidth(280);
    column.setCellValueFactory(cell -> new javafx.beans.property.ReadOnlyObjectWrapper<>(cell.getValue()));
    column.setComparator(Comparator.comparing(group -> display(group.first()).name(), String.CASE_INSENSITIVE_ORDER));
    column.setCellFactory(view -> new TableCell<>() {
      private final Label title = new Label(), id = new Label();
      private final VBox names = new VBox(4, title, id);
      private final HBox row = new HBox(10, names);
      private final Tooltip tooltip = new Tooltip();
      private RecipeGroupingService.Group shown;
      private String shownLocale;
      private DiscoveryResult shownDiscovery;

      {
        title.getStyleClass().add("recipe-list-name");
        id.getStyleClass().add("muted");
        id.setMaxWidth(240);
        id.setTextOverrun(OverrunStyle.ELLIPSIS);
        row.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
      }

      @Override
      protected void updateItem(final RecipeGroupingService.Group group, final boolean empty) {
        super.updateItem(group, empty);
        if (empty || group == null) {
          shown = null;
          row.getChildren().setAll(names);
          setGraphic(null);
          setTooltip(null);
          return;
        }
        final String locale = language.getValue();
        if (shown == group && Objects.equals(shownLocale, locale) && shownDiscovery == editorDiscovery) return;
        shown = group;
        shownLocale = locale;
        shownDiscovery = editorDiscovery;
        final var recipe = group.first();
        final var value = display(recipe);
        final boolean groupedByType = group.groupedByType();
        final String suffix = (!groupedByType && dynamicRecipe(recipe) ? RecipeDisplayNameResolver.quantity(value) : "")
            + (!groupedByType && group.size() == 1 && value.additionalOutputs() > 0 ? " +" + value.additionalOutputs() : "");
        final String heading = groupedByType ? value.type() : value.name();
        title.setText(heading + suffix);
        id.setText(recipe.id().toString());
        id.setVisible(group.size() == 1);
        id.setManaged(group.size() == 1);
        row.getChildren().setAll(names);
        final var symbol = groupedByType ? null : new AstralIcons(editorDiscovery, textures).result(recipe, 36);
        if (symbol != null) row.getChildren().addFirst(symbol);
        else if (!groupedByType) value.previewOutput().ifPresent(output -> editorDiscovery.registry().find(output.id()).stream()
            .filter(entry -> entry.kind() == output.kind()).findFirst().ifPresent(entry -> {
              final var discovery = editorDiscovery;
              final var image = new ResourcePreview(entry, discovery, textures, 36,
                  () -> getItem() == group && editorDiscovery == discovery && locale.equals(language.getValue()), preview -> {
              }, output.nbt(), output.components(), false);
              image.localize(title, locale, suffix);
              row.getChildren().addFirst(image);
            }));
        setGraphic(row);
        tooltip.setText(heading + (group.size() > 1 ? "\n" + group.size() + " recipes" : "\nRecipe ID: " + recipe.id()) + "\nType: " + recipe.type().displayId() + "\nMachine: " + value.machine() + (!groupedByType && group.size() == 1 && value.additionalOutputs() > 0 ? "\nAdditional outputs: " + value.additionalOutputs() : "")
            + (group.size() == 1 ? sourceHint(recipe) : ""));
        setTooltip(tooltip);
      }
    });
    return column;
  }

  private String changePrefix(final ResourceLocation id) {
    if (editor.hasConflict(id)) return "[!] ";
    return switch (editor.status(id)) {
      case CREATED -> "[+] ";
      case MODIFIED -> "[M] ";
      case DELETED -> "[-] ";
      case UNCHANGED -> "";
    };
  }

  private String aggregate(final RecipeGroupingService.Group group, final java.util.function.Function<RecipeDefinition, String> status) {
    final String first = status.apply(group.first());
    return group.recipes().stream().anyMatch(recipe -> !first.equals(status.apply(recipe))) ? "MIXED" : first;
  }

  private BadgeData groupBadge(final RecipeGroupingService.Group group,
                               final java.util.function.Function<RecipeDefinition, String> status) {
    final var counts = new TreeMap<String, Integer>();
    group.recipes().forEach(recipe -> counts.merge(status.apply(recipe), 1, Integer::sum));
    final var distribution = new StringBuilder().append(group.size()).append(" recipes");
    counts.forEach((name, count) -> distribution.append('\n').append(name).append(": ").append(count));
    return new BadgeData(counts.size() == 1 ? counts.firstKey() : "MIXED", distribution.toString());
  }

  private String changeStatus(final RecipeDefinition recipe) {
    return editor.hasConflict(recipe.id()) ? "SOURCE CONFLICT" : editor.status(recipe.id()).name();
  }

  private TableColumn<RecipeGroupingService.Group, BadgeData> badgeColumn(final String title, final boolean change) {
    final var column = new TableColumn<RecipeGroupingService.Group, BadgeData>(title);
    column.setPrefWidth(change ? 102 : 148);
    column.setSortable(change);
    column.setComparator(Comparator.comparing(BadgeData::value));
    column.setCellValueFactory(cell -> {
      final var group = cell.getValue();
      if (!change) return new javafx.beans.property.ReadOnlyObjectWrapper<>(group.size() == 1
          ? editingStatus(group.first()) : new BadgeData("GROUPED", "Select a recipe page to see its editing status."));
      final var prepared = groupBadges.get(group);
      if (prepared != null) return new javafx.beans.property.ReadOnlyObjectWrapper<>(prepared);
      final var recipe = group.first();
      return new javafx.beans.property.ReadOnlyObjectWrapper<>(new BadgeData(changeStatus(recipe), ""));
    });
    column.setCellFactory(view -> new TableCell<>() {
      private final StatusBadge badge = new StatusBadge();

      @Override
      protected void updateItem(final BadgeData value, final boolean empty) {
        super.updateItem(value, empty);
        if (empty || value == null) {
          setGraphic(null);
          return;
        }
        badge.update(title, value.value(), value.details());
        setGraphic(badge);
      }
    });
    return column;
  }

  private Optional<String> outputChance(final RecipeDefinition recipe) {
    if (recipe.outputs().size() != 1) return Optional.empty();
    final var output = recipe.outputs().getFirst();
    final String raw = output instanceof RecipeOutput.Fixed fixed ? fixed.rawDetails() :
        output instanceof RecipeOutput.Capability capability ? capability.rawDetails() : "";
    final int defaultScale = runtime != null && recipe.type().displayId().startsWith("gtceu:")
        ? GregTechPresentation.chanceScale(runtime.gtVersion()) : 0;
    try {
      final var parsed = com.google.gson.JsonParser.parseString(raw);
      if (!parsed.isJsonObject()) return Optional.empty();
      final var details = parsed.getAsJsonObject();
      if (!details.has("chance")) return Optional.empty();
      final var max = details.has("maxChance") ? details.get("maxChance").getAsBigDecimal() : java.math.BigDecimal.valueOf(defaultScale);
      final var chance = details.has("chance") ? details.get("chance").getAsBigDecimal() : max;
      if (max.signum() <= 0) return Optional.empty();
      return Optional.of(new ChanceFormat().percent(chance.divide(max, java.math.MathContext.DECIMAL128))).filter(value -> !value.isEmpty());
    } catch (RuntimeException invalid) {
      return Optional.empty();
    }
  }

  private TableColumn<RecipeGroupingService.Group, String> column(final String title, final java.util.function.Function<RecipeGroupingService.Group, String> value, final int width) {
    final var column = new TableColumn<RecipeGroupingService.Group, String>(title);
    column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
    column.setPrefWidth(width);
    return column;
  }

  private TextArea area() {
    final var area = new TextArea();
    area.setEditable(false);
    area.setWrapText(true);
    return area;
  }

  private Tab tab(final String title, final javafx.scene.Node content) {
    final var tab = new Tab(title, content);
    tab.setClosable(false);
    return tab;
  }

  private Label label(final String text) {
    final var label = new Label(text);
    label.setWrapText(true);
    return label;
  }

  private void interactionNeighbours(RecipeDefinition selected) {
    if (runtime == null || !selected.type().displayId().equals("astralsorcery:liquid_interaction")) return;
    var type = selected.type().location().orElseThrow();
    int added = 0;
    for (var peer : runtime.visible().findRecipesByType(type)) {
      if (peer.id().equals(selected.id()) || !selectionGroups.containsKey(peer)) continue;
      try {
        var payload = com.google.gson.JsonParser.parseString(peer.rawJson()).getAsJsonObject();
        if (!payload.has("weight")) continue;
        var view = new AstralRecipeView(payload, editorDiscovery, textures, language.getValue(),
            ignored -> {}, peer.id(), runtime.visible());
        var button = view.interactionPreview(() -> leaveFor(peer));
        var container = new HBox(button);
        container.setAlignment(javafx.geometry.Pos.CENTER);
        viewer.getChildren().add(container);
        if (++added == 2) break;
      } catch (RuntimeException invalid) {
        org.slf4j.LoggerFactory.getLogger(RecipeBrowserView.class).debug("Cannot preview {}", peer.id(), invalid);
      }
    }
  }

  private void select(final RecipeDefinition recipe) {
    details = null;
    loadedDetails.clear();
    viewer.getChildren().clear();
    json.clear();
    jsonVersion.getItems().clear();
    jsonPayloads.clear();
    source.clear();
    diagnostics.clear();
    if (recipe == null) {
      viewer.getChildren().add(new EmptyStateView("No recipe selected", "Select a recipe to inspect its definition, source evidence and diagnostics."));
      return;
    }
    final var presentation = display(recipe);
    final var observed = observation(recipe);
    final boolean gregTech = recipe.type().displayId().startsWith("gtceu:") || isGt8Machine(recipe.type().displayId())
        || observed != null && new GregTechRecipeVisualization().supports(observed.runtime());
    final var machine = machines.stream().filter(row -> row.id().toString().equals(recipe.type().displayId())).findFirst();
    final var viewed = visualDefinition(recipe, gregTech, machine);
    final boolean nativeMachineLayout = gregTech && viewed.layout().machine().isPresent();
    final var machineName = label(gregTech ? "Machine: " + presentation.machine() : "Type: " + presentation.type() + " · " + presentation.machine());
    machineName.setTooltip(new Tooltip(recipe.type().displayId() + sourceHint(recipe)));
    final boolean dynamic = dynamicRecipe(recipe);
    final String quantity = gregTech || dynamic ? RecipeDisplayNameResolver.quantity(presentation) : "";
    final var resultTitle = label(presentation.name() + quantity);
    if (dynamic) {
      resultTitle.setId("dynamic-result-title");
      resultTitle.getStyleClass().add("section-title");
      machineName.setText(presentation.type());
    }
    final var editing = editingStatus(recipe);
    final var editingBadge = new StatusBadge();
    editingBadge.update("Editing", editing.value(), editing.details());
    final var editingReason = label(editing.details());
    editingReason.setWrapText(true);
    viewer.getChildren().addAll(resultTitle, machineName, label("Recipe ID: " + recipe.id()),
        new HBox(8, editingBadge, label(changeStatus(recipe))), editingReason);
    if (observed != null) GregTechConcreteRecipeWarning.describe(observed.runtime()).ifPresent(message -> {
      final var warning = label(message);
      warning.setWrapText(true);
      viewer.getChildren().add(warning);
    });
    final boolean chanceInSlots = viewed.layout().machine().stream().flatMap(layout -> layout.groups().stream())
        .filter(group -> group.direction() == RecipeMachineLayout.Direction.OUTPUT)
        .flatMap(group -> group.slots().stream()).anyMatch(slot -> !slot.chanceOverlay().isBlank());
    if (!dynamic && !chanceInSlots) outputChance(recipe).filter(chance -> !chance.equals("100%"))
        .ifPresent(chance -> viewer.getChildren().add(label("Base output chance " + chance)));
    final var symbol = new AstralIcons(editorDiscovery, textures).result(recipe, 48);
    if (symbol != null) resultTitle.setGraphic(symbol);
    else presentation.previewOutput().ifPresent(output -> editorDiscovery.registry().find(output.id()).stream()
        .filter(entry -> entry.kind() == output.kind()).findFirst().ifPresent(entry -> {
          final var image = new ResourcePreview(entry, editorDiscovery, textures, 48, () -> dynamic ? resultTitle.getScene() != null : currentPage == recipe,
              preview -> {}, output.nbt(), output.components(), true);
          if (dynamic) {
            image.localize(resultTitle, language.getValue(), quantity);
            resultTitle.setGraphic(image);
          } else viewer.getChildren().addFirst(image);
        }));
    final boolean editableMachine = canEdit(recipe) && gregTech && machine.isPresent()
        && new GregTechRecipeEditorProvider().supports(recipe, integration);
    if (canEdit(recipe)) {
      final var selector = editableMachine
          ? RecipeEditorSidebar.machineSelector(recipe.type().displayId(), machines, integration,
          target -> edit(recipe, draft -> draft.convertMachine(target)))
          : RecipeEditorSidebar.typeSelector(recipe.type().displayId(), language.getValue(), integration,
          target -> edit(recipe, draft -> draft.convertType(target)));
      if (selector != null) viewer.getChildren().add(selector);
    }
    final var dynamicView = new DynamicRecipeEditor(runtime == null ? null : runtime.visible(),
        change -> edit(recipe, draft -> draft.validateDynamicChange(change)));
    final var dynamicRoot = canEdit(recipe) && dynamicRecipe(recipe)
        ? com.google.gson.JsonParser.parseString(recipe.rawJson()).getAsJsonObject() : null;
    final var inferredLayout = dynamicRoot != null
        ? dynamicView.visualSlots(recipe, ImplicitFluidSlots.project(dynamicRoot, runtimeType(recipe.id()),
            editorDiscovery.registry(), new InferredRecipeSlots().find(dynamicRoot,
                runtime == null ? RecipeViewerRoles.EMPTY : runtime.viewerRoles(), recipe.id().toString())),
            editorDiscovery, textures, 64, language.getValue(), runtimeType(recipe.id()),
            (owner, slot) -> edit(recipe, draft -> draft.openDynamicSlot(recipe, slot)))
        : java.util.Optional.<Node>empty();
    if (recipe.status() == RecipeParseStatus.INVALID)
      viewer.getChildren().add(label("Semantic view unavailable. See Raw JSON and Diagnostics."));
    else if (inferredLayout.isPresent()) {
      if ("astral-recipe".equals(inferredLayout.orElseThrow().getId())) AstralRecipeView.intro(viewer);
      viewer.getChildren().add(inferredLayout.orElseThrow());
      interactionNeighbours(recipe);
      pagination(table.getSelectionModel().getSelectedItem()).ifPresent(viewer.getChildren()::add);
    } else {
      final var layout = new RecipeLayoutResolver().resolve(viewed, runtime == null ? RecipeViewerRoles.EMPTY : runtime.viewerRoles());
      if (layout.isPresent()) {
        final var drawing = new VBox();
        final var scale = new Spinner<Integer>(40, 80, 64, 8);
        scale.setPrefWidth(100);
        scale.setAccessibleText("Recipe slot size in pixels");
        final boolean editable = canEdit(recipe) && new RecipeFormService().visualSupported(recipe.rawJson()) && layout.get().machine().isEmpty();
        final var actions = editable ? new RecipeLayoutRenderer.Actions(
            (role, index) -> edit(recipe, draft -> draft.chooseInput(role, index)),
            (role, index) -> edit(recipe, draft -> draft.clearInput(role, index)),
            () -> edit(recipe, RecipeEditorSidebar::chooseOutput)) : null;
        final Runnable render = () -> {
          final var rendered = nativeMachineLayout
              ? machine.map(value -> new GregTechMachineSlots().apply(layout.get(), value)).orElse(layout.get())
              : layout.get();
          final var view = new RecipeLayoutRenderer(rendered, editorDiscovery, textures, scale.getValue(), language.getValue(),
              editable ? RecipeLayoutRenderer.Mode.EDITOR : RecipeLayoutRenderer.Mode.VIEWER, actions, presentation.machine(),
              pagination(table.getSelectionModel().getSelectedItem()).orElse(null));
          view.resourceNavigation(resourceNavigation);
          if (editableMachine && nativeMachineLayout) RecipeEditorSidebar.configureMachineSlots(view, machine.orElseThrow(), recipe.rawJson(),
              (slot, clear) -> edit(recipe, draft -> draft.editMachineSlot(slot, clear)));
          if (canEdit(recipe) && dynamicRecipe(recipe) && integration.minecraftVersion().equals("1.21.1")
              && recipe.type().displayId().equals(dev.recipeeditor.integrations.MachineRecipeAdapter.CREATE_MIXING))
            new DynamicRecipeEditor().configureMixing(view, com.google.gson.JsonParser.parseString(recipe.rawJson()).getAsJsonObject(),
                (group, index, kind, slot) -> edit(recipe, draft -> draft.chooseMixingSlot(group, index, kind)), null);
          if (canEdit(recipe)) dev.recipeeditor.integrations.ModdedRecipeSchema.editable(recipe, integration)
              .ifPresent(schema -> RecipeEditorSidebar.configureSchemaSlots(view, schema,
                  (group, index) -> edit(recipe, draft -> draft.chooseSchemaSlot(schema, group, index)),
                  (group, index) -> edit(recipe, draft -> draft.clearSchemaSlot(schema, group, index))));
          drawing.getChildren().setAll(view);
        };
        scale.valueProperty().addListener((o, a, b) -> render.run());
        render.run();
        viewer.getChildren().addAll(drawing, new HBox(8, new Label("Slot size"), scale));
      } else {
        pagination(table.getSelectionModel().getSelectedItem()).ifPresent(viewer.getChildren()::add);
        final String missingLayout = gregTech ? "Recipe ingredients are unavailable. See Diagnostics."
            : dynamicRecipe(recipe) ? "No resource slots were recognized. See the recipe properties or Raw JSON."
            : "No verified visual layout. Inspect Raw JSON for inputs and outputs.";
        viewer.getChildren().add(label(missingLayout));
        if (!gregTech)
          recipe.properties().forEach(property -> viewer.getChildren().add(label(property.name() + ": " + property.rawValue())));
      }
    }
    final var saveRecipe = new Button("Save recipe");
    final String unavailable = editorUnavailableReason(recipe);
    availability(saveRecipe, false, unavailable.isEmpty() ? "Select a slot to edit this recipe" : unavailable);
    if (!unavailable.isEmpty()) viewer.getChildren().add(label(unavailable));
    final var settings = new Button(dynamicRecipe(recipe) ? "Edit properties" : "Edit recipe settings");
    settings.setOnAction(event -> edit(recipe));
    final boolean hasSettings = canEdit(recipe) && (dynamicRecipe(recipe)
        || dev.recipeeditor.integrations.AdditionalRecipeSchema.find(recipe.type().displayId())
            .filter(schema -> !schema.properties().isEmpty()).isPresent());
    final var copyAction = new Button("Duplicate");
    availability(copyAction, canDuplicate(recipe), "No verified copy adapter");
    copyAction.setOnAction(event -> duplicate(recipe));
    final var deleteAction = new Button("Delete");
    availability(deleteAction, canDelete(recipe), "No verified removal strategy");
    deleteAction.setOnAction(event -> delete(recipe));
    viewer.getChildren().add(hasSettings ? new HBox(8, settings, copyAction, deleteAction)
        : new HBox(8, saveRecipe, copyAction, deleteAction));
    details = new Details(recipe, viewed, observed, machine, gregTech);
    loadDetails(detailTabs.getSelectionModel().getSelectedIndex());
  }

  private void loadDetails(final int tab) {
    if (details == null || tab <= 0 || loadedDetails.get(tab)) return;
    loadedDetails.set(tab);
    switch (tab) {
      case 1 -> loadRawJson(details);
      case 2 -> loadSource(details);
      case 3 -> loadDiagnostics(details);
      default -> {
      }
    }
  }

  private void loadRawJson(final Details detail) {
    final var recipe = detail.recipe();
    final var observed = detail.evidence();
    final var currentChange = editor.persistentSnapshot().changes().get(recipe.id());
    if (recipe.source().internalPath().startsWith("changes/"))
      jsonPayloads.put("Current project JSON", recipe.rawJson());
    if (observed != null) {
      jsonPayloads.put("Normalized runtime JSON", observed.runtime().properties().toString());
      final var codec = observed.runtime().properties().get("codecPayload");
      if (codec != null) jsonPayloads.put("GTCEu runtime codec payload", codec.toString());
      for (int i = 0; i < observed.staticDefinitions().size(); i++)
        jsonPayloads.put("Original static JSON · candidate " + (i + 1), observed.staticDefinitions().get(i).rawJson());
    } else if (!recipe.source().internalPath().startsWith("changes/"))
      jsonPayloads.put("Original JSON", recipe.rawJson());
    if (currentChange != null && currentChange.metadata().containsKey("mre.runtime.originalSerializerJson"))
      jsonPayloads.put("Original verified serializer projection", currentChange.metadata().get("mre.runtime.originalSerializerJson"));
    jsonVersion.getItems().setAll(jsonPayloads.keySet());
    jsonVersion.getSelectionModel().selectFirst();
  }

  private void loadSource(final Details detail) {
    final var recipe = detail.recipe();
    final var observed = detail.evidence();
    final var currentChange = editor.persistentSnapshot().changes().get(recipe.id());
    final var provenance = currentChange == null ? editor.originals().provenance(recipe.id()) : new dev.recipeeditor.exporters.ExportSourceMapping().resolve(currentChange, editor.authoringBases(), projectFile, editor.hasConflict(recipe.id()));
    source.setText((observed == null ? "Recipe ID: " + recipe.id() + "\n" + provenance.describe() : "Minecraft: " + runtime.minecraftVersion() + "\nSnapshot: " + runtime.snapshotId()
        + "\nRecipe ID: " + recipe.id() + "\nRecipe type: " + observed.runtime().type() + "\nSerializer: " + observed.runtime().serializer()
        + (detail.gregTech() ? "\nGTCEu: " + runtime.gtVersion() : "") + "\n" + observed.provenance().describe()
        + (currentChange == null ? "" : "\nProject overlay\n" + provenance.describe())));
  }

  private void loadDiagnostics(final Details detail) {
    final var recipe = detail.recipe();
    final var observed = detail.evidence();
    final var viewed = detail.visual();
    final boolean gregTech = detail.gregTech();
    final var messages = new ArrayList<String>();
    messages.add("Parsing: " + parseStatus(recipe));
    if (displayNames.derivedName(recipe.type().displayId(), language.getValue()))
      messages.add("Display name derived from recipe type ID: " + recipe.type().displayId());
    messages.add("Edit: " + canEdit(recipe) + " · Duplicate: " + canDuplicate(recipe) + " · Delete: " + canDelete(recipe));
    final String unavailable = editorUnavailableReason(recipe);
    if (!unavailable.isEmpty()) messages.add(unavailable);
    messages.add("Generated export is validated for the chosen format in the Export Wizard.");
    if (gregTech && !canEdit(recipe)) messages.addAll(new dev.recipeeditor.integrations.gregtech.GregTechIntegration()
        .capabilities(integration).diagnostics());
    viewed.layout().machine().flatMap(RecipeMachineLayout::geometry)
        .ifPresent(geometry -> messages.add("Layout: " + geometry.source()));
    viewed.diagnostics().forEach(diagnostic -> messages.add(diagnostic.message()));
    if (observed != null) {
      messages.addAll(observed.diagnostics());
      messages.addAll(observed.runtime().diagnostics());
      final var properties = observed.runtime().properties();
      if (!unavailable.isEmpty() && properties.get("codecPayload") instanceof com.google.gson.JsonObject codec) {
        for (final var original : observed.staticDefinitions()) {
          try {
            new dev.recipeeditor.recipeengine.editor.RecipeDiffService().compare(original.rawJson(), codec.toString())
                .stream().findFirst().ifPresent(delta -> messages.add("First JSON difference at " + delta.path()
                    + " · " + original.source().type() + " · " + original.source().internalPath()
                    + " · original " + delta.before() + " · runtime " + delta.after()));
          } catch (IllegalArgumentException invalid) {
            messages.add("The original JSON could not be compared.");
          }
        }
      }
      if (runtime != null && properties.get("codecPayload") instanceof com.google.gson.JsonObject payload) {
        new InferredRecipeSlots().find(payload, runtime.viewerRoles(), recipe.id().toString()).stream()
            .filter(slot -> !slot.diagnostic().isEmpty())
            .forEach(slot -> messages.add(slot.pointer() + " · " + slot.diagnostic()));
      }
      final var extraction = properties.get("gtExtraction");
      if (extraction != null) messages.add("GTCEu extraction: " + extraction);
    }
    if (gregTech && observed != null && recipe.inputs().isEmpty() && recipe.outputs().isEmpty())
      messages.add("The snapshot has no decoded GTCEu ingredient data. Use Runtime → Refresh GregTech Data with an updated Companion.");
    detail.machine().ifPresent(row -> messages.add("GTCEu registry: " + (row.confirmed() ? "Captured registry" : "Legacy snapshot evidence")
        + " · Source: " + row.sourceMod() + " · Machines: " + row.registeredMachines().size() + " · Recipes: " + row.recipeCount()
        + "\nLimits: " + (row.limits().isEmpty() ? "Unavailable" : new TreeMap<>(row.limits()))
        + " · KubeJS schema: " + row.metadata().getOrDefault("gt.schemaStatus", "UNKNOWN")));
    diagnostics.setText(String.join("\n", messages));
  }

  private RecipeDefinition visualDefinition(final RecipeDefinition recipe, final boolean gregTech,
                                            final Optional<dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine> machine) {
    if (!gregTech || recipe.layout().machine().isPresent() || recipe.status() == RecipeParseStatus.INVALID)
      return recipe;
    try {
      final var raw = com.google.gson.JsonParser.parseString(recipe.rawJson());
      if (!raw.isJsonObject()) return recipe;
      return new GregTechRecipeVisualization().project(recipe.id(), recipe.type().displayId(), raw.getAsJsonObject(), recipe.source(),
              new GregTechPresentation(machine.map(dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine::metadata).orElse(Map.of()),
                  runtime == null ? integration.mods().getOrDefault("gtceu", "UNKNOWN") : runtime.gtVersion()))
          .orElse(recipe);
    } catch (com.google.gson.JsonParseException invalid) {
      return recipe;
    }
  }

  private String pretty(final String raw) {
    if (raw == null) return "";
    try {
      return new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(com.google.gson.JsonParser.parseString(raw));
    } catch (com.google.gson.JsonParseException invalid) {
      return raw;
    }
  }

  private String describe(final IngredientDefinition value) {
    if (value instanceof IngredientDefinition.Item item) return item.id().toString();
    if (value instanceof IngredientDefinition.Tag tag) return "#" + tag.id();
    if (value instanceof IngredientDefinition.Fluid fluid) return fluid.id().toString();
    if (value instanceof IngredientDefinition.Sized sized) return describe(sized.ingredient());
    if (value instanceof IngredientDefinition.Alternatives alternatives)
      return alternatives.choices().stream().map(this::describe).collect(java.util.stream.Collectors.joining(" OR "));
    return "Unsupported ingredient (see JSON)";
  }
}
