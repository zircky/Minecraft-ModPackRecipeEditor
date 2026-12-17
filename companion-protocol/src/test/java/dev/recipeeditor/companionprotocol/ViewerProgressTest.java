package dev.recipeeditor.companionprotocol;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ViewerProgressTest {
  @Test
  void estimatesOnlyAfterARepresentativeSample() {
    assertEquals(-1, ViewerProgress.estimateSeconds(1, 87_291, 3_000_000_000L));
    assertEquals(-1, ViewerProgress.estimateSeconds(2_000, 87_291, 2_000_000_000L));
    assertEquals(12, ViewerProgress.estimateSeconds(2_000, 8_000, 4_000_000_000L));
    assertEquals(0, ViewerProgress.estimateSeconds(5, 5, 100_000_000L));
    assertEquals(-1, ViewerProgress.estimateSeconds(1, -1, 3_000_000_000L));
  }
}
