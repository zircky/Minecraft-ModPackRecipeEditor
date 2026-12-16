package dev.recipeeditor.companionprotocol;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CompactRecipeViewTest {
  @Test
  void chemicalTagsCanRoundTripInTheOptInRegistryDataset() {
    final var tag = new RuntimeData.Tag(RuntimeData.Kind.CHEMICAL, "mekanism:clean", List.of("mekanism:clean_tin"));
    assertEquals(tag, ProtocolCodec.GSON.fromJson(ProtocolCodec.GSON.toJson(tag), RuntimeData.Tag.class));
  }

  @Test
  void bothTransferFormatsPreserveRolesAmountsAndRepeatedVariants() throws Exception {
    final var stack = new RecipeViewSlots.Variant("minecraft:iron_ingot", 1, false);
    final var uniform = new RecipeViewSlots.Slot(RecipeViewSlots.Role.INPUT, RecipeViewSlots.Kind.ITEM, 1, List.of(stack, stack));
    final var mixed = RecipeViewSlots.Slot.of(RecipeViewSlots.Role.OUTPUT, RecipeViewSlots.Kind.ITEM,
        List.of(stack, new RecipeViewSlots.Variant("minecraft:gold_ingot", 2, true)), true);
    final var rendered = RecipeViewSlots.Slot.of(RecipeViewSlots.Role.RENDER_ONLY, RecipeViewSlots.Kind.FLUID,
        List.of(new RecipeViewSlots.Variant("minecraft:water", 200, false)));
    final var row = new RecipeViewSlots(RecipeViewSlots.Source.jei, "test:machine", "test:recipe", List.of(uniform, mixed, rendered));
    final var empty = new RecipeViewSlots(RecipeViewSlots.Source.emi, "test:machine", "test:empty", List.of());
    final var sizes = new long[2];
    for (int i = 0; i < sizes.length; i++) {
      final var frames = new ArrayDeque<ProtocolMessage>();
      final var transfer = new RecordTransfer();
      transfer.send(frames::add, "request", MessageType.RECIPE_VIEW_DATA, "snapshot", List.of(row, empty),
          new JsonObject(), () -> false, i != 0);
      final var result = transfer.receive(frames::remove, "request", MessageType.RECIPE_VIEW_DATA, RecipeViewSlots.class, ignored -> {});
      assertEquals(List.of(row, empty), result.records());
      sizes[i] = result.completion().get("bytes").getAsLong();
    }
    assertTrue(sizes[1] < sizes[0]);
  }
}
