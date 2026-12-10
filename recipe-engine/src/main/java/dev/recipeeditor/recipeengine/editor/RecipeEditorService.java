package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.RecipeSource;

import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/**
 * Per-project overlay and command context. Imported definitions are never mutated.
 */
public final class RecipeEditorService {
  private RecipeIndex originals;
  private Set<java.nio.file.Path> ownedExports = Set.of();
  private RecipeIndex authoringBases;
  private RecipeIndex visibleBases;
  private Set<ResourceLocation> incompatible = Set.of();
  private Set<ResourceLocation> runtimeIds = Set.of();
  private final RecipeValidator validator;
  private final EffectiveRecipeIndex effective;
  private final Map<ResourceLocation, RecipeChange> changes = new LinkedHashMap<>();
  private final Map<ResourceLocation, SourceConflict> conflicts = new LinkedHashMap<>();
  private final CommandHistory history = new CommandHistory();
  private final List<Consumer<ResourceLocation>> listeners = new ArrayList<>();
  private RecipeChangeSet persisted = new RecipeChangeSet();
  private final SourceReconciliation reconciliation = new SourceReconciliation();
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(RecipeEditorService.class);

  public RecipeEditorService(final RecipeIndex originals, final RecipeValidator validator) {
    this.originals = Objects.requireNonNull(originals);
    this.validator = Objects.requireNonNull(validator);
    effective = new EffectiveRecipeIndex(originals);
    authoringBases = originals;
    visibleBases = originals;
  }

  /**
   * Reuses source conflict quarantine without changing the persistent project change records.
   */
  public synchronized void applyRuntimeEvidence(final dev.recipeeditor.registry.RegistryIndex registry, final dev.recipeeditor.registry.TagIndex tags, final Set<ResourceLocation> incompatible, final Set<ResourceLocation> runtimeIds, final String environment) {
    effective.updateTags(tags);
    reconcileRuntime(registry, incompatible, runtimeIds, environment);
  }

  /**
   * The display projection may contain inspection-only definitions. Only verified bases enter authoring.
   */
  public synchronized void applyRuntimeCatalog(final dev.recipeeditor.registry.RegistryIndex registry, final RecipeIndex visible,
                                               final RecipeIndex authorable, final Set<ResourceLocation> incompatible, final Set<ResourceLocation> runtimeIds, final String environment) {
    authoringBases = authorable;
    visibleBases = visible;
    effective.replaceBase(visible);
    reconcileRuntime(registry, incompatible, runtimeIds, environment);
  }

  private void reconcileRuntime(final dev.recipeeditor.registry.RegistryIndex registry, final Set<ResourceLocation> incompatible,
                                final Set<ResourceLocation> runtimeIds, final String environment) {
    this.incompatible = Set.copyOf(incompatible);
    this.runtimeIds = Set.copyOf(runtimeIds);
    validator.updateRegistry(registry);
    final var affected = new ArrayList<ResourceLocation>();
    final var blockedIds = new HashSet<ResourceLocation>();
    for (final var previous : List.copyOf(changes.values())) {
      final var change = reconciled(previous);
      if (change != previous) {
        applyWithoutNotification(change.id(), change);
        affected.add(change.id());
      }
      final boolean blocked = change.type() == RecipeChangeType.CREATE ? runtimeIds.contains(change.id()) : !matchesBase(change);
      if (blocked) {
        blockedIds.add(change.id());
        final String peer = change.metadata().get(RecipeMigrationLink.PEER);
        if (peer != null && RecipeMigrationLink.valid(change, changes)) blockedIds.add(ResourceLocation.parse(peer));
      }
    }
    for (final var id : blockedIds) {
      final var change = changes.remove(id);
      if (change == null) continue;
      effective.apply(id, null);
      conflicts.put(id, new SourceConflict(id, "Runtime evidence conflicts with project base in " + environment + ". Original references are retained.", change, references(id), SourceConflict.Kind.RUNTIME_MISMATCH));
      affected.add(id);
    }
    for (final var conflict : List.copyOf(conflicts.values())) {
      final var change = reconciled(conflict.savedChange());
      if (runtimeChange(change) && matchesBase(change)) {
        final String linked = change.metadata().get(RecipeMigrationLink.PEER);
        if (linked != null) {
          final var peer = conflicts.get(ResourceLocation.parse(linked));
          if (peer == null) continue;
          final var linkedChange = reconciled(peer.savedChange());
          if (!matchesBase(linkedChange) || !RecipeMigrationLink.valid(change, Map.of(peer.recipeId(), linkedChange)))
            continue;
          conflicts.remove(peer.recipeId());
          applyWithoutNotification(peer.recipeId(), linkedChange);
          affected.add(peer.recipeId());
        }
        conflicts.remove(change.id());
        applyWithoutNotification(change.id(), change);
        affected.add(change.id());
      }
    }
    if (!affected.isEmpty()) history.clear();
    affected.forEach(this::notifyChanged);
  }

  public RecipeValidator validator() {
    return validator;
  }

  public synchronized RecipeIndex originals() {
    return originals;
  }

  public synchronized void excludeOwnedExports(final Set<java.nio.file.Path> paths) {
    if (!changes.isEmpty() || !conflicts.isEmpty())
      throw new IllegalStateException("Export source filtering belongs before project restore");
    ownedExports = Set.copyOf(paths);
    if (ownedExports.isEmpty()) return;
    final var definitions = originals.recipes().stream().filter(recipe -> !ownedExport(recipe.source())).toList();
    originals = new RecipeIndex(definitions, originals.tagIndex());
    authoringBases = originals;
    effective.replaceBase(originals);
  }

  private boolean ownedExport(final RecipeSource source) {
    return (source.type() == dev.recipeeditor.registry.SourceType.DATAPACK || source.type() == dev.recipeeditor.registry.SourceType.LOCAL_RESOURCE)
        && source.internalPath().startsWith("data/") && !source.internalPath().contains(":")
        && ownedExports.contains(source.archivePath().resolve(source.internalPath()).toAbsolutePath().normalize());
  }

  public synchronized RecipeIndex authoringBases() {
    return authoringBases;
  }

  public synchronized boolean canChange(final ResourceLocation id) {
    if (conflicts.containsKey(id) || effective.findById(id).isEmpty()) return false;
    final var existing = changes.get(id);
    if (existing != null && existing.metadata().containsKey(RecipeMigrationLink.PEER)) return false;
    return existing != null && existing.type() == RecipeChangeType.CREATE
        || !incompatible.contains(id) && !authoringBases.findById(id).isEmpty();
  }

  public synchronized boolean canReset(final ResourceLocation id) {
    final var existing = changes.get(id);
    return conflicts.containsKey(id) || existing != null && !existing.metadata().containsKey(RecipeMigrationLink.PEER);
  }

  public EffectiveRecipeIndex effective() {
    return effective;
  }

  public synchronized RecipeChangeSet snapshot() {
    return new RecipeChangeSet(changes);
  }

  public synchronized List<SourceConflict> conflicts() {
    return List.copyOf(conflicts.values());
  }

  public synchronized boolean hasConflict(final ResourceLocation id) {
    return conflicts.containsKey(id);
  }

  public synchronized void addListener(final Consumer<ResourceLocation> listener) {
    listeners.add(listener);
  }

  public synchronized void removeListener(final Consumer<ResourceLocation> listener) {
    listeners.remove(listener);
  }

  public synchronized RecipeModificationStatus status(final ResourceLocation id) {
    final var change = changes.get(id);
    if (change == null) return RecipeModificationStatus.UNCHANGED;
    return switch (change.type()) {
      case CREATE -> RecipeModificationStatus.CREATED;
      case UPDATE -> RecipeModificationStatus.MODIFIED;
      case DELETE -> RecipeModificationStatus.DELETED;
    };
  }

  public synchronized List<RecipeDefinition> displayed(final ResourceLocation id) {
    final var current = effective.findById(id);
    return current.isEmpty() ? visibleBases.findById(id) : current;
  }

  public synchronized boolean dirty() {
    final var current = persistentSnapshot();
    return !current.equals(persisted) && !current.equals(reconcileSaved(persisted));
  }

  public synchronized RecipeChangeSet persistedSnapshot() {
    return persisted;
  }

  public synchronized void markPersisted(final RecipeChangeSet saved) {
    persisted = Objects.requireNonNull(saved);
  }

  public synchronized void create(final RecipeDefinition definition) {
    if (runtimeIds.contains(definition.id()) || !originals.findById(definition.id()).isEmpty() || changes.containsKey(definition.id()) || conflicts.containsKey(definition.id()))
      throw new IllegalArgumentException("Recipe ID already exists; use Edit or Reset");
    final var valid = validated(definition);
    change(valid.id(), new RecipeChange(valid.id(), RecipeChangeType.CREATE, List.of(), List.of(valid), Instant.now(), Map.of()));
  }

  public synchronized void update(final ResourceLocation id, final RecipeDefinition definition) {
    requireNoConflict(id);
    requireUnlinked(id);
    if (!canChange(id)) throw new IllegalArgumentException("No verified active base for this recipe");
    if (!id.equals(definition.id())) throw new IllegalArgumentException("Editing cannot rename an ID; use Duplicate");
    if (effective.findById(id).isEmpty()) throw new IllegalArgumentException("Recipe is deleted or missing");
    final var valid = validated(definition);
    final var old = changes.get(id);
    final var type = old != null && old.type() == RecipeChangeType.CREATE ? RecipeChangeType.CREATE : RecipeChangeType.UPDATE;
    final var bases = type == RecipeChangeType.CREATE ? List.<OriginalRecipeReference>of() : references(id);
    final var baseline = authoringBases.findById(id);
    if (type == RecipeChangeType.UPDATE && baseline.size() == 1 && new RecipeDiffService().compare(baseline.getFirst().rawJson(), valid.rawJson()).isEmpty()) {
      reset(id);
      return;
    }
    if (type == RecipeChangeType.UPDATE && baseline.size() == 1 && new RuntimeRecipeBase().matches(baseline.getFirst().source())
        && !baseline.getFirst().type().equals(valid.type())
        && !new VanillaRecipeConversion().targets(baseline.getFirst().type().displayId()).contains(valid.type().displayId()))
      throw new IllegalArgumentException("Changing this runtime serializer requires a verified recipe migration");
    final var metadata = new HashMap<>(runtimeMetadata(id));
    if (old != null) {
      final String researchKey = old.metadata().get("mre.research.key");
      if (researchKey != null && valid.rawJson().contains("\"" + researchKey + "\"")) {
        metadata.put("mre.research.key", researchKey);
        metadata.put("mre.research.recipe", old.metadata().get("mre.research.recipe"));
      }
      if (old.metadata().containsKey("mre.research.owner"))
        metadata.put("mre.research.owner", old.metadata().get("mre.research.owner"));
    }
    change(id, new RecipeChange(id, type, bases, List.of(valid), Instant.now(), metadata));
  }

  /** Saves the assembly draft and its private research recipe as one undoable operation. */
  public synchronized void saveWithResearch(final RecipeDefinition assembly, final RecipeDefinition research, final String researchKey,
                                            final boolean creating) {
    final var assemblyId = assembly.id();
    final var researchId = research.id();
    if (assemblyId.equals(researchId)) throw new IllegalArgumentException("Research requires a separate recipe ID");
    final var beforeAssembly = changes.get(assemblyId);
    final var beforeResearch = changes.get(researchId);
    if (beforeResearch == null) requireAvailableId(researchId);
    else if (beforeResearch.type() != RecipeChangeType.CREATE
        || !assemblyId.toString().equals(beforeResearch.metadata().get("mre.research.owner")))
      throw new IllegalArgumentException("The research recipe ID is already in use");
    if (creating) requireAvailableId(assemblyId);
    else {
      requireNoConflict(assemblyId);
      requireUnlinked(assemblyId);
      if (!canChange(assemblyId)) throw new IllegalArgumentException("No verified active base for this recipe");
    }
    final var validAssembly = validated(assembly);
    final var validResearch = validated(research);
    final var metadata = new HashMap<>(runtimeMetadata(assemblyId));
    metadata.put("mre.research.key", researchKey);
    metadata.put("mre.research.recipe", researchId.toString());
    final boolean newAssembly = creating || beforeAssembly != null && beforeAssembly.type() == RecipeChangeType.CREATE;
    final var afterAssembly = new RecipeChange(assemblyId, newAssembly ? RecipeChangeType.CREATE : RecipeChangeType.UPDATE,
        newAssembly ? List.of() : references(assemblyId), List.of(validAssembly), Instant.now(), metadata);
    final var afterResearch = new RecipeChange(researchId, RecipeChangeType.CREATE, List.of(), List.of(validResearch), Instant.now(),
        Map.of("mre.research.owner", assemblyId.toString()));
    history.execute(new RecipeCommand() {
      @Override public void execute() { applyPair(assemblyId, afterAssembly, researchId, afterResearch); }
      @Override public void undo() { applyPair(assemblyId, beforeAssembly, researchId, beforeResearch); }
      @Override public long retainedBytes() { return 2L * (assembly.rawJson().length() + research.rawJson().length()); }
    });
  }

  private void requireAvailableId(final ResourceLocation id) {
    if (runtimeIds.contains(id) || !originals.findById(id).isEmpty() || changes.containsKey(id) || conflicts.containsKey(id))
      throw new IllegalArgumentException("Recipe ID already exists; use Edit or Reset");
  }

  private RecipeDefinition validated(final RecipeDefinition recipe) {
    final var dynamic = new DynamicRecipeSource();
    if (dynamic.isDraft(recipe.source()) && !dynamic.isPending(recipe.source())
        && !dynamic.hasValidation(recipe.source(), recipe.id(), recipe.rawJson()))
      throw new IllegalArgumentException("Runtime validation belongs to another recipe revision");
    final var validation = validator.validate(recipe.id(), recipe.rawJson(), recipe.source());
    if (!validation.valid()) throw new IllegalArgumentException(validation.issues().toString());
    return validation.recipe();
  }

  public synchronized void delete(final ResourceLocation id) {
    requireNoConflict(id);
    requireUnlinked(id);
    if (!canChange(id)) throw new IllegalArgumentException("No verified active base for this recipe");
    if (effective.findById(id).isEmpty()) throw new IllegalArgumentException("Recipe is already deleted or missing");
    final var old = changes.get(id);
    if (old != null && old.type() == RecipeChangeType.CREATE) change(id, null);
    else
      change(id, new RecipeChange(id, RecipeChangeType.DELETE, references(id), List.of(), Instant.now(), runtimeMetadata(id)));
  }

  public synchronized RecipeDefinition duplicate(final RecipeDefinition source, final ResourceLocation target) {
    if (hasConflict(source.id()) || effective.findById(source.id()).stream().noneMatch(r -> r.equals(source)))
      throw new IllegalArgumentException("Source is not an active effective definition");
    final var dynamic = new DynamicRecipeSource();
    final var provenance = dynamic.isDraft(source.source()) ? dynamic.pendingCopy(source.source(), target) : source.source();
    final var clone = new RecipeDefinition(target, source.type(), source.inputs(), source.outputs(), source.layout(),
        source.properties(), provenance, source.rawJson(), source.status(), source.diagnostics());
    create(clone);
    return effective.findById(target).getFirst();
  }

  public synchronized void reset(final ResourceLocation id) {
    requireNoConflict(id);
    requireUnlinked(id);
    if (changes.containsKey(id)) change(id, null);
  }

  public synchronized void migrate(final ResourceLocation originalId, final RecipeDefinition target) {
    requireNoConflict(originalId);
    final var targetId = target.id();
    if (originalId.equals(targetId)) throw new IllegalArgumentException("This migration requires an explicit new ID");
    if (!canChange(originalId) || authoringBases.findById(originalId).size() != 1 || changes.containsKey(originalId))
      throw new IllegalArgumentException("Machine replacement needs one unchanged original project definition");
    if (runtimeIds.contains(targetId) || !originals.findById(targetId).isEmpty() || changes.containsKey(targetId) || conflicts.containsKey(targetId))
      throw new IllegalArgumentException("Target recipe ID already exists");
    final var valid = validated(target);
    final var metadata = new LinkedHashMap<>(runtimeMetadata(originalId));
    metadata.put(RecipeMigrationLink.PEER, targetId.toString());
    final var removed = new RecipeChange(originalId, RecipeChangeType.DELETE, references(originalId), List.of(), Instant.now(), metadata);
    final var added = new RecipeChange(targetId, RecipeChangeType.CREATE, List.of(), List.of(valid),
        Instant.now(), Map.of(RecipeMigrationLink.PEER, originalId.toString()));
    history.execute(new RecipeCommand() {
      @Override
      public void execute() {
        applyPair(originalId, removed, targetId, added);
      }

      @Override
      public void undo() {
        applyPair(originalId, null, targetId, null);
      }

      @Override
      public long retainedBytes() {
        return 2L * valid.rawJson().length();
      }
    });
  }

  private void requireUnlinked(final ResourceLocation id) {
    final var existing = changes.get(id);
    if (existing != null && existing.metadata().containsKey(RecipeMigrationLink.PEER))
      throw new IllegalStateException("A linked replacement must stay intact. Undo the migration before editing either entry.");
  }

  private void applyPair(final ResourceLocation first, final RecipeChange before, final ResourceLocation second,
                         final RecipeChange after) {
    applyWithoutNotification(first, before);
    applyWithoutNotification(second, after);
    notifyChanged(first);
    notifyChanged(second);
  }

  public synchronized void discardConflict(final ResourceLocation id) {
    conflicts.remove(id);
    notifyChanged(id);
  }

  public synchronized boolean canReapplyConflict(final ResourceLocation id) {
    final var conflict = conflicts.get(id);
    return conflict != null && conflict.savedChange().type() == RecipeChangeType.UPDATE
        && !incompatible.contains(id) && !runtimeChange(conflict.savedChange())
        && !conflict.savedChange().metadata().containsKey(RecipeMigrationLink.PEER)
        && !authoringBases.findById(id).isEmpty()
        && authoringBases.findById(id).stream().allMatch(base -> base.source().type() != dev.recipeeditor.registry.SourceType.RUNTIME
        && base.type().equals(conflict.savedChange().replacement().getFirst().type()));
  }

  public synchronized void reapplyConflict(final ResourceLocation id, final List<OriginalRecipeReference> reviewed) {
    if (!canReapplyConflict(id) || !references(id).equals(reviewed))
      throw new IllegalStateException("Current recipe sources changed. Review all definitions again.");
    final var conflict = conflicts.get(id);
    final var rebound = withReferences(conflict.savedChange(), reviewed);
    validated(rebound.replacement().getFirst());
    history.execute(new RecipeCommand() {
      @Override
      public void execute() {
        conflicts.remove(id);
        apply(id, rebound);
      }

      @Override
      public void undo() {
        conflicts.put(id, conflict);
        apply(id, null);
      }

      @Override
      public long retainedBytes() {
        return 2L * rebound.replacement().getFirst().rawJson().length();
      }
    });
  }

  /**
   * Rechecks disk-loaded changes against the same verified source set used during opening.
   */
  public synchronized RecipeChangeSet reconcileSaved(final RecipeChangeSet saved) {
    final var result = new LinkedHashMap<ResourceLocation, RecipeChange>();
    saved.changes().forEach((id, change) -> result.put(id, reconciled(change)));
    return new RecipeChangeSet(result);
  }

  private RecipeChange reconciled(final RecipeChange original) {
    final var retained = original.originals().stream().filter(ref -> !ownedExport(ref.source())).toList();
    final var change = !retained.isEmpty() && retained.size() != original.originals().size() ? withReferences(original, retained) : original;
    if (matchesBase(change) || change.type() == RecipeChangeType.CREATE || incompatible.contains(change.id()))
      return change;
    final var current = reconciliation.reconcile(change, authoringBases.findById(change.id()));
    if (current.isEmpty()) return change;
    logger.debug("Source identity reconciled: recipe={}, references={}", change.id(), current);
    if (!runtimeChange(change)) return withReferences(change, current);
    final var metadata = new LinkedHashMap<>(change.metadata());
    metadata.putAll(runtimeMetadata(change.id()));
    return new RecipeChange(change.id(), change.type(), current, change.replacement(), change.timestamp(), metadata);
  }

  private RecipeChange withReferences(final RecipeChange change, final List<OriginalRecipeReference> current) {
    return new RecipeChange(change.id(), change.type(), current, change.replacement(), change.timestamp(), change.metadata());
  }

  private List<OriginalRecipeReference> references(final ResourceLocation id) {
    return authoringBases.findById(id).stream().map(OriginalRecipeReference::from).toList();
  }

  private Map<String, String> runtimeMetadata(final ResourceLocation id) {
    final var bases = authoringBases.findById(id);
    if (bases.size() != 1 || !new RuntimeRecipeBase().matches(bases.getFirst().source())) return Map.of();
    final var recipe = bases.getFirst();
    return Map.of(SourceReconciliation.RUNTIME_ORIGINAL, recipe.rawJson());
  }

  private boolean runtimeChange(final RecipeChange change) {
    return change.originals().stream().anyMatch(reference -> new RuntimeRecipeBase().matches(reference.source()));
  }

  private boolean matchesBase(final RecipeChange change) {
    if (change.type() == RecipeChangeType.CREATE)
      return references(change.id()).isEmpty() && !runtimeIds.contains(change.id());
    return !incompatible.contains(change.id()) && new HashSet<>(references(change.id())).equals(new HashSet<>(change.originals()));
  }

  private void requireNoConflict(final ResourceLocation id) {
    if (conflicts.containsKey(id))
      throw new IllegalStateException("Saved change is blocked by a source conflict; review/discard it first");
  }

  private void change(final ResourceLocation id, final RecipeChange replacement) {
    final var before = changes.get(id);
    history.execute(new RecipeCommand() {
      @Override
      public void execute() {
        apply(id, replacement);
      }

      @Override
      public void undo() {
        apply(id, before);
      }

      @Override
      public long retainedBytes() {
        return bytes(before) + bytes(replacement);
      }

      private long bytes(final RecipeChange value) {
        return value == null ? 0 : value.replacement().stream().mapToLong(r -> 2L * r.rawJson().length()).sum()
            + value.metadata().values().stream().mapToLong(text -> 2L * text.length()).sum();
      }
    });
  }

  private void apply(final ResourceLocation id, final RecipeChange change) {
    applyWithoutNotification(id, change);
    notifyChanged(id);
  }

  private void applyWithoutNotification(final ResourceLocation id, final RecipeChange change) {
    effective.apply(id, change);
    if (change == null) changes.remove(id);
    else changes.put(id, change);
  }

  private void notifyChanged(final ResourceLocation id) {
    for (final var listener : List.copyOf(listeners)) listener.accept(id);
  }

  public synchronized boolean canUndo() {
    return history.canUndo();
  }

  public synchronized boolean canRedo() {
    return history.canRedo();
  }

  public synchronized void undo() {
    history.undo();
  }

  public synchronized void redo() {
    history.redo();
  }

  /**
   * Load validates every change first; incompatible bases are quarantined, never silently applied.
   */
  public synchronized void restore(final RecipeChangeSet saved) {
    final var accepted = new LinkedHashMap<ResourceLocation, RecipeChange>();
    final var blocked = new LinkedHashMap<ResourceLocation, SourceConflict>();
    for (final var original : saved.changes().values()) {
      final var change = reconciled(original);
      if (change.type() != RecipeChangeType.DELETE) validated(change.replacement().getFirst());
      final var current = references(change.id());
      final boolean matching = matchesBase(change);
      if (!matching) {
        final var conflict = sourceConflict(change, current);
        logger.warn("Recipe change quarantined: recipe={}, state={}, reason={}", change.id(), conflict.kind(), conflict.message());
        blocked.put(change.id(), conflict);
      } else accepted.put(change.id(), change);
    }
    for (final var change : List.copyOf(accepted.values()))
      if (!RecipeMigrationLink.valid(change, accepted)) {
        accepted.remove(change.id());
        blocked.put(change.id(), new SourceConflict(change.id(), "The linked recipe replacement is missing or conflicted", change, references(change.id()), SourceConflict.Kind.LINKED_CHANGE));
      }
    final var affected = new HashSet<>(changes.keySet());
    affected.addAll(accepted.keySet());
    changes.keySet().stream().toList().forEach(id -> effective.apply(id, null));
    changes.clear();
    conflicts.clear();
    conflicts.putAll(blocked);
    accepted.forEach((id, change) -> {
      changes.put(id, change);
      effective.apply(id, change);
    });
    final var baseline = new LinkedHashMap<>(accepted);
    blocked.forEach((id, conflict) -> baseline.put(id, conflict.savedChange()));
    persisted = new RecipeChangeSet(baseline);
    history.clear();
    affected.forEach(this::notifyChanged);
  }

  private SourceConflict sourceConflict(final RecipeChange change, final List<OriginalRecipeReference> current) {
    final var kind = incompatible.contains(change.id()) ? SourceConflict.Kind.RUNTIME_MISMATCH :
        change.type() == RecipeChangeType.CREATE ? SourceConflict.Kind.ID_COLLISION :
            current.isEmpty() ? SourceConflict.Kind.SOURCE_MISSING :
                change.originals().isEmpty() ? SourceConflict.Kind.LEGACY_SOURCE_REFERENCE :
                    current.size() > 1 ? SourceConflict.Kind.AMBIGUOUS_SOURCE : SourceConflict.Kind.SOURCE_CHANGED;
    final String reason = switch (kind) {
      case RUNTIME_MISMATCH ->
          "Runtime evidence disagrees with the saved original. Review the matching runtime snapshot.";
      case ID_COLLISION -> "A currently registered recipe uses the ID of this saved creation.";
      case SOURCE_MISSING -> "No current definition was found. Restore or reindex the original sources.";
      case LEGACY_SOURCE_REFERENCE ->
          "This saved change lacks verifiable original references. Review the current definitions before reapplying.";
      case AMBIGUOUS_SOURCE ->
          "Multiple original definitions differ from the verified saved source set. Review all candidates before reapplying.";
      default ->
          "The current source or its content differs from the saved original. Compare the sources before reapplying.";
    };
    return new SourceConflict(change.id(), reason, change, current, kind);
  }

  public synchronized RecipeChangeSet persistentSnapshot() {
    final var all = new LinkedHashMap<>(changes);
    conflicts.forEach((id, conflict) -> all.put(id, conflict.savedChange()));
    return new RecipeChangeSet(all);
  }
}
