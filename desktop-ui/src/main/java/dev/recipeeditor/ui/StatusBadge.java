package dev.recipeeditor.ui;

import java.util.Locale;
import javafx.css.PseudoClass;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;

final class StatusBadge extends Label {
    private final Tooltip details = new Tooltip();
    private PseudoClass color;

    StatusBadge() {
        getStyleClass().add("status-badge");
    }

    void update(final String heading, final String value, final String description) {
        if (color != null) pseudoClassStateChanged(color, false);
        color = PseudoClass.getPseudoClass(switch (value) {
            case "SUPPORTED", "PARSED", "CREATED" -> "positive";
            case "PARTIALLY_SUPPORTED", "PARTIALLY_PARSED" -> "partial";
            case "UNSUPPORTED", "INVALID", "DELETED" -> "negative";
            case "MODIFIED" -> "modified";
            case "MIXED" -> "mixed";
            case "CONFLICT", "SOURCE CONFLICT" -> "conflict";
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
            case "SOURCE CONFLICT" -> "Conflict";
            default -> value.substring(0, 1) + value.substring(1).toLowerCase(Locale.ROOT);
        };
    }
}
