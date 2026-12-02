package dev.recipeeditor.integrations;

import dev.recipeeditor.integrations.gregtech.GregTechRecipeParser;
import dev.recipeeditor.recipeengine.RecipeParser;

import java.util.ArrayList;
import java.util.List;

public final class ProjectRecipeParsers {
  public List<RecipeParser> parsers() {
    final var parsers = new ArrayList<>(new Vanilla1201Parsers().parsers());
    parsers.add(new GregTechRecipeParser());
    parsers.add(new ProjectRecipeAdapters().registry());
    return List.copyOf(parsers);
  }
}
