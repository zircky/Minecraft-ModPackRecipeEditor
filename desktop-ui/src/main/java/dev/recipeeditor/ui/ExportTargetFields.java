package dev.recipeeditor.ui;

import dev.recipeeditor.exporters.ExportTarget;
import java.util.List;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

final class ExportTargetFields extends HBox {
    private final ComboBox<String> folder=new ComboBox<>();
    private final TextField name=new TextField();
    private final Label extension=new Label();
    private boolean loading;

    ExportTargetFields() {
        super(8);
        folder.setId("export-target-folder");
        folder.setEditable(true);
        folder.setAccessibleText("Target folder relative to export root");
        folder.setMaxWidth(Double.MAX_VALUE);
        folder.setMinWidth(100);
        HBox.setHgrow(folder,Priority.ALWAYS);
        name.setId("export-file-name");
        name.setAccessibleText("File name or template");
        name.setPrefColumnCount(19);
        name.setMinWidth(100);
        extension.setMinWidth(32);
        final var folderLabel=new Label("Target folder");
        final var nameLabel=new Label("File name");
        folderLabel.setMinWidth(Region.USE_PREF_SIZE);
        nameLabel.setMinWidth(Region.USE_PREF_SIZE);
        getChildren().addAll(folderLabel,folder,nameLabel,name,extension);
    }

    void onChange(final Runnable changed) {
        folder.getEditor().textProperty().addListener((value,before,after)->{if(!loading)changed.run();});
        name.textProperty().addListener((value,before,after)->{if(!loading)changed.run();});
    }

    ExportTarget target() {
        return new ExportTarget(folder.getEditor().getText(),name.getText());
    }

    void target(final ExportTarget target) {
        loading=true;
        folder.setValue(target.folder());
        folder.getEditor().setText(target.folder());
        name.setText(target.fileName());
        loading=false;
    }

    void extension(final String value) {
        extension.setText(value);
    }

    void defaults(final String relativePath) {
        final boolean previous=loading;
        final String entered=folder.getEditor().getText();
        loading=true;
        try {
            final int slash=relativePath.lastIndexOf('/');
            final int extension=relativePath.lastIndexOf('.');
            folder.setPromptText(relativePath.isEmpty()?"":slash<0?".":relativePath.substring(0,slash));
            name.setPromptText(relativePath.substring(slash+1,extension>slash?extension:relativePath.length()));
            if(!entered.equals(folder.getEditor().getText()))folder.getEditor().setText(entered);
        } finally {
            loading=previous;
        }
    }

    void suggestions(final List<String> values) {
        loading=true;
        final String entered=folder.getEditor().getText();
        folder.getItems().setAll(values);
        folder.getEditor().setText(entered);
        loading=false;
    }
}
