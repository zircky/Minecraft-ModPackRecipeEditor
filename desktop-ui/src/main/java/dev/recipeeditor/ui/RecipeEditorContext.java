package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.DiscoveryResult;

import java.util.function.BiConsumer;

public record RecipeEditorContext(RecipeDefinition recipe, IntegrationContext integration,
                                  DiscoveryResult discovery, String language,
                                  BiConsumer<Integer, JsonNode> changeCondition,
                                  java.util.Map<String, String> machineMetadata,
                                  WorldRegistryIndex worldRegistry) {
  public RecipeEditorContext(final RecipeDefinition recipe, final IntegrationContext integration,
                             final DiscoveryResult discovery, final String language,
                             final BiConsumer<Integer, JsonNode> changeCondition) {
    this(recipe, integration, discovery, language, changeCondition, java.util.Map.of(), WorldRegistryIndex.empty());
  }
}
