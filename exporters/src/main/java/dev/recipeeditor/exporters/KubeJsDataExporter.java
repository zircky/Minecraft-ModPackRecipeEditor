package dev.recipeeditor.exporters;

import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * KubeJS data-pack recipe resources.
 */
public final class KubeJsDataExporter implements RecipeExporter {
  @Override
  public ExportFormat format() {
    return ExportFormat.KUBEJS_JSON;
  }

  @Override
  public ExportCapability checkCapability(final RecipeChange change, final ExportContext context) {
    final var dynamic = new ModdedExportSupport();
    final boolean acknowledged = dynamic.acknowledgedJson(change, context);
    if (dynamic.requiresRuntimeValidation(change, context) && !acknowledged)
      return ExportCapability.unsupported("Validate this dynamic recipe revision in the current Minecraft instance before export.");
    var compatibility = KubeJsCompatibility.assess(context);
    if (compatibility.status() != KubeJsCompatibility.Status.INSTALLED
        && compatibility.status() != KubeJsCompatibility.Status.COMPATIBILITY_NOT_VERIFIED)
      return ExportCapability.unsupported(compatibility.reason());
    if (change.type() == RecipeChangeType.DELETE)
      return ExportCapability.unsupported("KUBEJS_DATA cannot delete recipes with ordinary JSON. Choose JAVASCRIPT, or explicitly select AUTO/COMBINED.");
    final var gt8 = new GregTech8Export();
    final boolean gt8Definition = !dynamic.verifiedDynamic(change, context) && !acknowledged && gt8.recognizes(change, context);
    final String error = acknowledged || dynamic.verifiedDynamic(change, context) ? "" : gt8Definition ? gt8.checkJson(change, context)
        : new ModdedExportSupport().supports(change, context) ? "" : new VanillaExportSupport().checkKubeJs(change, context);
    if (!error.isEmpty()) return ExportCapability.unsupported(error);
    try {
      targetFile(change, context);
    } catch (IllegalArgumentException invalid) {
      return ExportCapability.unsupported(invalid.getMessage());
    }
    return new ExportCapability(ExportSupportStatus.SUPPORTED,
        gt8Definition ? "GT8 codec JSON, exact ID path. Pack priority and other scripts may override this file."
            : "KUBEJS_DATA: original JSON, exact ID path. Known Vanilla semantics checked; ordinary unknown root fields retained but ignored by Vanilla; other scripts and pack priorities may override this file.",
        Set.of(RecipeChangeType.CREATE, RecipeChangeType.UPDATE), Map.of());
  }

  public String targetFile(final RecipeChange change, final ExportContext context) {
    return new RecipeDataPathResolver().kubeJsPath(context.modpack().minecraftVersion().value(), change);
  }

  @Override
  public Map<String, String> generate(final List<RecipeChange> changes, final ExportContext context) {
    final var files = new TreeMap<String, String>();
    for (final var change : changes) {
      final var capability = checkCapability(change, context);
      if (!capability.supported()) throw new IllegalArgumentException(capability.reason());
      if (files.putIfAbsent(targetFile(change, context), ExportConditions.json(change, context) + "\n") != null)
        throw new IllegalArgumentException("Duplicate KUBEJS_DATA target for " + change.id());
    }
    return files;
  }
}
