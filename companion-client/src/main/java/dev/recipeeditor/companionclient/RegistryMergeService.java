package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.*;

import java.nio.file.Path;
import java.util.*;

public final class RegistryMergeService {
  public record Result(RegistryIndex preferred, RegistryIndex staticOriginals, TagIndex runtimeTags,
                       List<String> diagnostics) {
    public Result {
      diagnostics = List.copyOf(diagnostics);
    }
  }

  public Result merge(final RegistryIndex original, final RuntimeData.Snapshot snapshot, final Path snapshotFile) {
    if (!snapshot.complete()) throw new IllegalArgumentException("Cannot merge partial runtime snapshot");
    final var definitions = new LinkedHashMap<String, RegistryEntry>();
    original.entries().stream().filter(entry -> entry.confidence() != DiscoveryConfidence.CONFIRMED_BY_RUNTIME)
        .forEach(entry -> definitions.put(entry.kind() + ":" + entry.id(), entry));
    final var entries = new LinkedHashMap<String, RegistryEntry>();
    final var diagnostics = new ArrayList<String>();
    final var covered = EnumSet.noneOf(ResourceKind.class);
    if (!snapshot.gregTechOnly()) snapshot.registries().forEach(row -> {
      final var kind = kind(row.kind());
      if (kind != null) covered.add(kind);
    });
    final var resolver = new RuntimeResourceResolver(original.assets());
    for (final var runtime : snapshot.registries()) {
      final ResourceKind kind = kind(runtime.kind());
      if (kind == null) continue;
      final var id = ResourceLocation.parse(runtime.id());
      final var key = kind + ":" + id;
      final var old = definitions.get(key);
      if (old != null && !old.displayName().equals(runtime.displayName()))
        diagnostics.add("Static/runtime display evidence differs: " + key);
      final var source = new ResourceSource(SourceType.RUNTIME, List.of(), snapshotFile, "snapshot/" + snapshot.snapshotId() + "/" + runtime.id(), "Runtime " + snapshot.environment().sourceInstance() + " @ " + snapshot.environment().collectedAt());
      final String translationKey = runtime.metadata().getOrDefault("localizationKey",
          kind == ResourceKind.CHEMICAL ? "chemical." + id.namespace() + "." + id.path().replace('/', '.')
              : old == null ? "" : old.localizationKey());
      final var names = new HashMap<String, String>();
      if (old != null && (translationKey.isBlank() || old.localizationKey().equals(translationKey)))
        names.putAll(old.localizedNames());
      names.putAll(resolver.localization().translations(translationKey));
      names.putAll(resolver.localization().componentTranslations(runtime.metadata().get("nameComponent")));
      for (final String language : List.of("en_us", "ru_ru")) {
        final String name = runtime.metadata().get("name." + language);
        final String component = runtime.metadata().get("nameComponent");
        if (!id.toString().equals(name) && (resolver.localization().resolvedRuntimeName(name, component)
            || component == null && legacyClientName(snapshot.environment(), runtime, language, translationKey, name)))
          names.put(language, name);
      }
      final var visual = resolver.visual(kind, id, runtime.metadata(), old);
      final var metadata = new HashMap<>(runtime.metadata());
      metadata.put("runtimeClass", runtime.runtimeClass());
      if (!runtime.stateProperties().isEmpty())
        metadata.put("blockStateProperties", dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(runtime.stateProperties()));
      final var sources = new ArrayList<ResourceSource>();
      sources.add(source);
      if (old != null)
        old.sources().stream().filter(evidence -> evidence.type() != SourceType.RUNTIME).forEach(sources::add);
      if (kind == ResourceKind.ITEM)
        original.assetCatalog().modelDefinitions(new ResourceLocation(id.namespace(), "item/" + id.path())).stream()
            .map(ResourceDocument::source).filter(evidence -> evidence.type() == SourceType.VANILLA_ASSET || evidence.type() == SourceType.MOD_JAR)
            .filter(evidence -> !sources.contains(evidence)).forEach(sources::add);
      entries.put(key, new RegistryEntry(id, kind, runtime.displayName(), translationKey, names, sources, visual.layers().stream().map(ResourceVisual.Layer::source).toList(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, source.method(), visual, metadata));
    }
    definitions.forEach((key, entry) -> {
      if (entries.containsKey(key)) return;
      if (!covered.contains(entry.kind())) entries.put(key, entry);
      else diagnostics.add("STATIC_UNCONFIRMED: " + key + " absent from the captured registry");
    });
    final long discardedRuntime = original.entries().stream().filter(entry -> entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME).count();
    if (discardedRuntime > 0)
      diagnostics.add("STALE_PROJECT_RESOURCE: discarded " + discardedRuntime + " prior runtime entries before applying the current snapshot");
    final var documents = new ArrayList<ResourceDocument>();
    for (final var tag : snapshot.tags()) {
      final var kind = kind(tag.kind());
      if (kind == null) continue;
      final String folder = switch (kind) {
        case ITEM -> "items";
        case BLOCK -> "blocks";
        case FLUID -> "fluids";
        case CHEMICAL -> "chemical";
      };
      final var id = ResourceLocation.parse(tag.id());
      final var source = new ResourceSource(SourceType.RUNTIME, List.of(), snapshotFile, "data/" + id.namespace() + "/tags/" + folder + "/" + id.path() + ".json", "Resolved runtime tag @ " + snapshot.environment().collectedAt());
      final var json = new com.google.gson.JsonObject();
      json.addProperty("replace", false);
      json.add("values", dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJsonTree(tag.entries()));
      documents.add(new ResourceDocument(source, json.toString()));
    }
    final var runtimeTags = new TagIndex(documents);
    if (!runtimeTags.diagnostics().isEmpty())
      throw new IllegalArgumentException("Runtime tag index is incomplete: " + runtimeTags.diagnostics());
    // Material names use Minecraft's shared Language on the integrated server. Attribute a locale only
    // when the same client capture explicitly reports one consistent language; never guess on a server.
    final var nameLanguages = snapshot.registries().stream().map(row -> row.metadata().get("runtimeNameLanguage")).filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet());
    final var materials = snapshot.materials().stream().map(value -> {
      final var names = new HashMap<>(resolver.localization().translations(value.localizationKey()));
      names.putAll(value.localizedNames());
      final var metadata = new HashMap<>(value.metadata());
      if (nameLanguages.size() == 1) {
        final String language = nameLanguages.iterator().next();
        if (Set.of("en_us", "ru_ru").contains(language) && resolver.localization().resolvedRuntimeName(value.name(), value.metadata().get("nameComponent"))) {
          names.put(language, value.name());
          metadata.put("runtimeNameLanguage", language);
        }
      }
      return new MaterialDefinition(ResourceLocation.parse(value.id()), value.name(), value.localizationKey(), names, value.properties(), value.flags(),
          value.forms().stream().map(form -> new MaterialDefinition.Form(form.prefix(), Objects.requireNonNull(kind(form.kind())), ResourceLocation.parse(form.resourceId()))).toList(), metadata);
    }).toList();
    return new Result(new RegistryIndex(List.copyOf(entries.values()), original.assets(), materials, original.references()), original, runtimeTags, diagnostics);
  }

  private boolean legacyClientName(final RuntimeData.Environment environment, final RuntimeData.Registry row,
                                   final String language, final String translationKey, final String name) {
    return environment.loader().equalsIgnoreCase("NEOFORGE") && language.equals(row.metadata().get("runtimeNameLanguage"))
        && name != null && !name.isBlank() && name.equals(row.displayName())
        && (translationKey.isBlank() || !name.contains(translationKey))
        && !name.matches("[a-z0-9_:/-]+(?:\\.[a-z0-9_:/-]+)+");
  }

  private ResourceKind kind(final RuntimeData.Kind kind) {
    return switch (kind) {
      case ITEM -> ResourceKind.ITEM;
      case BLOCK -> ResourceKind.BLOCK;
      case FLUID -> ResourceKind.FLUID;
      case CHEMICAL -> ResourceKind.CHEMICAL;
      default -> null;
    };
  }
}
