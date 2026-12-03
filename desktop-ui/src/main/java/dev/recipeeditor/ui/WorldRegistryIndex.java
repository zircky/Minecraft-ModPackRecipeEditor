package dev.recipeeditor.ui;

import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.LocalizationService;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.ResourceJsonReader;

import java.util.*;

/** Project-local projection of static evidence or one explicitly applied world snapshot. */
record WorldRegistryIndex(Map<String, List<Entry>> registries, String evidence) {
  record Entry(String id, String name, Optional<List<String>> members, String source) {
    @Override public String toString() { return name.equals(id) ? id : name + " · " + id; }
  }

  WorldRegistryIndex {
    final var copy = new LinkedHashMap<String, List<Entry>>();
    registries.forEach((key, entries) -> copy.put(key, List.copyOf(entries)));
    registries = Map.copyOf(copy);
  }

  static WorldRegistryIndex empty() {
    return new WorldRegistryIndex(Map.of(), "No world registry captured. Refresh the Runtime Snapshot for this world.");
  }

  static WorldRegistryIndex build(final RegistryIndex registry, final RuntimeData.Snapshot snapshot, final String language) {
    final var values = new HashMap<String, TreeMap<String, Entry>>();
    final var names = new LocalizationService(registry.assets().documents());
    final var reader = new ResourceJsonReader();
    final var world = new TreeSet<String>();
    final var runtimeKinds = new HashSet<String>();
    if (snapshot != null && !snapshot.gregTechOnly()) {
      for (final var row : snapshot.registries()) {
        if (row.kind() != RuntimeData.Kind.BIOME && row.kind() != RuntimeData.Kind.DIMENSION) continue;
        final String kind = row.kind() == RuntimeData.Kind.BIOME ? "biome" : "dimension";
        runtimeKinds.add(kind);
        final var scope = row.metadata().get("world");
        if (scope != null) world.add(scope);
        final var localized = names.translations(row.metadata().getOrDefault("localizationKey", ""));
        final String display = row.displayName().equals(row.id())
            ? RecipeTypeDisplayNameResolver.readablePath(row.id()) : row.displayName();
        add(values, kind, new Entry(row.id(), localized.getOrDefault(language,
            localized.getOrDefault("en_us", display)), Optional.empty(), "Runtime registry"));
      }
      if (runtimeKinds.contains("biome")) runtimeKinds.add("biome_tag");
      for (final var tag : snapshot.tags()) if (tag.kind() == RuntimeData.Kind.BIOME) {
        runtimeKinds.add("biome_tag");
        add(values, "biome_tag", new Entry(tag.id(), tag.id(), Optional.of(tag.entries()), "Resolved runtime tag"));
      }
    }
    if (world.size() > 1) return new WorldRegistryIndex(Map.of(), "World registry data has inconsistent world identities.");
    final var path = java.util.regex.Pattern.compile("data/([^/]+)/(worldgen/biome|tags/worldgen/biome|dimension)/(.+)\\.json");
    for (final var document : registry.assets().documents()) {
      final var match = path.matcher(document.source().internalPath());
      if (!match.matches()) continue;
      final String kind = switch (match.group(2)) {
        case "worldgen/biome" -> "biome";
        case "tags/worldgen/biome" -> "biome_tag";
        default -> "dimension";
      };
      if (runtimeKinds.contains(kind)) continue;
      try {
        final var json = reader.read(document.text());
        if (!json.isObject() || kind.equals("biome_tag") && !json.path("values").isArray()) continue;
        final var id = new ResourceLocation(match.group(1), match.group(3));
        final var localized = kind.equals("biome") ? names.translations("biome." + id.namespace() + "."
            + id.path().replace('/', '.')) : Map.<String, String>of();
        add(values, kind, new Entry(id.toString(), localized.getOrDefault(language,
            localized.getOrDefault("en_us", kind.equals("biome_tag") ? id.toString()
                : RecipeTypeDisplayNameResolver.readablePath(id.toString()))), Optional.empty(),
            "Static resource: " + document.source().internalPath()));
      } catch (java.io.IOException | IllegalArgumentException invalid) {
        // An unreadable declaration does not establish a registry entry.
      }
    }
    final var out = new HashMap<String, List<Entry>>();
    values.forEach((key, entries) -> out.put(key, List.copyOf(entries.values())));
    final String evidence = world.isEmpty() ? "Static evidence may be incomplete. Refresh the Runtime Snapshot for this world."
        : "World: " + world.first() + " · Snapshot " + snapshot.snapshotId();
    return new WorldRegistryIndex(out, evidence);
  }

  private static void add(final Map<String, TreeMap<String, Entry>> values, final String kind, final Entry entry) {
    values.computeIfAbsent(kind, ignored -> new TreeMap<>()).putIfAbsent(entry.id(), entry);
  }
}
