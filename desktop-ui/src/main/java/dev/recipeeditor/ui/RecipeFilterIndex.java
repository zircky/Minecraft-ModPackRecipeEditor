package dev.recipeeditor.ui;

import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.io.SafeFiles;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.registry.*;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** Built on the filter worker, then shared read-only with JavaFX. Counts are definitions, not result groups. */
final class RecipeFilterIndex {
  static final class Bucket {
    private final Map<String, Integer> types = new TreeMap<>();
    private final Set<RecipeDefinition> rows = Collections.newSetFromMap(new IdentityHashMap<>());
    private int inferred;

    private void add(RecipeDefinition recipe, String type, boolean fallback) {
      rows.add(recipe);
      types.merge(type, 1, Integer::sum);
      if (fallback) inferred++;
    }

    int count() { return rows.size(); }
    int inferred() { return inferred; }
    Map<String, Integer> types() { return Collections.unmodifiableMap(types); }
    boolean contains(RecipeDefinition recipe) { return rows.contains(recipe); }
  }

  record Selection(Map<String, Bucket> mods, String mod, Bucket bucket, String type,
                   Map<RecipeDefinition, String> differentSerializers) {
    String sourceHint(RecipeDefinition recipe) {
      String serializer = differentSerializers.get(recipe);
      return serializer == null ? "" : "\nby namespace: serializer " + serializer;
    }
  }

  private final Map<RecipeDefinition, String> differentSerializers = new IdentityHashMap<>();

  private final Bucket all = new Bucket();
  private final Map<String, Bucket> sources = sorted();
  private final Map<String, Bucket> namespaces = sorted();

  private static Map<String, Bucket> sorted() {
    return new TreeMap<>(Comparator.comparing((String id) -> !id.equals("minecraft")).thenComparing(id -> id));
  }

  RecipeFilterIndex(Stream<RecipeDefinition> rows, RegistryIndex registry, RecipeIndex originals,
                    Map<ResourceLocation, RecipeMergeService.Entry> evidence, Set<String> knownMods,
                    Predicate<ResourceLocation> hidden) {
    for (var item : registry.entries(ResourceKind.ITEM)) {
      String namespace = item.id().namespace();
      namespaces.computeIfAbsent(namespace, ignored -> new Bucket());
      var owners = new HashSet<String>();
      for (var origin : item.sources()) {
        if (origin.type() == SourceType.VANILLA_ASSET) owners.add("minecraft");
        else owners.addAll(origin.modIds());
      }
      owners.removeIf(RecipeFilterIndex::unknown);
      if (owners.isEmpty()) owners.add(namespace);
      owners.forEach(id -> sources.computeIfAbsent(id, ignored -> new Bucket()));
    }
    rows.forEach(recipe -> {
      SafeFiles.checkCancelled();
      String type = recipe.type().displayId();
      if (!RecipeTypeDefinition.isRecipe(type) || hidden.test(recipe.id())) return;
      all.add(recipe, type, false);
      String namespace = recipe.id().namespace();
      namespaces.computeIfAbsent(namespace, ignored -> new Bucket()).add(recipe, type, false);
      var observed = evidence.get(recipe.id());
      var ids = owners(recipe, observed, originals);
      String owner;
      if (!ids.isEmpty()) {
        // Multi-mod archives can list several owners. Prefer a matching ID, then a stable tie-break.
        owner = ids.contains(namespace) ? namespace : Collections.min(ids);
      } else {
        String serializer = observed == null ? type : observed.runtime().serializer();
        String fallback = serializerNamespace(serializer);
        if (knownMods.contains(namespace)) {
          owner = namespace;
          if (!unknown(fallback) && !namespace.equals(fallback)) differentSerializers.put(recipe, fallback);
        } else owner = fallback;
      }
      sources.computeIfAbsent(owner, ignored -> new Bucket()).add(recipe, type, ids.isEmpty() && !unknown(owner));
    });
  }

  private static String serializerNamespace(String serializer) {
    if (unknown(serializer) || serializer.indexOf(':') < 1) return "UNKNOWN";
    try {
      return ResourceLocation.parse(serializer).namespace();
    } catch (IllegalArgumentException invalid) {
      return "UNKNOWN";
    }
  }

  private static boolean unknown(String id) {
    return id.isBlank() || id.equalsIgnoreCase("UNKNOWN");
  }

  static Set<String> owners(RecipeDefinition recipe, RecipeMergeService.Entry observed, RecipeIndex originals) {
    var source = recipe.source();
    if (source.type() == SourceType.VANILLA_ASSET) return Set.of("minecraft");
    boolean project = source.internalPath().startsWith("changes/");
    var ids = new HashSet<String>();
    if (!project) ids.addAll(source.sourceModIds());
    ids.removeIf(RecipeFilterIndex::unknown);
    if (ids.isEmpty() && observed != null) {
      ids.addAll(observed.provenance().sourceModIds());
      ids.removeIf(RecipeFilterIndex::unknown);
      if (ids.isEmpty()) ids.addAll(observed.provenance().candidateSourceModIds());
    } else if (project) ids.addAll(originals.provenance(recipe.id()).candidateSourceModIds());
    ids.removeIf(RecipeFilterIndex::unknown);
    return ids;
  }

  Selection select(RecipeFilterMode mode, String mod, String type) {
    var mods = mode == RecipeFilterMode.SOURCE_MOD ? sources : namespaces;
    var bucket = mods.getOrDefault(mod, all);
    return new Selection(Collections.unmodifiableMap(mods), bucket == all ? "" : mod, bucket,
        bucket.types.containsKey(type) ? type : "", Collections.unmodifiableMap(differentSerializers));
  }
}
