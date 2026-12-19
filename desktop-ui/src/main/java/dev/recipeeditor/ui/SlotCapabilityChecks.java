package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.SlotKind;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.editor.ProjectDocument;
import dev.recipeeditor.recipeengine.editor.StoredSlotCapability;
import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.companionprotocol.RuntimeData;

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
  private boolean dirty;

  SlotCapabilityChecks() {
    this(List.of(), () -> {});
  }

  SlotCapabilityChecks(final List<StoredSlotCapability> loaded, final Runnable changed) {
    loaded.forEach(row -> saved.put(row.key(), row));
    this.changed = changed;
  }

  synchronized List<StoredSlotCapability> snapshot() { return List.copyOf(saved.values()); }
  synchronized void markSaved(final List<StoredSlotCapability> snapshot) { dirty = !snapshot.equals(snapshot()); }
  synchronized boolean dirty() { return dirty; }
  CompletableFuture<Set<Action>> available(final String modsHash, final dev.recipeeditor.recipeengine.RecipeDefinition recipe,
      final InferredRecipeSlots.Slot slot, final DiscoveryResult discovery,
      final BiFunction<String, String, CompletableFuture<String>> validate) {
    return available(modsHash, recipe, slot, discovery, validate, (action, diagnostic) -> {});
  }

  CompletableFuture<Set<Action>> available(final String modsHash, final dev.recipeeditor.recipeengine.RecipeDefinition recipe,
      final InferredRecipeSlots.Slot slot, final DiscoveryResult discovery,
      final BiFunction<String, String, CompletableFuture<String>> validate,
      final java.util.function.BiConsumer<Action, String> measured) {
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
      checks.put(probe.getKey(), check(key, id, probe.getValue(), (recipeId, candidate) ->
          validate.apply(recipeId, candidate).thenApply(diagnostic -> {
            measured.accept(probe.getKey(), diagnostic);
            return diagnostic;
          })));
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
    if (!dirty) {
      dirty = true;
      changed.run();
    }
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
    final boolean tag = slot.isTag();
    final var tags = discovery.recipes().tagIndex();
    final var probes = new EnumMap<Action, String>(Action.class);
    final var alternate = tag ? tags.definitions().stream().filter(entry -> entry.kind() == kind)
        .map(dev.recipeeditor.registry.TagDefinition::id)
        .filter(id -> !id.equals(original) && !tags.members(kind, id).isEmpty()).sorted().findFirst()
        : discovery.registry().entries(kind).stream().map(dev.recipeeditor.registry.RegistryEntry::id)
            .filter(id -> !id.equals(original) && !id.path().equals("air") && !id.path().equals("empty")).findFirst();
    alternate.ifPresent(id -> probes.put(Action.REPLACE, slot.replace(raw, id, slot.amount(), tag)));
    final int limit = quantityLimit(raw, slot, discovery);
    if (!slot.amountKey().isEmpty() && limit > 1 && slot.amount() <= limit) probes.put(Action.QUANTITY,
        slot.replace(raw, original, slot.amount() == 1 ? 2 : slot.amount() - 1, tag));
    if (!tag && slot.allowsTag()) tags.containing(kind, original).stream().sorted().findFirst()
        .ifPresent(id -> probes.put(Action.ITEM_TO_TAG, slot.replace(raw, id, slot.amount(), true)));
    return probes;
  }

  static int quantityLimit(final String raw, final InferredRecipeSlots.Slot slot, final DiscoveryResult discovery) {
    if (slot.kind() != SlotKind.ITEM || slot.isTag()
        || slot.role() == dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction.INPUT) return 1_000_000;
    com.google.gson.JsonElement owner = com.google.gson.JsonParser.parseString(raw);
    for (final var step : slot.valueAddress()) owner = step.get(owner);
    return stackLimit(slot.reference(), owner, discovery);
  }

  static int stackLimit(dev.recipeeditor.core.ResourceLocation id, com.google.gson.JsonElement owner, DiscoveryResult discovery) {
    final var evidence = discovery.registry().find(id).stream().filter(entry -> entry.kind() == ResourceKind.ITEM)
        .map(dev.recipeeditor.registry.RegistryEntry::metadata).filter(data -> data.containsKey(RuntimeData.REGISTRY_STACK_LIMIT)).findFirst();
    if (evidence.isEmpty()) return 1_000_000; // Older snapshots continue to use serializer checks.
    final var metadata = evidence.orElseThrow();
    try {
      final int baseline = Integer.parseInt(metadata.getOrDefault(RuntimeData.DEFAULT_STACK_LIMIT, "1"));
      if (!owner.isJsonObject() || !owner.getAsJsonObject().has("components")) return baseline;
      if (!(owner.getAsJsonObject().get("components") instanceof com.google.gson.JsonObject components)) return 1;
      if (components.isEmpty()) return baseline;
      if (!Boolean.parseBoolean(metadata.get(RuntimeData.COMPONENT_STACK_LIMIT))) return 1;
      if (components.has("!minecraft:max_stack_size") || components.has("!max_stack_size")) return 1;
      final var override = components.has("minecraft:max_stack_size") ? components.get("minecraft:max_stack_size") : components.get("max_stack_size");
      if (override == null) return baseline;
      final int limit = override.getAsBigDecimal().intValueExact();
      return limit >= 1 && limit <= 99 ? limit : 1;
    } catch (IllegalStateException | UnsupportedOperationException | IllegalArgumentException | ArithmeticException malformed) {
      return 1;
    }
  }

  private static String digest(final String input) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
