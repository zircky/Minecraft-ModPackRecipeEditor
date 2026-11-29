package dev.recipeeditor.app.release;

import dev.recipeeditor.app.DefaultStaticAnalysisService;
import dev.recipeeditor.app.dev.ApplicationMode;
import dev.recipeeditor.app.dev.DeveloperDiagnostics;
import dev.recipeeditor.app.project.FileProjectPersistence;
import dev.recipeeditor.companionclient.CompanionConnectionService;
import dev.recipeeditor.companionclient.RuntimeSnapshotService;
import dev.recipeeditor.core.ApplicationDirectories;
import dev.recipeeditor.exporters.ExportPlanner;
import dev.recipeeditor.exporters.ExportValidator;
import dev.recipeeditor.exporters.RecipeExportService;
import dev.recipeeditor.integrations.ProjectRecipeParsers;
import dev.recipeeditor.modpackparser.DefaultModpackImportService;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.TextureResourceService;
import dev.recipeeditor.ui.MainWindow;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToolBar;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
final class CompactHeaderLayoutTest {
    @Test void keepsTwoRowsAndRightHandControlsAtScaledViewportWidths() throws Exception {
        try {
            Platform.startup(() -> Platform.setImplicitExit(false));
        } catch (IllegalStateException alreadyStarted) { }
        final var check = new FutureTask<Void>(() -> {
            verifyHeader(ApplicationMode.PRODUCTION);
            verifyHeader(ApplicationMode.DEV);
            return null;
        });
        Platform.runLater(check);
        check.get(20, TimeUnit.SECONDS);
    }

    private void verifyHeader(final ApplicationMode mode) {
        final var metadata = BuildMetadata.load();
        final var logsPath = new AtomicReference<Path>();
        final var release = new ReleaseInformationView(metadata, logsPath::set);
        final var stage = new Stage();
        stage.setOpacity(0);
        final var developer = DeveloperDiagnostics.activate(mode);
        try (final var importer = new DefaultModpackImportService();
             final var analyzer = new DefaultStaticAnalysisService();
             final var textures = new TextureResourceService();
             final var projects = new FileProjectPersistence();
             final var companion = new CompanionConnectionService();
             final var exports = new RecipeExportService(new ExportPlanner(List.of(),
                     new ExportValidator(new RecipeValidator(new ProjectRecipeParsers().parsers(), new RegistryIndex(List.of())))))) {
            final var actions = new ArrayList<>(release.headerActions(stage));
            developer.ifPresent(console -> actions.add(console.headerAction(stage)));
            final var window = new MainWindow(metadata.applicationInfo(), importer, analyzer, textures, projects,
                    (result, format) -> { throw new AssertionError("Navigation opened a project"); },
                    exports, ignored -> {}, companion, new RuntimeSnapshotService());
            window.show(stage, actions);
            final var shell = (BorderPane) stage.getScene().getRoot();
            final var toolbar = assertInstanceOf(VBox.class, shell.getTop());
            assertEquals(2, toolbar.getChildren().size());
            final var header = assertInstanceOf(HBox.class, toolbar.getChildren().getFirst());
            final var section = assertInstanceOf(Label.class, header.getChildren().get(2));
            final var actionBar = assertInstanceOf(ToolBar.class, header.getChildren().get(3));
            final var version = assertInstanceOf(Label.class, header.getChildren().getLast());
            assertEquals(metadata.desktopVersion(), version.getText());
            assertEquals(mode == ApplicationMode.DEV ? 3 : 2, actionBar.getItems().size());
            assertEquals("About", actions.getFirst().getText());
            assertEquals("Open Logs Folder", actions.get(1).getText());
            actions.get(1).fire();
            assertEquals(ApplicationDirectories.current().logs(), logsPath.get());
            for (final var node : ((VBox) shell.getLeft()).getChildren()) {
                if (node instanceof ToggleButton navigation) {
                    navigation.fire();
                    assertEquals(navigation.getText(), section.getText());
                    assertSame(toolbar, shell.getTop());
                }
            }
            for (final var resolution : List.of(new int[]{1280, 720}, new int[]{1366, 768}, new int[]{1920, 1080}, new int[]{2560, 1440})) {
                for (final double scale : new double[]{1, 1.25, 1.5}) {
                    layout(shell, resolution[0] / scale, resolution[1] / scale);
                    assertOrdered(header.getChildren(), header.getWidth());
                    assertEquals(toolbar.getHeight(), shell.getCenter().getLayoutY(), 1);
                }
            }
            layout(shell, 780, 480);
            assertOrdered(header.getChildren(), header.getWidth());
            final var overflow = actionBar.lookup(".tool-bar-overflow-button");
            assertEquals(mode == ApplicationMode.DEV, overflow != null && overflow.isVisible());
            layout(shell, 1280, 720);
            assertFalse(overflow != null && overflow.isVisible());
        } finally {
            stage.hide();
            developer.ifPresent(DeveloperDiagnostics::close);
        }
    }

    private void layout(final BorderPane root, final double width, final double height) {
        root.resize(width, height);
        root.applyCss();
        root.layout();
    }

    private void assertOrdered(final List<Node> controls, final double width) {
        double right = 0;
        for (final var control : controls) {
            final var bounds = control.getBoundsInParent();
            assertTrue(bounds.getMinX() >= right - 1, () -> "Header controls overlap at " + width);
            right = bounds.getMaxX();
        }
        assertTrue(right <= width + 1, () -> "Header controls extend beyond " + width);
    }
}
