package dev.recipeeditor.ui;

import dev.recipeeditor.exporters.ExportPlan;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TextArea;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

@Tag("integration")
final class ExportPreviewDialogTest {
  @Test
  void selectingGeneratedFilesSwapsReadOnlyContents() throws Exception {
    FxLayoutTestSupport.run(() -> {
      final var plan = new ExportPlan(null, List.of(), Map.of("a.js", "first", "b.json", "second"),
          Map.of(), Set.of(), List.of());
      final var dialog = new ExportPreviewDialog(null, plan, null);
      final var pane = dialog.getDialogPane();
      final var files = (ComboBox<?>) pane.lookup("#export-preview-file");
      final var contents = (TextArea) pane.lookup("#export-preview-content");
      assertEquals(List.of("a.js", "b.json"), files.getItems());
      assertFalse(contents.isEditable());
      assertEquals("first", contents.getText());
      files.getSelectionModel().select(1);
      assertEquals("second", contents.getText());
    });
  }
}
