package dev.recipeeditor.ui;

import dev.recipeeditor.companionclient.*;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ApplicationInfo;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.*;
import dev.recipeeditor.exporters.ExportFormat;
import dev.recipeeditor.exporters.ExportWorkspace;
import dev.recipeeditor.exporters.RecipeExportService;
import dev.recipeeditor.integrations.MinecraftCompatibilityRegistry;
import dev.recipeeditor.integrations.RecipeFormatAdapter;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.MaterialDefinition;
import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.nio.file.Path;
import java.util.*;

/**
 * Desktop shell coordinates presentation; services own all file access and analysis.
 */
public final class MainWindow {
  private final RuntimeIntegrationView runtime;
  private final ApplicationInfo info;
  private final ModpackImportService importer;
  private final StaticAnalysisService analyzer;
  private final TextureResourceService textures;
  private final BorderPane workspace = new BorderPane();
  private final NotificationBanner notifications = new NotificationBanner();
  private final Label breadcrumb = new Label(), status = new Label("Ready"), project = new Label("No project");
  private final Label recipeStatus = new Label(), runtimeStatus = new Label("Offline");
  private final Button importButton = new Button("Import Modpack"), indexButton = new Button("Index resources"), diagnosticsButton = new Button("Diagnostics");
  private final Map<NavigationSection, ToggleButton> navigation = new EnumMap<>(NavigationSection.class);
  private final ProjectPersistence persistence;
  private final java.util.function.BiFunction<DiscoveryResult, RecipeFormatAdapter, RecipeEditorService> editorFactory;
  private final EditorTasks editorTasks = new EditorTasks();
  private final RuntimeRecipeCatalog runtimeCatalog = new RuntimeRecipeCatalog();
  private final Button openProjectButton = new Button("Open Project"), saveProjectButton = new Button("Save Project");
  private final RecipeExportService exports;
  private final java.util.function.Consumer<Path> openDirectory;
  private final Button exportButton = new Button("Export All Changes");
  private RecipeEditorService editor;
  private Path projectFile, pendingProjectFile;
  private ProjectSlotRoles projectSlotRoles = new ProjectSlotRoles(List.of(), this::slotRolesChanged);
  private SlotCapabilityChecks projectSlotCapabilities = newSlotCapabilities(List.of());
  private ProjectDocument pendingProject;
  private boolean projectSaving;
  private boolean runtimePreparing;

  private record AppliedRuntime(RecipeEditorService editor, String snapshot, long generation, Path file,
                                List<dev.recipeeditor.companionprotocol.RuntimeData.Recipe> recipes) {
  }

  private AppliedRuntime appliedRuntime;
  private final ModCatalogView catalog = new ModCatalogView();
  private ImportOperation importing;
  private DiscoveryOperation indexing;
  private ModpackImportResult imported;
  private DiscoveryResult discovered;
  private ResourceBrowserView resources;
  private MaterialsBrowserView materials;
  private RecipeBrowserView recipes;
  private boolean authoringSupported;
  private final MinecraftCompatibilityRegistry compatibility = new MinecraftCompatibilityRegistry();
  private Stage stage;
  private UpdateCenter updates;
  private boolean closed, busy;
  private long generation;
  private final java.util.prefs.Preferences directoryPreferences = java.util.prefs.Preferences.userNodeForPackage(MainWindow.class);

  public MainWindow(final ApplicationInfo info, final ModpackImportService importer, final StaticAnalysisService analyzer, final TextureResourceService textures, final ProjectPersistence persistence, final java.util.function.BiFunction<DiscoveryResult, RecipeFormatAdapter, RecipeEditorService> editorFactory, final RecipeExportService exports, final java.util.function.Consumer<Path> openDirectory, final CompanionConnectionService connection, final RuntimeSnapshotService snapshots) {
    this.runtime = new RuntimeIntegrationView(connection, snapshots, this::applyRuntime);
    runtime.onCompanionMetadataChanged(pack -> {
      if (imported == null || !imported.modpack().gameDirectory().equals(pack.gameDirectory())) return;
      imported = new ModpackImportResult(pack, imported.diagnostics());
      catalog.show(imported);
      if (recipes != null) recipes.creationPack(pack);
    });
    final java.util.function.Consumer<dev.recipeeditor.companionclient.CompanionConnectionStatus> connectionStatus =
        value -> Platform.runLater(() -> runtimeStatus.setText(switch (value) {
          case CONNECTED -> "Connected";
          case SYNCHRONIZING -> "Syncing";
          case CONNECTING -> "Connecting";
          case DISCONNECTED, ERROR -> "Offline";
        }));
    connection.addListener(connectionStatus);
    this.runtime.openRecipes(() -> {
      if (busy || recipes == null || !recipes.showRuntime()) return false;
      select(NavigationSection.RECIPES);
      return true;
    });
    this.exports = Objects.requireNonNull(exports);
    this.openDirectory = Objects.requireNonNull(openDirectory);
    this.info = Objects.requireNonNull(info);
    this.importer = Objects.requireNonNull(importer);
    this.analyzer = Objects.requireNonNull(analyzer);
    this.textures = Objects.requireNonNull(textures);
    this.persistence = Objects.requireNonNull(persistence);
    this.editorFactory = Objects.requireNonNull(editorFactory);
  }

  public void show(final Stage stage, final List<Button> headerActions) {
    this.stage = stage;
    updates = new UpdateCenter(info.version(), continuation -> {
      if (!projectSaving && !busy) confirmLeave(continuation);
      else status.setText("Wait for the current operation before installing the update");
    }, () -> projectFile, runtime::onlineReleases);
    runtime.checkOnlineUpdates(updates::check);
    stage.setOnHidden(e -> {
      closed = true;
      updates.close();
      runtime.close();
      cancel();
      if (resources != null) resources.deactivate();
      if (materials != null) materials.deactivate();
      if (recipes != null) recipes.close();
      editorTasks.close();
    });
    stage.setOnCloseRequest(e -> {
      if (projectSaving) {
        e.consume();
        status.setText("Wait for project save to finish");
      } else if (projectDirty() || (recipes != null && recipes.hasUncommittedDraft())) {
        e.consume();
        confirmLeave(stage::hide);
      }
    });
    final var root = new BorderPane();
    root.setTop(toolbar(headerActions));
    root.setLeft(navigation());
    root.setCenter(workspace);
    root.setBottom(statusbar());
    workspace.setTop(notifications);
    final var scene = new Scene(root, 1320, 820);
    new UiTheme().apply(scene);
    scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, event -> {
      if (busy || editor == null || event.getTarget() instanceof TextInputControl || !event.isControlDown()) return;
      if (event.getCode() == javafx.scene.input.KeyCode.Z || event.getCode() == javafx.scene.input.KeyCode.Y) {
        final boolean redo = event.getCode() == javafx.scene.input.KeyCode.Y || event.isShiftDown();
        event.consume();
        if (recipes != null && workspace.getCenter() == recipes && recipes.undoDraft(redo)) return;
        editorTasks.submit(() -> {
          if (redo) editor.redo();
          else editor.undo();
          return true;
        }, done -> updateProjectState(), error -> new UiTheme().apply(new Alert(Alert.AlertType.ERROR, rootMessage(error), ButtonType.OK)).showAndWait());
      }
    });
    stage.setTitle(info.name());
    stage.setMinWidth(780);
    stage.setMinHeight(420);
    stage.setScene(scene);
    select(NavigationSection.PROJECTS);
    stage.show();
  }

  private HBox applicationHeader(final Button capabilities, final List<Button> actions) {
    final var title = new Label(info.name());
    title.getStyleClass().add("brand");
    final var spacer = new Region();
    HBox.setHgrow(spacer, Priority.ALWAYS);
    final var more = new MenuButton("⋯");
    more.setAccessibleText("More application actions");
    more.setTooltip(new Tooltip("More application actions"));
    actions.forEach(action -> {
      final var item = new MenuItem(action.getText());
      item.disableProperty().bind(action.disableProperty());
      item.setOnAction(event -> action.fire());
      more.getItems().add(item);
    });
    final var version = new Label(info.version());
    for (final var control : List.of(title, breadcrumb, openProjectButton, saveProjectButton, version)) {
      control.setMinWidth(Region.USE_PREF_SIZE);
    }
    final var header = new HBox(title, new Separator(Orientation.VERTICAL), breadcrumb,
        diagnosticsButton, capabilities, spacer, openProjectButton, saveProjectButton, exportButton, more, version);
    final var update = updates.offer();
    update.setMaxWidth(145);
    update.visibleProperty().addListener((observable, before, visible) -> {
      if (visible) header.getChildren().add(header.getChildren().indexOf(version), update);
      else header.getChildren().remove(update);
    });
    header.getStyleClass().add("application-header");
    return header;
  }

  private HBox toolbar(final List<Button> headerActions) {
    importButton.setOnAction(e -> choose());
    indexButton.setOnAction(e -> refreshIndex());
    indexButton.setDisable(true);
    diagnosticsButton.setOnAction(e -> showDiagnostics());
    diagnosticsButton.setDisable(true);
    openProjectButton.setOnAction(e -> confirmLeave(this::openProject));
    saveProjectButton.setOnAction(e -> {
      final Runnable save = () -> saveProject(() -> {
      });
      if (recipes != null && recipes.hasUncommittedDraft()) recipes.leaveDraftFor(save);
      else save.run();
    });
    saveProjectButton.setDisable(true);
    exportButton.setOnAction(e -> openExport(null, ExportFormat.AUTO));
    exportButton.setDisable(true);
    compactAction(openProjectButton, "Open", "Open Project");
    compactAction(saveProjectButton, "Save", "Save Project");
    compactAction(exportButton, "Export", "Export Changes");
    final var integrationInfo = new Button("GT Capabilities");
    integrationInfo.setOnAction(event -> {
      final var snapshot = runtime.gregTechSnapshot();
      if (snapshot.isPresent()) {
        final var details = new UiTheme().apply(new Alert(Alert.AlertType.INFORMATION, "", ButtonType.OK));
        details.initOwner(stage);
        details.setHeaderText("GregTech registry and recipe capabilities");
        details.getDialogPane().setContent(new GregTechCapabilitiesView(snapshot.orElseThrow()));
        details.setResizable(true);
        details.showAndWait();
        return;
      }
      final var registry = new dev.recipeeditor.integrations.api.IntegrationRegistry();
      registry.register(new dev.recipeeditor.integrations.gregtech.GregTechIntegration());
      final var context = imported == null ? new dev.recipeeditor.integrations.api.IntegrationContext("UNKNOWN", ModLoaderType.UNKNOWN, Map.of(), Map.of()) : dev.recipeeditor.integrations.api.IntegrationContext.from(imported.modpack());
      final var value = registry.capabilities("gtceu", context);
      final var alert = new UiTheme().apply(new Alert(Alert.AlertType.INFORMATION, "Detected GTCEu: " + context.mods().getOrDefault("gtceu", "NOT INSTALLED") + "\nCompatibility: " + value.compatibility() + "\nAdapter: " + value.adapterVersion() + "\nFeatures: " + value.features() + "\n" + String.join("\n", value.diagnostics()), ButtonType.OK));
      alert.initOwner(stage);
      alert.setHeaderText("GregTech capabilities for imported environment");
      alert.showAndWait();
    });
    final var overflow = new ArrayList<Button>(List.of(importButton, indexButton));
    overflow.addAll(headerActions);
    return applicationHeader(integrationInfo, overflow);
  }

  private void compactAction(final Button button, final String text, final String description) {
    button.setText(text);
    button.setAccessibleText(description);
    button.setTooltip(new Tooltip(description));
  }

  private VBox navigation() {
    final var box = new VBox(6);
    box.getStyleClass().add("navigation");
    box.setPrefWidth(185);
    final var heading = new Label("WORKSPACE");
    heading.getStyleClass().add("muted");
    VBox.setMargin(heading, new Insets(8, 12, 16, 12));
    box.getChildren().add(heading);
    final var group = new ToggleGroup();
    for (final var section : NavigationSection.values()) {
      final var button = new ToggleButton(section.title());
      button.setToggleGroup(group);
      button.setMaxWidth(Double.MAX_VALUE);
      button.setAlignment(Pos.CENTER_LEFT);
      button.setOnAction(e -> select(section));
      navigation.put(section, button);
      box.getChildren().add(button);
    }
    return box;
  }

  private HBox statusbar() {
    final var spacer = new Region();
    HBox.setHgrow(spacer, Priority.ALWAYS);
    final var box = new HBox(10, recipeStatus, runtimeStatus, spacer, status, project);
    recipeStatus.setId("recipe-status-summary");
    recipeStatus.setMinWidth(0);
    status.setMinWidth(0);
    project.setMinWidth(0);
    final var fallback = new Tooltip();
    fallback.textProperty().bind(status.textProperty());
    status.setTooltip(fallback);
    box.getStyleClass().add("status-bar");
    return box;
  }

  private void select(final NavigationSection section) {
    if (busy && !runtimePreparing) return;
    if (section != NavigationSection.RECIPES && recipes != null && workspace.getCenter() == recipes
        && recipes.hasUncommittedDraft()) {
      navigation.get(NavigationSection.RECIPES).setSelected(true);
      recipes.leaveDraftFor(() -> select(section));
      return;
    }
    if (resources != null) resources.deactivate();
    if (materials != null) materials.deactivate();
    navigation.get(section).setSelected(true);
    breadcrumb.setText(section.title());
    if (section == NavigationSection.RUNTIME) {
      workspace.setCenter(runtime);
      return;
    }
    if (section == NavigationSection.SETTINGS) {
      workspace.setCenter(updates.settings());
      return;
    }
    if (imported != null && (section == NavigationSection.PROJECTS || section == NavigationSection.MODS)) {
      workspace.setCenter(catalog);
      return;
    }
    if (discovered != null) {
      if (section == NavigationSection.MATERIALS && materials != null) {
        materials.activate();
        workspace.setCenter(materials);
        return;
      }
      if (section == NavigationSection.RECIPES) {
        workspace.setCenter(recipes);
        return;
      }
      final var kind = switch (section) {
        case ITEMS -> ResourceKind.ITEM;
        case FLUIDS -> ResourceKind.FLUID;
        case CHEMICALS -> ResourceKind.CHEMICAL;
        default -> null;
      };
      if (kind != null) {
        workspace.setCenter(resources);
        resources.show(kind);
        return;
      }
    }
    if (section == NavigationSection.SETTINGS || section == NavigationSection.ANALYZER) {
      workspace.setCenter(new EmptyStateView(section.emptyTitle(), section.description()));
    } else if (section == NavigationSection.MATERIALS) {
      workspace.setCenter(new EmptyStateView(section.emptyTitle(), section.description(), "Open Runtime", () -> select(NavigationSection.RUNTIME)));
    } else {
      workspace.setCenter(new EmptyStateView(section.emptyTitle(), section.description(), "Import Modpack", this::choose));
    }
  }

  private void choose() {
    confirmLeave(this::chooseDirectory);
  }

  private void chooseDirectory() {
    final var chooser = new DirectoryChooser();
    chooser.setTitle("Select one Minecraft instance");
    final String previous = directoryPreferences.get("lastModpackDirectory", "");
    if (!previous.isBlank()) try {
      Path candidate = Path.of(previous);
      while (candidate != null && !java.nio.file.Files.isDirectory(candidate)) candidate = candidate.getParent();
      if (candidate != null) chooser.setInitialDirectory(candidate.toFile());
    } catch (IllegalArgumentException ignored) { /* A removed or invalid preference must not prevent import. */ }
    final var directory = chooser.showDialog(stage);
    if (directory == null) return;
    directoryPreferences.put("lastModpackDirectory", directory.toPath().toAbsolutePath().normalize().toString());
    pendingProject = null;
    pendingProjectFile = null;
    importDirectory(directory.toPath());
  }

  private void importDirectory(final Path directory) {
    importDirectory(directory, false);
  }

  private void refreshIndex() {
    if (imported == null || busy || recipes != null && !recipes.allowLeaveDraft()) return;
    importDirectory(imported.modpack().selectedDirectory(), true);
  }

  private void importDirectory(final Path directory, final boolean refresh) {
    final long request = ++generation;
    setBusy(true);
    final var view = progressView("IMPORT MINECRAFT MODPACK", directory.toString());
    importing = importer.start(directory, value -> Platform.runLater(() -> update(view, value, request)));
    final var operation = importing;
    operation.result().whenComplete((result, error) -> Platform.runLater(() -> {
      if (closed || request != generation) return;
      importing = null;
      if (error != null) {
        pendingProject = null;
        pendingProjectFile = null;
        if (error instanceof MinecraftCompatibilityPolicy.UnsupportedVersion unsupported) {
          unsupportedVersion(unsupported);
          return;
        }
        finishError(operation.result().isCancelled(), "Import", error);
        return;
      }
      if (refresh && editor != null && !imported.modpack().minecraftVersion().value().equals(result.modpack().minecraftVersion().value())) {
        setBusy(false);
        select(NavigationSection.ITEMS);
        notifications.show(NotificationBanner.Kind.WARNING, "Minecraft version changed. Save this project before opening the installation as a new project.");
        return;
      }
      final var resolved = withManualMinecraftVersion(result);
      final String detected = resolved.modpack().minecraftVersion().value();
      if (new MinecraftCompatibilityPolicy().eligibility(detected) == MinecraftCompatibilityPolicy.Eligibility.BELOW_MINIMUM_VERSION) {
        pendingProject = null;
        pendingProjectFile = null;
        unsupportedVersion(new MinecraftCompatibilityPolicy.UnsupportedVersion(detected));
        return;
      }
      imported = resolved;
      runtime.selectModpack(null);
      catalog.show(imported);
      if (refresh) {
        analyze();
        return;
      }
      project.setText(result.modpack().selectedDirectory().getFileName().toString());
      discovered = null;
      if (resources != null) resources.deactivate();
      if (materials != null) materials.deactivate();
      textures.clear();
      if (recipes != null) recipes.close();
      resources = null;
      materials = null;
      recipes = null;
      authoringSupported = false;
      editor = null;
      appliedRuntime = null;
      projectFile = null;
      projectSlotRoles = new ProjectSlotRoles(List.of(), this::slotRolesChanged);
      projectSlotCapabilities = newSlotCapabilities(List.of());
      analyze();
    }));
  }

  private void analyze() {
    if (imported == null) return;
    if (recipes != null && !recipes.allowLeaveDraft()) return;
    textures.clear();
    final RecipeChangeSet restoreChanges = editor == null ? null : editor.persistentSnapshot();
    final RecipeChangeSet persistedChanges = editor == null ? null : editor.persistedSnapshot();
    final long request = ++generation;
    setBusy(true);
    if (resources != null) resources.deactivate();
    final var view = progressView("INDEXING MODPACK", imported.modpack().selectedDirectory().toString());
    indexing = analyzer.start(imported.modpack(), value -> Platform.runLater(() -> update(view, value, request)));
    final var operation = indexing;
    operation.result().whenComplete((result, error) -> Platform.runLater(() -> {
      if (closed || request != generation) return;
      indexing = null;
      if (error != null) {
        finishError(operation.result().isCancelled(), "Indexing", error);
        return;
      }
      final var version = imported.modpack().minecraftVersion().value();
      final var format = compatibility.find(version);
      final boolean editable = format.map(RecipeFormatAdapter::editingSupported).orElse(false);
      final var sourceProject = pendingProject == null ? projectFile : pendingProjectFile;
      final var game = imported.modpack().gameDirectory();
      editorTasks.submit(() -> {
        final var prepared = editorFactory.apply(result, format.orElseGet(dev.recipeeditor.integrations.Minecraft1201Integration::new));
        if (editable && sourceProject != null)
          prepared.excludeOwnedExports(exportEvidence(sourceProject).verifiedJsonSources(game));
        if (editable && pendingProject != null)
          prepared.restore(pendingProject.materialize(prepared.validator(), pendingProjectFile));
        else if (editable && restoreChanges != null) {
          prepared.restore(restoreChanges);
          prepared.markPersisted(persistedChanges);
        }
        return prepared;
      }, prepared -> {
        if (closed || request != generation) return;
        final boolean openingSavedProject = pendingProject != null;
        if (recipes != null) recipes.close();
        discovered = result;
        editor = prepared;
        authoringSupported = editable;
        appliedRuntime = null;
        if (pendingProject != null) {
          projectSlotRoles = new ProjectSlotRoles(pendingProject.slotRoles(), this::slotRolesChanged);
          projectSlotCapabilities = newSlotCapabilities(pendingProject.slotCapabilities());
          projectFile = pendingProjectFile;
          pendingProject = null;
          pendingProjectFile = null;
        }
        resources = createResources(result);
        materials = new MaterialsBrowserView(result, textures, this::forForm);
        recipes = new RecipeBrowserView(result, editor, editorTasks, this::openExport, dev.recipeeditor.integrations.api.IntegrationContext.from(imported.modpack()));
        recipes.projectSlotRoles(projectSlotRoles);
        recipes.slotCapabilities(projectSlotCapabilities);
        recipes.creationPack(imported.modpack());
        org.slf4j.LoggerFactory.getLogger(MainWindow.class).debug("Shared recipe browser opened for Minecraft {} with authoring={}", version, editable);
        recipeStatus.textProperty().unbind();
        recipeStatus.textProperty().bind(recipes.statusSummaryProperty());
        final var recipeTip = new Tooltip();
        recipeTip.textProperty().bind(recipes.statusDetailsProperty());
        recipeStatus.setTooltip(recipeTip);
        recipes.resourceNavigation((kind, id) -> {
          select(kind == ResourceKind.CHEMICAL ? NavigationSection.CHEMICALS :
              kind == ResourceKind.FLUID ? NavigationSection.FLUIDS : NavigationSection.ITEMS);
          resources.showResource(kind, id);
        });
        editor.addListener(id -> Platform.runLater(() -> {
          if (!closed) updateProjectState();
        }));
        setBusy(false);
        select(NavigationSection.ITEMS);
        updateProjectState();
        final Path snapshotProject = projectFile;
        runtime.exportEvidence(() -> exportEvidence(snapshotProject));
        runtime.selectModpack(imported.modpack(), openingSavedProject || projectFile != null);
        runtime.addDiagnostic(new ResourceBrowserViewModel(result.registry()).modAudit(result.installedMods()));
        final String support = editable ? "" : format.isEmpty() ? " · Resources only. Recipe format unverified"
            : " · Static discovery only for Minecraft " + version;
        status.setText("Completed: " + result.registry().entries().size() + " resources, " + result.recipes().recipes().size()
            + " recipes · " + editor.conflicts().size() + " blocked changes" + support);
        notifications.show(editable && editor.conflicts().isEmpty() ? NotificationBanner.Kind.SUCCESS : NotificationBanner.Kind.WARNING, status.getText());
      }, failure -> finishError(false, "Restore project", failure));
    }));
  }

  private ExportWorkspace exportEvidence(final Path file) {
    if (file == null) return new ExportWorkspace();
    try {
      return exports.workspace(file).join();
    } catch (java.util.concurrent.CompletionException error) {
      org.slf4j.LoggerFactory.getLogger(MainWindow.class).warn("Export evidence unavailable for {}", file, error);
      return new ExportWorkspace();
    }
  }

  private ModpackImportResult withManualMinecraftVersion(final ModpackImportResult result) {
    final var pack = result.modpack();
    if (pack.minecraftVersion().known()) return result;
    final var dialog = new TextInputDialog();
    dialog.initOwner(workspace.getScene().getWindow());
    dialog.setTitle("Minecraft version");
    dialog.setHeaderText("Minecraft version could not be determined");
    dialog.setContentText("Enter the release number, or cancel to index resources only:");
    new UiTheme().apply(dialog.getDialogPane());
    final var input = dialog.getEditor().textProperty();
    dialog.getDialogPane().lookupButton(ButtonType.OK).disableProperty()
        .bind(javafx.beans.binding.Bindings.createBooleanBinding(
            () -> new MinecraftCompatibilityPolicy().parse(input.get().strip()).isEmpty(), input));
    return dialog.showAndWait().map(String::strip).map(version -> new ModpackImportResult(
        new ModpackDefinition(pack.selectedDirectory(), pack.gameDirectory(), pack.structure(),
            new MinecraftVersion(version, List.of("Manual selection")), pack.loader(), pack.jars()),
        result.diagnostics())).orElse(result);
  }

  private OperationProgressView progressView(final String title, final String path) {
    notifications.dismiss();
    final var view = new OperationProgressView(title, path, this::cancel);
    workspace.setCenter(view);
    return view;
  }

  private void update(final OperationProgressView view, final ImportProgress progress, final long request) {
    if (closed || request != generation || !busy) return;
    view.update(progress);
    status.setText(progress.stage());
  }

  private void cancel() {
    if (importing != null) importing.cancel();
    if (indexing != null) indexing.cancel();
  }

  private void setBusy(final boolean value) {
    busy = value;
    exportButton.setDisable(value || editor == null || !authoringSupported);
    openProjectButton.setDisable(value);
    saveProjectButton.setDisable(value || editor == null || !authoringSupported);
    importButton.setDisable(value);
    indexButton.setDisable(value || imported == null);
    diagnosticsButton.setDisable(value || imported == null);
    navigation.values().forEach(button -> button.setDisable(value && !runtimePreparing));
  }

  private void finishError(final boolean cancelled, final String action, final Throwable error) {
    setBusy(false);
    select(NavigationSection.PROJECTS);
    status.setText(action + (cancelled ? " cancelled" : " failed: " + error.getMessage()));
    if (!cancelled) {
      notifications.show(NotificationBanner.Kind.ERROR, action + " failed. Use Diagnostics or the logs for details.");
      workspace.setCenter(new EmptyStateView(action + " failed", rootMessage(error) + ". Use Import Modpack or Index resources to retry.", "Import Modpack", this::choose));
    } else {
      notifications.show(NotificationBanner.Kind.INFO, action + " cancelled");
    }
  }

  private void unsupportedVersion(final MinecraftCompatibilityPolicy.UnsupportedVersion error) {
    setBusy(false);
    select(NavigationSection.PROJECTS);
    status.setText("Unsupported Minecraft version");
    workspace.setCenter(new EmptyStateView("Unsupported Minecraft version", error.getMessage(), "Import Modpack", this::choose));
  }

  private void forItem(final ResourceLocation id, final boolean uses) {
    if (recipes == null) return;
    select(NavigationSection.RECIPES);
    recipes.forItem(id, uses);
  }

  private ResourceBrowserView createResources(final DiscoveryResult result) {
    return new ResourceBrowserView(result, textures, query -> {
      if (recipes == null) return;
      select(NavigationSection.RECIPES);
      recipes.forResource(query.kind(), query.id(), query.uses());
    },
        (entry, uses) -> editor != null && !(uses ? editor.effective().findRecipesUsing(entry.kind(), entry.id()) : editor.effective().findRecipesProducing(entry.kind(), entry.id())).isEmpty());
  }

  private void forForm(final MaterialDefinition.Form form) {
    select(switch (form.kind()) {
      case ITEM -> NavigationSection.ITEMS;
      case BLOCK -> NavigationSection.ITEMS;
      case FLUID -> NavigationSection.FLUIDS;
      case CHEMICAL -> NavigationSection.CHEMICALS;
    });
    resources.showResource(form.kind(), form.resourceId());
  }

  private void showDiagnostics() {
    final var area = new TextArea();
    area.setEditable(false);
    area.setWrapText(true);
    final var text = new StringBuilder("IMPORT\n");
    imported.diagnostics().forEach(d -> text.append(d).append("\n"));
    if (discovered != null) {
      text.append("\nSTATIC INDEX\n");
      discovered.diagnostics().forEach(d -> text.append(d).append("\n"));
    }
    area.setText(text.toString());
    area.positionCaret(0);
    workspace.setCenter(area);
    breadcrumb.setText("Diagnostics");
  }

  private void updateProjectState() {
    if (recipes != null) recipes.projectFile(projectFile);
    saveProjectButton.setDisable(busy || editor == null || !authoringSupported);
    exportButton.setDisable(busy || editor == null || !authoringSupported);
    if (editor != null)
      project.setText((projectFile == null ? "Unsaved project" : projectFile.getFileName().toString()) + (projectDirty() ? " *" : "") + " · " + editor.conflicts().size() + " conflicts");
  }

  private void confirmLeave(final Runnable continuation) {
    if (recipes != null && recipes.hasUncommittedDraft()) {
      recipes.leaveDraftFor(() -> confirmLeave(continuation));
      return;
    }
    if (!projectDirty()) {
      continuation.run();
      return;
    }
    final var save = new ButtonType("Save Project");
    final var discard = new ButtonType("Discard project changes");
    final var answer = new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION, "Project changes have not been saved to disk. Save before leaving to keep them.", save, discard, ButtonType.CANCEL)).showAndWait().orElse(ButtonType.CANCEL);
    if (answer == save) saveProject(continuation);
    else if (answer == discard) continuation.run();
  }

  private boolean projectDirty() {
    return editor != null && (editor.dirty() || projectSlotRoles.dirty() || projectSlotCapabilities.dirty());
  }

  private SlotCapabilityChecks newSlotCapabilities(final List<StoredSlotCapability> saved) {
    return new SlotCapabilityChecks(saved, () -> Platform.runLater(() -> {
      if (!closed) slotRolesChanged();
    }));
  }

  private void slotRolesChanged() {
    if (recipes != null) recipes.updateTracking();
    updateProjectState();
  }

  private void saveProject(final Runnable after) {
    if (editor == null || projectSaving || !authoringSupported) return;
    Path target = projectFile;
    if (target == null) {
      final var chooser = new FileChooser();
      chooser.setTitle("Save project outside the source modpack");
      chooser.setInitialFileName("project.json");
      chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Recipe Editor project", "*.json"));
      final var selected = chooser.showSaveDialog(stage);
      if (selected == null) return;
      target = selected.toPath();
    }
    final var destination = target;
    final var current = editor;
    final var snapshot = current.persistentSnapshot();
    final var document = ProjectDocument.capture(imported.modpack().selectedDirectory(), snapshot,
        projectSlotRoles.values(), projectSlotCapabilities.snapshot());
    projectSaving = true;
    setBusy(true);
    status.setText("Saving project...");
    persistence.save(destination, document).whenComplete((ignored, error) -> Platform.runLater(() -> {
      projectSaving = false;
      if (closed) return;
      setBusy(false);
      if (error != null) {
        status.setText("Project save failed");
        new UiTheme().apply(new Alert(Alert.AlertType.ERROR, rootMessage(error), ButtonType.OK)).showAndWait();
        return;
      }
      if (editor == current) {
        current.markPersisted(snapshot);
        projectSlotRoles.markSaved(document.slotRoles());
        projectSlotCapabilities.markSaved(document.slotCapabilities());
        projectFile = destination;
        recipes.updateTracking();
        updateProjectState();
      }
      status.setText("Project saved. Source JAR files unchanged.");
      notifications.show(NotificationBanner.Kind.SUCCESS, "Project saved to " + destination.getFileName());
      after.run();
    }));
  }

  private void openProject() {
    final var chooser = new FileChooser();
    chooser.setTitle("Open Recipe Editor project (or backup)");
    chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Project / backup", "*.json", "*.bak"));
    final var chosen = chooser.showOpenDialog(stage);
    if (chosen == null) return;
    setBusy(true);
    status.setText("Loading project...");
    persistence.load(chosen.toPath()).whenComplete((document, error) -> Platform.runLater(() -> {
      if (closed) return;
      if (error != null) {
        setBusy(false);
        new UiTheme().apply(new Alert(Alert.AlertType.ERROR, rootMessage(error), ButtonType.OK)).showAndWait();
        return;
      }
      pendingProject = document;
      pendingProjectFile = chosen.toPath();
      importDirectory(document.modpackDirectory());
    }));
  }

  private Path canonical(final Path path) {
    try {
      return path.toRealPath();
    } catch (java.io.IOException error) {
      throw new java.io.UncheckedIOException(error);
    }
  }

  private record RuntimeMerge(RegistryMergeService.Result registry, RecipeMergeService.Result recipes,
                              RuntimeRecipeCatalog.Catalog catalog,
                              List<dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine> machines,
                              String fingerprint, String validationFingerprint,
                              List<dev.recipeeditor.companionprotocol.ItemPreviewRequest> variantPreviews,
                              DiscoveryResult discovery,
                              RecipeDisplayNameResolver names, WorldRegistryIndex worldRegistry,
                              List<dev.recipeeditor.companionclient.RecipeTypeRegistry.Descriptor> recipeTypes) {
  }

  private void applyRuntime(final RuntimeData.Snapshot snapshot, final Path file) {
    if (busy || projectSaving) {
      runtime.addDiagnostic("Snapshot saved. A project operation is active; open this snapshot again after it finishes to merge.");
      runtime.collectionCatalogResult(snapshot, false);
      return;
    }
    if (imported == null || editor == null || discovered == null) {
      runtime.addDiagnostic("Snapshot retained. Import/open its matching Minecraft instance before merging with a project.");
      runtime.collectionCatalogResult(snapshot, false);
      return;
    }
    if (recipes != null && !recipes.allowLeaveDraft()) {
      runtime.addDiagnostic("Snapshot retained. Finish the open draft before applying it to the project.");
      runtime.collectionCatalogResult(snapshot, false);
      return;
    }
    final var pack = imported.modpack();
    final var source = discovered;
    final var current = editor;
    final var identity = new AppliedRuntime(current, snapshot.snapshotId(), snapshot.environment().generation(),
        file.toAbsolutePath().normalize(), snapshot.recipes());
    final var performance = org.slf4j.LoggerFactory.getLogger("dev.recipeeditor.performance.Recipes");
    if (identity.equals(appliedRuntime)) {
      performance.debug("Runtime recipe catalog cache hit: snapshot={}", snapshot.snapshotId());
      runtime.collectionCatalogResult(snapshot, true);
      return;
    }
    final long preparationStarted = System.nanoTime();
    final long heapBeforeCatalog = RuntimeIntegrationView.usedHeap();
    runtimePreparing = true;
    recipes.runtimePreparing(true);
    final long request = generation;
    setBusy(true);
    editorTasks.submit(() -> {
      if (!Path.of(snapshot.environment().sourceInstance()).toAbsolutePath().normalize().equals(pack.gameDirectory().toAbsolutePath().normalize()) || !canonical(Path.of(snapshot.environment().sourceInstance())).equals(canonical(pack.gameDirectory())))
        throw new IllegalArgumentException("Runtime source instance differs from imported game directory; merge refused");
      if (!snapshot.environment().minecraftVersion().equals(pack.minecraftVersion().value()) || !snapshot.environment().loader().equals(pack.loader().type().name()) || !snapshot.environment().loaderVersion().equals(pack.loader().version()))
        throw new IllegalArgumentException("Runtime Minecraft/loader version differs from imported metadata; re-import the matching instance");
      final var actualVersions = snapshot.mods().stream().collect(java.util.stream.Collectors.toMap(dev.recipeeditor.companionprotocol.RuntimeData.Mod::id, dev.recipeeditor.companionprotocol.RuntimeData.Mod::version));
      for (final var mod : pack.mods()) {
        final var metadata = mod.metadata();
        if (metadata.id().equals("mre_companion")) continue;
        final String version = metadata.version();
        if (!version.equals("UNKNOWN") && !version.contains("${") && !version.equals(actualVersions.get(metadata.id())))
          throw new IllegalArgumentException("Runtime mod list differs from imported metadata: " + metadata.id() + ". Re-import the matching running instance.");
      }
      final var registry = new RegistryMergeService().merge(source.registry(), snapshot, file);
      final var resourceLog = org.slf4j.LoggerFactory.getLogger(RegistryMergeService.class);
      final var relationships = new dev.recipeeditor.registry.BlockItemRelationships(registry.preferred());
      resourceLog.info("Registry validation complete: {} items, {} blocks, {} block-only registrations, {} fluids",
          registry.preferred().entries(ResourceKind.ITEM).size(), registry.preferred().entries(ResourceKind.BLOCK).size(),
          registry.preferred().entries(ResourceKind.BLOCK).stream().filter(entry -> relationships.hasNoItem(entry.id())).count(),
          registry.preferred().entries(ResourceKind.FLUID).size());
      resourceLog.debug("Registry exclusions: {} unconfirmed static candidates, namespace choices {}",
          registry.diagnostics().stream().filter(message -> message.startsWith("STATIC_UNCONFIRMED")).count(), source.installedMods().filterIds());
      final var recipes = new RecipeMergeService().merge(current.originals(), snapshot);
      final long normalizationStarted = System.nanoTime();
      final var catalog = runtimeCatalog.prepare(recipes, snapshot, registry.runtimeTags(), current.validator(),
          dev.recipeeditor.integrations.api.IntegrationContext.from(pack), current.persistentSnapshot(), current.authoringBases(),
          exportEvidence(projectFile));
      performance.debug("Runtime recipe normalization and indexing: recipes={}, elapsedMs={}", snapshot.recipes().size(),
          java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - normalizationStarted));
      final String fingerprint = previewFingerprint(pack, file, snapshot);
      final String validationFingerprint = slotValidationFingerprint(pack, snapshot);
      current.applyRuntimeCatalog(registry.preferred(), catalog.visible(), catalog.authorable(), catalog.incompatible(), catalog.externalRuntimeIds(),
          snapshot.environment().sourceInstance() + " @ " + snapshot.environment().collectedAt());
      final var machines = new dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog().load(snapshot);
      final var unified = new DiscoveryResult(source.selectedRoot(), registry.preferred(), new RecipeIndex(source.recipes().recipes(),
          registry.runtimeTags()), source.diagnostics(), source.elapsedMillis(), source.installedMods());
      return new RuntimeMerge(registry, recipes, catalog, machines, fingerprint, validationFingerprint,
          new RecipePreviewVariants().collect(current.effective().recipes(), catalog.visible().recipes()),
          unified, RecipeBrowserView.names(unified, machines, snapshot.registries()),
          WorldRegistryIndex.build(unified.registry(), snapshot, java.util.Locale.getDefault().getLanguage().equals("ru") ? "ru_ru" : "en_us"),
          new dev.recipeeditor.companionclient.RecipeTypeRegistry().discover(snapshot));
    }, merged -> {
      runtimePreparing = false;
      setBusy(false);
      if (closed || request != generation || editor != current) return;
      appliedRuntime = identity;
      recipes.runtimePreparing(false);
      dev.recipeeditor.ui.rendering.InventoryPreviewProvider.shared().bindSnapshot(merged.registry().preferred(), snapshot, merged.fingerprint(), merged.variantPreviews());
      runtime.previewCatalogBound();
      final var unified = merged.discovery();
      final var mountedResources = java.util.stream.Stream.of(NavigationSection.ITEMS, NavigationSection.FLUIDS, NavigationSection.CHEMICALS, NavigationSection.MATERIALS)
          .filter(section -> navigation.get(section).isSelected()).findFirst();
      if (resources != null) resources.deactivate();
      if (materials != null) materials.deactivate();
      resources = createResources(unified);
      materials = new MaterialsBrowserView(unified, textures, this::forForm);
      mountedResources.ifPresent(this::select);
      recipes.runtimeRegistries(merged.worldRegistry(), merged.recipeTypes());
      recipes.dynamicValidation((id, raw) -> runtime.validateRecipe(snapshot, id, raw), runtime::recipeValidationAvailable,
          merged.validationFingerprint());
      recipes.runtime(merged.catalog(), unified, merged.machines(), merged.names());
      RuntimeIntegrationView.logHeap("catalog mounted", heapBeforeCatalog);
      runtime.collectionCatalogResult(snapshot, true);
      performance.info("Runtime recipe catalog mounted: recipes={}, preparationMs={}", snapshot.recipes().size(),
          java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - preparationStarted));
      runtime.addDiagnostic(new ResourceBrowserViewModel(unified.registry()).modAudit(unified.installedMods()));
      runtime.enableRecipeCreation(snapshot, serializer -> {
        if (!busy && editor == current && recipes != null) {
          select(NavigationSection.RECIPES);
          recipes.createFromRuntime(serializer);
        }
      });
      runtime.addDiagnostic("Runtime merged for matching instance. Static definitions and all persistent/unsaved project changes retained; " + current.conflicts().size() + " changes require conflict review. Undo history is reset only if new runtime conflicts were quarantined.");
      runtime.addDiagnostics(merged.registry().diagnostics());
      runtime.addDiagnostics(merged.recipes().diagnostics().stream().filter(message -> message.contains("differ") || message.contains("absent")).toList());
      updateProjectState();
      status.setText("Runtime snapshot merged: " + snapshot.recipes().size() + " recipes. Supported recipes use project drafts.");
    }, failure -> {
      runtimePreparing = false;
      setBusy(false);
      if (recipes != null) recipes.runtimePreparing(false);
      runtime.addDiagnostic("Merge blocked: " + rootMessage(failure) + ". Snapshot remains available in Runtime.");
      runtime.collectionCatalogResult(snapshot, false);
    });
  }

  private String previewFingerprint(final ModpackDefinition pack, final Path file, final dev.recipeeditor.companionprotocol.RuntimeData.Snapshot snapshot) {
    if (file.getFileName().toString().equals("snapshot.db") && file.getParent() != null) {
      final String directory = file.getParent().getFileName().toString();
      if (directory.matches("[0-9a-f]{64}")) {
        final String prefix = dev.recipeeditor.companionclient.SnapshotLifecycle.PREVIOUS_PREVIEW_FINGERPRINT;
        return snapshot.diagnostics().stream().filter(note -> note.startsWith(prefix)).map(note -> note.substring(prefix.length()))
            .filter(value -> value.matches("[0-9a-f]{64}")).findFirst().orElse(directory);
      }
    }
    try {
      return ModpackFingerprint.calculate(pack).value();
    } catch (java.io.IOException failure) {
      throw new java.io.UncheckedIOException("Cannot fingerprint preview cache", failure);
    }
  }

  private String slotValidationFingerprint(final ModpackDefinition pack, final RuntimeData.Snapshot snapshot) {
    try {
      final String identity = ModpackFingerprint.calculate(pack).value() + "\n" + new DynamicRecipeSource().scope(pack)
          + "\n" + snapshot.environment().companionVersion();
      return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
          .digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (java.io.IOException invalid) {
      org.slf4j.LoggerFactory.getLogger(MainWindow.class).warn("Could not verify the offline slot-check fingerprint", invalid);
      return "";
    } catch (java.security.NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  private void openExport(final RecipeDefinition selected, final ExportFormat format) {
    if (editor == null || busy || !authoringSupported) return;
    final boolean draft = recipes != null && recipes.hasUncommittedDraft();
    if (draft || editor.dirty()) {
      final var save = new ButtonType("Save and Export", ButtonBar.ButtonData.OK_DONE);
      final var dialog = new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION,
          draft && !recipes.canSaveDraftForExport()
              ? "Finish or correct the current recipe draft before exporting."
              : "You have unsaved recipe changes. Save them to the project before exporting.",
          save, ButtonType.CANCEL));
      dialog.initOwner(stage);
      dialog.getDialogPane().lookupButton(save).setDisable(draft && !recipes.canSaveDraftForExport());
      if (dialog.showAndWait().orElse(ButtonType.CANCEL) == save) {
        final Runnable persist = () -> saveProject(() -> openExport(selected, format));
        if (draft) recipes.saveDraftForExport(persist);
        else persist.run();
      }
      return;
    }
    if (projectFile == null) {
      saveProject(() -> openExport(selected, format));
      return;
    }
    final var current = editor;
    final var file = projectFile;
    final var pack = imported.modpack();
    final long request = generation;
    setBusy(true);
    status.setText("Loading saved project for export...");
    persistence.load(file).thenCombine(exports.workspace(file), (document, workspace) -> {
      if (!document.modpackDirectory().toAbsolutePath().normalize().equals(pack.selectedDirectory().toAbsolutePath().normalize()))
        throw new IllegalStateException("Saved project references a different modpack; re-open it before export");
      return new Object[]{document, workspace};
    }).thenCombine(runtime.gregTechExportSchemas(), (loaded, schemas) -> Map.entry(loaded, schemas)).whenComplete((inputs, error) -> Platform.runLater(() -> {
      if (closed || request != generation) return;
      if (error != null) {
        setBusy(false);
        new UiTheme().apply(new Alert(Alert.AlertType.ERROR, rootMessage(error), ButtonType.OK)).showAndWait();
        return;
      }
      final var loaded = inputs.getKey();
      editorTasks.submit(() -> current.reconcileSaved(((ProjectDocument) loaded[0]).materialize(current.validator(), file)), saved -> {
        setBusy(false);
        if (closed || request != generation) return;
        org.slf4j.LoggerFactory.getLogger(MainWindow.class).debug("Loaded {} saved recipe changes for export", saved.changes().size());
        final var copies = new ArrayList<RecipeDefinition>();
        if (selected != null && !saved.changes().containsKey(selected.id())) {
          final var originals = current.originals().findById(selected.id());
          if (current.snapshot().changes().containsKey(selected.id()) || originals.size() != 1) {
            new UiTheme().apply(new Alert(Alert.AlertType.WARNING, "This recipe has unsaved changes, no original, or ambiguous sources. Save the project or select one unambiguous unchanged recipe before export.", ButtonType.OK)).showAndWait();
            return;
          }
          if (new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION, "Export an explicit unchanged copy of " + selected.id() + "? This does not add a project change. The original ID is preserved.", ButtonType.YES, ButtonType.NO)).showAndWait().orElse(ButtonType.NO) != ButtonType.YES)
            return;
          copies.add(originals.getFirst());
        }
        final var blocked = current.conflicts().stream().map(SourceConflict::recipeId).collect(java.util.stream.Collectors.toSet());
        final var wizard = new ExportWizard(stage, exports, pack, current.authoringBases(), saved, file, blocked,
            (ExportWorkspace) loaded[1], selected == null ? Set.of() : Set.of(selected.id()), format, copies, openDirectory, inputs.getValue());
        wizard.unverifiedValidation(runtime::recipeValidationAvailable, runtime::validateRecipeForExport);
        runtime.gregTechSnapshot().ifPresent(snapshot -> wizard.generatedRecipeWarnings(snapshot.recipes()));
        wizard.runtimeVerification(() -> runtime.collectForExportVerification(pack.gameDirectory()));
        wizard.sourceConflicts(current.conflicts(), id -> {
          if (recipes != null && recipes.reviewConflict(id, stage)) openExport(selected, format);
        });
        if (recipes != null) recipes.exportPresentation(wizard, textures);
        wizard.show();
        status.setText("Export uses the project snapshot saved on disk. Unsaved edits are excluded.");
      }, failure -> {
        setBusy(false);
        new UiTheme().apply(new Alert(Alert.AlertType.ERROR, rootMessage(failure), ButtonType.OK)).showAndWait();
      });
    }));
  }

  private String rootMessage(final Throwable failure) {
    Throwable current = failure;
    while (current.getCause() != null) current = current.getCause();
    return current.getMessage();
  }
}
