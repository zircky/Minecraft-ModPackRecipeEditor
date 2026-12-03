package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.DiscoveryResult;

import java.util.function.BiConsumer;

public record RecipeEditorContext(RecipeDefinition recipe, IntegrationContext integration,
                                  DiscoveryResult discovery, String language,
                                  BiConsumer<Integer, JsonNode> changeCondition) {
}
