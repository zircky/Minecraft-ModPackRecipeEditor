package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.*;

import java.util.*;

/**
 * JavaFX-independent presentation decisions, preserving complete IDs and evidence.
 */
public final class ResourceBrowserViewModel {
  public enum FilterMode {NAMESPACE, SOURCE_MOD}

  public enum Evidence {ALL, RUNTIME, STATIC, MISSING_TEXTURE, UNSUPPORTED_RENDERER}

  public record RecipeQuery(ResourceKind kind, ResourceLocation id, boolean uses) {
  }

  private final RegistryIndex index;
  private final TagIndex tags;
  private UnifiedResourceIndex unified;

  public ResourceBrowserViewModel(final RegistryIndex index) {
    this(index, new TagIndex(List.of()));
  }

  ResourceBrowserViewModel(RegistryIndex index, TagIndex tags) {
    this.index = Objects.requireNonNull(index);
    this.tags = tags;
  }

  private UnifiedResourceIndex unified() {
    if (unified == null) unified = new UnifiedResourceIndex(index);
    return unified;
  }

  public List<RegistryEntry> unifiedSearch(final UnifiedResourceIndex.Type type, final String query, final FilterMode mode, final String selected, final Evidence evidence) {
    final String text = query.strip().toLowerCase(Locale.ROOT);
    final var resources = new RegistrySearchService(index);
    return unified().entries(type).stream().filter(e -> text.isEmpty() || e.id().toString().contains(text) || e.localizedNames().values().stream().anyMatch(n -> n.toLowerCase(Locale.ROOT).contains(text)))
        .filter(e -> selected.isEmpty() || (mode == FilterMode.NAMESPACE ? e.id().namespace().equals(selected) : resources.fromMod(e, selected)))
        .filter(e -> matches(e, evidence)).toList();
  }

  public boolean matches(final RegistryEntry entry, final Evidence evidence) {
    return switch (evidence) {
      case ALL -> true;
      case RUNTIME -> entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME;
      case STATIC -> entry.confidence() != DiscoveryConfidence.CONFIRMED_BY_RUNTIME;
      case MISSING_TEXTURE ->
          entry.visual().status() == ResourceVisual.Status.TEXTURE_NOT_FOUND || entry.visual().status() == ResourceVisual.Status.INVALID_TEXTURE;
      case UNSUPPORTED_RENDERER ->
          entry.visual().status() == ResourceVisual.Status.RENDERING_UNSUPPORTED || entry.visual().status() == ResourceVisual.Status.UNSUPPORTED_RENDERER;
    };
  }

  public String displayName(final RegistryEntry entry, final String language) {
    if (entry.kind() == ResourceKind.CHEMICAL || entry.kind() == ResourceKind.FLUID) {
      String name = entry.localizedNames().getOrDefault(language, entry.localizedNames().getOrDefault("en_us", entry.displayName()));
      if (name == null || name.isBlank() || name.equals(entry.id().toString()))
        return entry.id().path().replace('_', ' ');
      return name;
    }
    return entry.localizedNames().getOrDefault(language, entry.localizedNames().getOrDefault("en_us",
        entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME && entry.localizedNames().size() == 1
            ? entry.localizedNames().values().iterator().next() : entry.id().toString()));
  }

  public String displayName(final MaterialDefinition material, final String language) {
    return material.localizedNames().getOrDefault(language, material.localizedNames().getOrDefault("en_us",
        material.localizedNames().size() == 1 ? material.localizedNames().values().iterator().next() : material.id().toString()));
  }

  public String secondaryId(final RegistryEntry entry, final String language) {
    return displayName(entry, language).equals(entry.id().toString()) ? "" : entry.id().toString();
  }

  public String tooltip(final RegistryEntry entry, final String language) {
    final String name = displayName(entry, language);
    return (name.equals(entry.id().toString()) ? "" : name + "\n\n") + "Resource ID: " + entry.id() + "\nSource: " + source(entry)
        + "\n" + entry.confidence() + "\nIndexed texture evidence: " + entry.visual().status() + ": " + entry.visual().explanation() + "\nInventory preview source is shown on the image and in preview details";
  }

  public String source(final RegistryEntry entry) {
    final var mods = entry.sources().stream().flatMap(s -> s.modIds().stream()).distinct().sorted().toList();
    return mods.isEmpty() ? "Namespace: " + entry.id().namespace() : "Archive mods: " + String.join(", ", mods);
  }

  public List<String> namespaces(final ResourceKind kind) {
    return index.entries(kind).stream().map(e -> e.id().namespace()).distinct().sorted().toList();
  }

  String modAudit(final dev.recipeeditor.core.importing.InstalledMods installed) {
    final var namespaces = new TreeSet<String>();
    final var excluded = new TreeSet<String>();
    int unknown = 0;
    for (final var entry : index.entries()) {
      namespaces.add(entry.id().namespace());
      final var ids = entry.sources().stream().flatMap(origin -> origin.modIds().stream()).distinct().toList();
      if (ids.isEmpty() && entry.sources().stream().noneMatch(origin -> origin.type() == SourceType.VANILLA_ASSET))
        unknown++;
      ids.stream().filter(id -> !installed.contains(id)).forEach(excluded::add);
    }
    namespaces.stream().filter(id -> !installed.contains(id)).forEach(excluded::add);
    return "MOD FILTER AUDIT · Installed choices including Minecraft: " + installed.ids().size()
        + " · Resource namespaces: " + namespaces.size() + " · Resources without source-mod evidence: " + unknown
        + "\nIDs unavailable in installed-mod filters: " + excluded;
  }

  boolean flowing(RegistryEntry entry) {
    var data = entry.metadata();
    if (data.containsKey("isSource")) return "false".equals(data.get("isSource"));
    if (data.containsKey("flowing")) return Boolean.parseBoolean(data.get("flowing"));
    if (data.containsKey("source")) return !Boolean.parseBoolean(data.get("source"));
    String path = entry.id().path();
    String base = path.startsWith("flowing_") ? path.substring(8) : path.replaceFirst("_(flowing|flow)$", "");
    return !base.equals(path) && !base.isEmpty() && index.find(new ResourceLocation(entry.id().namespace(), base))
        .stream().anyMatch(other -> other.kind() == ResourceKind.FLUID);
  }

  private Set<ResourceLocation> tags(RegistryEntry entry) {
    return tags.containing(entry.kind(), entry.id());
  }

  String chemicalType(RegistryEntry entry) {
    String explicit = entry.metadata().get("chemicalType");
    if (explicit != null) return explicit;
    String name = entry.localizedNames().getOrDefault("en_us", "");
    if (name.endsWith(" Pigment")) return "Pigment (name)";
    if (name.endsWith(" Slurry")) return "Slurry (name)";
    if (tags(entry).contains(ResourceLocation.parse("mekanism:gaseous"))) return "Gas (tag)";
    if (entry.visual().layers().stream().anyMatch(l -> l.source().internalPath().contains("/infuse_type/")))
      return "Infusion (sprite)";
    return "Chemical (subtype unknown)";
  }

  Set<String> sourceIds(RegistryEntry entry) {
    var ids = new TreeSet<String>();
    entry.sources().forEach(origin -> ids.addAll(origin.modIds()));
    ids.removeIf(id -> id.isBlank() || id.equalsIgnoreCase("unknown"));
    if (ids.isEmpty()) ids.add(entry.id().namespace());
    return ids;
  }

  public List<RegistryEntry> search(final ResourceKind kind, final String query, final FilterMode mode, final String selected) {
    if (kind == ResourceKind.FLUID || kind == ResourceKind.CHEMICAL) {
      String text = query.strip().toLowerCase(Locale.ROOT);
      return index.entries(kind).stream().filter(e -> !e.id().toString().equals("minecraft:empty"))
          .filter(e -> selected.isEmpty() || (mode == FilterMode.NAMESPACE
              ? e.id().namespace().equals(selected) : sourceIds(e).contains(selected)))
          .filter(e -> text.isEmpty() || e.id().toString().contains(text)
              || e.localizedNames().values().stream().anyMatch(n -> n.toLowerCase(Locale.ROOT).contains(text))
              || displayName(e, "en_us").toLowerCase(Locale.ROOT).contains(text)
              || kind == ResourceKind.CHEMICAL && (chemicalType(e).toLowerCase(Locale.ROOT).contains(text)
              || tags(e).stream().anyMatch(tag -> ("#" + tag).contains(text)))).toList();
    }
    return new RegistrySearchService(index).search(kind, query, mode == FilterMode.SOURCE_MOD ? selected : "").stream().filter(e -> mode != FilterMode.NAMESPACE || selected.isEmpty() || e.id().namespace().equals(selected)).toList();
  }

  public String details(final RegistryEntry entry, final String language) {
    final var mods = entry.sources().stream().flatMap(s -> s.modIds().stream()).distinct().toList();
    final var text = new StringBuilder(displayName(entry, language));
    if (entry.kind() == ResourceKind.CHEMICAL)
      text.append("\nCategory: ").append(chemicalType(entry))
          .append("\nColor: ").append(entry.metadata().getOrDefault("tintColor", entry.metadata().getOrDefault("color", "not provided")))
          .append("\nTags: ").append(new TreeSet<>(tags(entry)));
    text.append("\nID: ").append(entry.id()).append("\nType: ").append(entry.kind())
        .append("\nNamespace: ").append(entry.id().namespace()).append("\nSource Mod: ")
        .append(mods.isEmpty() ? "UNKNOWN" : String.join(", ", mods)).append(" (physical archive metadata; runtime owner may be unknown)")
        .append("\nRegistration: ").append(registration(entry))
        .append("\nConfidence: ").append(entry.confidence()).append("\nRuntime confirmed: ").append(entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME)
        .append("\nLocalization key: ").append(entry.localizationKey()).append("\nTranslations: ").append(entry.localizedNames())
        .append("\nIndexed texture evidence: ").append(entry.visual().status()).append("\n").append(entry.visual().explanation()).append("\n\nTexture sources:\n");
    entry.visual().layers().forEach(layer -> text.append(layer.source().container()).append("!").append(layer.source().internalPath()).append(" · tint: ").append(layer.argbTint() == null ? "unknown/not supplied" : Integer.toHexString(layer.argbTint())).append("\n"));
    text.append("\nDiscovery sources:\n");
    entry.sources().forEach(source -> text.append(source.type()).append(" · ").append(source.modIds()).append("\n").append(source.container()).append("!").append(source.internalPath()).append("\n"));
    if (entry.kind() == ResourceKind.ITEM)
      text.append("\nItem ID: ").append(entry.id()).append("\nBlock ID: ").append(unified().relationships().block(entry.id()).map(Object::toString).orElse("UNKNOWN"));
    if (entry.kind() == ResourceKind.BLOCK) {
      text.append("\nBlock ID: ").append(entry.id()).append("\nItem IDs: ").append(unified().relationships().items(entry.id()).isEmpty() ? (unified().relationships().hasNoItem(entry.id()) ? "NONE (runtime confirmed)" : "UNKNOWN") : unified().relationships().items(entry.id()));
      text.append("\nBlockstate definitions:\n");
      index.assetCatalog().blockstates(entry.id()).forEach(document -> text.append(document.source().container()).append("!").append(document.source().internalPath()).append("\n").append(document.text().substring(0, Math.min(4096, document.text().length()))).append("\n"));
    }
    if (entry.kind() == ResourceKind.ITEM) {
      text.append("\nItem model definitions (asset evidence):\n");
      index.assetCatalog().modelDefinitions(new ResourceLocation(entry.id().namespace(), "item/" + entry.id().path())).forEach(document -> text.append(document.source().container()).append("!").append(document.source().internalPath()).append("\n"));
    }
    var metadata = new java.util.TreeMap<>(entry.metadata());
    metadata.computeIfPresent("stillABGR16", (key, value) -> "16×16 pixel frame");
    return text.append("\nRuntime metadata:\n").append(metadata).toString();
  }

  private String registration(final RegistryEntry entry) {
    if (entry.confidence() != DiscoveryConfidence.CONFIRMED_BY_RUNTIME) return "STATIC_UNCONFIRMED";
    return switch (entry.kind()) {
      case ITEM -> unified().relationships().isBlockItem(entry.id()) ? "REGISTERED_BLOCK_ITEM" : "REGISTERED_ITEM";
      case BLOCK -> unified().relationships().hasNoItem(entry.id()) ? "BLOCK_WITHOUT_ITEM" : "REGISTERED_BLOCK";
      case FLUID -> "REGISTERED_FLUID";
      case CHEMICAL -> "REGISTERED_CHEMICAL";
    };
  }

  public Optional<RegistryEntry> form(final MaterialDefinition.Form form) {
    return index.find(form.resourceId()).stream().filter(entry -> entry.kind() == form.kind() && entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME).findFirst();
  }
}
