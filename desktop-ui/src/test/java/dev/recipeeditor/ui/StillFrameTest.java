package dev.recipeeditor.ui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StillFrameTest {
  @Test void acceptsOnlyOneFullFrameAndSwapsRedAndBlue() {
    var frame = java.nio.ByteBuffer.allocate(1024).putInt(0xffabcdef);
    var image = ResourcePreview.stillFrame(java.util.Base64.getEncoder().encodeToString(frame.array()));
    assertEquals(0xffefcdab, image.getPixelReader().getArgb(0, 0));
    assertNull(ResourcePreview.stillFrame("!".repeat(1368)));
    assertNull(ResourcePreview.stillFrame("A".repeat(1368)));
    assertNull(ResourcePreview.stillFrame(null));
  }
}
