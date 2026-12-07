package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.core.ResourceLocation;

/** One serializer response tied to the exact original recipe and probe. */
public record StoredSlotCapability(String serializer, String path, Action action, String fingerprint,
                                   String witness, boolean accepted) {
  public enum Action { REPLACE, QUANTITY, ITEM_TO_TAG }
  public record Key(String serializer, String path, Action action, String fingerprint, String witness) {
    public Key {
      ResourceLocation.parse(serializer);
      java.util.Objects.requireNonNull(action);
      if (!path.startsWith("/") || path.length() > 1024 || !fingerprint.matches("[0-9a-f]{64}")
          || !witness.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid stored slot capability");
    }
  }

  public StoredSlotCapability {
    new Key(serializer, path, action, fingerprint, witness);
  }

  public Key key() {
    return new Key(serializer, path, action, fingerprint, witness);
  }
}
