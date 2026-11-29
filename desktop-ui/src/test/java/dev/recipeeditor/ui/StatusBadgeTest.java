package dev.recipeeditor.ui;

import java.util.Map;
import javafx.css.PseudoClass;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
final class StatusBadgeTest {
    @Test void reusedBadgeKeepsExactlyOneColorAndExposesOriginalStatus() throws Exception {
        FxLayoutTestSupport.run(() -> {
            final var badge = new StatusBadge();
            final var colors = Map.ofEntries(Map.entry("PARSED", "positive"),
                Map.entry("PARTIALLY_SUPPORTED", "partial"), Map.entry("UNSUPPORTED", "negative"),
                Map.entry("UNCHANGED", "neutral"), Map.entry("MODIFIED", "modified"),
                Map.entry("CREATED", "positive"), Map.entry("DELETED", "negative"),
                Map.entry("MIXED", "mixed"), Map.entry("SOURCE CONFLICT", "conflict"));
            colors.forEach((value, color) -> {
                badge.update("Status", value, "Actual recipe diagnostic");
                assertFalse(badge.getText().isBlank());
                assertTrue(badge.getPseudoClassStates().contains(PseudoClass.getPseudoClass(color)));
                assertEquals(1, colors.values().stream().distinct()
                    .filter(name -> badge.getPseudoClassStates().contains(PseudoClass.getPseudoClass(name))).count());
                assertEquals("Status: " + value + "\n\nActual recipe diagnostic", badge.getAccessibleText());
            });
        });
    }
}
