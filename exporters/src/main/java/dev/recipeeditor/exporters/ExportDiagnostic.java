package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;

import java.util.List;

public record ExportDiagnostic(Level level, Code code, String message, List<ResourceLocation> recipeIds,
                               ExportFormat format, String suggestedAction, String target) {
  public enum Level {INFO, WARNING, ERROR}

  public enum Code {
    EXPORT_UNSUPPORTED_RECIPE_TYPE, EXPORT_MISSING_DEPENDENCY, EXPORT_INVALID_RECIPE, EXPORT_FILE_CONFLICT, EXPORT_VERSION_MISMATCH, EXPORT_WRITE_FAILED, EXPORT_SOURCE_CONFLICT, EXPORT_AMBIGUOUS_CHOICE, EXPORT_CANCELLED, EXPORT_SUCCESS, EXPORT_RUNTIME_UNVERIFIED,
    EXPORT_FORMAT_UNRESOLVED, KUBEJS_NOT_INSTALLED, KUBEJS_INTEGRATION_UNAVAILABLE,
    KUBEJS_VERSION_UNSUPPORTED, KUBEJS_COMPATIBILITY_NOT_VERIFIED,
    UNSUPPORTED_RECIPE_PROPERTY, INVALID_TARGET_FOLDER, INVALID_FILE_NAME, RECIPE_ID_CONFLICT, FILE_ALREADY_EXISTS,
    SOURCE_DIRECTORY_CONSENT_REQUIRED, KUBEJS_SCRIPT_ACTION, RECIPE_LOAD_ORDER, KUBEJS_SCRIPT_COVERAGE
  }

  public ExportDiagnostic(final Level level, final Code code, final String message, final List<ResourceLocation> recipeIds, final ExportFormat format, final String suggestedAction) {
    this(level, code, message, recipeIds, format, suggestedAction, "");
  }

  public ExportDiagnostic {
    recipeIds = List.copyOf(recipeIds);
  }
}
