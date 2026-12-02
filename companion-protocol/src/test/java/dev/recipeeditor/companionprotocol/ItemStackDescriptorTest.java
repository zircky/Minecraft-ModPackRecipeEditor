package dev.recipeeditor.companionprotocol;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

final class ItemStackDescriptorTest {
  @Test
  void preservesPayloadAndRecipeCountWithoutAddingCountToImageIdentity() {
    final var stack = new ItemStackDescriptor("test:charge", 6, ItemStackDescriptor.PayloadFormat.SNBT,
        "{Damage:1,CustomModelData:12}", "1.20.1");
    assertEquals(stack, ProtocolCodec.GSON.fromJson(ProtocolCodec.GSON.toJson(stack), ItemStackDescriptor.class));
    assertEquals(stack.preview(64), new ItemStackDescriptor(stack.resourceId(), 1, stack.format(), stack.payload(), stack.minecraftVersion()).preview(64));
    assertNotEquals(stack.preview(64), new ItemPreviewRequest(stack.resourceId(), 64));
  }

  @Test
  void componentPayloadRoundTripsAndIsNotRenderedAsDefault() {
    final var stack = new ItemStackDescriptor("test:charge", 1, ItemStackDescriptor.PayloadFormat.DATA_COMPONENTS,
        "{\"minecraft:damage\":2}", "1.21");
    assertEquals(stack, ProtocolCodec.GSON.fromJson(ProtocolCodec.GSON.toJson(stack), ItemStackDescriptor.class));
    assertEquals(new ItemPreviewRequest("test:charge", 64, "components", stack.payload()), stack.preview(64));
    assertNotEquals(new ItemPreviewRequest("test:charge", 64), stack.preview(64));
  }
}
