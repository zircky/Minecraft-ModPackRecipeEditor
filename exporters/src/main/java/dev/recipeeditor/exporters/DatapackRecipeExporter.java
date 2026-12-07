package dev.recipeeditor.exporters;

import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public final class DatapackRecipeExporter implements RecipeExporter {
  @Override
  public ExportFormat format() {
    return ExportFormat.DATAPACK;
  }

  @Override
  public ExportCapability checkCapability(final RecipeChange change, final ExportContext context) {
    final var dynamic = new ModdedExportSupport();
    final boolean acknowledged = dynamic.acknowledgedJson(change, context);
    if (dynamic.requiresRuntimeValidation(change, context) && !acknowledged)
      return ExportCapability.unsupported("Validate this dynamic recipe revision in the current Minecraft instance before export.");
    if (change.type() == RecipeChangeType.DELETE)
      return ExportCapability.unsupported("An ordinary datapack cannot universally delete recipes. Select a compatible script exporter.");
    final var gt8 = new GregTech8Export();
    final String error = acknowledged || dynamic.verifiedDynamic(change, context) ? ""
        : gt8.recognizes(change, context) ? gt8.checkJson(change, context)
        : new ModdedExportSupport().supports(change, context) ? "" : new VanillaExportSupport().check(change, context);
    return error.isEmpty() ? new ExportCapability(ExportSupportStatus.SUPPORTED, "JSON override by recipe ID; pack load priority still matters", Set.of(RecipeChangeType.CREATE, RecipeChangeType.UPDATE), Map.of()) : ExportCapability.unsupported(error);
  }

  @Override
  public Map<String, String> generate(final List<RecipeChange> changes, final ExportContext context) {
    final var files = new TreeMap<String, String>();
    if (changes.isEmpty()) return files;
    final String root = ExportTargetResolver.DEFAULT_DATAPACK + "/";
    final String version = context.modpack().minecraftVersion().value();
    final int packFormat = new dev.recipeeditor.integrations.MinecraftCompatibilityRegistry().find(version)
        .map(dev.recipeeditor.integrations.RecipeFormatAdapter::datapackFormat).filter(value -> value > 0).orElseThrow();
    org.slf4j.LoggerFactory.getLogger(DatapackRecipeExporter.class).debug("Datapack serializer: Minecraft {}, pack format {}", version, packFormat);
    files.put(root + "pack.mcmeta", "{\"pack\":{\"pack_format\":" + packFormat +
        ",\"description\":\"Minecraft Recipe Editor generated recipes (" + version + ")\"}}\n");
    for (final var change : changes) {
      if (!checkCapability(change, context).supported())
        throw new IllegalArgumentException("Unsupported datapack operation");
      files.put(root + new RecipeDataPathResolver().resolve(context.modpack().minecraftVersion().value(), change.id()), ExportConditions.json(change, context) + "\n");
    }
    return files;
  }
}
