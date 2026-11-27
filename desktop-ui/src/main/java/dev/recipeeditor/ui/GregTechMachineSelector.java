package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine;
import java.util.List;
import java.util.function.Consumer;
import javafx.collections.FXCollections;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;

/** Target selection belongs to the editor. Applying a change remains explicit. */
final class GregTechMachineSelector extends HBox {
    GregTechMachineSelector(final List<Machine> machines,final ResourceLocation selected,final Consumer<Machine> onChange) {
        super(8);
        final var combo=new ComboBox<>(FXCollections.observableArrayList(machines));
        combo.setId("gt-machine-type");
        combo.setCellFactory(list->machineCell());
        combo.setButtonCell(machineCell());
        final var apply=new Button("Use machine");
        apply.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                ()->combo.getValue()==null||combo.getValue().id().equals(selected),combo.valueProperty()));
        machines.stream().filter(machine->machine.id().equals(selected)).findFirst().ifPresent(combo::setValue);
        apply.setOnAction(event->onChange.accept(combo.getValue()));
        getChildren().addAll(new Label("Machine"),combo,apply);
    }

    private ListCell<Machine> machineCell() {
        return new ListCell<>() {
            @Override protected void updateItem(final Machine machine,final boolean empty) {
                super.updateItem(machine,empty);
                setText(empty||machine==null?null:machine.label());
                setTooltip(empty||machine==null?null:new Tooltip(machine.id().toString()));
            }
        };
    }
}
