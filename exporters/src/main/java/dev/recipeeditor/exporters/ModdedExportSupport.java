package dev.recipeeditor.exporters;

import dev.recipeeditor.integrations.ModdedRecipeSchema;
import dev.recipeeditor.integrations.AdditionalRecipeSchema;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RuntimeRecipeBase;

final class ModdedExportSupport {
  private final dev.recipeeditor.recipeengine.editor.DynamicRecipeSource dynamic =
      new dev.recipeeditor.recipeengine.editor.DynamicRecipeSource();

  boolean requiresRuntimeValidation(final RecipeChange change, final ExportContext context) {
    return change.replacement().stream().anyMatch(recipe -> dynamic.isDraft(recipe.source())
        && !dynamic.verified(recipe.source(), context.modpack(), recipe.id(), recipe.rawJson()));
  }

  boolean acknowledgedJson(final RecipeChange change, final ExportContext context) {
    return context.acceptedUnverifiedJson().contains(change.id()) && !change.replacement().isEmpty()
        && change.replacement().stream().allMatch(recipe -> dynamic.isPending(recipe.source(), context.modpack()));
  }

  boolean verifiedDynamic(final RecipeChange change, final ExportContext context) {
    return !change.replacement().isEmpty() && change.replacement().stream()
        .allMatch(recipe -> dynamic.verified(recipe.source(), context.modpack(), recipe.id(), recipe.rawJson()));
  }

  boolean supports(final RecipeChange change, final ExportContext context) {
    final var definitions = context.definitions(change);
    final var integration = IntegrationContext.from(context.modpack());
    return !definitions.isEmpty() && definitions.stream().allMatch(recipe ->
        new dev.recipeeditor.recipeengine.editor.DynamicRecipeSource()
            .verified(recipe.source(), context.modpack(), recipe.id(), recipe.rawJson())
        || ModdedRecipeSchema.find(recipe.type().displayId(), recipe.rawJson(), integration).isPresent() && verifiedSource(recipe));
  }

  private boolean verifiedSource(final RecipeDefinition recipe) {
    if (recipe.source().type() != dev.recipeeditor.registry.SourceType.RUNTIME) return true;
    final String type = recipe.type().displayId();
    final String runtimeType = AdditionalRecipeSchema.find(type).map(AdditionalRecipeSchema::runtimeType).orElse(type);
    return ModdedRecipeSchema.neoForgeProjection(type)
        .filter(adapter -> new RuntimeRecipeBase().matches(recipe.source(), adapter, runtimeType, type)).isPresent();
  }
}
