package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.editor.ProjectDocument;
import dev.recipeeditor.recipeengine.editor.StoredSlotCapability;
import dev.recipeeditor.registry.ResourceKind;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

final class SlotCapabilityChecks {
  enum Action { REPLACE, QUANTITY, ITEM_TO_TAG }

  private record Key(String serializer, String path, Action capability, String modsHash) {}
  // Different stacks can have different constraints at the same serializer path.
  private record Check(Key key, String witness) {}
  private final Map<Check, CompletableFuture<Boolean>> results = new LinkedHashMap<>();
  private final Map<StoredSlotCapability.Key, StoredSlotCapability> saved = new LinkedHashMap<>();
  private final Runnable changed;
  private List<StoredSlotCapability> persisted;

  SlotCapabilityChecks() {
    this(List.of(), () -> {});
  }

  SlotCapabilityChecks(final List<StoredSlotCapability> loaded, final Runnable changed) {
    loaded.forEach(row -> saved.put(row.key(), row));
    persisted = List.copyOf(loaded);
    this.changed = changed;
  }

  synchronized List<StoredSlotCapability> snapshot() { return List.copyOf(saved.values()); }
  synchronized void markSaved(final List<StoredSlotCapability> snapshot) { persisted = List.copyOf(snapshot); }
  synchronized boolean dirty() { return !persisted.equals(snapshot()); }

  CompletableFuture<Set<Action>> available(final String modsHash, final dev.recipeeditor.recipeengine.RecipeDefinition recipe,
      final InferredRecipeSlots.Slot slot, final DiscoveryResult discovery,
      final BiFunction<String, String, CompletableFuture<String>> validate) {
    final var checks = new EnumMap<Action, CompletableFuture<Boolean>>(Action.class);
    final var id = recipe.id().toString();
    for (final var probe : probes(recipe.rawJson(), slot, discovery).entrySet()) {
      final var key = new Check(new Key(recipe.type().displayId(), slot.pointer(), probe.getKey(), modsHash),
          digest(id + "\n" + compact(recipe.rawJson()) + "\n" + compact(probe.getValue())));
      if (validate == null) {
        final var savedResult = stored(key);
        if (savedResult == null) continue;
        if (!savedResult.accepted()) return CompletableFuture.completedFuture(Set.of());
        checks.put(probe.getKey(), CompletableFuture.completedFuture(true));
        continue;
      }
      checks.put(probe.getKey(), check(key, id, probe.getValue(), validate));
    }
    return CompletableFuture.allOf(checks.values().toArray(CompletableFuture[]::new)).thenApply(ignored -> {
      // A rejected probe contradicts the inferred editor for this particular slot.
      if (checks.values().stream().anyMatch(accepted -> !accepted.join())) return Set.of();
      return Set.copyOf(checks.keySet());
    });
  }

  private synchronized CompletableFuture<Boolean> check(final Check key, final String id, final String candidate,
      final BiFunction<String, String, CompletableFuture<String>> validate) {
    if (key.key().modsHash().isBlank()) return validate.apply(id, candidate).thenApply(String::isEmpty);
    final var retained = stored(key);
    if (retained != null) return CompletableFuture.completedFuture(retained.accepted());
    final var existing = results.get(key);
    if (existing != null) return existing;
    if (results.size() >= 4096) results.remove(results.keySet().iterator().next());
    final var check = validate.apply(id, candidate).thenApply(diagnostic -> {
      remember(key, diagnostic.isEmpty());
      return diagnostic.isEmpty();
    });
    results.put(key, check);
    check.whenComplete((ignored, failure) -> { if (failure != null) remove(key, check); });
    return check;
  }

  private static StoredSlotCapability.Key persistentKey(final Check check) {
    final var key = check.key();
    return key.modsHash().matches("[0-9a-f]{64}") ? new StoredSlotCapability.Key(key.serializer(), key.path(),
        StoredSlotCapability.Action.valueOf(key.capability().name()), key.modsHash(), check.witness()) : null;
  }

  private synchronized StoredSlotCapability stored(final Check check) {
    return saved.get(persistentKey(check));
  }

  private synchronized void remember(final Check check, final boolean accepted) {
    final var key = persistentKey(check);
    if (key == null) return;
    if (saved.size() >= ProjectDocument.MAX_SLOT_CAPABILITIES) saved.remove(saved.keySet().iterator().next());
    saved.put(key, new StoredSlotCapability(key.serializer(), key.path(), key.action(), key.fingerprint(), key.witness(), accepted));
    changed.run();
  }

  private static String compact(final String raw) {
    return com.google.gson.JsonParser.parseString(raw).toString();
  }

  private synchronized void remove(final Check key, final CompletableFuture<Boolean> check) {
    results.remove(key, check);
  }

  Map<Action, String> probes(final String raw, final InferredRecipeSlots.Slot slot, final DiscoveryResult discovery) {
    if (!slot.editable()) return Map.of();
    final var kind = ResourceKind.valueOf(slot.kind().name());
    final var original = slot.reference();
    final boolean tag = slot.referenceKey().equals("tag");
    final var tags = discovery.recipes().tagIndex();
    final var probes = new EnumMap<Action, String>(Action.class);
    final var alternate = tag ? tags.definitions().stream().filter(entry -> entry.kind() == kind)
        .map(dev.recipeeditor.registry.TagDefinition::id)
        .filter(id -> !id.equals(original) && !tags.members(kind, id).isEmpty()).sorted().findFirst()
        : discovery.registry().entries(kind).stream().map(dev.recipeeditor.registry.RegistryEntry::id)
            .filter(id -> !id.equals(original) && !id.path().equals("air") && !id.path().equals("empty")).findFirst();
    alternate.ifPresent(id -> probes.put(Action.REPLACE, slot.replace(raw, id, slot.amount(), tag)));
    if (!slot.amountKey().isEmpty()) probes.put(Action.QUANTITY,
        slot.replace(raw, original, slot.amount() == 1 ? 2 : slot.amount() - 1, tag));
    if (!tag && slot.allowsTag()) tags.containing(kind, original).stream().sorted().findFirst()
        .ifPresent(id -> probes.put(Action.ITEM_TO_TAG, slot.replace(raw, id, slot.amount(), true)));
    return probes;
  }

  private static String digest(final String input) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
