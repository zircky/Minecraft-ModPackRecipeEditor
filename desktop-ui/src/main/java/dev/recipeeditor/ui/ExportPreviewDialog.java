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
        this(owner,plan,selected,null);
    }

    ExportPreviewDialog(final Window owner,final ExportPlan plan,final PlannedRecipe selected,
            final dev.recipeeditor.exporters.RecipeExportService service) {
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
        final var compare=new Button("Compare existing file");
        compare.setVisible(service!=null);
        compare.managedProperty().bind(compare.visibleProperty());
        compare.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
            ()->paths.getValue()==null||plan.expectedHashes().getOrDefault(paths.getValue(),"").isEmpty(),paths.valueProperty()));
        compare.setOnAction(event->{
            final String path=paths.getValue();
            service.existingText(plan,path).whenComplete((existing,error)->javafx.application.Platform.runLater(()->{
                if(!isShowing())return;
                final var dialog=new Dialog<ButtonType>();
                dialog.initOwner(getDialogPane().getScene().getWindow());
                dialog.setTitle("Existing and generated file · "+path);
                final var left=readOnly(error==null?existing:error.getCause()==null?error.getMessage():error.getCause().getMessage());
                final var right=readOnly(plan.files().get(path));
                final var rows=new TabPane();
                rows.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
                rows.getTabs().add(new Tab("Before and after",new SplitPane(new VBox(4,new Label("Existing file"),left),
                    new VBox(4,new Label("Generated file"),right))));
                if(error==null)rows.getTabs().add(new Tab("Diff",readOnly(diff(existing,plan.files().get(path)))));
                dialog.getDialogPane().setContent(rows);
                dialog.getDialogPane().setPrefSize(900,500);
                dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
                new UiTheme().apply(dialog.getDialogPane());
                dialog.showAndWait();
            }));
        });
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
        final var layout=new VBox(8,new Label("Target file"),paths,kind,text,new HBox(8,copy,compare));
        layout.setPadding(new Insets(8));
        VBox.setVgrow(text,Priority.ALWAYS);
        getDialogPane().setContent(layout);
        getDialogPane().setPrefSize(720,480);
        getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        new UiTheme().apply(getDialogPane());
    }

    private TextArea readOnly(final String value) {
        final var area=new TextArea(value);
        area.setEditable(false);
        VBox.setVgrow(area,Priority.ALWAYS);
        return area;
    }

    private String diff(final String before,final String after) {
        if(before.equals(after))return "No changes";
        final var old=before.lines().toList();
        final var next=after.lines().toList();
        int head=0,tail=0;
        while(head<Math.min(old.size(),next.size())&&old.get(head).equals(next.get(head)))head++;
        while(tail<Math.min(old.size(),next.size())-head
            &&old.get(old.size()-1-tail).equals(next.get(next.size()-1-tail)))tail++;
        final var text=new StringBuilder("Changed region at line "+(head+1)+"\n");
        old.subList(head,old.size()-tail).forEach(line->text.append("- ").append(line).append('\n'));
        next.subList(head,next.size()-tail).forEach(line->text.append("+ ").append(line).append('\n'));
        return text.toString();
    }
}
