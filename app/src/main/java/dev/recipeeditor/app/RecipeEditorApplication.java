package dev.recipeeditor.app;

import dev.recipeeditor.app.dev.DeveloperDiagnostics;
import dev.recipeeditor.app.project.FileProjectPersistence;
import dev.recipeeditor.app.release.ReleaseInformationView;
import dev.recipeeditor.companionclient.CompanionConnectionService;
import dev.recipeeditor.companionclient.RuntimeSnapshotService;
import dev.recipeeditor.exporters.*;
import dev.recipeeditor.modpackparser.DefaultModpackImportService;
import dev.recipeeditor.recipeengine.editor.RecipeEditorService;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.TextureResourceService;
import dev.recipeeditor.ui.MainWindow;
import javafx.application.Application;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

public final class RecipeEditorApplication extends Application {
  private final dev.recipeeditor.app.dev.ApplicationMode mode = dev.recipeeditor.app.dev.ApplicationMode.parse(System.getProperty("app.mode"));
  private final java.util.Optional<dev.recipeeditor.app.dev.DeveloperDiagnostics> developer = dev.recipeeditor.app.dev.DeveloperDiagnostics.activate(mode);
  private final DefaultModpackImportService importService = new DefaultModpackImportService();
  private final DefaultStaticAnalysisService analysisService = new DefaultStaticAnalysisService();
  private final TextureResourceService textures = new TextureResourceService();
  private final FileProjectPersistence persistence = new FileProjectPersistence();
  private final RecipeExportService exports = new RecipeExportService(new ExportPlanner(List.of(new DatapackRecipeExporter(), new KubeJsRecipeExporter(), new CraftTweakerRecipeExporter()), new ExportValidator(new RecipeValidator(new dev.recipeeditor.integrations.ProjectRecipeParsers().parsers(), new RegistryIndex(List.of())))));
  private final CompanionConnectionService companion = new CompanionConnectionService();
  private final RuntimeSnapshotService runtimeSnapshots = new RuntimeSnapshotService();
  private final Logger logger = LoggerFactory.getLogger(RecipeEditorApplication.class);

  @Override
  public void start(final Stage stage) {
    final var metadata = dev.recipeeditor.app.release.BuildMetadata.load();
    final var info = metadata.applicationInfo();
    final var release = new ReleaseInformationView(metadata,
        path -> getHostServices().showDocument(path.toUri().toString()));
    release.installIcons(stage);
    final var headerActions = new ArrayList<>(release.headerActions(stage));
    developer.ifPresent(diagnostics -> headerActions.add(diagnostics.headerAction(stage)));
    dev.recipeeditor.ui.rendering.InventoryPreviewProvider.shared().client(companion);
    new MainWindow(info, importService, analysisService, textures, persistence,
        (result, format) -> new RecipeEditorService(result.recipes(),
            new RecipeValidator(format.parsers(), result.registry(), format.layout())),
        exports, path -> getHostServices().showDocument(path.toUri().toString()), companion, runtimeSnapshots)
        .show(stage, headerActions);
    logger.info("Started {} {}", info.name(), info.version());
    logger.info("Build protocol={}, companion={}, projectFormat={}, releaseStatus={}", metadata.protocolVersion(),
        metadata.companionVersion(), metadata.projectFormatVersion(), metadata.releaseStatus());
    logger.info("Application mode {}, Java {}", mode, Runtime.version());
    if (LoggerFactory.getILoggerFactory() instanceof ch.qos.logback.classic.LoggerContext context) {
      final var file = context.getLogger(Logger.ROOT_LOGGER_NAME).getAppender("FILE");
      if (file == null || !file.isStarted()) {
        final var warning = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.WARNING);
        warning.initOwner(stage);
        warning.setTitle("Application logging");
        warning.setHeaderText("Could not start file logging");
        warning.setContentText("The editor is running. Check that this log folder is writable:\n"
            + dev.recipeeditor.core.ApplicationDirectories.current().logs());
        warning.show();
      }
    }
    developer.ifPresent(DeveloperDiagnostics::showConsole);
  }

  @Override
  public void stop() {
    dev.recipeeditor.ui.rendering.InventoryPreviewProvider.shared().close();
    companion.close();
    exports.close();
    importService.close();
    analysisService.close();
    textures.close();
    persistence.close();
    logger.info("Application stopped");
    developer.ifPresent(dev.recipeeditor.app.dev.DeveloperDiagnostics::close);
  }
}
