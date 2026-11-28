package dev.recipeeditor.ui;

import dev.recipeeditor.companionprotocol.RuntimeData.Snapshot;
import dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog;
import dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog.Machine;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;

import java.util.*;
import java.util.function.Function;

final class GregTechCapabilitiesView extends VBox {
    GregTechCapabilitiesView(final Snapshot snapshot) {
        super(8);
        final var catalog = new GregTechMachineCatalog();
        final var types = catalog.load(snapshot);
        final var confirmed = types.stream().filter(Machine::confirmed).toList();
        final var metadata = confirmed.isEmpty() ? Map.<String,String>of() : confirmed.getFirst().metadata();
        final var build = new Label("GTCEu " + snapshot.mods().stream().filter(mod->mod.id().equals("gtceu"))
                .map(mod->mod.version()).findFirst().orElse("UNKNOWN") + " · SHA-256 "
                + metadata.getOrDefault("gt.jarSha256","UNKNOWN") + "\nKubeJS "
                + snapshot.mods().stream().filter(mod->mod.id().equals("kubejs")).map(mod->mod.version()).findFirst().orElse("UNKNOWN"));
        build.setWrapText(true);
        final var summary = new Label((confirmed.isEmpty() ? "Registry not verified. Legacy snapshot evidence."
                : "Captured registry · " + confirmed.size()+" types, "+catalog.machines(snapshot).size()+" machine definitions, "
                        +confirmed.stream().mapToInt(Machine::recipeCount).sum()+" recipes, "
                        +confirmed.stream().filter(type->type.recipeCount()==0).count()+" empty types, "
                        +confirmed.stream().filter(Machine::schemaObserved).count()+" observed schema entries.")
                + "\nSnapshot: " + snapshot.environment().collectedAt());
        summary.setWrapText(true);
        final var search = new TextField();
        search.setPromptText("Search type ID, name, namespace or registered machine");
        final var rows = new FilteredList<>(FXCollections.observableArrayList(types));
        final var table = new TableView<>(rows);
        table.getColumns().add(column("Recipe Type",type->type.label()+" · "+type.id(),310));
        table.getColumns().add(column("Source",type->type.sourceMod(),86));
        table.getColumns().add(column("Machines",type->Integer.toString(type.registeredMachines().size()),76));
        table.getColumns().add(column("Recipes",type->Integer.toString(type.recipeCount()),76));
        table.getColumns().add(column("KubeJS schema",type->type.metadata().getOrDefault("gt.schemaStatus","UNKNOWN"),122));
        search.textProperty().addListener((observable,old,value)->{
            final String query=value.strip().toLowerCase(Locale.ROOT);
            rows.setPredicate(type->type.id().toString().contains(query) || type.label().toLowerCase(Locale.ROOT).contains(query)
                    || type.registeredMachines().stream().anyMatch(machine->machine.id().toString().contains(query)
                        || machine.label().toLowerCase(Locale.ROOT).contains(query)));
        });
        final var details = new TextArea();
        details.setEditable(false);
        details.setPrefRowCount(6);
        details.setWrapText(true);
        table.getSelectionModel().selectedItemProperty().addListener((observable,old,type)->details.setText(type==null?"":
                "Machines: "+type.registeredMachines().stream().map(machine->machine.id().toString()).toList()
                +"\nDeclared limits: "+new TreeMap<>(type.limits())+"\nMetadata: "+new TreeMap<>(type.metadata())
                +"\nCreate/edit/export require a verified codec and target schema for the installed build."));
        getChildren().addAll(build,summary,search,table,details);
        setPrefWidth(760);
    }

    private TableColumn<Machine,String> column(final String title, final Function<Machine,String> text, final int width) {
        final var column=new TableColumn<Machine,String>(title);
        column.setPrefWidth(width);
        column.setCellValueFactory(cell->new ReadOnlyStringWrapper(text.apply(cell.getValue())));
        return column;
    }
}
