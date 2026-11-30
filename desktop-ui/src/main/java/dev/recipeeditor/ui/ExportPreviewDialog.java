package dev.recipeeditor.ui;

import dev.recipeeditor.exporters.ExportPlan;
import dev.recipeeditor.exporters.PlannedRecipe;
import java.util.stream.Collectors;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.*;
import javafx.stage.Window;

final class ExportPreviewDialog extends Dialog<ButtonType> {
    ExportPreviewDialog(final Window owner,final ExportPlan plan,final PlannedRecipe selected) {
        initOwner(owner);
        setTitle("Export Preview");
        setResizable(true);
        final var paths=new ComboBox<>(FXCollections.observableArrayList(plan.files().keySet()));
        paths.setId("export-preview-file");
        paths.setMaxWidth(Double.MAX_VALUE);
        paths.setAccessibleText("Generated file");
        final var kind=new Label();
        final var text=new TextArea();
        text.setId("export-preview-content");
        text.setEditable(false);
        final var copy=new Button("Copy");
        copy.setOnAction(event->{
            final var clipboard=new ClipboardContent();
            clipboard.putString(text.getText());
            Clipboard.getSystemClipboard().setContent(clipboard);
        });
        paths.valueProperty().addListener((observable,before,path)->{
            if(path==null)return;
            text.setText(plan.files().get(path));
            text.positionCaret(0);
            final String format=plan.recipes().stream().filter(row->row.targetFiles().contains(path))
                .map(ExportWizard::formatName).distinct().collect(Collectors.joining(", "));
            kind.setText(format.isEmpty()?"Datapack metadata":format);
        });
        if(selected!=null&&!selected.targetFiles().isEmpty()&&plan.files().containsKey(selected.targetFiles().getFirst()))
            paths.getSelectionModel().select(selected.targetFiles().getFirst());
        else paths.getSelectionModel().selectFirst();
        final var layout=new VBox(8,new Label("Target file"),paths,kind,text,copy);
        layout.setPadding(new Insets(8));
        VBox.setVgrow(text,Priority.ALWAYS);
        getDialogPane().setContent(layout);
        getDialogPane().setPrefSize(720,480);
        getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        new UiTheme().apply(getDialogPane());
    }
}
