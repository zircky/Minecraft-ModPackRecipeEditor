package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeGroupingService;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.editor.RecipeEditorService;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.TagIndex;
import javafx.scene.control.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
final class RecipeBrowserIntegrationTest {
  @Test
  void deletingARecipeShrinksItsGroupAndUndoRestoresThePages() throws Exception {
    final var first = RecipeLayoutTestFixtures.cooking();
    final var registry = new RegistryIndex(List.of());
    final var validator = new RecipeValidator(new dev.recipeeditor.integrations.Vanilla1201Parsers().parsers(), registry);
    final var second = validator.validate("other:second", first.rawJson(), first.source()).recipe();
    final var index = new RecipeIndex(List.of(first, second), new TagIndex(List.of()));
    final var discovery = new DiscoveryResult(java.nio.file.Path.of("."), registry, index, List.of(), 0);
    final var editor = new RecipeEditorService(index, validator);
    final var prefs = java.util.prefs.Preferences.userRoot().node("RecipeEditorTests/" + UUID.randomUUID());
    final var views = new RecipeBrowserView[1];
    try (final var tasks = new EditorTasks()) {
      FxLayoutTestSupport.run(() -> {
        views[0] = new RecipeBrowserView(discovery, editor, tasks, (r, f) -> {
        },
            new dev.recipeeditor.integrations.api.IntegrationContext("1.20.1", dev.recipeeditor.core.importing.ModLoaderType.FORGE, Map.of(), Map.of()), prefs);
        new javafx.scene.Scene(views[0], 1200, 750);
        views[0].applyCss();
        views[0].layout();
        ((Button) views[0].lookup("#recipe-next-page")).fire();
        editor.delete(first.id());
      });
      FxLayoutTestSupport.run(() -> {
        final var view = views[0];
        final var table = (TableView<?>) view.lookup("#recipe-table");
        final var group = (RecipeGroupingService.Group) table.getItems().getFirst();
        assertEquals(List.of(second), group.recipes());
        assertNull(view.lookup("#recipe-page-status"));
        editor.delete(second.id());
      });
      FxLayoutTestSupport.run(() -> {
        final var table = (TableView<?>) views[0].lookup("#recipe-table");
        assertTrue(table.getItems().isEmpty());
        editor.undo();
        editor.undo();
      });
      FxLayoutTestSupport.run(() -> {
        final var table = (TableView<?>) views[0].lookup("#recipe-table");
        assertEquals(2, ((RecipeGroupingService.Group) table.getItems().getFirst()).size());
      });
    } finally {
      if (views[0] != null) FxLayoutTestSupport.run(views[0]::close);
      prefs.removeNode();
    }
  }

  @Test
  void groupsRecipesNavigatesPagesAndFiltersBeforeGrouping() throws Exception {
    final var first = RecipeLayoutTestFixtures.cooking();
    final var validator = new RecipeValidator(new dev.recipeeditor.integrations.Vanilla1201Parsers().parsers(), new RegistryIndex(List.of()));
    final var second = validator.validate("other:second", first.rawJson(), first.source()).recipe();
    final var index = new RecipeIndex(List.of(first, second), new TagIndex(List.of()));
    final var discovery = new DiscoveryResult(java.nio.file.Path.of("."), new RegistryIndex(List.of()), index, List.of(), 0);
    final var prefs = java.util.prefs.Preferences.userRoot().node("RecipeEditorTests/" + UUID.randomUUID());
    try (final var tasks = new EditorTasks()) {
      FxLayoutTestSupport.run(() -> {
        try (final var view = new RecipeBrowserView(discovery, new RecipeEditorService(index, validator), tasks, (r, f) -> {
        }, new dev.recipeeditor.integrations.api.IntegrationContext("1.20.1", dev.recipeeditor.core.importing.ModLoaderType.FORGE, Map.of(), Map.of()), prefs)) {
          new javafx.scene.Scene(view, 1200, 750);
          view.applyCss();
          view.layout();
          final var table = (TableView<?>) view.lookup("#recipe-table");
          final var search = (TextField) view.lookup("#recipe-search");
          view.projectFile(java.nio.file.Path.of("grouping-test.json"));
          assertEquals(1, table.getItems().size());
          table.getSelectionModel().selectFirst();
          view.applyCss();
          view.layout();
          final var next = (Button) view.lookup("#recipe-next-page");
          assertNotNull(next);
          assertFalse(next.isDisabled());
          next.fire();
          assertEquals("2 / 2", ((Label) view.lookup("#recipe-page-status")).getText());
          assertTrue(((Button) view.lookup("#recipe-next-page")).isDisabled());
          final var tabs = (TabPane) view.lookup("#recipe-details");
          assertEquals("", ((TextArea) tabs.getTabs().get(2).getContent()).getText());
          tabs.getSelectionModel().select(2);
          assertTrue(((TextArea) tabs.getTabs().get(2).getContent()).getText().contains(first.id().toString()));
          tabs.getSelectionModel().selectFirst();
          search.setText("FURNACE");
          assertEquals(1, table.getItems().size());
          search.setText("other:SECOND");
          assertEquals(1, table.getItems().size());
          assertNull(view.lookup("#recipe-page-status"));
          table.getSelectionModel().selectFirst();
          assertNotNull(view.lookup(".recipe-layout"));
          assertEquals(first.rawJson(), second.rawJson());
          search.clear();
          @SuppressWarnings("unchecked") final var mode = (ComboBox<String>) view.lookup("#recipe-grouping-mode");
          mode.setValue("Individual Recipes");
          assertEquals(2, table.getItems().size());
        }
      });
      assertEquals("Individual Recipes", prefs.get(prefs.keys()[0], ""));
    } finally {
      prefs.removeNode();
    }
  }
}
