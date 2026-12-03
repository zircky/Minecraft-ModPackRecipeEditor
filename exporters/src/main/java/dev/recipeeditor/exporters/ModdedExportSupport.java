package dev.recipeeditor.exporters;

import dev.recipeeditor.integrations.ModdedRecipeSchema;
import dev.recipeeditor.recipeengine.editor.RecipeChange;

final class ModdedExportSupport {
  boolean supports(final RecipeChange change, final ExportContext context) {
    final var definitions = context.definitions(change);
    return !definitions.isEmpty() && definitions.stream().allMatch(recipe ->
        ModdedRecipeSchema.find(recipe.type().displayId(), recipe.rawJson()).filter(schema -> schema.supports(
            context.modpack().minecraftVersion().value(), context.modpack().loader().type(), context.modVersion(schema.modId())))
            .isPresent() && recipe.source().type() != dev.recipeeditor.registry.SourceType.RUNTIME);
  }
}
