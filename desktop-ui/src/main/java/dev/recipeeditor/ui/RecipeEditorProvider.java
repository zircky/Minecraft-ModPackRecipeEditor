package dev.recipeeditor.ui;

import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import javafx.scene.Node;

public interface RecipeEditorProvider {
  boolean supports(RecipeDefinition recipe, IntegrationContext integration);

  Node createEditor(RecipeEditorContext context);
}
