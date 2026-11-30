package dev.recipeeditor.app;

import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.modpackparser.DefaultModpackImportService;
import dev.recipeeditor.recipeengine.RecipeParseStatus;
import dev.recipeeditor.app.project.FileProjectPersistence;
import dev.recipeeditor.app.release.BuildMetadata;
import dev.recipeeditor.companionclient.CompanionConnectionService;
import dev.recipeeditor.companionclient.RuntimeSnapshotService;
import dev.recipeeditor.exporters.ExportPlanner;
import dev.recipeeditor.exporters.ExportValidator;
import dev.recipeeditor.exporters.RecipeExportService;
import dev.recipeeditor.recipeengine.editor.RecipeEditorService;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.TextureResourceService;
import dev.recipeeditor.ui.MainWindow;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import javafx.application.Platform;
import javafx.scene.control.ToggleButton;
import javafx.stage.Stage;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
final class RecipeFormatAdapterTest {
    private static final String PAYLOAD = """
            {"type":"minecraft:crafting_shapeless","ingredients":[{"item":"minecraft:dirt"}],
             "result":{"item":"minecraft:stone"},"futureField":{"nested":[1,true]}}
            """;

    @TempDir Path instance;

    @Test
    void usesTheSharedRecipeBrowserWhenSwitchingMinecraftVersions() throws Exception {
        final var legacy = Files.createDirectory(instance.resolve("legacy"));
        final var modern = Files.createDirectory(instance.resolve("modern"));
        createFixture(legacy, "1.20.1", "net.minecraftforge", "47.4.28",
                "data/test/recipes/legacy.json", PAYLOAD);
        createFixture(modern, "1.21.1", "net.neoforged", "21.1.172",
                "data/test/recipe/modern.json", PAYLOAD.replace("\"result\":{\"item\"", "\"result\":{\"id\""));
        try {
            Platform.startup(() -> Platform.setImplicitExit(false));
        } catch (IllegalStateException alreadyStarted) { }
        try (var importer = new DefaultModpackImportService(); var analysis = new DefaultStaticAnalysisService();
             var textures = new TextureResourceService(); var projects = new FileProjectPersistence();
             var connection = new CompanionConnectionService();
             var exports = new RecipeExportService(new ExportPlanner(List.of(),
                     new ExportValidator(new RecipeValidator(List.of(), new RegistryIndex(List.of())))))) {
            final var window = onFx(() -> new MainWindow(BuildMetadata.load().applicationInfo(), importer, analysis,
                    textures, projects, (result, format) -> new RecipeEditorService(result.recipes(),
                    new RecipeValidator(format.parsers(), result.registry(), format.layout())), exports, ignored -> {},
                    connection, new RuntimeSnapshotService()));
            final var stage = onFx(() -> {
                final var view = new Stage();
                view.setOpacity(0);
                window.show(view, List.of());
                return view;
            });
            try {
                verifyBrowser(window, stage, legacy, "test:legacy");
                verifyBrowser(window, stage, modern, "test:modern");
                verifyBrowser(window, stage, legacy, "test:legacy");
            } finally {
                onFx(() -> { stage.hide(); return null; });
            }
        }
    }

    private void verifyBrowser(final MainWindow window, final Stage stage, final Path instance,
                               final String recipeId) throws Exception {
        final var open = MainWindow.class.getDeclaredMethod("importDirectory", Path.class);
        open.setAccessible(true);
        final var catalog = MainWindow.class.getDeclaredField("discovered");
        catalog.setAccessible(true);
        onFx(() -> { open.invoke(window, instance); return null; });
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            final boolean loaded = onFx(() -> catalog.get(window) instanceof dev.recipeeditor.recipeengine.DiscoveryResult result
                    && result.recipes().recipes().stream().anyMatch(recipe -> recipe.id().toString().equals(recipeId)));
            if (loaded) {
                onFx(() -> {
                    final var root = stage.getScene().getRoot();
                    root.lookupAll(".toggle-button").stream()
                            .filter(node -> node instanceof ToggleButton button && button.getText().equals("Recipes"))
                            .map(ToggleButton.class::cast).findFirst().orElseThrow().fire();
                    root.applyCss();
                    root.layout();
                    assertNotNull(root.lookup("#recipe-table"));
                    assertNotNull(root.lookup("#recipe-details"));
                    return null;
                });
                return;
            }
            Thread.sleep(40);
        }
        fail("Recipe catalog failed to open " + recipeId);
    }

    private static <T> T onFx(final Callable<T> task) throws Exception {
        final var action = new FutureTask<>(task);
        Platform.runLater(action);
        return action.get(20, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @CsvSource({"1.20.1,net.minecraftforge,47.4.28,FORGE,data/test/recipes/nested/sample.json,PARTIALLY_PARSED",
            "1.21.1,net.neoforged,21.1.172,NEOFORGE,data/test/recipe/nested/sample.json,PARTIALLY_PARSED",
            "1.16.5,net.minecraftforge,36.2.39,FORGE,data/test/recipes/nested/sample.json,UNSUPPORTED",
            "26.3,net.fabricmc.fabric-loader,0.16.0,FABRIC,data/test/recipe/nested/sample.json,UNSUPPORTED"})
    void importsFromFilesWithoutCompanion(final String version, final String loaderUid, final String loaderVersion,
            final ModLoaderType expectedLoader, final String recipePath, final String expectedStatus) throws Exception {
        final String payload=version.equals("1.21.1")?PAYLOAD.replace("\"result\":{\"item\"", "\"result\":{\"id\""):PAYLOAD;
        createFixture(instance, version, loaderUid, loaderVersion, recipePath, payload);
        try (var importer = new DefaultModpackImportService(); var analysis = new DefaultStaticAnalysisService()) {
            final var pack = importer.start(instance, progress -> {}).result().get(15, TimeUnit.SECONDS).modpack();
            assertEquals(version, pack.minecraftVersion().value());
            assertEquals(expectedLoader, pack.loader().type());
            assertEquals(loaderVersion, pack.loader().version());
            final var result = analysis.start(pack, progress -> {}).result().get(20, TimeUnit.SECONDS);
            final var recipes = result.recipes().recipes().stream().filter(recipe->recipe.id().namespace().equals("test")).toList();
            assertEquals(1, recipes.size());
            final var recipe = recipes.getFirst();
            assertEquals("test:nested/sample", recipe.id().toString());
            assertEquals(recipePath, recipe.source().internalPath());
            assertEquals(RecipeParseStatus.valueOf(expectedStatus), recipe.status());
            assertEquals(payload, recipe.rawJson());
            if (recipe.status() == RecipeParseStatus.PARTIALLY_PARSED) assertFalse(recipe.inputs().isEmpty());
        }
    }

    @Test void rejectsImportBelowMinimumBeforeScanningMods() throws Exception {
        createFixture(instance,"1.12.2","net.minecraftforge","14.23.5.2860","assets/test/recipes/sample.json",PAYLOAD);
        final var stages=new java.util.concurrent.CopyOnWriteArrayList<String>();
        try (var importer=new DefaultModpackImportService()) {
            final var failure=assertThrows(java.util.concurrent.ExecutionException.class,()->importer
                .start(instance,progress->stages.add(progress.stage())).result().get(15,TimeUnit.SECONDS));
            assertInstanceOf(dev.recipeeditor.core.importing.MinecraftCompatibilityPolicy.UnsupportedVersion.class,failure.getCause());
            assertTrue(failure.getCause().getMessage().contains("1.12.2"));
            assertTrue(stages.stream().noneMatch(stage->stage.contains("Scanning JAR")));
        }
    }

    private void createFixture(final Path instance, final String version, final String loaderUid,
                               final String loaderVersion, final String recipePath, final String payload) throws Exception {
        Files.writeString(instance.resolve("mmc-pack.json"), """
                {"components":[{"uid":"net.minecraft","version":"%s"},{"uid":"%s","version":"%s"}]}
                """.formatted(version, loaderUid, loaderVersion));
        final Path mods = Files.createDirectory(instance.resolve("mods"));
        final Path jar = mods.resolve("fixture.jar");
        try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry(recipePath));
            zip.write(payload.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("data/test/wrong_recipe_dir/ignore.json"));
            zip.write(payload.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }
}
