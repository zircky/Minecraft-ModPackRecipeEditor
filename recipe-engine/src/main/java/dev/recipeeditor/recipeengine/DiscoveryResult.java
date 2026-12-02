package dev.recipeeditor.recipeengine;

import dev.recipeeditor.core.importing.ImportDiagnostic;
import dev.recipeeditor.registry.RegistryIndex;

import java.nio.file.Path;
import java.util.List;

public record DiscoveryResult(Path selectedRoot, RegistryIndex registry, RecipeIndex recipes,
                              List<ImportDiagnostic> diagnostics, long elapsedMillis,
                              dev.recipeeditor.core.importing.InstalledMods installedMods) {
  public DiscoveryResult(final Path root, final RegistryIndex registry, final RecipeIndex recipes, final List<ImportDiagnostic> diagnostics, final long elapsedMillis) {
    this(root, registry, recipes, diagnostics, elapsedMillis, new dev.recipeeditor.core.importing.InstalledMods(List.of()));
  }

  public DiscoveryResult {
    diagnostics = List.copyOf(diagnostics);
  }
}
