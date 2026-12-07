package dev.recipeeditor.exporters;

import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeSet;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public record ExportContext(ModpackDefinition modpack, RecipeIndex originals, RecipeChangeSet savedChanges,
                            Path projectFile,
                            ExportProfile profile, List<ExportManifest> previousManifests,
                            Set<dev.recipeeditor.core.ResourceLocation> blockedIds,
                            boolean allowSourceDirectory, Map<String, String> gregTechSchemas, boolean stagingKubeJs,
                            Set<dev.recipeeditor.core.ResourceLocation> acceptedUnverifiedJson) {
  public ExportContext(final ModpackDefinition modpack, final RecipeIndex originals, final RecipeChangeSet savedChanges,
                       final Path projectFile, final ExportProfile profile, final List<ExportManifest> previousManifests,
                       final Set<dev.recipeeditor.core.ResourceLocation> blockedIds, final boolean allowSourceDirectory,
                       final Map<String, String> gregTechSchemas, final boolean stagingKubeJs) {
    this(modpack, originals, savedChanges, projectFile, profile, previousManifests, blockedIds, allowSourceDirectory,
        gregTechSchemas, stagingKubeJs, Set.of());
  }
  public ExportContext(final ModpackDefinition modpack, final RecipeIndex originals, final RecipeChangeSet savedChanges,
                       final Path projectFile, final ExportProfile profile, final List<ExportManifest> previousManifests,
                       final Set<dev.recipeeditor.core.ResourceLocation> blockedIds, final boolean allowSourceDirectory,
                       final Map<String, String> gregTechSchemas) {
    this(modpack, originals, savedChanges, projectFile, profile, previousManifests, blockedIds, allowSourceDirectory, gregTechSchemas, false);
  }

  public ExportContext(final ModpackDefinition modpack, final RecipeIndex originals, final RecipeChangeSet savedChanges,
                       final Path projectFile, final ExportProfile profile, final List<ExportManifest> previousManifests,
                       final Set<dev.recipeeditor.core.ResourceLocation> blockedIds, final boolean allowSourceDirectory) {
    this(modpack, originals, savedChanges, projectFile, profile, previousManifests, blockedIds, allowSourceDirectory, Map.of());
  }

  public ExportContext {
    previousManifests = List.copyOf(previousManifests);
    blockedIds = Set.copyOf(blockedIds);
    gregTechSchemas = Map.copyOf(gregTechSchemas);
    acceptedUnverifiedJson = Set.copyOf(acceptedUnverifiedJson);
  }

  public String modVersion(final String id) {
    final var values = modpack.mods().stream().filter(m -> m.metadata().id().equals(id)).map(m -> m.metadata().version()).distinct().toList();
    return values.size() == 1 ? values.getFirst() : "UNKNOWN";
  }

  public boolean hasKubeJs() {
    return modpack.mods().stream().anyMatch(mod -> mod.metadata().id().equals("kubejs"));
  }

  String kubeJsVersion() {
    if (!stagingKubeJs || hasKubeJs()) return modVersion("kubejs");
    if (modpack.minecraftVersion().value().equals("1.21.1")) return "2101.7.2-build.381";
    return modVersion("gtceu").equals("7.1.4") ? "2001.6.4-build.120" : "2001.6.5-build.26";
  }

  boolean preparesKubeJsDependency() {
    return stagingKubeJs && !hasKubeJs();
  }

  Optional<ExportManifest> previousManifest(final Path root) {
    return previousManifests.stream().filter(manifest -> manifest.profileId().equals(profile.id())
        && manifest.targetDirectory().toAbsolutePath().normalize().equals(root)).reduce((earlier, later) -> later);
  }

  public List<RecipeDefinition> definitions(final RecipeChange change) {
    return change.replacement().isEmpty() ? originals.findById(change.id()) : change.replacement();
  }
}
