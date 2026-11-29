package dev.recipeeditor.ui;

import dev.recipeeditor.exporters.*;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import java.util.function.Supplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.util.Duration;

final class ExportTargetPreview extends HBox {
    record Probe(ExportProfile profile,RecipeChange change,ExportFormat format,boolean json) {}

    private final StatusBadge badge=new StatusBadge();
    private final Label path=new Label();
    private final Tooltip tooltip=new Tooltip();
    private final PauseTransition debounce=new PauseTransition(Duration.millis(220));
    private long revision;

    ExportTargetPreview(final RecipeExportService service,final Supplier<Probe> current) {
        super(8);
        setAlignment(javafx.geometry.Pos.TOP_LEFT);
        badge.setMinWidth(Region.USE_PREF_SIZE);
        path.setId("export-target-preview");
        path.setMaxWidth(Double.MAX_VALUE);
        path.setMinWidth(0);
        path.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        path.setTooltip(tooltip);
        HBox.setHgrow(path,Priority.ALWAYS);
        getChildren().addAll(badge,path);
        debounce.setOnFinished(event->{
            final long request=revision;
            try {
                final var probe=current.get();
                if(probe==null){show("UNKNOWN","Select a recipe to resolve the target");return;}
                service.inspectTarget(probe.profile(),probe.change(),probe.format(),probe.json()).whenComplete((result,error)->
                    Platform.runLater(()->{
                        if(request!=revision)return;
                        if(error!=null){show("INVALID_DIRECTORY",error.getMessage());return;}
                        final String location=result.path()==null?"":result.path()+" · ";
                        show(result.state().name(),location+result.detail());
                    }));
            } catch(RuntimeException invalid) {
                show("INVALID_DIRECTORY",invalid.getMessage());
            }
        });
        show("UNKNOWN","Select a recipe to resolve the target");
    }

    void refresh() {
        revision++;
        show("UNKNOWN","Checking target path…");
        debounce.playFromStart();
    }

    void stop() {
        revision++;
        debounce.stop();
    }

    private void show(final String state,final String text) {
        badge.update("Target",state,text);
        path.setText(text);
        tooltip.setText(text);
    }
}
