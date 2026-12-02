package dev.recipeeditor.app.dev;

import ch.qos.logback.classic.Level;
import dev.recipeeditor.ui.UiTheme;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.IOException;
import java.nio.file.Files;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;

final class DeveloperConsoleWindow implements AutoCloseable {
  private final DeveloperLogBuffer buffer;
  private final Stage stage = new Stage();
  private final TableView<DeveloperLogBuffer.Event> table = new TableView<>();
  private final javafx.collections.ObservableList<DeveloperLogBuffer.Event> rows = FXCollections.observableArrayList();
  private final FilteredList<DeveloperLogBuffer.Event> visible = new FilteredList<>(rows);
  private final ComboBox<String> level = new ComboBox<>(), module = new ComboBox<>();
  private final TextField search = new TextField();
  private final TextArea details = new TextArea();
  private final Label status = new Label();
  private final CheckBox tail = new CheckBox("Auto-scroll");
  private final ToggleButton pause = new ToggleButton("Pause");
  private final Timeline timer = new Timeline(new KeyFrame(Duration.millis(200), e -> flush()));
  private final DateTimeFormatter clock = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault());
  private long cursor;

  DeveloperConsoleWindow(final Stage owner, final DeveloperLogBuffer buffer, final Consumer<Boolean> trace) {
    this.buffer = buffer;
    stage.initOwner(owner);
    stage.setTitle("Minecraft Recipe Editor — Developer Console");
    table.setId("developer-log-events");
    table.setItems(visible);
    table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
    table.getColumns().addAll(List.of(column("Time", e -> clock.format(e.at()), 110), levelColumn(),
        column("Module", DeveloperLogBuffer.Event::module, 128), column("Message", DeveloperLogBuffer.Event::message, 610)));
    table.getSelectionModel().selectedItemProperty().addListener((p, a, b) -> details.setText(b == null ? "" : b.details()));
    details.setEditable(false);
    details.setWrapText(false);
    details.setPrefRowCount(6);
    final var stack = new Button("Copy Stack Trace");
    stack.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
    stack.setOnAction(e -> {
      final var row = table.getSelectionModel().getSelectedItem();
      if (row != null) copy(row.stack());
    });
    final var copy = new Button("Copy");
    copy.setOnAction(e -> copy(table.getSelectionModel().getSelectedItems().stream().map(DeveloperLogBuffer.Event::details)
        .collect(java.util.stream.Collectors.joining(System.lineSeparator()))));
    final var clear = new Button("Clear");
    clear.setOnAction(e -> {
      cursor = buffer.latest();
      rows.clear();
      flush();
    });
    final var export = new Button("Export Logs");
    export.setOnAction(e -> export());
    final var traceControl = new CheckBox("Capture TRACE");
    traceControl.selectedProperty().addListener((p, a, b) -> trace.accept(b));
    tail.setSelected(true);
    pause.selectedProperty().addListener((p, a, b) -> {
      pause.setText(b ? "Resume" : "Pause");
      flush();
    });
    level.getItems().setAll("All", "TRACE", "DEBUG", "INFO", "WARN", "ERROR");
    level.setValue("All");
    level.setId("developer-log-level");
    module.getItems().setAll("All");
    module.setValue("All");
    module.setId("developer-log-module");
    search.setPromptText("Search logs");
    search.setId("developer-log-search");
    level.valueProperty().addListener((p, a, b) -> filter());
    module.valueProperty().addListener((p, a, b) -> filter());
    search.textProperty().addListener((p, a, b) -> filter());
    final var filters = new FlowPane(8, 6, new Label("Level"), level, new Label("Module"), module, search, traceControl);
    final var controls = new FlowPane(8, 6, tail, pause, clear, copy, export, stack);
    final var split = new SplitPane(table, details);
    split.setOrientation(javafx.geometry.Orientation.VERTICAL);
    split.setDividerPositions(.76);
    final var root = new BorderPane(split, new VBox(8, filters, controls), null, status, null);
    root.setPadding(new Insets(12));
    final var scene = new Scene(root, 1000, 610);
    new UiTheme().apply(scene);
    stage.setScene(scene);
    timer.setCycleCount(Animation.INDEFINITE);
    stage.setOnShown(e -> {
      flush();
      timer.play();
    });
    stage.setOnHidden(e -> timer.stop());
  }

  void show() {
    stage.show();
    stage.toFront();
  }

  @Override
  public void close() {
    timer.stop();
    stage.close();
    rows.clear();
  }

  private void filter() {
    final Level selected = Level.toLevel(level.getValue(), null);
    final String category = "All".equals(module.getValue()) ? null : module.getValue();
    final String query = search.getText().strip().toLowerCase(Locale.ROOT);
    visible.setPredicate(event -> event.matches(selected, category, query));
    flush();
  }

  private void flush() {
    final var batch = buffer.read(pause.isSelected() ? buffer.latest() : cursor, 1000);
    if (!batch.entries().isEmpty()) {
      final var events = batch.entries().stream().map(DeveloperLogBuffer.Entry::event).toList();
      final int overflow = rows.size() + events.size() - buffer.capacity();
      if (overflow > 0) rows.remove(0, Math.min(rows.size(), overflow));
      rows.addAll(events);
      cursor = batch.entries().getLast().sequence();
      final var categories = new TreeSet<String>();
      events.forEach(event -> categories.add(event.module()));
      categories.removeAll(module.getItems());
      module.getItems().addAll(categories);
      if (tail.isSelected() && !visible.isEmpty()) table.scrollTo(visible.size() - 1);
    }
    status.setText((pause.isSelected() ? "PAUSED" : "LIVE") + "   ·   " + visible.size() + " / " + rows.size()
        + " events   ·   Evicted from session buffer " + batch.dropped());
  }

  private TableColumn<DeveloperLogBuffer.Event, String> column(final String title,
                                                               final Function<DeveloperLogBuffer.Event, String> value, final double width) {
    final var column = new TableColumn<DeveloperLogBuffer.Event, String>(title);
    column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
    column.setPrefWidth(width);
    column.setSortable(false);
    return column;
  }

  private TableColumn<DeveloperLogBuffer.Event, String> levelColumn() {
    final var column = column("Level", event -> event.level().levelStr, 75);
    column.setCellFactory(ignored -> new TableCell<>() {
      @Override
      protected void updateItem(final String item, final boolean empty) {
        super.updateItem(item, empty);
        setText(empty ? null : item);
        getStyleClass().removeIf(value -> value.startsWith("dev-level-"));
        if (!empty && item != null) getStyleClass().add("dev-level-" + item.toLowerCase(Locale.ROOT));
      }
    });
    return column;
  }

  private void export() {
    final var chooser = new FileChooser();
    chooser.setTitle("Export filtered developer logs");
    chooser.setInitialFileName("developer-session.log");
    chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Log file", "*.log"));
    final var file = chooser.showSaveDialog(stage);
    if (file == null) return;
    final var snapshot = List.copyOf(visible);
    Thread.startVirtualThread(() -> {
      try {
        write(file.toPath(), snapshot);
      } catch (IOException failure) {
        Platform.runLater(() -> {
          if (!stage.isShowing()) return;
          final var alert = new Alert(Alert.AlertType.ERROR, "The developer log could not be exported.", ButtonType.OK);
          alert.initOwner(stage);
          alert.show();
        });
      }
    });
  }

  static void write(final java.nio.file.Path target, final List<DeveloperLogBuffer.Event> events) throws IOException {
    try (final var writer = Files.newBufferedWriter(target)) {
      for (final var event : events) {
        writer.write(LogRedaction.redact(event.details()));
        writer.newLine();
      }
    }
  }

  private void copy(final String text) {
    if (text.isEmpty()) return;
    final var value = new ClipboardContent();
    value.putString(text);
    Clipboard.getSystemClipboard().setContent(value);
  }
}
