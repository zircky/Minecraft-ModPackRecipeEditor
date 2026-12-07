package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;

import java.util.Objects;

/** An explicit decision scoped to the project document that owns it. */
public record StoredSlotRole(String serializer, String pointer, String schemaFingerprint, Direction role, Source source) {
  public enum Source { USER_CONFIRMED }
  public record Key(String serializer, String pointer, String schemaFingerprint) {}

  public StoredSlotRole {
    ResourceLocation.parse(serializer);
    if (!pointer.startsWith("/") || pointer.length() > 1024 || !schemaFingerprint.matches("[0-9a-f]{64}"))
      throw new IllegalArgumentException("Invalid confirmed slot key");
    Objects.requireNonNull(role);
    Objects.requireNonNull(source);
  }

  public Key key() {
    return new Key(serializer, pointer, schemaFingerprint);
  }
}
