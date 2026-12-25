package dev.recipeeditor.ui;

import dev.recipeeditor.companionclient.*;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ApplicationDirectories;
import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.companionclient.update.GitHubUpdates;
import dev.recipeeditor.companionclient.update.SemanticVersion;
import dev.recipeeditor.ui.rendering.InventoryPreviewProvider;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public final class RuntimeIntegrationView extends BorderPane implements AutoCloseable {
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(RuntimeIntegrationView.class);
  private java.util.function.BooleanSupplier openRecipes = () -> false;
  private final InventoryPreviewProvider previews;
  private final ExecutorService previewCollection = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
      new ArrayBlockingQueue<>(1), Thread.ofVirtual().name("preview-collection", 0).factory());

  private enum CollectionState {IDLE, PREPARING, COLLECTING, PAUSED, WAITING_FOR_CLIENT, RECONNECTING, COMPLETED, COMPLETED_WITH_ERRORS, CANCELLED, FAILED}

  private CollectionState collectionState = CollectionState.IDLE;
  private InventoryPreviewProvider.CollectionMode interruptedMode;
  private boolean reconnecting, automaticRecoveryUsed;
  private volatile boolean collectionPaused, collectionCancelled;
  private boolean collecting;
  private boolean previewCatalogBound, validateNewCatalog;
  private final Label collectionStage = new Label();
  private long collectionStarted;
  private boolean waitingForCatalog;
  private long viewerStarted;
  private long previewCatalogRevision;
  private String lastRepairContext = "";
  private static final String AUTO_REPAIR_PREFERENCE = "repairMissingPreviewsAfterConnecting";
  private final java.util.prefs.Preferences previewPreferences = java.util.prefs.Preferences.userNodeForPackage(RuntimeIntegrationView.class);
  private final CheckBox autoRepair = new CheckBox("Repair missing previews after connecting");
  private final Label coverageStatus = new Label("Open a compatible Runtime Snapshot to measure preview coverage.");
  private final ProgressBar coverageProgress = new ProgressBar(0);
  private final Label collectionStatus = new Label("Preview Collection · IDLE");
  private final Button pause = new Button("Pause"), resume = new Button("Resume"), stop = new Button("Cancel");
  private final TextArea coverageBreakdown = new TextArea();
  private final java.util.List<Button> collectors = new ArrayList<>();

  void openRecipes(final java.util.function.BooleanSupplier action) {
    openRecipes = Objects.requireNonNull(action);
  }

  private final CompanionConnectionService connection;
  private final RuntimeSnapshotService snapshots;
  private final ExecutorService storage = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("runtime-storage", 0).factory());
  private final BiConsumer<RuntimeData.Snapshot, Path> apply;
  private final TextField session = new TextField();
  private final Label status = new Label("DISCONNECTED"), environment = new Label("No runtime environment received"), counts = new Label("No complete snapshot"), lastSync = new Label("Last sync: not available");
  private final TextArea diagnostics = new TextArea();
  private final ProgressBar progress = new ProgressBar(0);
  private final Button connect = new Button("Connect"), disconnect = new Button("Disconnect"), sync = new Button("Collect All Runtime Data"), cancel = new Button("Cancel Sync"), view = new Button("View Snapshot"), load = new Button("Open Snapshot");
  private final TableView<RuntimeData.Registry> registries = new TableView<>();
  private final Label previewAvailability = new Label();
  private final Label snapshotStatus = new Label("Snapshot: NOT_AVAILABLE");
  private static final String KEEP_CACHE_BACKUPS = "keepRuntimeCacheUpgradeBackups";
  private static final String CACHE_GENERATIONS = "runtimeCacheGenerations";
  private final Label cacheMaintenance = new Label();
  private final Button optimizeCache = new Button("Optimize cache");
  private final CheckBox keepCacheBackups = new CheckBox("Keep verified backups indefinitely");
  private final Spinner<Integer> cacheGenerations = new Spinner<>(1, 10, SqliteSnapshotStore.DEFAULT_GENERATIONS);
  private final SqliteSnapshotStore store = new SqliteSnapshotStore(ApplicationDirectories.current().cache(),
      () -> previewPreferences.getBoolean(KEEP_CACHE_BACKUPS, false),
      () -> previewPreferences.getInt(CACHE_GENERATIONS, SqliteSnapshotStore.DEFAULT_GENERATIONS),
      message -> Platform.runLater(() -> {
        if (!this.closed) cacheMaintenance.setText(message);
      }));
  private final SnapshotLifecycle lifecycle = new SnapshotLifecycle(store);
  private final RecipeTypeCatalogView recipeTypes = new RecipeTypeCatalogView();
  private final TableView<RecipeViewerCoverage.Row> viewerCoverage = new TableView<>();
  private final Label viewerCoverageSummary = new Label("Open a snapshot to measure recipe viewer coverage.");
  private final Label viewerAvailability = new Label();
  private final Button offline = new Button("Open Cached Snapshot");
  private final Button retryViewer = new Button("Retry Recipe Viewers");
  private final Button refreshGregTech = new Button("Refresh GregTech Data");
  private final Button installCompanion = new Button("Install Companion");
  private final Button remoteCompanion = new Button("Companion Unavailable");
  private final Button fetchReleases = new Button("Check Companion updates");
  private final Label remoteVersion = new Label("Available Companion: —");
  private GitHubUpdates updateService;
  private List<GitHubUpdates.Release> onlineReleases = List.of();
  private GitHubUpdates.Artifact remoteArtifact;
  private CompanionArtifacts.Artifact stagedCompanion;
  private String remoteFailure = "";
  private final Label bundledCompanion = new Label("Import a project to select a Companion.");
  private final CompanionArtifacts artifacts = new CompanionArtifacts();
  private final CompanionInstallation installation = new CompanionInstallation();
  private final javafx.animation.Timeline companionRefresh = new javafx.animation.Timeline();
  private CompanionArtifacts.Artifact selectedArtifact;
  private CompanionInstallation.Status installationStatus;
  private boolean checkingInstallation, restartRequired, installingCompanion;
  private String installationFailure = "";
  private volatile ModpackDefinition pack;
  private java.util.function.Consumer<ModpackDefinition> companionMetadataChanged = ignored -> {};

  void onCompanionMetadataChanged(final java.util.function.Consumer<ModpackDefinition> listener) {
    companionMetadataChanged = listener;
  }
  private volatile java.util.function.Supplier<dev.recipeeditor.exporters.ExportWorkspace> exportEvidence =
      dev.recipeeditor.exporters.ExportWorkspace::new;

  void exportEvidence(final java.util.function.Supplier<dev.recipeeditor.exporters.ExportWorkspace> evidence) {
    exportEvidence = evidence;
  }

  private ModpackFingerprint verifiedPreviousFingerprint(final ModpackDefinition selected, final ModpackFingerprint current)
      throws IOException {
    final var legacy = ModpackFingerprint.legacy(selected, Map.of());
    if (!legacy.equals(current) && java.nio.file.Files.isRegularFile(store.database(legacy))) return legacy;
    final var prior = exportEvidence.get().verifiedSnapshotBase(selected.gameDirectory());
    if (prior.isEmpty()) return current;
    final var previous = ModpackFingerprint.calculate(selected, prior);
    if (java.nio.file.Files.isRegularFile(store.database(previous))) return previous;
    return ModpackFingerprint.legacy(selected, prior);
  }
  private long inspectionRevision;
  private CompletableFuture<?> previewRequest;
  private java.util.function.Consumer<CompanionConnectionStatus> previewListener;
  private RuntimeData.Snapshot snapshot;
  private Path snapshotFile;
  private boolean busy, closed;

  boolean recipeValidationAvailable() {
    return connection.recipeValidationAvailable(snapshot);
  }

  java.util.concurrent.CompletableFuture<String> validateRecipeForExport(final String id, final String json) {
    return snapshot == null ? java.util.concurrent.CompletableFuture.completedFuture("Collect a matching runtime snapshot first")
        : validateRecipe(snapshot, id, json);
  }

  java.util.concurrent.CompletableFuture<String> validateRecipe(final RuntimeData.Snapshot snapshot, final String id, final String json) {
    return connection.validateRecipe(snapshot, id, json);
  }

  java.util.concurrent.CompletableFuture<RuntimeData.Snapshot> collectForExportVerification(final Path expectedGame) {
    if (!connection.recipeValidationAvailable())
      return java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("Connect to the matching Minecraft world first"));
    final var selected = pack;
    return connection.synchronizeBase(ignored -> {}).thenApply(fresh -> {
      try {
        if (!Path.of(fresh.environment().sourceInstance()).toRealPath().equals(expectedGame.toRealPath()))
          throw new IllegalStateException("Connected Minecraft belongs to another instance");
        if (selected != pack) throw new CancellationException("Project changed");
        return fresh;
      } catch (java.io.IOException invalid) {
        throw new java.util.concurrent.CompletionException(invalid);
      }
    });
  }

  public RuntimeIntegrationView(final CompanionConnectionService connection, final RuntimeSnapshotService snapshots, final BiConsumer<RuntimeData.Snapshot, Path> apply) {
    this(connection, snapshots, apply, InventoryPreviewProvider.shared());
  }

  RuntimeIntegrationView(final CompanionConnectionService connection, final RuntimeSnapshotService snapshots,
                         final BiConsumer<RuntimeData.Snapshot, Path> apply, final InventoryPreviewProvider previews) {
    this.connection = connection;
    this.snapshots = snapshots;
    this.apply = apply;
    this.previews = previews;
    getStyleClass().add("workspace-view");
    session.setPromptText("Minecraft config/mre_companion/session.json — token is read privately, never displayed");
    HBox.setHgrow(session, Priority.ALWAYS);
    final var browse = new Button("Session File…");
    browse.setOnAction(e -> {
      final var chooser = new FileChooser();
      chooser.setTitle("Select Companion session.json in the chosen Minecraft instance");
      final var file = chooser.showOpenDialog(getScene().getWindow());
      if (file != null) session.setText(file.toString());
    });
    connect.setOnAction(e -> {
      try {
        busy(true);
        final var selected = pack;
        final var file = Path.of(session.getText());
        (selected == null ? connection.connect(file) : connection.connectToProject(file, selected)).whenComplete((done, error) -> Platform.runLater(() -> {
          if (closed || pack != selected) return;
          busy(false);
          if (error != null) error(error);
        }));
      } catch (RuntimeException failure) {
        busy(false);
        error(failure);
      }
    });
    disconnect.setOnAction(e -> connection.disconnect());
    cancel.setOnAction(e -> connection.cancelSynchronization());
    sync.setOnAction(e -> synchronize());
    retryViewer.setOnAction(e -> retryViewer());
    view.setDisable(true);
    view.setOnAction(e -> showSnapshot());
    load.setOnAction(e -> openPortableSnapshot());
    progress.setMaxWidth(Double.MAX_VALUE);
    diagnostics.setEditable(false);
    offline.setOnAction(event -> openCached());
    optimizeCache.setOnAction(event -> optimizeCache());
    keepCacheBackups.setSelected(previewPreferences.getBoolean(KEEP_CACHE_BACKUPS, false));
    keepCacheBackups.selectedProperty().addListener((ignored, previous, selected) ->
        previewPreferences.putBoolean(KEEP_CACHE_BACKUPS, selected));
    keepCacheBackups.setTooltip(new Tooltip("Verified backups expire after 7 days during cache maintenance. Failed upgrades retain their backups."));
    cacheGenerations.getValueFactory().setValue(Math.clamp(previewPreferences.getInt(CACHE_GENERATIONS,
        SqliteSnapshotStore.DEFAULT_GENERATIONS), 1, 10));
    cacheGenerations.valueProperty().addListener((ignored, previous, value) -> previewPreferences.putInt(CACHE_GENERATIONS, value));
    cacheMaintenance.setWrapText(true);
    cacheMaintenance.setManaged(false);
    cacheMaintenance.textProperty().addListener((ignored, previous, text) -> cacheMaintenance.setManaged(!text.isBlank()));
    refreshGregTech.setOnAction(event -> refreshGregTech());
    companionRefresh.setCycleCount(javafx.animation.Animation.INDEFINITE);
    companionRefresh.getKeyFrames().add(new javafx.animation.KeyFrame(javafx.util.Duration.seconds(3),
        event -> refreshInstallation(false)));
    visibleProperty().addListener((obs, before, visible) -> monitorInstallation());
    sceneProperty().addListener((obs, before, scene) -> monitorInstallation());
    installCompanion.setOnAction(event -> installBundledCompanion());
    remoteCompanion.setOnAction(event -> downloadCompanion());
    final var cacheRetention = new HBox(6, new Label("Cache generations"), cacheGenerations);
    final var actions = new FlowPane(installCompanion, connect, disconnect, sync, retryViewer, refreshGregTech, cancel, load, offline, view, optimizeCache, cacheRetention, keepCacheBackups);
    actions.getStyleClass().add("filter-row");
    final var top = new VBox(new Label("Runtime connection · read only / localhost"), bundledCompanion,
        new HBox(8, remoteVersion, fetchReleases, remoteCompanion), new HBox(10, session, browse),
        status, snapshotStatus, previewAvailability, environment, actions, cacheMaintenance, collectionStage, progress, counts, lastSync);
    top.getStyleClass().add("view-header");
    setTop(top);
    snapshotStatus.setWrapText(true);
    status.setWrapText(true);
    environment.setWrapText(true);
    counts.setWrapText(true);
    lastSync.setWrapText(true);
    previewAvailability.setWrapText(true);
    registries.setPlaceholder(new EmptyStateView("No runtime snapshot", "Select the Companion session file, connect and synchronize with an open Minecraft world, or open a previously saved snapshot. Static project data remains available."));
    registries.getColumns().add(column("Registry", r -> r.kind().name(), 140));
    registries.getColumns().add(column("ID", RuntimeData.Registry::id, 300));
    registries.getColumns().add(column("Display name", RuntimeData.Registry::displayName, 250));
    registries.getColumns().add(column("Runtime class", RuntimeData.Registry::runtimeClass, 380));
    final var registryDetails = new TextArea();
    registryDetails.setEditable(false);
    registries.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> registryDetails.setText(b == null ? "" : b.metadata() + "\nBlockState property descriptors: " + b.stateProperties() + "\nConfirmed only in snapshot " + snapshot.snapshotId() + " @ " + snapshot.environment().collectedAt()));
    final var registryTab = new Tab("Runtime Registry", new SplitPane(registries, registryDetails));
    registryTab.setClosable(false);
    final var diagnosticTab = new Tab("Diagnostics", diagnostics);
    diagnosticTab.setClosable(false);
    final var typeTab = new Tab("Recipe Types", recipeTypes);
    typeTab.setClosable(false);
    setCenter(new TabPane(registryTab, typeTab, viewerCoverageTab(), clientPreviewTab(previews), previewCollectionTab(), diagnosticTab));
    previews.revisionProperty().addListener((javafx.beans.WeakInvalidationListener) new javafx.beans.WeakInvalidationListener(previewRevision));
    connection.addListener(value -> Platform.runLater(() -> {
      if (!closed) {
        if (snapshot == null && value == CompanionConnectionStatus.CONNECTED)
          environment.setText("Companion " + connection.companionVersion() + " authenticated. Open a world and synchronize for environment details.");
        status.setText(value + " — " + (snapshot == null ? "no snapshot" : "snapshot is historical evidence from " + snapshot.environment().collectedAt()));
        buttons();
        updateViewerAvailability();
        if (value == CompanionConnectionStatus.CONNECTED) collectPendingViewer();
      }
    }));
    buttons();
  }

  private Tab viewerCoverageTab() {
    viewerCoverage.getColumns().add(viewerColumn("Recipe type", RecipeViewerCoverage.Row::type));
    viewerCoverage.getColumns().add(viewerColumn("Observed sources", RecipeViewerCoverage.Row::sources));
    viewerCoverage.getColumns().add(viewerColumn("With EMI alone", RecipeViewerCoverage.Row::emi));
    viewerCoverage.getColumns().add(viewerColumn("With JEI alone", RecipeViewerCoverage.Row::jei));
    viewerCoverage.getColumns().add(viewerColumn("Accumulated", RecipeViewerCoverage.Row::either));
    viewerCoverage.getColumns().add(viewerColumn("Neither", RecipeViewerCoverage.Row::missing));
    viewerCoverage.getColumns().add(viewerColumn("Next collection", row -> row.guidance(installedViewers())));
    viewerCoverage.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    final var content = new VBox(8, viewerAvailability, viewerCoverageSummary, viewerCoverage);
    VBox.setVgrow(viewerCoverage, Priority.ALWAYS);
    final var tab = new Tab("Recipe Viewer Coverage", content);
    tab.setClosable(false);
    updateViewerAvailability();
    return tab;
  }

  private <T> TableColumn<RecipeViewerCoverage.Row, T> viewerColumn(
      final String title, final java.util.function.Function<RecipeViewerCoverage.Row, T> value) {
    final var column = new TableColumn<RecipeViewerCoverage.Row, T>(title);
    column.setCellValueFactory(cell -> new javafx.beans.property.ReadOnlyObjectWrapper<>(value.apply(cell.getValue())));
    return column;
  }

  private Set<String> installedViewers() {
    final var ids = snapshot != null ? snapshot.mods().stream().map(RuntimeData.Mod::id)
        : pack == null ? java.util.stream.Stream.<String>empty() : pack.mods().stream().map(mod -> mod.metadata().id());
    return ids.filter(id -> id.equals("emi") || id.equals("jei")).collect(java.util.stream.Collectors.toUnmodifiableSet());
  }

  private void updateViewerAvailability() {
    final String available = installedViewers().stream().sorted().map(id -> id.toUpperCase(Locale.ROOT))
        .collect(java.util.stream.Collectors.joining(", "));
    final String live = connection.viewerStatus();
    viewerAvailability.setText((snapshot == null ? "Imported pack: " : "Snapshot mod list: ")
        + (available.isEmpty() ? "no EMI or JEI detected" : available)
        + (connection.viewerDiscoveryAvailable() ? " · Companion checks EMI and JEI" : "")
        + " · " + (live.isBlank() ? "No live viewer reported by Companion" : live));
    viewerCoverage.refresh();
  }

  private final javafx.beans.InvalidationListener previewRevision = ignored -> {
    if (!closed) {
      buttons();
      startPreviewWork();
    }
  };

  private Tab previewCollectionTab() {
    coverageStatus.setWrapText(true);
    coverageProgress.setMaxWidth(Double.MAX_VALUE);
    coverageBreakdown.setEditable(false);
    autoRepair.setSelected(previewPreferences.getBoolean(AUTO_REPAIR_PREFERENCE, true));
    autoRepair.selectedProperty().addListener((observable, previous, selected) -> {
      previewPreferences.putBoolean(AUTO_REPAIR_PREFERENCE, selected);
      if (selected) {
        lastRepairContext = "";
        startPreviewWork();
      }
    });
    collectionStatus.setWrapText(true);
    final var actions = new FlowPane(8, 8);
    final var names = List.of("Collect All Missing Previews", "Retry Failed Previews", "Refresh Incompatible Previews", "Validate Preview Cache", "Refresh Localized Names");
    for (final var mode : InventoryPreviewProvider.CollectionMode.values()) {
      final var button = new Button(names.get(mode.ordinal()));
      collectors.add(button);
      actions.getChildren().add(button);
      button.setOnAction(event -> {
        if (mode != InventoryPreviewProvider.CollectionMode.VALIDATE) automaticRecoveryUsed = false;
        startCollection(mode);
      });
    }
    pause.setOnAction(event -> {
      collectionPaused = true;
      setCollectionState(CollectionState.PAUSED, "Paused by user");
      buttons();
    });
    resume.setOnAction(event -> resumePreviewCollection());
    stop.setOnAction(event -> {
      collectionCancelled = true;
      collectionPaused = false;
      interruptedMode = null;
      lastRepairContext = previews.collectionContext().orElse("");
      setCollectionState(CollectionState.CANCELLED, "Saved previews retained");
      buttons();
    });
    actions.getChildren().addAll(pause, resume, stop);
    final var content = new VBox(12, actions, autoRepair, collectionStatus, coverageProgress, coverageStatus, coverageBreakdown);
    VBox.setVgrow(coverageBreakdown, Priority.ALWAYS);
    final var tab = new Tab("Preview Cache", content);
    tab.setClosable(false);
    return tab;
  }

  void previewCatalogBound() {
    previewCatalogRevision++;
    previewCatalogBound = true;
    validateNewCatalog = true;
    collectionCancelled = true;
    lastRepairContext = "";
    if (interruptedMode != null)
      setCollectionState(CollectionState.PAUSED, "Saved previews retained · Connect a compatible client and use Resume");
    startPreviewWork();
  }

  private void startPreviewWork() {
    if (closed || !previewCatalogBound) return;
    final var live = previews.collectionContext();
    if (live.isEmpty()) lastRepairContext = "";
    if (busy || collecting || reconnecting) return;
    if (autoRepair.isSelected() && (interruptedMode == null || interruptedMode == InventoryPreviewProvider.CollectionMode.MISSING)
        && live.isPresent() && !live.get().equals(lastRepairContext)) {
      validateNewCatalog = false;
      automaticRecoveryUsed = false;
      startCollection(InventoryPreviewProvider.CollectionMode.MISSING);
    } else if (validateNewCatalog && interruptedMode == null) {
      validateNewCatalog = false;
      startCollection(InventoryPreviewProvider.CollectionMode.VALIDATE);
    }
  }

  private void startCollection(final InventoryPreviewProvider.CollectionMode mode) {
    if (closed || collecting || reconnecting || busy || !previewCatalogBound) return;
    if (mode != InventoryPreviewProvider.CollectionMode.VALIDATE) {
      final var blocker = previews.collectionBlocker();
      if (blocker.isPresent()) {
        interruptedMode = mode;
        setCollectionState(CollectionState.WAITING_FOR_CLIENT, blocker.get());
        buttons();
        return;
      }
      interruptedMode = null;
    }
    if (mode == InventoryPreviewProvider.CollectionMode.MISSING)
      previews.collectionContext().ifPresent(context -> lastRepairContext = context);
    collecting = true;
    collectionPaused = false;
    collectionCancelled = false;
    coverageProgress.setProgress(-1);
    setCollectionState(CollectionState.PREPARING, "Checking saved previews");
    final long request = previewCatalogRevision;
    final String sessionAtStart = connection.previewSessionId();
    buttons();
    CompletableFuture.supplyAsync(() -> {
      try {
        return previews.collect(mode, () -> collectionPaused, () -> collectionCancelled, report -> Platform.runLater(() -> {
          if (!closed && request == previewCatalogRevision) {
            if (!collectionPaused && !collectionCancelled) setCollectionState(CollectionState.COLLECTING, "");
            showCoverage(report, false);
          }
        }));
      } catch (Exception failure) {
        throw new CompletionException(failure);
      }
    }, previewCollection).whenComplete((report, failure) -> Platform.runLater(() -> {
      collecting = false;
      if (closed) return;
      if (request == previewCatalogRevision) {
        if (collectionCancelled) setCollectionState(CollectionState.CANCELLED, "Saved previews retained");
        else if (failure == null) {
          showCoverage(report, true);
          setCollectionState(interruptedMode != null ? CollectionState.PAUSED :
                  report.failed() + report.temporary() + report.corrupted() + report.unsupported() + report.incompatible() > 0 ? CollectionState.COMPLETED_WITH_ERRORS : CollectionState.COMPLETED,
              interruptedMode == null ? "" : "Connect a compatible client and use Resume");
        } else {
          final var cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
          if (cause instanceof PreviewBatchException previewFailure && previewFailure.canResume()) {
            interruptedMode = mode;
            setCollectionState(CollectionState.PAUSED, previewFailure.getMessage() + " · Saved previews retained");
            if (autoRepair.isSelected() && mode == InventoryPreviewProvider.CollectionMode.MISSING
                && !automaticRecoveryUsed && connection.status() == CompanionConnectionStatus.ERROR
                && (previewFailure.kind() == PreviewBatchException.Kind.CONNECTION_LOST || previewFailure.kind() == PreviewBatchException.Kind.TIMEOUT))
              recoverConnection(mode, request, sessionAtStart, previewFailure.getMessage());
          } else setCollectionState(CollectionState.FAILED, cause.getMessage());
        }
      }
      buttons();
      startPreviewWork();
    }));
  }

  private void recoverConnection(final InventoryPreviewProvider.CollectionMode mode, final long revision,
                                 final String expectedSession, final String reason) {
    reconnecting = true;
    automaticRecoveryUsed = true;
    setCollectionState(CollectionState.RECONNECTING, reason);
    CompletableFuture.supplyAsync(() -> {
      for (final long delay : List.of(250L, 500L, 1000L)) {
        if (collectionCancelled) return false;
        try {
          Thread.sleep(delay);
          if (collectionCancelled) return false;
          if (connection.reconnectPreviewSession(expectedSession).get(15, TimeUnit.SECONDS)) return true;
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          return false;
        } catch (ExecutionException | TimeoutException unavailable) {
          logger.debug("Preview reconnect attempt failed: {}", unavailable.getClass().getSimpleName());
        }
      }
      return false;
    }, previewCollection).whenComplete((restored, failure) -> Platform.runLater(() -> {
      reconnecting = false;
      if (closed) return;
      if (revision == previewCatalogRevision && !collectionCancelled) {
        if (Boolean.TRUE.equals(restored) && previews.canCollect()) {
          logger.info("Authenticated Companion session {} restored; resuming previews from disk", expectedSession);
          startCollection(mode);
        } else setCollectionState(CollectionState.PAUSED, reason + " · Connect a compatible client and use Resume");
      }
      buttons();
      collectPendingViewer();
      startPreviewWork();
    }));
  }

  private void setCollectionState(final CollectionState state, final String reason) {
    collectionState = state;
    collectionStatus.setText("Preview Collection · " + state + (reason == null || reason.isBlank() ? "" : " · " + reason));
  }

  private void resumePreviewCollection() {
    if (collecting && collectionPaused) {
      collectionPaused = false;
      setCollectionState(CollectionState.COLLECTING, "");
      buttons();
    } else if (interruptedMode != null) {
      logger.info("Resuming preview collection from its disk checkpoint: {}", interruptedMode);
      automaticRecoveryUsed = false;
      startCollection(interruptedMode);
    }
  }

  private void showCoverage(final InventoryPreviewProvider.CollectionProgress report, final boolean finished) {
    final int renderable = report.registered() - report.notRenderable();
    final double fraction = renderable == 0 ? 1 : (double) report.cached() / renderable;
    coverageProgress.setProgress(report.registered() == 0 ? 1 : (double) report.processed() / report.registered());
    final int pending = report.registered() - report.processed();
    coverageStatus.setText("Registries and recipes: available · Offline item previews: " + (fraction == 1 ? "COMPLETE" : "PARTIAL")
        + " (" + String.format(Locale.ROOT, "%.1f%%", 100 * fraction) + ")\n"
        + report.defaults() + " registered items · " + report.variants() + " observed stack variants · " + renderable + " renderable targets · " + report.cached()
        + " ready (" + report.contentCached() + " from content cache) · " + report.missing() + " missing · " + report.stale() + " stale · " + report.corrupted() + " corrupted · "
        + report.failed() + " failed · " + report.unsupported() + " unsupported · " + report.temporary() + " temporarily unavailable · "
        + report.incompatible() + " incompatible \u00b7 " + report.notRenderable() + " not renderable · " + pending + " pending · " + report.localized() + " cached stack names\nFluid sprites: "
        + report.fluidReady() + "/" + report.fluidTargets() + " ready");
    if (finished) {
      final var lines = new ArrayList<String>();
      new TreeMap<>(report.breakdown()).forEach((group, entry) -> lines.add(group + ": " + entry.ready() + "/" + entry.total()
          + " ready · " + entry.missing() + " missing · " + entry.failed() + " failed · " + entry.unsupported() + " unsupported"));
      coverageBreakdown.setText("Namespace and ownership are separate views of the same preview targets.\n"
          + "Physical ownership uses archive metadata. Missing or ambiguous evidence is shown separately.\n\n"
          + String.join("\n", lines));
    }
  }

  private Tab clientPreviewTab(final InventoryPreviewProvider previews) {
    final var item = new TextField("gtceu:aluminium_block");
    item.setId("client-preview-item-id");
    final var request = new Button("Request client preview");
    request.setId("request-client-preview");
    final var image = new javafx.scene.image.ImageView();
    image.setId("client-preview-image");
    image.setFitWidth(128);
    image.setFitHeight(128);
    image.setPreserveRatio(true);
    image.setSmooth(false);
    final var trace = new Label("No client preview requested. A registry snapshot does not contain rendered PNG icons.");
    trace.setId("client-preview-trace");
    trace.setWrapText(true);
    previewListener = value -> Platform.runLater(() -> {
      if (closed || connection.itemPreviewsAvailable()) return;
      final var previous = previewRequest;
      previewRequest = null;
      if (previous != null) previous.cancel(false);
      request.setDisable(false);
      image.setImage(null);
      trace.setText(connection.previewUnavailableReason() + "\nNo live preview available. Request again after connecting.");
    });
    connection.addListener(previewListener);
    request.setOnAction(event -> {
      if (previewRequest != null) previewRequest.cancel(false);
      image.setImage(null);
      final String id = item.getText().strip();
      final boolean confirmed = snapshot != null && snapshot.registries().stream().anyMatch(row -> row.kind() == RuntimeData.Kind.ITEM && row.id().equals(id));
      trace.setText("Registry: " + (confirmed ? "REGISTRY_CONFIRMED" : "UNKNOWN (no matching snapshot entry)") + "\n" + connection.previewUnavailableReason() + "\nPREVIEW_REQUESTED: " + id);
      request.setDisable(true);
      try {
        final var future = previews.requestClientPreview(id, 128);
        previewRequest = future;
        future.whenComplete((result, error) -> Platform.runLater(() -> {
          if (closed || previewRequest != future) return;
          request.setDisable(false);
          if (error != null) {
            trace.setText("PREVIEW_FAILED: " + error.getClass().getSimpleName());
            return;
          }
          if (result.png().length == 0) {
            trace.setText("Registry: " + (confirmed ? "REGISTRY_CONFIRMED" : "UNKNOWN") + "\n" + connection.previewUnavailableReason() + "\n" + result.diagnostic());
            return;
          }
          final var decoded = new javafx.scene.image.Image(new java.io.ByteArrayInputStream(result.png()));
          if (decoded.isError()) {
            trace.setText("PREVIEW_FAILED: PNG decode failed");
            return;
          }
          image.setImage(decoded);
          trace.setText("REGISTRY_CONFIRMED by native Item lookup\nCLIENT_CONNECTED\nPREVIEW_REQUESTED -> " + result.diagnostic() + "\nPNG decoded -> PREVIEW_AVAILABLE (JavaFX ImageView)\nSource: " + result.source() + "\n" + connection.previewStatistics());
        }));
      } catch (RuntimeException failure) {
        request.setDisable(false);
        trace.setText("PREVIEW_FAILED: " + failure.getMessage());
      }
    });
    final var content = new VBox(12, new Label("Native ItemStack preview — no static fallback"), new HBox(10, item, request), image, trace);
    content.setPadding(new Insets(16));
    trace.setMinHeight(Region.USE_PREF_SIZE);
    final var scroll = new ScrollPane(content);
    scroll.setFitToWidth(true);
    final var tab = new Tab("Client Item Preview", scroll);
    tab.setClosable(false);
    return tab;
  }

  void selectModpack(final ModpackDefinition selected) {
    selectModpack(selected, false);
  }

  void selectModpack(final ModpackDefinition selected, final boolean openCachedSnapshot) {
    collectionStarted = 0;
    viewerStarted = 0;
    waitingForCatalog = false;
    collectionStage.setText("");
    if (pack == selected) {
      if (openCachedSnapshot && snapshot == null && !busy) openCached(true);
      return;
    }
    collectionCancelled = true;
    previewCatalogBound = false;
    validateNewCatalog = false;
    interruptedMode = null;
    previewCatalogRevision++;
    setCollectionState(CollectionState.IDLE, "");
    coverageBreakdown.clear();
    coverageProgress.setProgress(0);
    coverageStatus.setText("Open a compatible Runtime Snapshot to measure preview coverage.");
    previews.clearSnapshot();
    connection.disconnect();
    snapshot = null;
    snapshotFile = null;
    session.clear();
    view.setDisable(true);
    registries.getItems().clear();
    recipeTypes.show(List.of());
    diagnostics.clear();
    viewerCoverage.getItems().clear();
    viewerCoverageSummary.setText("Open a snapshot to measure recipe viewer coverage.");
    updateViewerAvailability();
    environment.setText("No runtime environment received");
    counts.setText("No complete snapshot");
    lastSync.setText("Last sync: not available");
    progress.setProgress(0);
    busy = false;
    pack = selected;
    stagedCompanion = null;
    remoteFailure = "";
    selectRemoteCompanion();
    selectedArtifact = null;
    installationStatus = null;
    installationFailure = "";
    checkingInstallation = restartRequired = installingCompanion = false;
    if (selected != null)
      session.setText(selected.gameDirectory().resolve("config/mre_companion/session.json").toString());
    resolveBundledCompanion(selected);
    recipeTypes.createWith(null);
    buttons();
    if (openCachedSnapshot && selected != null) openCached(true);
    else inspectSnapshot();
  }

  private void monitorInstallation() {
    if (getScene() == null || !isVisible()) companionRefresh.stop();
    else {
      refreshInstallation(false);
      companionRefresh.playFromStart();
    }
  }

  private void resolveBundledCompanion(final ModpackDefinition selected) {
    bundledCompanion.setText(selected == null ? "Import a project to select a Companion." : "Inspecting Companion installation…");
    refreshInstallation(true);
  }

  private record CompanionCheck(CompanionArtifacts.Artifact artifact, CompanionInstallation.Status status, ModpackDefinition project) {}

  private void refreshInstallation(final boolean resolveArtifact) {
    final var selected = pack;
    if (closed || selected == null || checkingInstallation || installingCompanion) return;
    final var cached = selectedArtifact;
    checkingInstallation = true;
    CompletableFuture.supplyAsync(() -> {
      try {
        final var artifact = resolveArtifact || cached == null ? artifacts.discover(selected).orElse(null) : cached;
        final var installed = installation.inspect(selected, artifact);
        return new CompanionCheck(artifact, installed, installation.synchronizeMetadata(selected, installed));
      } catch (IOException invalid) {
        throw new CompletionException(invalid);
      }
    }, storage).whenComplete((found, failure) -> Platform.runLater(() -> {
      if (closed || pack != selected) return;
      checkingInstallation = false;
      if (failure != null) {
        installationStatus = null;
        installationFailure = failure.getCause().getMessage();
      } else {
        if (installationStatus != null && !installationStatus.equals(found.status())) installationFailure = "";
        selectedArtifact = found.artifact();
        installationStatus = found.status();
        if (found.project() != selected && !busy) {
          logger.info("Companion metadata synchronized for {}", selected.gameDirectory());
          pack = found.project();
          companionMetadataChanged.accept(found.project());
        }
      }
      buttons();
    }));
  }

  private void companionButton() {
    final var detected = installationStatus;
    final var state = detected == null ? null : detected.state();
    final String connected = switch (connection.status()) {
      case CONNECTED, SYNCHRONIZING -> connection.companionVersion();
      default -> "";
    };
    final String active = detected == null ? "" : detected.entries().stream().filter(row -> !row.disabled())
        .map(CompanionInstallation.Installed::version).distinct().collect(java.util.stream.Collectors.joining(", "));
    final boolean needRestart = restartRequired && state == CompanionInstallation.State.UP_TO_DATE
        || !active.isBlank() && !connected.isBlank() && !active.equals(connected);
    if (!active.isBlank() && active.equals(connected)) {
      restartRequired = false;
      if (remoteFailure.equals("Restart required")) remoteFailure = "";
    }
    updateRemoteButton(active);
    final String label = installingCompanion
        ? state == CompanionInstallation.State.UPDATE_AVAILABLE ? "Updating Companion…" : "Installing Companion…"
        : needRestart && !active.equals(connected) ? "Restart Minecraft"
        : state == null ? "Install Companion" : switch (state) {
          case NOT_INSTALLED -> "Install Companion";
          case UPDATE_AVAILABLE -> "Update Companion";
          case UP_TO_DATE -> "Companion Up to Date";
          case NEWER_VERSION_INSTALLED -> "Newer Companion Installed";
          case DUPLICATE_INSTALLATION -> "Duplicate Companion";
          case INCOMPATIBLE -> detected.canReplace() ? "Replace Companion" : "Incompatible Companion";
          case UNSUPPORTED_PLATFORM -> "Companion Unavailable";
        };
    installCompanion.setText(label);
    installCompanion.setDisable(busy || installingCompanion || detected == null || !(detected.writable() || detected.canReplace())
        || connection.status() != CompanionConnectionStatus.DISCONNECTED);
    final String detail = detected == null ? "" : detected.entries().stream().filter(row -> !row.disabled() && !row.compatible())
        .map(CompanionInstallation.Installed::incompatibility).distinct().collect(java.util.stream.Collectors.joining(", "));
    if (pack != null) bundledCompanion.setText(pack.minecraftVersion().value() + " / " + pack.loader().type()
        + " " + pack.loader().version() + " · Bundled: " + (selectedArtifact == null ? "—" : selectedArtifact.companionVersion())
        + " · Installed: " + (active.isBlank() ? "—" : active) + " · Connected: " + (connected.isBlank() ? "—" : connected)
        + " · Protocol: " + (connected.isBlank() ? "—" : connection.protocolVersion())
        + (needRestart && !active.equals(connected) ? " · Start or restart Minecraft" : "")
        + (detected != null && detected.entries().stream().anyMatch(CompanionInstallation.Installed::disabled) ? " · Disabled JAR present" : "")
        + (detail.isBlank() ? "" : " · " + detail)
        + (installationFailure.isBlank() ? "" : " · Companion operation failed: " + installationFailure));
  }

  private void installBundledCompanion() {
    final var current = installationStatus;
    if (current == null || !(current.writable() || current.canReplace())) return;
    installCompanionArtifact(selectedArtifact);
  }

  void checkOnlineUpdates(final Runnable check) { fetchReleases.setOnAction(event -> check.run()); }

  void onlineReleases(final GitHubUpdates service, final List<GitHubUpdates.Release> releases) {
    updateService = service;
    onlineReleases = releases;
    selectRemoteCompanion();
    buttons();
  }

  private void selectRemoteCompanion() {
    remoteArtifact = pack == null || updateService == null ? null : updateService.companion(onlineReleases, pack, 1,
        pack.loader().type().name().equals("FORGE") ? Set.of("materials-v1", "resource-visuals-v1")
            : Set.of("snapshot-v1", "registries-v1", "recipes-v1")).orElse(null);
    if (stagedCompanion != null && (remoteArtifact == null || !remoteArtifact.sha256().equals(stagedCompanion.sha256())))
      stagedCompanion = null;
  }

  private void updateRemoteButton(final String installed) {
    final boolean connected = connection.status() != CompanionConnectionStatus.DISCONNECTED;
    final boolean current;
    try {
      current = remoteArtifact != null && !installed.isBlank() && new SemanticVersion(installed)
          .compareTo(new SemanticVersion(remoteArtifact.version())) >= 0;
    } catch (IllegalArgumentException ambiguous) {
      remoteCompanion.setText("Check installed Companion");
      remoteCompanion.setDisable(true);
      return;
    }
    remoteVersion.setText("Available Companion: " + (remoteArtifact == null ? "—" : remoteArtifact.version()
        + " · Protocol " + remoteArtifact.minProtocol() + "–" + remoteArtifact.maxProtocol())
        + (remoteFailure.isBlank() ? "" : " · " + remoteFailure));
    remoteCompanion.setText(remoteArtifact == null ? "Unavailable" : current ? "Up to date"
        : stagedCompanion != null ? connected ? "Restart required" : "Install downloaded Companion"
        : !remoteFailure.isBlank() ? "Retry" : installed.isBlank() ? "Install Companion" : "Update Companion");
    remoteCompanion.setDisable(busy || installingCompanion || installationStatus == null || remoteArtifact == null || current
        || stagedCompanion != null && connected);
  }

  private void downloadCompanion() {
    if (stagedCompanion != null) {
      installCompanionArtifact(stagedCompanion);
      return;
    }
    final var offered = remoteArtifact;
    final var selected = pack;
    if (offered == null || selected == null) return;
    remoteFailure = "";
    final var owner = getScene().getWindow();
    UpdateCenter.download(owner, updateService, offered, file -> {
      if (closed || pack == null || !pack.gameDirectory().equals(selected.gameDirectory()) || remoteArtifact != offered) return;
      stagedCompanion = new CompanionArtifacts.Artifact(offered.version(), file, offered.sha256());
      remoteFailure = "Download verified. Close Minecraft before replacing the JAR.";
      buttons();
    }, error -> {
      remoteFailure = error.getMessage();
      buttons();
      UpdateCenter.showError(owner, error);
    });
  }

  private void installCompanionArtifact(final CompanionArtifacts.Artifact artifact) {
    final var selected = pack;
    if (selected == null || artifact == null || connection.status() != CompanionConnectionStatus.DISCONNECTED) return;
    final var confirmation = new Alert(Alert.AlertType.CONFIRMATION,
        "Install " + artifact.jar().getFileName() + " into " + selected.gameDirectory().resolve("mods")
            + "? Close Minecraft before installing. The previous Companion will be backed up outside mods.",
        ButtonType.OK, ButtonType.CANCEL);
    confirmation.setHeaderText("Confirm Minecraft is closed");
    confirmation.initOwner(getScene().getWindow());
    if (new UiTheme().apply(confirmation).showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
    installingCompanion = true;
    installationFailure = "";
    busy(true);
    CompletableFuture.supplyAsync(() -> {
      try {
        if (minecraftRunning()) throw new IOException("Close Minecraft before installing a Companion.");
        try {
          lifecycle.retainLegacyBeforeCompanionUpdate(selected);
        } catch (IOException unavailable) {
          logger.warn("Legacy snapshot migration skipped; original cache retained", unavailable);
        }
        final var state = installation.inspect(selected, artifact);
        return artifacts.install(selected, artifact, state.canReplace());
      } catch (IOException failure) {
        throw new CompletionException(failure);
      }
    }, storage).whenComplete((path, failure) -> Platform.runLater(() -> {
      if (closed || pack != selected) return;
      installingCompanion = false;
      if (failure != null) {
        installationFailure = failure.getCause().getMessage();
        logger.warn("Companion installation failed for {}", selected.gameDirectory(), failure);
      } else {
        restartRequired = true;
        remoteFailure = "Restart required";
        stagedCompanion = null;
      }
      busy(false);
      refreshInstallation(true);
    }));
  }

  private boolean minecraftRunning() {
    try (var processes = ProcessHandle.allProcesses()) {
      return processes.anyMatch(process -> {
        final var command = process.info().commandLine().orElse("").toLowerCase(Locale.ROOT);
        return command.contains("net.minecraft.client.main") || command.contains("modlauncher")
            || command.contains("org.prismlauncher") || command.contains("bootstraplauncher")
            || command.contains("net.neoforged.devlaunch");
      });
    }
  }

  private record CachedSnapshot(RuntimeData.Snapshot snapshot, Path path) {
  }

  private void openPortableSnapshot() {
    final var chooser = new FileChooser();
    chooser.setTitle("Open runtime snapshot (cached evidence, not a live connection)");
    chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Runtime snapshot", "*.mresnapshot"));
    final var file = chooser.showOpenDialog(getScene().getWindow());
    if (file == null) return;
    final var selected = pack;
    busy(true);
    CompletableFuture.supplyAsync(() -> {
      try {
        final var data = snapshots.load(file.toPath());
        if (selected != null) lifecycle.verifyEnvironment(selected, data);
        return data;
      } catch (IOException failure) {
        throw new CompletionException(failure);
      }
    }, storage).whenComplete((loaded, failure) -> Platform.runLater(() -> {
      if (closed || pack != selected) return;
      busy(false);
      if (failure != null) {
        error(failure);
        return;
      }
      accept(loaded, file.toPath(), true);
    }));
  }

  private void openCached() {
    openCached(false);
  }

  private void openCached(final boolean quiet) {
    final var selected = pack;
    if (selected == null) return;
    busy(true);
    snapshotStatus.setText("Opening cached runtime snapshot…");
    ++inspectionRevision;
    final long started = System.nanoTime();
    logger.info("Opening cached runtime snapshot");
    CompletableFuture.supplyAsync(() -> {
      final var key = fingerprint(selected);
      try {
        final var data = lifecycle.open(key, key, false);
        if (data.isPresent()) return new CachedSnapshot(data.orElseThrow(), store.database(key));
        final var previous = verifiedPreviousFingerprint(selected, key);
        if (previous.equals(key)) return null;
        final var fallback = lifecycle.open(previous, previous, false);
        if (fallback.isEmpty()) return null;
        lifecycle.verifyEnvironment(selected, fallback.orElseThrow());
        logger.info("Opening cached snapshot from before verified project script exports");
        return new CachedSnapshot(fallback.orElseThrow(), store.database(previous));
      } catch (IOException failure) {
        throw new CompletionException(failure);
      }
    }, storage).whenComplete((loaded, failure) -> Platform.runLater(() -> {
      if (closed || pack != selected) return;
      busy(false);
      if (failure != null) {
        error(failure);
        inspectSnapshot();
        return;
      }
      if (loaded == null) {
        if (!quiet) addDiagnostic("No snapshot for the current modpack fingerprint.");
        inspectSnapshot();
        return;
      }
      logger.info("Cached runtime snapshot loaded: {} recipes in {} ms", loaded.snapshot().recipes().size(),
          java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
      snapshotStatus.setText("Snapshot: AVAILABLE · " + loaded.path());
      accept(loaded.snapshot(), loaded.path(), true);
      collectPendingViewer();
    }));
  }

  private void inspectSnapshot() {
    final long revision = ++inspectionRevision;
    final var selected = pack;
    if (selected == null) {
      snapshotStatus.setText("Snapshot: NOT_AVAILABLE");
      return;
    }
    snapshotStatus.setText("Checking local snapshot…");
    CompletableFuture.supplyAsync(() -> {
      try {
        final var key = fingerprint(selected);
        final var current = lifecycle.inspect(selected, key);
        if (current.status() == SnapshotStatus.AVAILABLE) return current;
        final var previous = verifiedPreviousFingerprint(selected, key);
        if (previous.equals(key)) return current;
        final var fallback = lifecycle.inspect(previous, previous);
        return fallback.status() == SnapshotStatus.AVAILABLE ? fallback : current;
      } catch (IOException failure) {
        throw new CompletionException(failure);
      }
    }, storage).whenComplete((inspection, failure) -> Platform.runLater(() -> {
      if (closed || inspectionRevision != revision) return;
      snapshotStatus.setText(failure == null
          ? "Snapshot: " + inspection.status() + " · " + inspection.detail()
          : "Snapshot fingerprint unavailable: " + failure.getCause().getMessage());
    }));
  }

  private ModpackFingerprint fingerprint(final ModpackDefinition selected) {
    try {
      return ModpackFingerprint.calculate(selected);
    } catch (IOException failure) {
      throw new CompletionException(failure);
    }
  }

  private void synchronize() {
    collectionStarted = System.nanoTime();
    viewerStarted = 0;
    collectionStage.setText("1/4 Collecting base runtime data");
    busy(true);
    progress.setProgress(-1);
    diagnostics.clear();
    ++inspectionRevision;
    snapshotStatus.setText("Snapshot: COLLECTING");
    final var selected = pack;
    final var previous = snapshot;
    final var previousFile = snapshotFile;
    final var handshake = companionHandshake();
    final var fingerprint = selected == null ? CompletableFuture.<ModpackFingerprint>completedFuture(null)
        : CompletableFuture.supplyAsync(() -> {
          try {
            lifecycle.verifyCompanion(selected, handshake.version(), handshake.protocol(), handshake.build());
            return fingerprint(selected);
          } catch (IOException invalid) {
            throw new CompletionException(invalid);
          }
        }, storage);
    fingerprint.thenCompose(before -> {
          if (pack != selected) return CompletableFuture.failedFuture(new CancellationException("Project changed"));
          return connection.synchronizeBase(stage -> showProgress(selected, stage))
              .thenApplyAsync(data -> {
                collectionLog("Base collection finished", collectionStarted);
                showCollectionStage(selected, "2/4 Saving base runtime snapshot");
                final long saving = System.nanoTime();
                final var prior = selected != null && previous == null
                    ? lifecycle.previousViewerEvidence(selected).orElse(null) : previous;
                final var retained = selected != null && data.viewerCollectionPending()
                    ? RecipeViewerHistory.merge(prior, data) : data;
                final var saved = saveCollected(selected, before, retainPreviewScope(selected, before, previousFile, prior, retained), handshake);
                collectionLog("Base persistence finished", saving);
                return saved;
              }, storage)
              .thenApply(saved -> new CollectedBase(before, saved.getKey(), saved.getValue()));
        })
        .whenComplete((result, error) -> Platform.runLater(() -> {
          if (closed || pack != selected) return;
          if (error != null) {
            collectionStage.setText("Base collection failed");
            busy(false);
            progress.setProgress(0);
            error(error);
            inspectSnapshot();
            return;
          }
          final boolean immediateViewer = result.snapshot().viewerCollectionPending() && connection.canRetryViewer(result.snapshot());
          accept(result.snapshot(), result.path(), false, !immediateViewer);
          collectionLog("Base snapshot saved", collectionStarted);
          if (immediateViewer) {
            collectViewer(selected, result, handshake);
          } else {
            busy(false);
            if (result.snapshot().viewerCollectionPending()) collectionStage.setText("Base snapshot saved · waiting for recipe viewer");
          }
        }));
  }

  private record CollectedBase(ModpackFingerprint fingerprint, RuntimeData.Snapshot snapshot, Path path) {}

  private void collectPendingViewer() {
    if (!busy && !collecting && !waitingForCatalog && snapshot != null && snapshot.viewerCollectionPending() && !retryViewer.isDisabled())
      retryViewer();
  }

  private void retryViewer() {
    if (snapshot == null || waitingForCatalog || !connection.canRetryViewer(snapshot)) return;
    final var selected = pack;
    final var path = snapshotFile;
    final var key = selected == null ? null : new ModpackFingerprint(path.getParent().getFileName().toString());
    busy(true);
    collectViewer(selected, new CollectedBase(key, snapshot, path), companionHandshake());
  }

  private void collectViewer(final ModpackDefinition selected, final CollectedBase base, final CompanionHandshake handshake) {
    if (collectionStarted == 0 || !base.snapshot().viewerCollectionPending()) collectionStarted = System.nanoTime();
    viewerStarted = System.nanoTime();
    final long heapBeforeViewer = usedHeap();
    collectionStage.setText("3/4 Collecting recipe viewer slots");
    progress.setProgress(-1);
    connection.synchronizeViewer(base.snapshot(), stage -> showProgress(selected, stage))
        .exceptionally(failure -> {
          final var cause = failure instanceof CompletionException ? failure.getCause() : failure;
          if (!(cause instanceof CancellationException)) throw new CompletionException(cause);
          return base.snapshot().withViewerCollection(base.snapshot().recipes(), List.of(), "Recipe viewer collection cancelled");
        }).thenApplyAsync(data -> {
          if (pack != selected) throw new CancellationException("Project changed");
          collectionLog("Viewer transfer and attachment finished", viewerStarted);
          logHeap("viewer attached", heapBeforeViewer);
          showCollectionStage(selected, "4/4 Saving viewer slots");
          final long saving = System.nanoTime();
          final var merged = selected == null ? data
              : RecipeViewerHistory.merge(base.snapshot(), data);
          final var saved = saveCollected(selected, base.fingerprint(), merged, base.snapshot(), handshake);
          collectionLog("Viewer persistence finished", saving);
          return saved;
        }, storage).whenComplete((saved, failure) -> Platform.runLater(() -> {
          if (closed || pack != selected) return;
          if (failure == null) {
            collectionLog("Viewer snapshot saved", viewerStarted);
            accept(saved.getKey(), saved.getValue(), false);
          } else {
            collectionStage.setText("Viewer save failed · base snapshot available");
            error(failure);
            if (!waitingForCatalog) publishToEditor(base.snapshot(), base.path());
          }
          busy(false);
          if (failure != null) progress.setProgress(0);
        }));
  }

  private RuntimeData.Snapshot retainPreviewScope(final ModpackDefinition selected,
                                                  final ModpackFingerprint fingerprint, final Path previousFile,
                                                  final RuntimeData.Snapshot previous, final RuntimeData.Snapshot next) {
    final var notes = new ArrayList<String>(next.diagnostics());
    notes.removeIf(note -> note.startsWith(RuntimeData.PREVIEW_SCOPE) || note.startsWith(SnapshotLifecycle.PREVIOUS_PREVIEW_FINGERPRINT)
        || SnapshotRenderIdentity.isIdentityNote(note));
    if (selected != null && !next.gregTechOnly()) {
      try {
        final var identity = SnapshotRenderIdentity.calculate(selected, next);
        notes.add(SnapshotRenderIdentity.NOTE + identity);
        if (previous != null && previous.environment().companionVersion().equals(next.environment().companionVersion())) {
          final var alias = SnapshotRenderIdentity.verifiedLegacyAlias(selected, previous, identity);
          alias.ifPresent(value -> notes.add(SnapshotRenderIdentity.LEGACY_ALIAS + value));
          if (alias.isEmpty()) {
            SnapshotRenderIdentity.from(previous).ifPresent(old -> {
              if (!old.equals(identity)) notes.add(SnapshotRenderIdentity.STALE_SCOPE + old);
              else previous.diagnostics().stream()
                  .filter(note -> note.startsWith(SnapshotRenderIdentity.STALE_SCOPE))
                  .findFirst().ifPresent(notes::add);
            });
          }
        }
      } catch (IOException unavailable) {
        notes.add("Content-based preview reuse is unavailable: " + unavailable.getMessage());
      }
    }
    if (fingerprint != null && previous != null && Objects.equals(previousFile, store.database(fingerprint))) {
      notes.add(RuntimeData.PREVIEW_SCOPE + previous.previewScopeId());
      previous.diagnostics().stream().filter(note -> note.startsWith(SnapshotLifecycle.PREVIOUS_PREVIEW_FINGERPRINT))
          .findFirst().ifPresent(notes::add);
    }
    if (notes.equals(next.diagnostics())) return next;
    return new RuntimeData.Snapshot(next.schemaVersion(), next.snapshotId(), next.complete(), next.environment(),
        next.registries(), next.tags(), next.recipes(), next.mods(), notes, next.materials());
  }

  private void refreshGregTech() {
    final var selected = pack;
    final var previous = snapshot;
    final var path = snapshotFile;
    final var handshake = companionHandshake();
    if (selected == null || !connection.gregTechRefreshAvailable()) return;
    busy(true);
    progress.setProgress(-1);
    ++inspectionRevision;
    CompletableFuture.supplyAsync(() -> {
          final var key = fingerprint(selected);
          return key;
        }, storage).thenCompose(key -> {
          if (pack != selected) return CompletableFuture.failedFuture(new CancellationException("Project changed"));
          return connection.refreshGregTech(store.database(key).equals(path) ? previous : null, stage -> showProgress(selected, stage))
              .thenApplyAsync(data -> saveCollected(selected, key, retainPreviewScope(selected, key, path, previous, data), handshake), storage);
        })
        .whenComplete((result, failure) -> Platform.runLater(() -> {
          if (closed || pack != selected) return;
          if (failure == null) accept(result.getKey(), result.getValue(), false);
          busy(false);
          progress.setProgress(failure == null ? 1 : 0);
          if (failure != null) error(failure);
          inspectSnapshot();
        }));
  }

  private void showProgress(final ModpackDefinition selected, final String stage) {
    final var update = dev.recipeeditor.companionprotocol.ViewerProgress.Update.parse(stage);
    final var display = new StringBuilder(update.stage());
    if (update.fps() >= 0) {
      display.append(" · ").append(update.fps()).append(" FPS");
      final long seconds = update.secondsRemaining();
      if (seconds >= 0) {
        display.append(" · estimated capture time remaining ");
        if (seconds >= 60) display.append(seconds / 60).append(" min ");
        display.append(seconds % 60).append(" s");
      }
      if (update.fps() < 10) {
        display.append("\nLow client FPS can delay collection. Keep the game visible, use client performance mods, or wait for collection to finish.");
      }
    }
    Platform.runLater(() -> {
      if (!closed && pack == selected) status.setText(display.toString());
    });
  }

  private void showCollectionStage(final ModpackDefinition selected, final String stage) {
    Platform.runLater(() -> {
      if (!closed && pack == selected) collectionStage.setText(stage);
    });
  }

  private void collectionLog(final String stage, final long started) {
    if (started != 0) org.slf4j.LoggerFactory.getLogger(RuntimeIntegrationView.class).info("Collect All: {} in {} ms",
        stage, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
  }

  static long usedHeap() {
    return java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
  }

  static void logHeap(final String stage, final long before) {
    final var heap = java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
    org.slf4j.LoggerFactory.getLogger(RuntimeIntegrationView.class)
        .info("Runtime Desktop heap: stage={} beforeBytes={} usedBytes={} deltaBytes={} committedBytes={} maxBytes={} headroomBytes={}",
            stage, before, heap.getUsed(), heap.getUsed() - before, heap.getCommitted(), heap.getMax(), heap.getMax() - heap.getUsed());
  }

  Optional<RuntimeData.Snapshot> gregTechSnapshot() {
    if (snapshot == null || pack == null) return Optional.empty();
    return Path.of(snapshot.environment().sourceInstance()).toAbsolutePath().normalize().equals(pack.gameDirectory().toAbsolutePath().normalize())
        ? Optional.of(snapshot) : Optional.empty();
  }

  CompletableFuture<Map<String, String>> gregTechExportSchemas() {
    final var selected = pack;
    final var file = snapshotFile;
    final var current = gregTechSnapshot();
    if (current.isEmpty() || file == null || !file.getFileName().toString().equals("snapshot.db"))
      return CompletableFuture.completedFuture(Map.of());
    return CompletableFuture.<Map<String, String>>supplyAsync(() -> {
      final var key = fingerprint(selected);
      try {
        if (!store.database(key).equals(file) && !store.database(verifiedPreviousFingerprint(selected, key)).equals(file))
          return Map.of();
      } catch (IOException unavailable) {
        return Map.of();
      }
      final var schemas = new TreeMap<String, String>();
      for (final var row : current.orElseThrow().registries()) {
        if ("GTCEU".equals(row.metadata().get("gt.registry")))
          schemas.put(row.id(), row.metadata().getOrDefault("gt.schemaStatus", "UNAVAILABLE"));
      }
      return Map.copyOf(schemas);
    }, storage).exceptionally(failure -> Map.of());
  }

  private record CompanionHandshake(String version, int protocol, String build) {}

  private CompanionHandshake companionHandshake() {
    return new CompanionHandshake(connection.companionVersion(), connection.protocolVersion(), connection.companionBuild());
  }

  private Map.Entry<RuntimeData.Snapshot, Path> saveCollected(final ModpackDefinition selected,
      final ModpackFingerprint before, final RuntimeData.Snapshot data, final CompanionHandshake handshake) {
    return saveCollected(selected, before, data, null, handshake);
  }

  private Map.Entry<RuntimeData.Snapshot, Path> saveCollected(final ModpackDefinition selected,
      final ModpackFingerprint before, final RuntimeData.Snapshot data, final RuntimeData.Snapshot base,
      final CompanionHandshake handshake) {
    try {
      if (selected != null) return Map.entry(data, base == null
          ? lifecycle.publish(selected, before, data, handshake.protocol(), handshake.build())
          : lifecycle.publishViewer(selected, before, base, data, handshake.protocol(), handshake.build()));
      final var path = ApplicationDirectories.current().snapshots().resolve(data.snapshotId() + ".mresnapshot");
      snapshots.save(path, data);
      return Map.entry(data, path);
    } catch (IOException failure) {
      throw new CompletionException(failure);
    }
  }

  private void accept(final RuntimeData.Snapshot data, final Path file, final boolean cached) {
    accept(data, file, cached, true);
  }

  private void accept(final RuntimeData.Snapshot data, final Path file, final boolean cached, final boolean mountEditor) {
    recipeTypes.createWith(null);
    recipeTypes.show(List.of());
    if (mountEditor) {
      CompletableFuture.supplyAsync(() -> {
        try {
          if (file.getFileName().toString().equals("snapshot.db")) {
            final var key = new ModpackFingerprint(file.getParent().getFileName().toString());
            return store.recipeTypes(key, data);
          }
          return new RecipeTypeRegistry().discover(data);
        } catch (IOException failure) {
          throw new CompletionException(failure);
        }
      }, storage).whenComplete((types, failure) -> Platform.runLater(() -> {
        if (closed || snapshot != data) return;
        if (failure == null) recipeTypes.show(types);
        else addDiagnostic("Recipe type catalog: " + failure.getCause().getMessage());
      }));
    }
    final boolean legacyGt = data.mods().stream().anyMatch(mod -> mod.id().equals("gtceu"))
        && data.registries().stream().noneMatch(row -> "GTCEU".equals(row.metadata().get("gt.registry")));
    snapshot = data;
    snapshotFile = file;
    updateViewerAvailability();
    viewerCoverage.getItems().clear();
    viewerCoverageSummary.setText(mountEditor ? "Counting recipes with linked viewer slots…" : "Collecting recipe viewer slots…");
    if (mountEditor) {
      CompletableFuture.supplyAsync(() -> RecipeViewerCoverage.count(data), storage).thenAccept(rows -> Platform.runLater(() -> {
        if (closed || snapshot != data) return;
        viewerCoverage.getItems().setAll(rows);
        viewerCoverageSummary.setText(RecipeViewerCoverage.summarize(rows, data.recipes().size()));
      }));
    }
    var failure = data.collectionFailure();
    var details = new ArrayList<>(data.capabilityNotes());
    data.mods().stream().filter(mod -> mod.id().equals("kubejs")).findFirst().ifPresent(mod -> {
      var warning = dev.recipeeditor.exporters.KubeJsCompatibility.versionWarning(data.environment().minecraftVersion(), mod.version());
      if (!warning.isEmpty()) details.add(warning);
    });
    String summary = failure.map(reason -> "Snapshot: PARTIALLY_COLLECTED - " + reason)
        .orElse("Snapshot: COLLECTED - " + file);
    for (String note : details) if (!summary.contains(note)) summary += "\n" + note;
    if (failure.isPresent() && !data.viewerCollectionPending() && !details.isEmpty())
      summary += "\nCheck Diagnostics. Update Companion or send the report with the affected mod version.";
    snapshotStatus.setText(summary.length() > 350 ? summary.substring(0, 310) + "… See Diagnostics for details." : summary);
    snapshotStatus.setTooltip(new javafx.scene.control.Tooltip(summary));
    status.setText(connection.status() + " — snapshot captured at " + data.environment().collectedAt()
        + (legacyGt ? " · GTCEu registry is legacy evidence" : ""));
    environment.setText(data.environment().minecraftVersion() + " / " + data.environment().loader() + " " + data.environment().loaderVersion() + " / Companion " + data.environment().companionVersion() + " / source: " + data.environment().sourceInstance());
    counts.setText("Items: " + count(RuntimeData.Kind.ITEM) + "   Blocks: " + count(RuntimeData.Kind.BLOCK) + "   Fluids: " + count(RuntimeData.Kind.FLUID) + "   Recipe types: " + count(RuntimeData.Kind.RECIPE_TYPE) + "   Serializers: " + count(RuntimeData.Kind.RECIPE_SERIALIZER) + "   Tags: " + data.tags().size() + "   Recipes: " + data.recipes().size());
    lastSync.setText((cached ? "Cached snapshot collected: " : "Last sync: ") + data.environment().collectedAt());
    registries.getItems().setAll(data.registries());
    diagnostics.setText(summary + "\n" + data.diagnostics().stream()
        .map(note -> note.replaceFirst(" \\(\\d+ without a verified editor projection\\)$", ""))
        .collect(java.util.stream.Collectors.joining("\n")) + "\nSnapshot: " + file
        + "\nRuntime confidence applies only to this environment/time. Original source JSON is not inferred.");
    final var excluded = data.recipes().stream().filter(recipe ->
        !dev.recipeeditor.recipeengine.RecipeTypeDefinition.isRecipe(recipe.type())
            || !dev.recipeeditor.recipeengine.RecipeTypeDefinition.isRecipe(recipe.serializer()))
        .map(recipe -> recipe.id() + " · " + recipe.serializer() + " · excluded by the recipe type filter").toList();
    if (!excluded.isEmpty()) addDiagnostics(excluded);
    buttons();
    if (mountEditor) publishToEditor(data, file);
  }

  private void publishToEditor(final RuntimeData.Snapshot data, final Path file) {
    waitingForCatalog = true;
    if (collectionStarted != 0 && !data.viewerCollectionPending()) collectionStage.setText("4/4 Opening recipe slots");
    apply.accept(data, file);
  }

  void collectionCatalogResult(final RuntimeData.Snapshot data, final boolean mounted) {
    if (snapshot != data) return;
    waitingForCatalog = false;
    if (collectionStarted != 0 && !data.viewerCollectionPending()) {
      final var elapsed = java.time.Duration.ofNanos(System.nanoTime() - collectionStarted);
      collectionStage.setText((mounted ? "Snapshot saved · recipe slots ready" : "Snapshot saved · recipe catalog unavailable")
          + " · " + elapsed.toMinutes() + " min " + elapsed.toSecondsPart() + " s");
      collectionLog(mounted ? "Snapshot saved and recipe slots ready" : "Snapshot saved; recipe catalog unavailable", collectionStarted);
      collectionStarted = 0;
    }
    if (!busy) progress.setProgress(mounted ? 1 : 0);
    if (data.viewerCollectionPending()) Platform.runLater(this::collectPendingViewer);
  }

  void enableRecipeCreation(final RuntimeData.Snapshot data, final java.util.function.Consumer<String> create) {
    if (snapshot == data) recipeTypes.createWith(create);
  }

  private long count(final RuntimeData.Kind kind) {
    return snapshot.registries().stream().filter(r -> r.kind() == kind).count();
  }

  public void addDiagnostic(final String message) {
    addDiagnostics(List.of(message));
  }

  public void addDiagnostics(final Collection<String> messages) {
    final var text = new StringBuilder();
    int displayed = 0;
    for (final String message : messages) {
      if (displayed >= 200 || text.length() + message.length() > 64_000) break;
      text.append('\n').append(message);
      displayed++;
    }
    if (displayed < messages.size())
      text.append("\nAdditional diagnostics omitted from this view: ").append(messages.size() - displayed);
    diagnostics.appendText(text.toString());
  }

  private void showSnapshot() {
    if (!openRecipes.getAsBoolean())
      addDiagnostic("Open the matching project and wait for its snapshot to finish merging to browse recipes.");
  }

  private boolean hasOpenedCache() {
    return snapshotFile != null && snapshotFile.getFileName().toString().equals("snapshot.db")
        && snapshotFile.getParent() != null && snapshotFile.getParent().getFileName().toString().matches("[0-9a-f]{64}");
  }

  private void optimizeCache() {
    if (busy || collecting || !hasOpenedCache()) return;
    final var key = new ModpackFingerprint(snapshotFile.getParent().getFileName().toString());
    if (!store.database(key).equals(snapshotFile.toAbsolutePath().normalize())) return;
    busy(true);
    progress.setProgress(-1);
    cacheMaintenance.setText("Estimating reclaimable cache space…");
    cacheOperation(() -> store.space(key), before -> {
      final var review = new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION,
          "Current database: " + mib(before.databaseBytes()) + ". Estimated free pages: " + mib(before.reclaimableBytes())
              + ". Optimization retains " + cacheGenerations.getValue() + " generations, compresses legacy rows and reclaims free pages."
              + " Allow up to three database copies and 16 MiB of free space.",
          ButtonType.OK, ButtonType.CANCEL));
      review.setTitle("Optimize cache");
      if (review.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
        cacheMaintenance.setText("Cache optimization cancelled.");
        finishCacheOperation();
        return;
      }
      cacheOperation(() -> {
        store.optimize(key);
        return store.space(key);
      }, after -> {
        cacheMaintenance.setText("Runtime cache optimized: " + mib(before.databaseBytes()) + " → " + mib(after.databaseBytes()) + ".");
        finishCacheOperation();
      });
    });
  }

  private <T> void cacheOperation(final java.util.concurrent.Callable<T> operation, final Consumer<T> completed) {
    CompletableFuture.supplyAsync(() -> {
      try {
        return operation.call();
      } catch (Exception failure) {
        throw new CompletionException(failure);
      }
    }, storage).whenComplete((result, failure) -> Platform.runLater(() -> {
      if (closed) return;
      if (failure == null) completed.accept(result);
      else {
        cacheMaintenance.setText("Runtime cache optimization failed.");
        finishCacheOperation();
        error(failure);
      }
    }));
  }

  private String mib(final long bytes) {
    return String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024));
  }

  private void finishCacheOperation() {
    progress.setProgress(0);
    busy(false);
  }

  private void busy(final boolean value) {
    busy = value;
    buttons();
    if (!value) startPreviewWork();
  }

  private void buttons() {
    refreshGregTech.setDisable(busy || collecting || pack == null || !connection.gregTechRefreshAvailable());
    companionButton();
    pause.setDisable(!collecting || collectionState == CollectionState.PAUSED || collectionCancelled);
    resume.setDisable(busy || reconnecting || !(collecting && collectionPaused || !collecting && interruptedMode != null && previews.canCollect()));
    stop.setDisable(collectionCancelled || !collecting && !reconnecting && interruptedMode == null);
    collectors.forEach(button -> button.setDisable(collecting || reconnecting || busy ||
        !(button.getText().equals("Validate Preview Cache") ? previews.canValidate() : previews.canCollect()) || button.getText().equals("Refresh Localized Names") && !connection.itemLocalizationAvailable()));
    final var viewer = connection.viewerStatus();
    previewAvailability.setText("Item preview: " + previews.collectionBlocker().orElseGet(connection::previewUnavailableReason)
        + (viewer.isEmpty() ? "" : "\n" + viewer) + "\n" + connection.capabilitySummary());
    view.setDisable(snapshot == null || busy && snapshot.viewerCollectionFailure().isEmpty());
    final var s = connection.status();
    connect.setDisable(busy || s == CompanionConnectionStatus.CONNECTING || s == CompanionConnectionStatus.SYNCHRONIZING);
    disconnect.setDisable(s == CompanionConnectionStatus.DISCONNECTED);
    sync.setDisable(busy || collecting || s != CompanionConnectionStatus.CONNECTED);
    final boolean pendingViewer = snapshot != null && snapshot.viewerCollectionFailure().isPresent();
    retryViewer.setVisible(pendingViewer);
    retryViewer.setManaged(pendingViewer);
    retryViewer.setDisable(busy || collecting || !pendingViewer || !connection.canRetryViewer(snapshot)
        || pack != null && (snapshotFile == null || !snapshotFile.getFileName().toString().equals("snapshot.db")));
    cancel.setDisable(s != CompanionConnectionStatus.SYNCHRONIZING);
    load.setDisable(busy);
    offline.setDisable(busy || pack == null);
    optimizeCache.setDisable(busy || collecting || !hasOpenedCache());
    keepCacheBackups.setDisable(busy || collecting);
    cacheGenerations.setDisable(busy || collecting);
    session.setDisable(busy);
  }

  private void error(final Throwable failure) {
    logger.warn("Runtime operation failed; previous complete snapshot retained", failure);
    Throwable cause = failure;
    while (cause.getCause() != null && !(cause instanceof SnapshotLifecycle.VerificationFailure)
        && !(cause instanceof SqliteSnapshotStore.IncompatibleSchema)) cause = cause.getCause();
    final String detail = cause.getMessage() == null ? "Runtime operation failed." : cause.getMessage();
    final String code = cause instanceof SnapshotLifecycle.VerificationFailure invalid ? invalid.code()
        : cause instanceof SqliteSnapshotStore.IncompatibleSchema ? "SNAPSHOT_SCHEMA_INCOMPATIBLE"
        : detail.toLowerCase(Locale.ROOT).contains("protocol version") ? "COMPANION_PROTOCOL_INCOMPATIBLE"
        : "";
    diagnostics.appendText("\n" + (code.isEmpty() ? "" : code + " · ") + detail);
    status.setText(detail + " Previous complete snapshot retained.");
  }

  private TableColumn<RuntimeData.Registry, String> column(final String name, final java.util.function.Function<RuntimeData.Registry, String> text, final int width) {
    final var c = new TableColumn<RuntimeData.Registry, String>(name);
    c.setCellValueFactory(v -> new ReadOnlyStringWrapper(text.apply(v.getValue())));
    c.setPrefWidth(width);
    return c;
  }

  @Override
  public void close() {
    closed = true;
    collectionCancelled = true;
    connection.removeListener(previewListener);
    if (previewRequest != null) previewRequest.cancel(false);
    connection.disconnect();
    previewCollection.shutdownNow();
    companionRefresh.stop();
    storage.shutdown();
  }
}
