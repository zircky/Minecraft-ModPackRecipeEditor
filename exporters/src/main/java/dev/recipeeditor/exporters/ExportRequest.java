package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeDefinition;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record ExportRequest(ExportContext context, Set<ResourceLocation> selectedIds,
                            Map<ResourceLocation, ExportFormat> choices,
                            List<RecipeDefinition> unchangedCopies, ExportFormat globalFormat,
                            ScriptWriteMode scriptMode, boolean adoptExistingScript) {
  public ExportRequest(final ExportContext context, final Set<ResourceLocation> selectedIds,
                       final Map<ResourceLocation, ExportFormat> choices, final List<RecipeDefinition> unchangedCopies) {
    this(context, selectedIds, choices, unchangedCopies, context.profile().preferredFormat());
  }

  public ExportRequest(final ExportContext context, final Set<ResourceLocation> selectedIds,
                       final Map<ResourceLocation, ExportFormat> choices, final List<RecipeDefinition> unchangedCopies, final ExportFormat globalFormat) {
    this(context, selectedIds, choices, unchangedCopies, globalFormat, ScriptWriteMode.PROFILE_DEFAULT, false);
  }

  public ExportRequest {
    selectedIds = Set.copyOf(selectedIds);
    choices = Map.copyOf(choices);
    unchangedCopies = List.copyOf(unchangedCopies);
    Objects.requireNonNull(globalFormat);
    Objects.requireNonNull(scriptMode);
  }

  ScriptWriteMode effectiveScriptMode() {
    if (scriptMode != ScriptWriteMode.PROFILE_DEFAULT) return scriptMode;
    return switch (context.profile().overwritePolicy()) {
      case REFUSE -> ScriptWriteMode.REFUSE;
      case OWNED_UNCHANGED -> ScriptWriteMode.UPSERT_RECIPE;
      case BACKUP_AND_OVERWRITE -> ScriptWriteMode.REPLACE_FILE;
    };
  }

  ExportFormat requestedFormat(final ResourceLocation id) {
    if (globalFormat != ExportFormat.AUTO) return globalFormat;
    final var choice = choices.getOrDefault(id, ExportFormat.AUTO);
    if (choice != ExportFormat.AUTO) return choice;
    final var override = context.profile().targets().overrides().get(id);
    return override == null ? ExportFormat.AUTO : override.format();
  }
}
