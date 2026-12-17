package dev.recipeeditor.ui;

import dev.recipeeditor.companionclient.update.GitHubUpdates;
import dev.recipeeditor.companionclient.update.GitHubUpdates.*;
import dev.recipeeditor.companionclient.update.SemanticVersion;
import dev.recipeeditor.core.ApplicationDirectories;
import javafx.animation.*;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Window;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import java.util.prefs.Preferences;

final class UpdateCenter implements AutoCloseable {
  private final GitHubUpdates service = new GitHubUpdates();
  private final WindowsUpdate windows = new WindowsUpdate();
  private final Preferences preferences = Preferences.userNodeForPackage(UpdateCenter.class);
  private final String installed;
  private final SemanticVersion current;
  private final Timeline timer;
  private final Button offer = new Button();
  private final Button check = new Button("Check for updates");
  private final Label checked = new Label(), available = new Label(), notice = new Label();
  private final VBox settings;
  private final Consumer<Runnable> restart;
  private final Supplier<Path> activeProject;
  private final BiConsumer<GitHubUpdates, List<Release>> companion;
  private Channel channel;
  private Task<List<Release>> lookup;
  private boolean closed;

  UpdateCenter(final String installed, final Consumer<Runnable> restart, final Supplier<Path> activeProject,
               final BiConsumer<GitHubUpdates, List<Release>> companion) {
    this.installed = installed;
    current = new SemanticVersion(installed);
    this.restart = restart;
    this.activeProject = activeProject;
    this.companion = companion;
    final var auto = new CheckBox("Automatically check for updates");
    auto.setSelected(preferences.getBoolean("automaticUpdateChecks", true));
    final var channels = new ComboBox<>(FXCollections.observableArrayList(Channel.STABLE, Channel.PREVIEW));
    channel = Channel.valueOf(preferences.get("updateChannel", current.preview() ? "PREVIEW" : "STABLE"));
    channels.setValue(channel);
    checked.setText("Last checked: " + preferences.get("lastUpdateCheck", "Never"));
    available.setText("Available version: —");
    notice.setWrapText(true);
    settings = new VBox(12, new Label("Updates"), new Label("Installed version: " + installed), available,
        new HBox(8, new Label("Update channel"), channels), auto, check, checked, notice);
    settings.setPadding(new Insets(16));
    final var directories = ApplicationDirectories.current();
    final var cacheFolder = new Label(directories.cache().toString());
    cacheFolder.setWrapText(true);
    final var cacheNotice = new Label();
    cacheNotice.setWrapText(true);
    final var chooseCache = new Button("Choose cache folder…");
    final var resetCache = new Button("Use default cache folder");
    chooseCache.setOnAction(event -> {
      final var chooser = new javafx.stage.DirectoryChooser();
      chooser.setTitle("Choose Minecraft Recipe Editor cache folder");
      if (Files.isDirectory(directories.cache())) chooser.setInitialDirectory(directories.cache().toFile());
      final var selected = chooser.showDialog(settings.getScene().getWindow());
      if (selected != null) changeCacheFolder(directories, selected.toPath(), cacheNotice);
    });
    resetCache.setOnAction(event -> changeCacheFolder(directories, null, cacheNotice));
    settings.getChildren().addAll(new Separator(), new Label("Current cache folder"), cacheFolder,
        new HBox(8, chooseCache, resetCache), cacheNotice);
    hideOffer();
    check.setOnAction(event -> check());
    timer = new Timeline(new KeyFrame(javafx.util.Duration.hours(6), event -> {
      if (auto.isSelected()) check();
    }));
    timer.setCycleCount(Animation.INDEFINITE);
    timer.play();
    channels.setOnAction(event -> {
      channel = channels.getValue();
      preferences.put("updateChannel", channel.name());
      if (lookup != null) lookup.cancel();
      lookup = null;
      hideOffer();
      check();
    });
    auto.setOnAction(event -> {
      preferences.putBoolean("automaticUpdateChecks", auto.isSelected());
      if (auto.isSelected()) check();
    });
    if (auto.isSelected()) Platform.runLater(this::check);
  }

  Button offer() { return offer; }
  VBox settings() { return settings; }

  private void changeCacheFolder(final ApplicationDirectories directories, final Path selected, final Label notice) {
    try {
      directories.saveCacheLocation(selected);
      notice.setText(selected == null ? "The default cache folder will be used after restart."
          : "Restart to use " + selected + ". Existing cache files stay in the current folder.");
    } catch (java.io.IOException failure) {
      notice.setText("Could not save the cache folder. " + failure.getMessage());
    }
  }

  void check() {
    if (closed || lookup != null) return;
    final Channel requested = channel;
    final var task = new Task<List<Release>>() {
      @Override protected List<Release> call() throws Exception {
        windows.detectInstallation();
        return service.releases(requested);
      }
    };
    lookup = task;
    check.setDisable(true);
    notice.setText("Checking GitHub Releases…");
    task.setOnSucceeded(event -> {
      if (lookup != task || closed) return;
      done();
      final var releases = task.getValue();
      companion.accept(service, releases);
      final var newer = releases.stream().filter(release -> new SemanticVersion(release.version()).compareTo(current) > 0).toList();
      final var applicable = newer.stream().filter(release -> !packages(release).isEmpty()).findFirst();
      available.setText("Available version: " + newer.stream().findFirst().map(Release::version).orElse("—"));
      hideOffer();
      if (applicable.isPresent()) {
        final var release = applicable.orElseThrow();
        offer.setText("↑ Update " + release.version());
        offer.setOnAction(action -> showOffer(release));
        offer.setVisible(true);
        offer.setManaged(true);
        notice.setText("");
      } else notice.setText(newer.isEmpty() ? "No newer update is available on this channel."
          : "No compatible installer for this application package.");
    });
    task.setOnFailed(event -> {
      if (lookup != task || closed) return;
      done();
      notice.setText("Update check failed: " + task.getException().getMessage());
    });
    Thread.ofVirtual().name("github-release-check").start(task);
  }

  private List<Artifact> packages(final Release release) {
    return windows.kinds().stream().flatMap(kind -> release.artifacts().stream()
        .filter(artifact -> artifact.kind() == kind && windows.supports(artifact, installed))).toList();
  }

  private void done() {
    lookup = null;
    check.setDisable(false);
    final String time = ZonedDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z"));
    preferences.put("lastUpdateCheck", time);
    checked.setText("Last checked: " + time);
  }

  private void hideOffer() {
    offer.setVisible(false);
    offer.setManaged(false);
  }

  private void showOffer(final Release release) {
    final var owner = offer.getScene().getWindow();
    final var download = new ButtonType("Download and install", ButtonBar.ButtonData.OK_DONE);
    final var dialog = new UiTheme().apply(new Alert(Alert.AlertType.INFORMATION, "", download, new ButtonType("Later", ButtonBar.ButtonData.CANCEL_CLOSE)));
    dialog.initOwner(owner);
    dialog.setHeaderText("Application update available");
    final var packages = new ComboBox<>(FXCollections.observableArrayList(packages(release)));
    packages.setConverter(new javafx.util.StringConverter<>() {
      @Override public String toString(final Artifact item) { return item == null ? "" : item.kind().name(); }
      @Override public Artifact fromString(final String value) { throw new UnsupportedOperationException(); }
    });
    packages.getSelectionModel().selectFirst();
    final var size = new Label();
    size.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(
        () -> "Download size: " + size(packages.getValue().bytes()), packages.valueProperty()));
    final var notes = new TextArea(release.notes());
    notes.setEditable(false);
    notes.setWrapText(true);
    notes.setPrefRowCount(9);
    dialog.getDialogPane().setContent(new VBox(8, new Label("Installed: " + installed),
        new Label("Available: " + release.version()), packages, size,
        new Label("Released: " + release.published().atZone(ZoneId.systemDefault()).toLocalDate()), notes));
    if (dialog.showAndWait().orElse(ButtonType.CANCEL) != download) return;
    final var artifact = packages.getValue();
    download(owner, service, artifact, file -> {
      final var apply = new ButtonType("Restart and update", ButtonBar.ButtonData.OK_DONE);
      final var confirm = new UiTheme().apply(new Alert(Alert.AlertType.CONFIRMATION,
          "The verified update is ready to install.", apply, ButtonType.CANCEL));
      confirm.initOwner(owner);
      if (confirm.showAndWait().orElse(ButtonType.CANCEL) == apply)
        restart.accept(() -> prepareRestart(owner, artifact, file));
    }, error -> showError(owner, error));
  }

  private void prepareRestart(final Window owner, final Artifact artifact, final Path file) {
    final var project = activeProject.get();
    final var root = owner.getScene().getRoot();
    root.setDisable(true);
    final var task = new Task<Void>() {
      @Override protected Void call() throws Exception {
        windows.handoff(artifact, file, installed, project);
        return null;
      }
    };
    task.setOnSucceeded(event -> owner.hide());
    task.setOnFailed(event -> {
      root.setDisable(false);
      showError(owner, task.getException());
    });
    Thread.ofVirtual().name("windows-update-handoff").start(task);
  }

  static void download(final Window owner, final GitHubUpdates service, final Artifact artifact,
                       final Consumer<Path> completed, final Consumer<Throwable> failed) {
    final var dialog = new Dialog<Void>();
    dialog.initOwner(owner);
    new UiTheme().apply(dialog);
    dialog.setTitle("Downloading update");
    final var bar = new ProgressBar();
    bar.setPrefWidth(360);
    final var detail = new Label();
    dialog.getDialogPane().setContent(new VBox(8, new Label(artifact.name()), bar, detail));
    dialog.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
    final var transfer = new Transfer();
    final var task = new Task<Path>() {
      @Override protected Path call() throws Exception {
        final Path root = ApplicationDirectories.current().local().resolve("updates");
        Files.createDirectories(root);
        return service.download(artifact, Files.createTempDirectory(root, "verified-"), transfer, status -> {
          updateProgress(status.received(), status.total());
          updateMessage("%d%% · %s / %s · %s/s".formatted(status.received() * 100 / status.total(),
              size(status.received()), size(status.total()), size(status.bytesPerSecond())));
        });
      }
    };
    bar.progressProperty().bind(task.progressProperty());
    detail.textProperty().bind(task.messageProperty());
    dialog.setOnCloseRequest(event -> {
      if (!task.isDone()) {
        task.cancel();
        Thread.ofVirtual().start(transfer::cancel);
      }
    });
    task.setOnSucceeded(event -> { dialog.close(); completed.accept(task.getValue()); });
    task.setOnFailed(event -> { dialog.close(); failed.accept(task.getException()); });
    dialog.show();
    Thread.ofVirtual().name("release-download").start(task);
  }

  static void showError(final Window owner, final Throwable problem) {
    final var alert = new UiTheme().apply(new Alert(Alert.AlertType.ERROR, problem.getMessage(), ButtonType.OK));
    alert.initOwner(owner);
    alert.showAndWait();
  }

  private static String size(final long bytes) {
    return bytes < 1024 * 1024 ? "%.0f KiB".formatted(bytes / 1024.0) : "%.1f MiB".formatted(bytes / 1048576.0);
  }

  @Override public void close() {
    closed = true;
    timer.stop();
    if (lookup != null) lookup.cancel();
  }
}
