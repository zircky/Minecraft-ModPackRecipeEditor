package dev.recipeeditor.ui;

import com.google.gson.JsonElement;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import dev.recipeeditor.recipeengine.editor.StoredSlotRole;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

final class ProjectSlotRoles {
  private final Map<StoredSlotRole.Key, StoredSlotRole> current = new LinkedHashMap<>();
  private List<StoredSlotRole> persisted;
  private final Runnable changed;

  ProjectSlotRoles(final List<StoredSlotRole> saved, final Runnable changed) {
    persisted = List.copyOf(saved);
    persisted.forEach(role -> current.put(role.key(), role));
    this.changed = changed;
  }

  List<StoredSlotRole> values() { return List.copyOf(current.values()); }
  boolean dirty() { return !values().equals(persisted); }
  void markSaved(final List<StoredSlotRole> saved) { persisted = List.copyOf(saved); }

  StoredSlotRole get(final StoredSlotRole.Key key) { return current.get(key); }

  void confirm(final StoredSlotRole.Key key, final Direction role) {
    current.put(key, new StoredSlotRole(key.serializer(), key.pointer(), key.schemaFingerprint(), role, StoredSlotRole.Source.USER_CONFIRMED));
    changed.run();
  }

  void revert(final StoredSlotRole.Key key) {
    if (current.remove(key) != null) changed.run();
  }

  static StoredSlotRole.Key key(final String serializer, final InferredRecipeSlots.Slot slot, final JsonElement raw) {
    final var path = slot.address().stream().map(step -> step.key() == null ? "*"
        : step.key().replace("~", "~0").replace("/", "~1").replace("*", "~2")).collect(Collectors.joining("/", "/", ""));
    JsonElement value = raw;
    final var schema = new StringBuilder().append(slot.kind()).append('|').append(slot.referenceKey()).append('|').append(slot.amountKey());
    for (final var step : slot.valueAddress()) {
      if (value.isJsonObject()) {
        final var container = value.getAsJsonObject();
        schema.append('|').append(container.get("type")).append('|').append(container.get("mode"));
      }
      value = step.get(value);
    }
    schema.append('|').append(shape(value));
    try {
      final var hash = MessageDigest.getInstance("SHA-256").digest(schema.toString().getBytes(StandardCharsets.UTF_8));
      return new StoredSlotRole.Key(serializer, path, HexFormat.of().formatHex(hash));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  private static String shape(final JsonElement value) {
    if (value == null || value.isJsonNull()) return "null";
    if (value.isJsonObject()) return value.getAsJsonObject().entrySet().stream().sorted(Map.Entry.comparingByKey())
        .map(entry -> new com.google.gson.JsonPrimitive(entry.getKey()) + "="
            + (entry.getKey().equals("type") ? entry.getValue() : shape(entry.getValue())))
        .collect(Collectors.joining(",", "{", "}"));
    if (value.isJsonArray()) return value.getAsJsonArray().asList().stream().map(ProjectSlotRoles::shape).distinct().sorted()
        .collect(Collectors.joining(",", "[", "]"));
    final var scalar = value.getAsJsonPrimitive();
    return scalar.isNumber() ? "number" : scalar.isBoolean() ? "boolean" : "string";
  }
}
