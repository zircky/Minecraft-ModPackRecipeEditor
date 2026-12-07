package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class ProjectSlotRolesTest {
  @Test
  void confirmationAppliesToMatchingArrayPositionsAndCanBeRevoked() {
    final var raw = JsonParser.parseString("""
        {"type":"fixture:machine","inputs":[{"item":"fixture:a"},{"item":"fixture:b"},{"tag":"fixture:items"}]}
        """).getAsJsonObject();
    final var slots = new InferredRecipeSlots(Map.of()).find(raw);
    final var key = ProjectSlotRoles.key("fixture:machine", slots.get(0), raw);
    assertEquals("/inputs/*", key.pointer());
    assertEquals(key, ProjectSlotRoles.key("fixture:machine", slots.get(1), raw));
    assertNotEquals(key, ProjectSlotRoles.key("fixture:machine", slots.get(2), raw));
    final var original = new ProjectSlotRoles(List.of(), () -> {});
    original.confirm(key, Direction.AUXILIARY);
    assertTrue(original.dirty());
    final var reopened = new ProjectSlotRoles(original.values(), () -> {});
    final var confirmed = slots.get(1).withUserRole(reopened.get(key).role());
    assertTrue(confirmed.editable());
    assertEquals(InferredRecipeSlots.Confidence.LOW, confirmed.confidence());
    assertEquals(InferredRecipeSlots.RoleSource.USER_CONFIRMED, confirmed.roleSource());
    reopened.revert(key);
    assertNull(reopened.get(key));
    assertTrue(reopened.dirty());
  }
}
