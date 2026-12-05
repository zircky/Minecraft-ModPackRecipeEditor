package dev.recipeeditor.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.ResourceKind;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Block and fluid state transforms plus optional item drops, as defined by AE2. */
public final class EntropyRecipeSchema {
  public static final String TYPE = "ae2:entropy";
  public static final List<String> MODES = List.of("heat", "cool");

  public enum Slot {
    INPUT_BLOCK("input", "block", ResourceKind.BLOCK),
    INPUT_FLUID("input", "fluid", ResourceKind.FLUID),
    OUTPUT_BLOCK("output", "block", ResourceKind.BLOCK),
    OUTPUT_FLUID("output", "fluid", ResourceKind.FLUID),
    DROPS("output", "drops", ResourceKind.ITEM);

    private final String section;
    private final String field;
    private final ResourceKind kind;

    Slot(final String section, final String field, final ResourceKind kind) {
      this.section = section;
      this.field = field;
      this.kind = kind;
    }

    public String group() { return section + "." + field; }
    public ResourceKind kind() { return kind; }

    public static Optional<Slot> forGroup(final String group) {
      return Arrays.stream(values()).filter(slot -> slot.group().equals(group)).findFirst();
    }

    public JsonNode value(final JsonNode root) {
      return root.path(section).path(field);
    }
  }

  boolean draft(final JsonNode root, final String itemKey) {
    if (!TYPE.equals(root.path("type").asText()) || !MODES.contains(root.path("mode").asText())
        || !root.path("input").isObject() || !root.path("output").isObject()) return false;
    for (final var slot : Slot.values()) {
      final var value = slot.value(root);
      if (value.isMissingNode()) continue;
      if (slot != Slot.DROPS) {
        if (!resource(value, "id")) return false;
      } else {
        if (!value.isArray()) return false;
        for (final var drop : value)
          if (!resource(drop, itemKey) || ResourceLocation.parse(drop.path(itemKey).asText()).toString().equals("minecraft:air")
              || drop.has("count") && (!drop.path("count").isIntegralNumber() || !drop.path("count").canConvertToInt()
                  || drop.path("count").asInt() < 1)) return false;
      }
    }
    return true;
  }

  boolean complete(final JsonNode root, final String itemKey) {
    return draft(root, itemKey)
        && (!Slot.INPUT_BLOCK.value(root).isMissingNode() || !Slot.INPUT_FLUID.value(root).isMissingNode())
        && (!Slot.OUTPUT_BLOCK.value(root).isMissingNode() || !Slot.OUTPUT_FLUID.value(root).isMissingNode()
            || !Slot.DROPS.value(root).isEmpty());
  }

  void replace(final ObjectNode root, final Slot slot, final int index, final ResourceLocation id,
               final int count, final String itemKey) {
    final var section = (ObjectNode) root.get(slot.section);
    if (slot != Slot.DROPS) {
      if (id == null) section.remove(slot.field);
      else section.withObjectProperty(slot.field).put("id", id.toString());
      return;
    }
    final var drops = section.withArray(slot.field);
    if (index < 0 || index > drops.size()) throw new IllegalArgumentException("Unknown item drop");
    if (id == null) {
      drops.remove(index);
      if (drops.isEmpty()) section.remove(slot.field);
      return;
    }
    if (count < 1) throw new IllegalArgumentException("Enter a positive item count");
    final var drop = index == drops.size() ? drops.addObject() : (ObjectNode) drops.get(index);
    final int fields = 1 + (drop.has("count") ? 1 : 0);
    if (!drop.path(itemKey).asText().equals(id.toString()) && drop.size() > fields)
      throw new IllegalArgumentException("Use Raw JSON to replace an item drop with stack components.");
    drop.put(itemKey, id.toString()).put("count", count);
  }

  private boolean resource(final JsonNode value, final String field) {
    if (!value.isObject() || !value.path(field).isTextual()) return false;
    ResourceLocation.parse(value.path(field).asText());
    return true;
  }
}
