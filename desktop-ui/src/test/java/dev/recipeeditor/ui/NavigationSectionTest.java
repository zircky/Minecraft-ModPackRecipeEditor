package dev.recipeeditor.ui;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

final class NavigationSectionTest {
  @Test
  void exposesRequiredNavigationInOrder() {
    assertEquals(java.util.List.of("Projects", "Mods", "Items", "Fluids", "Chemicals", "Materials", "Recipes", "Runtime", "Analyzer", "Settings"),
        Arrays.stream(NavigationSection.values()).map(NavigationSection::title).toList());
  }

  @Test
  void everySectionExplainsItsEmptyState() {
    for (final var section : NavigationSection.values()) {
      assertFalse(section.emptyTitle().isBlank());
      assertFalse(section.description().isBlank());
    }
  }
}
