package dev.recipeeditor.integrations;

import dev.recipeeditor.recipeengine.RecipeParser;
import dev.recipeeditor.registry.ResourceLayout;

import java.util.List;

/**
 * Version-scoped capability; future releases get their own implementation and parser set.
 */
public final class Minecraft1201Integration implements RecipeFormatAdapter {
  public Generation generation() {
    return Generation.DATAPACK;
  }

  public boolean editingSupported() {
    return true;
  }

  @Override
  public int datapackFormat() {
    return 15;
  }

  public boolean supports(final String version) {
    return version.equals("1.20.1");
  }

  public ResourceLayout layout() {
    return ResourceLayout.minecraft1201();
  }

  public List<RecipeParser> parsers() {
    return new dev.recipeeditor.integrations.ProjectRecipeParsers().parsers();
  }
}
