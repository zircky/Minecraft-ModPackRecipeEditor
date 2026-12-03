package dev.recipeeditor.ui;

import dev.recipeeditor.core.importing.InstalledMods;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import javafx.scene.control.Tooltip;

import java.util.function.BooleanSupplier;

final class ModFilterCells {
  java.util.List<String> resourceIds(final InstalledMods mods,
      final java.util.stream.Stream<dev.recipeeditor.registry.RegistryEntry> entries, final boolean byMod) {
    if (!byMod) return entries.map(entry -> entry.id().namespace()).distinct().sorted().toList();
    final var sources = new java.util.HashSet<String>();
    entries.flatMap(entry -> entry.sources().stream()).forEach(source -> {
      sources.addAll(source.modIds());
      if (source.type() == dev.recipeeditor.registry.SourceType.VANILLA_ASSET) sources.add("minecraft");
    });
    return mods.filterIds().stream().filter(sources::contains).toList();
  }

  void install(final ComboBox<String> box, final InstalledMods mods, final BooleanSupplier byMod) {
    box.setCellFactory(list -> cell(mods, byMod));
    box.setButtonCell(cell(mods, byMod));
  }

  private ListCell<String> cell(final InstalledMods mods, final BooleanSupplier byMod) {
    return new ListCell<>() {
      @Override
      protected void updateItem(final String id, final boolean empty) {
        super.updateItem(id, empty);
        final boolean installed = !empty && id != null && byMod.getAsBoolean() && mods.contains(id);
        setText(empty ? null : installed ? mods.label(id) : id);
        setTooltip(installed ? new Tooltip(id) : null);
      }
    };
  }
}
