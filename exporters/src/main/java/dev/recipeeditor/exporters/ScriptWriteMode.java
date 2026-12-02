package dev.recipeeditor.exporters;

public enum ScriptWriteMode {
  PROFILE_DEFAULT("Use profile overwrite policy"),
  UPSERT_RECIPE("Update or append recipes"),
  APPEND_ONLY("Append missing recipes"),
  REPLACE_FILE("Replace entire script"),
  REFUSE("Refuse an existing script");

  private final String label;

  ScriptWriteMode(final String label) {
    this.label = label;
  }

  @Override
  public String toString() {
    return label;
  }
}
