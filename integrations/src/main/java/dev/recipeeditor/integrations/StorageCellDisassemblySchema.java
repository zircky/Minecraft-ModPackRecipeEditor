package dev.recipeeditor.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeTypeDefinition;

/** The AE2 19.2.20 codec stores one input item ID and an ordered list of item stacks. */
public final class StorageCellDisassemblySchema {
  public static final String TYPE = RecipeTypeDefinition.STORAGE_CELL_DISASSEMBLY;
  public static final String CELL = "cell";
  public static final String OUTPUTS = "cell_disassembly_items";
  private static final int MAX_STACK_COUNT = 99;

  boolean draft(final JsonNode root) {
    if (!TYPE.equals(root.path("type").asText()) || !root.path(OUTPUTS).isArray()
        || root.has(CELL) && !validId(root.path(CELL))) return false;
    for (final var stack : root.path(OUTPUTS)) {
      if (!stack.isObject() || !validId(stack.path("id"))) return false;
      final var count = stack.path("count");
      if (stack.has("count") && (!count.isIntegralNumber() || !count.canConvertToInt()
          || count.intValue() < 1 || count.intValue() > MAX_STACK_COUNT)) return false;
      if (stack.has("components") && !stack.path("components").isObject()) return false;
    }
    return true;
  }

  boolean complete(final JsonNode root) {
    return draft(root) && root.has(CELL) && !root.path(OUTPUTS).isEmpty();
  }

  String emptyDraft() {
    final var root = JsonNodeFactory.instance.objectNode().put("type", TYPE);
    root.putArray(OUTPUTS);
    return root.toString();
  }

  void replace(final ObjectNode root, final String slot, final int index, final ResourceLocation id, final int count) {
    if (CELL.equals(slot) && index == 0 && id != null && !id.toString().equals("minecraft:air")) {
      root.put(CELL, id.toString());
      return;
    }
    final var outputs = root.withArray(OUTPUTS);
    if (!OUTPUTS.equals(slot) || index < 0 || index > outputs.size())
      throw new IllegalArgumentException("Unknown storage cell disassembly slot");
    if (id == null && index < outputs.size()) {
      outputs.remove(index);
      return;
    }
    if (id == null || id.toString().equals("minecraft:air") || count < 1 || count > MAX_STACK_COUNT)
      throw new IllegalArgumentException("Choose a result item with a count from 1 to " + MAX_STACK_COUNT);
    final var old = outputs.path(index);
    final boolean sameItem = old.isObject() && ResourceLocation.parse(old.path("id").asText()).equals(id);
    if (old.isObject() && !sameItem && old.properties().stream()
        .anyMatch(entry -> !entry.getKey().equals("id") && !entry.getKey().equals("count")))
      throw new IllegalArgumentException("This output contains stack data. Remove the slot before replacing the item.");
    final var stack = sameItem ? (ObjectNode) old.deepCopy() : JsonNodeFactory.instance.objectNode();
    stack.put("id", id.toString()).put("count", count);
    if (index == outputs.size()) outputs.add(stack);
    else outputs.set(index, stack);
  }

  private boolean validId(final JsonNode value) {
    if (!value.isTextual()) return false;
    try {
      return !ResourceLocation.parse(value.asText()).toString().equals("minecraft:air");
    } catch (IllegalArgumentException invalid) {
      return false;
    }
  }
}
