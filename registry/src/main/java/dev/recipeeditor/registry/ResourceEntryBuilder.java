package dev.recipeeditor.registry;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ImportDiagnostic;
import dev.recipeeditor.core.importing.ScanStatus;

import java.util.*;

final class ResourceEntryBuilder {
  List<RegistryEntry> build(final ResourceKind kind, final ResourceScanResult scan, final LocalizationService localization,
                            final TagIndex tags, final String language, final List<ImportDiagnostic> diagnostics) {
    return build(kind, scan, localization, tags, language, diagnostics, List.of());
  }

  List<RegistryEntry> build(final ResourceKind kind, final ResourceScanResult scan, final LocalizationService localization,
                            final TagIndex tags, final String language, final List<ImportDiagnostic> diagnostics, final List<ResourceReference> references) {
    final var sources = new LinkedHashMap<ResourceLocation, List<ResourceSource>>();
    final var previews = new HashMap<ResourceLocation, ResourceVisual>();
    final var ambiguous = new HashSet<ResourceLocation>();
    final var catalog = new ResourceAssetCatalog(scan);
    final var resolver = new ModelTextureResolver(catalog);
    final var reader = new ResourceJsonReader();
    for (final var document : scan.documents()) {
      dev.recipeeditor.core.io.SafeFiles.checkCancelled();
      final String path = document.source().internalPath();
      if (kind != ResourceKind.BLOCK || !path.matches("assets/[^/]+/blockstates/.+\\.json")) continue;
      try {
        if (!reader.read(document.text()).isObject())
          throw new IllegalArgumentException("Blockstate must be a JSON object");
        final String[] parts = path.split("/");
        final int start = 3;
        final String relative = String.join("/", Arrays.copyOfRange(parts, start, parts.length));
        final var id = new ResourceLocation(parts[1], relative.substring(0, relative.length() - 5));
        sources.computeIfAbsent(id, k -> new ArrayList<>()).add(document.source());
        previews.put(id, resolver.preview(document));
      } catch (Exception error) {
        diagnostics.add(new ImportDiagnostic(ScanStatus.WARNING, path, "Invalid blockstate resource: " + error.getMessage()));
      }
    }
    if (kind == ResourceKind.ITEM)
      for (final var id : new ResourceReferenceCatalog().collect(kind, tags, references).stream().map(ResourceReference::id).distinct().toList()) {
        final var models = catalog.modelDefinitions(new ResourceLocation(id.namespace(), "item/" + id.path()));
        // A pack can override an arbitrary model. Only imported mod/Vanilla assets are candidate evidence.
        final var definitions = models.stream().filter(model -> model.source().type() == SourceType.VANILLA_ASSET
            || model.source().type() == SourceType.MOD_JAR && !model.source().modIds().isEmpty()).toList();
        if (definitions.isEmpty()) continue;
        sources.put(id, new ArrayList<>(definitions.stream().map(ResourceDocument::source).toList()));
        if (models.size() == 1) previews.put(id, resolver.preview(models.getFirst()));
        if (models.size() > 1) ambiguous.add(id);
      }
    final var result = new ArrayList<RegistryEntry>();
    sources.forEach((id, origins) -> {
      final String key = localization.key(kind, id);
      final var paths = new HashMap<String, Set<java.nio.file.Path>>();
      origins.stream().filter(source -> source.internalPath().matches("assets/[^/]+/(models|blockstates)/.+\\.json")).forEach(source -> paths.computeIfAbsent(source.internalPath(), k -> new HashSet<>()).add(source.container()));
      if (paths.values().stream().anyMatch(containers -> containers.size() > 1)) ambiguous.add(id);
      final var visual = ambiguous.contains(id) ? ResourceVisual.unavailable(ResourceVisual.Status.AMBIGUOUS_SOURCE, "Multiple definitions; resource pack precedence is unknown")
          : previews.getOrDefault(id, ResourceVisual.unavailable(ResourceVisual.Status.RUNTIME_TEXTURE_REQUIRED, "Reference has no visual metadata; runtime registration and texture references required"));
      final var images = visual.layers().stream().map(ResourceVisual.Layer::source).toList();
      result.add(new RegistryEntry(id, kind, localization.displayName(id, key, language), key, localization.translations(key), origins,
          images, DiscoveryConfidence.INFERRED_FROM_RESOURCES,
          "Physical model or blockstate candidate; registration unknown", visual, Map.of()));
    });
    result.sort(Comparator.comparing(RegistryEntry::id));
    return List.copyOf(result);
  }
}
