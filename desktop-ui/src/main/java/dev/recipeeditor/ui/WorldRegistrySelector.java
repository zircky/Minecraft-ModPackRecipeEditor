package dev.recipeeditor.ui;

import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;

import java.util.Locale;

final class WorldRegistrySelector extends VBox {
  private final SimpleStringProperty value = new SimpleStringProperty("");

  WorldRegistrySelector(final WorldRegistryIndex index, final String kind, final String initial) {
    setSpacing(5);
    final var search = new TextField();
    search.setPromptText("Search name, namespace or ID");
    search.setAccessibleText("Search " + kind);
    final var rows = new FilteredList<>(FXCollections.observableArrayList(index.registries().getOrDefault(kind, java.util.List.of())));
    final var list = new ListView<>(rows);
    list.setPrefHeight(130);
    list.setAccessibleText(kind);
    list.setPlaceholder(new Label("No matching entries in this project's registry"));
    final var evidence = new Label(index.evidence());
    evidence.setWrapText(true);
    final var selected = new Label();
    selected.setWrapText(true);
    final var members = new TextArea();
    members.setEditable(false);
    members.setPrefRowCount(3);
    final var tagEntries = new TitledPane("Biome tag members", members);
    tagEntries.setExpanded(false);
    value.set(initial);
    final Runnable update = () -> {
      final var match = index.registries().getOrDefault(kind, java.util.List.of()).stream()
          .filter(entry -> entry.id().equals(value.get())).findFirst();
      selected.setText(match.map(entry -> entry.source() + " · " + entry.id()).orElseGet(() -> value.get().isBlank()
          ? "Select a registry entry." : "Existing reference is absent from the available registry: " + value.get()));
      final var resolved = match.flatMap(WorldRegistryIndex.Entry::members);
      tagEntries.setText(resolved.map(entries -> entries.isEmpty() ? "Empty registered tag" : "Biome tag members (" + entries.size() + ")")
          .orElse("Biome tag membership unavailable"));
      members.setText(resolved.map(entries -> String.join("\n", entries)).orElse(""));
    };
    search.textProperty().addListener((o, before, after) -> {
      final var query = after.strip().toLowerCase(Locale.ROOT);
      rows.setPredicate(entry -> entry.toString().toLowerCase(Locale.ROOT).contains(query));
    });
    list.getSelectionModel().selectedItemProperty().addListener((o, before, after) -> {
      if (after != null) value.set(after.id());
    });
    value.addListener((o, before, after) -> update.run());
    getChildren().addAll(search, list, selected, evidence);
    if (kind.equals("biome_tag")) getChildren().add(tagEntries);
    rows.stream().filter(entry -> entry.id().equals(initial)).findFirst().ifPresent(list.getSelectionModel()::select);
    update.run();
  }

  SimpleStringProperty selection() { return value; }
}
