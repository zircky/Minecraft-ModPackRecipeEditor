package dev.recipeeditor.ui;

import javafx.css.PseudoClass;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;

import java.util.Locale;

final class StatusBadge extends Label {
  private final Tooltip details = new Tooltip();
  private PseudoClass color;

  StatusBadge() {
    getStyleClass().add("status-badge");
  }

  void update(final String heading, final String value, final String description) {
    if (color != null) pseudoClassStateChanged(color, false);
    color = PseudoClass.getPseudoClass(switch (value) {
      case "SUPPORTED", "PARSED", "CREATED", "READY", "SPECIALIZED_EDITOR", "DYNAMIC_EDITABLE" -> "positive";
      case "PARTIALLY_SUPPORTED", "PARTIALLY_PARSED", "DYNAMIC_READ_ONLY", "FIELDS_ONLY" -> "partial";
      case "UNSUPPORTED", "INVALID", "DELETED", "INVALID_FILENAME", "INVALID_DIRECTORY", "OUTSIDE_ROOT",
           "READ_ONLY", "FORMAT_MISMATCH", "FORMAT_UNRESOLVED", "RECIPE_ID_CONFLICT", "BLOCKED", "NO_EDITOR" -> "negative";
      case "MODIFIED" -> "modified";
      case "MIXED" -> "mixed";
      case "CONFLICT", "SOURCE CONFLICT", "FILE_EXISTS" -> "conflict";
      default -> "neutral";
    });
    pseudoClassStateChanged(color, true);
    setText(display(value));
    details.setText(heading + ": " + value + (description.isBlank() ? "" : "\n\n" + description));
    setAccessibleText(details.getText());
    setTooltip(details);
  }

  private String display(final String value) {
    return switch (value) {
      case "PARTIALLY_SUPPORTED", "PARTIALLY_PARSED" -> "Partial";
      case "DYNAMIC_EDITABLE" -> "Dynamic · editable";
      case "DYNAMIC_READ_ONLY" -> "Dynamic · read-only slots";
      case "SOURCE CONFLICT" -> "Conflict";
      default -> value.substring(0, 1) + value.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
    };
  }
}
