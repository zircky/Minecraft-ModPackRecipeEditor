package dev.recipeeditor.companionprotocol;

import com.google.gson.JsonObject;

import java.util.*;

/**
 * Wire-only records. Never contain game objects or authentication credentials.
 */
public final class RuntimeData {
  public static final String PREVIEW_SCOPE = "Preview cache snapshot: ";
  public static final String GTCEU_ONLY = "Scope: GTCEu recipes and registries only";
  public static final String ITEM_STACK_LIMITS = "item-stack-limits-v1";
  public static final String REGISTRY_STACK_LIMIT = "item.registryStackLimit";
  public static final String DEFAULT_STACK_LIMIT = "item.defaultVariantStackLimit";
  public static final String COMPONENT_STACK_LIMIT = "item.standardStackLimitComponent";

  private RuntimeData() {
  }

  public enum Kind {ITEM, BLOCK, FLUID, RECIPE_TYPE, RECIPE_SERIALIZER, GTCEU_MACHINE, BIOME, DIMENSION}

  public enum Support {SUPPORTED, PARTIALLY_SUPPORTED, UNSUPPORTED}

  public record Environment(String sessionId, String sourceInstance, String minecraftVersion, String loader,
                            String loaderVersion, String companionVersion, long generation, String collectedAt) {
    public Environment {
      text(sessionId);
      text(sourceInstance);
      text(minecraftVersion);
      text(loader);
      text(loaderVersion);
      text(companionVersion);
      text(collectedAt);
      if (generation < 0) throw new IllegalArgumentException("Invalid generation");
    }
  }

  public record Registry(Kind kind, String id, String displayName, String runtimeClass,
                         Map<String, String> metadata, Map<String, List<String>> stateProperties) {
    public Registry {
      Objects.requireNonNull(kind);
      location(id);
      text(runtimeClass);
      Objects.requireNonNull(displayName);
      metadata = Map.copyOf(metadata);
      final var copy = new TreeMap<String, List<String>>();
      stateProperties.forEach((k, v) -> copy.put(k, List.copyOf(v)));
      stateProperties = Collections.unmodifiableMap(copy);
    }
  }

  public record Tag(Kind kind, String id, List<String> entries) {
    public Tag {
      if (kind != Kind.ITEM && kind != Kind.BLOCK && kind != Kind.FLUID && kind != Kind.BIOME)
        throw new IllegalArgumentException("Invalid tag registry");
      location(id);
      entries = List.copyOf(entries);
      entries.forEach(RuntimeData::location);
    }
  }

  public record Recipe(String id, String type, String serializer, String runtimeClass, String adapter,
                       Support status, JsonObject properties, String sourceInformation, List<String> diagnostics) {
    public Recipe {
      location(id);
      if (!"UNKNOWN".equals(type)) location(type);
      if (!"UNKNOWN".equals(serializer)) location(serializer);
      if (("UNKNOWN".equals(type) || "UNKNOWN".equals(serializer)) && status == Support.SUPPORTED)
        throw new IllegalArgumentException("Unknown recipe metadata cannot be fully supported");
      text(runtimeClass);
      text(adapter);
      Objects.requireNonNull(status);
      properties = Objects.requireNonNull(properties).deepCopy();
      text(sourceInformation);
      diagnostics = List.copyOf(diagnostics);
    }

    public boolean hasProperty(final String name) {
      return properties.has(name);
    }

    @Override
    public JsonObject properties() {
      return properties.deepCopy();
    }
  }

  public record Mod(String id, String version, String name) {
    public Mod {
      text(id);
      text(version);
      text(name);
    }
  }

  public record GregTechRow(Registry registry, Recipe recipe) {
    public GregTechRow {
      if ((registry == null) == (recipe == null)) throw new IllegalArgumentException("Expected one GTCEu row");
    }
  }

  /**
   * Optional materials-v1 dataset; forms are actual registered references, never generated ID patterns.
   */
  public record MaterialForm(String prefix, Kind kind, String resourceId) {
    public MaterialForm {
      text(prefix);
      location(resourceId);
      if (kind != Kind.ITEM && kind != Kind.BLOCK && kind != Kind.FLUID)
        throw new IllegalArgumentException("Invalid material form kind");
    }
  }

  public record Material(String id, String name, String localizationKey, Map<String, String> localizedNames,
                         Map<String, String> properties, List<String> flags, List<MaterialForm> forms,
                         Map<String, String> metadata) {
    public Material {
      location(id);
      text(name);
      Objects.requireNonNull(localizationKey);
      localizedNames = Map.copyOf(localizedNames);
      properties = Map.copyOf(properties);
      flags = List.copyOf(flags);
      forms = List.copyOf(forms);
      metadata = Map.copyOf(metadata);
      if (forms.size() > 4096) throw new IllegalArgumentException("Material form limit");
    }
  }

  public record Snapshot(int schemaVersion, String snapshotId, boolean complete, Environment environment,
                         List<Registry> registries, List<Tag> tags, List<Recipe> recipes, List<Mod> mods,
                         List<String> diagnostics, List<Material> materials) {
    public Snapshot(final int schemaVersion, final String snapshotId, final boolean complete, final Environment environment,
                    final List<Registry> registries, final List<Tag> tags, final List<Recipe> recipes, final List<Mod> mods, final List<String> diagnostics) {
      this(schemaVersion, snapshotId, complete, environment, registries, tags, recipes, mods, diagnostics, List.of());
    }

    public Snapshot {
      if (schemaVersion != 1 && schemaVersion != 2) throw new IllegalArgumentException("Unknown snapshot schema");
      text(snapshotId);
      if (!snapshotId.matches("[a-zA-Z0-9-]{1,64}")) throw new IllegalArgumentException("Invalid snapshot ID");
      Objects.requireNonNull(environment);
      registries = List.copyOf(registries);
      tags = List.copyOf(tags);
      recipes = List.copyOf(recipes);
      mods = List.copyOf(mods);
      diagnostics = List.copyOf(diagnostics);
      materials = List.copyOf(materials);
      if (materials.size() > 20000 || (schemaVersion == 1 && !materials.isEmpty()))
        throw new IllegalArgumentException("Material dataset/schema mismatch");
      unique(materials.stream().map(Material::id).toList());
      final var registered = new HashSet<String>();
      registries.forEach(r -> registered.add(r.kind() + ":" + r.id()));
      for (final var material : materials)
        for (final var form : material.forms())
          if (!registered.contains(form.kind() + ":" + form.resourceId()))
            throw new IllegalArgumentException("Unregistered material form: " + form.resourceId());
      if (registries.size() > 200000 || tags.size() > 100000 || recipes.size() > 200000 || mods.size() > 4096)
        throw new IllegalArgumentException("Snapshot count limit");
      unique(registries.stream().map(r -> r.kind() + ":" + r.id()).toList());
      unique(tags.stream().map(t -> t.kind() + ":" + t.id()).toList());
      unique(recipes.stream().map(Recipe::id).toList());
      unique(mods.stream().map(Mod::id).toList());
    }

    public static final String VIEWER_PENDING = "Recipe viewer collection pending";
    private static final String VIEWER_PARTIAL = "PARTIALLY_COLLECTED - ";

    public Optional<String> viewerCollectionFailure() {
      return diagnostics.stream().filter(note -> note.startsWith(VIEWER_PARTIAL))
          .map(note -> note.substring(VIEWER_PARTIAL.length())).findFirst();
    }

    public boolean viewerCollectionPending() {
      return viewerCollectionFailure().filter(VIEWER_PENDING::equals).isPresent();
    }

    public Snapshot withViewerCollection(final List<Recipe> updatedRecipes, final List<String> viewerDiagnostics,
                                         final String failure) {
      final var notes = new ArrayList<>(diagnostics);
      notes.removeIf(note -> note.startsWith(VIEWER_PARTIAL));
      if (failure.isBlank() || !viewerDiagnostics.isEmpty()) {
        notes.removeIf(note -> note.startsWith(RecipeViewSlots.CAPABILITY + " ")
            || note.startsWith(RecipeViewSlots.OMISSION_PREFIX) || note.startsWith("JEI timing ")
            || note.startsWith("Viewer client slices=") || note.startsWith("Viewer frame ")
            || note.startsWith("Recipe viewer stage: "));
      }
      notes.addAll(viewerDiagnostics);
      if (!failure.isBlank()) notes.add(VIEWER_PARTIAL + failure);
      return new Snapshot(schemaVersion, snapshotId, complete, environment,
          registries, tags, updatedRecipes, mods, notes, materials);
    }

    public String previewScopeId() {
      for (final String note : diagnostics) {
        if (note.startsWith(PREVIEW_SCOPE)) {
          final String scope = note.substring(PREVIEW_SCOPE.length());
          if (scope.matches("[a-zA-Z0-9-]{1,64}")) return scope;
        }
      }
      return snapshotId;
    }

    public boolean gregTechOnly() {
      return diagnostics.contains(GTCEU_ONLY);
    }
  }

  public static void location(final String value) {
    if (value == null || value.length() > 1024 || !value.matches("[a-z0-9_.-]+:[a-z0-9/._-]+"))
      throw new IllegalArgumentException("Invalid resource location");
  }

  private static void text(final String value) {
    if (value == null || value.isBlank() || value.length() > 8192)
      throw new IllegalArgumentException("Missing/oversized text field");
  }

  private static void unique(final List<String> keys) {
    if (new HashSet<>(keys).size() != keys.size()) throw new IllegalArgumentException("Duplicate snapshot keys");
  }
}
