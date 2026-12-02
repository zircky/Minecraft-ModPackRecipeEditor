package dev.recipeeditor.recipeengine.editor;

/**
 * Vanilla result encoding. Ingredient objects retain item/tag in both schemas.
 */
public enum VanillaStackFormat {
  LEGACY_STACK("item"), COMPONENT_STACK("id");

  private final String resultId;

  VanillaStackFormat(final String resultId) {
    this.resultId = resultId;
  }

  public String resultId() {
    return resultId;
  }

  public boolean componentStack() {
    return this == COMPONENT_STACK;
  }
}
