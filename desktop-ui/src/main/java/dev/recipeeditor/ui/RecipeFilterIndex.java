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

  record Selection(Map<String, Bucket> mods, String mod, Bucket bucket, String type) {}

  private final Bucket all = new Bucket();
  private final Map<String, Bucket> sources = sorted();
  private final Map<String, Bucket> namespaces = sorted();

  private static Map<String, Bucket> sorted() {
    return new TreeMap<>(Comparator.comparing((String id) -> !id.equals("minecraft")).thenComparing(id -> id));
  }

  RecipeFilterIndex(Stream<RecipeDefinition> rows, RegistryIndex registry, RecipeIndex originals,
                    Map<ResourceLocation, RecipeMergeService.Entry> evidence, Predicate<ResourceLocation> hidden) {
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
      if (ids.isEmpty() && (observed != null || recipe.source().type() == SourceType.RUNTIME
          || recipe.source().internalPath().startsWith("changes/"))) {
        sources.computeIfAbsent(namespace, ignored -> new Bucket()).add(recipe, type, true);
        String serializer = observed == null ? type : observed.runtime().serializer();
        int colon = serializer.indexOf(':');
        if (colon > 0) {
          String owner = serializer.substring(0, colon);
          if (!owner.equals(namespace) && !unknown(owner))
            sources.computeIfAbsent(owner, ignored -> new Bucket()).add(recipe, type, true);
        }
      } else for (String id : ids) sources.computeIfAbsent(id, ignored -> new Bucket()).add(recipe, type, false);
    });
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
        bucket.types.containsKey(type) ? type : "");
  }
}
