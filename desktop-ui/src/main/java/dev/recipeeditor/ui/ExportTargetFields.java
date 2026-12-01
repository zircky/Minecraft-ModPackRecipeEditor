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
    private final ComboBox<String> file=new ComboBox<>();
    private final TextField name=file.getEditor();
    private final javafx.scene.control.Button fresh=new javafx.scene.control.Button("New file");
    private final Label extension=new Label();
    private final Label folderLabel=new Label("Target folder");
    private final Label nameLabel=new Label("File name");
    private boolean datapack;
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
        file.setEditable(true);
        file.setId("export-script-file");
        file.setMinWidth(150);
        fresh.setOnAction(event->{file.getSelectionModel().clearSelection();name.clear();name.requestFocus();});
        fresh.managedProperty().bind(fresh.visibleProperty());
        extension.setMinWidth(32);
        folderLabel.setMinWidth(Region.USE_PREF_SIZE);
        nameLabel.setMinWidth(Region.USE_PREF_SIZE);
        getChildren().addAll(folderLabel,folder,nameLabel,file,extension,fresh);
    }

    void onChange(final Runnable changed) {
        folder.getEditor().textProperty().addListener((value,before,after)->{if(!loading)changed.run();});
        name.textProperty().addListener((value,before,after)->{if(!loading)changed.run();});
    }

    ExportTarget target() {
        if(datapack) {
            final String location=folder.getEditor().getText();
            final String pack=name.getText().isBlank()?"custom_recipes":name.getText();
            return new ExportTarget(location.isBlank()?pack:location+"/"+pack,"");
        }
        return new ExportTarget(folder.getEditor().getText(),name.getText());
    }

    void target(final ExportTarget target) {
        loading=true;
        final int slash=datapack?target.folder().lastIndexOf('/'):-1;
        final String location=datapack?(slash<0?"":target.folder().substring(0,slash)):target.folder();
        folder.setValue(location);
        folder.getEditor().setText(location);
        name.setText(datapack?(target.folder().isEmpty()?"custom_recipes":target.folder().substring(slash+1)):target.fileName());
        loading=false;
    }

    void configure(final boolean pack,final boolean json) {
        datapack=pack;
        folderLabel.setText(pack?"Datapack location":"Target folder");
        nameLabel.setText(pack?"Datapack name":"File name");
        name.setAccessibleText(nameLabel.getText());
        name.setId(pack?"datapack-name":"export-file-name");
        for(final var control:List.of(nameLabel,file,extension)) {
            control.setVisible(pack||!json);
            control.setManaged(control.isVisible());
        }
        extension.setVisible(!json);
        extension.setManaged(!json);
        folderLabel.setVisible(pack||!json);
        folderLabel.setManaged(folderLabel.isVisible());
        folder.setVisible(pack||!json);
        folder.setManaged(folder.isVisible());
    }

    void extension(final String value) {
        extension.setText(value);
        fresh.setVisible(value.equals(".js"));
    }

    void scripts(final List<String> paths) {
        final String entered=name.getText();
        loading=true;
        try{file.getItems().setAll(paths);name.setText(entered);}
        finally{loading=false;}
    }

    void defaults(final String relativePath) {
        final boolean previous=loading;
        final String entered=folder.getEditor().getText();
        final String enteredName=name.getText();
        loading=true;
        try {
            final int slash=relativePath.lastIndexOf('/');
            final int extension=relativePath.lastIndexOf('.');
            folder.setPromptText(datapack?"Selected root, or saves/<world>/datapacks":
                relativePath.isEmpty()?"":slash<0?".":relativePath.substring(0,slash));
            file.setPromptText(datapack?"custom_recipes":relativePath.substring(slash+1,extension>slash?extension:relativePath.length()));
            if(!entered.equals(folder.getEditor().getText()))folder.getEditor().setText(entered);
            if(!enteredName.equals(name.getText()))name.setText(enteredName);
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
