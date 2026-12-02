package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine;
import javafx.collections.FXCollections;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;

import java.util.List;
import java.util.function.Consumer;

/**
 * Target selection belongs to the editor. Applying a change remains explicit.
 */
final class GregTechMachineSelector extends HBox {
  GregTechMachineSelector(final List<Machine> machines, final ResourceLocation selected, final Consumer<Machine> onChange) {
    super(8);
    final var combo = new ComboBox<>(FXCollections.observableArrayList(machines));
    combo.setId("gt-machine-type");
    combo.setCellFactory(list -> machineCell());
    combo.setButtonCell(machineCell());
    machines.stream().filter(machine -> machine.id().equals(selected)).findFirst().ifPresent(combo::setValue);
    final var current = combo.getValue();
    combo.setOnAction(event -> {
      final var target = combo.getValue();
      if (target != null && !target.id().equals(selected)) {
        combo.setValue(current);
        onChange.accept(target);
      }
    });
    getChildren().addAll(new Label("Recipe Type"), combo);
  }

  private ListCell<Machine> machineCell() {
    return new ListCell<>() {
      @Override
      protected void updateItem(final Machine machine, final boolean empty) {
        super.updateItem(machine, empty);
        setText(empty || machine == null ? null : machine.label());
        setTooltip(empty || machine == null ? null : new Tooltip(machine.id().toString()));
      }
    };
  }
}
