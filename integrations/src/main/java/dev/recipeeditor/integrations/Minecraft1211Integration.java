package dev.recipeeditor.integrations;

import dev.recipeeditor.recipeengine.RecipeParser;
import dev.recipeeditor.recipeengine.editor.VanillaStackFormat;
import dev.recipeeditor.registry.ResourceLayout;

import java.util.List;

public final class Minecraft1211Integration implements RecipeFormatAdapter {
  @Override
  public Generation generation() {
    return Generation.MODERN_DATAPACK;
  }

  @Override
  public boolean supports(final String version) {
    return version.equals("1.21.1");
  }

  @Override
  public ResourceLayout layout() {
    return new ResourceLayout("data", "recipe");
  }

  @Override
  public boolean editingSupported() {
    return true;
  }

  @Override
  public VanillaStackFormat vanillaSchema() {
    return VanillaStackFormat.COMPONENT_STACK;
  }

  @Override
  public int datapackFormat() {
    return 48;
  }

  @Override
  public List<RecipeParser> parsers() {
    final var parsers = new java.util.ArrayList<>(new Vanilla1201Parsers().parsers(vanillaSchema()));
    parsers.add(new dev.recipeeditor.integrations.gregtech.GregTechRecipeParser());
    parsers.add(new ProjectRecipeAdapters().modernRegistry());
    return List.copyOf(parsers);
  }
}
