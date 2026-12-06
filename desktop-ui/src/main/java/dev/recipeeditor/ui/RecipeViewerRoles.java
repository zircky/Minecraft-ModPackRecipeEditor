package dev.recipeeditor.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;

import java.util.*;
import java.util.function.Function;

/** Scope is one runtime snapshot. Matching never uses the inferred role itself. */
final class RecipeViewerRoles {
  static final int MIN_RECIPES = 10;
  static final RecipeViewerRoles EMPTY = new RecipeViewerRoles(Map.of());

  private record Path(String serializer, String pointer, String kind) {}
  private record Content(String kind, Set<RecipeViewSlots.Variant> variants) {}
  private record Decision(Set<Direction> roles, Set<String> witnessed, boolean confirmed) {}
  private record Tag(RuntimeData.Kind kind, String id) {}
  private final Map<Path, Decision> decisions;

  private RecipeViewerRoles(final Map<Path, Decision> decisions) {
    this.decisions = Map.copyOf(decisions);
  }

  static RecipeViewerRoles from(final RuntimeData.Snapshot snapshot) {
    return from(snapshot, new InferredRecipeSlots());
  }

  static RecipeViewerRoles from(final RuntimeData.Snapshot snapshot, final InferredRecipeSlots inferred) {
    final var tags = new HashMap<Tag, Set<String>>();
    snapshot.tags().forEach(tag -> tags.put(new Tag(tag.kind(), tag.id()), Set.copyOf(tag.entries())));
    final var votes = new HashMap<Path, Votes>();
    for (final var recipe : snapshot.recipes()) {
      dev.recipeeditor.core.io.SafeFiles.checkCancelled();
      final var properties = recipe.properties();
      if (properties.get(RecipeViewSlots.CAPABILITY) instanceof JsonArray views
          && properties.get("codecPayload") instanceof JsonObject payload
          && new com.google.gson.JsonPrimitive(recipe.serializer()).equals(payload.get("type"))
          && !properties.has("runtimeVariants")) {
        collect(votes, recipe, inferred.find(payload), views, tags);
      }
    }
    final var decisions = new HashMap<Path, Decision>();
    votes.forEach((path, value) -> decisions.put(path, value.decide()));
    return decisions.isEmpty() ? EMPTY : new RecipeViewerRoles(decisions);
  }

  private static void collect(final Map<Path, Votes> votes, final RuntimeData.Recipe recipe,
      final List<InferredRecipeSlots.Slot> slots, final JsonArray views, final Map<Tag, Set<String>> tags) {
    final var jsonSlots = new HashMap<Content, List<InferredRecipeSlots.Slot>>();
    for (final var slot : slots) {
      final var content = content(slot, tags);
      if (content != null) jsonSlots.computeIfAbsent(content, ignored -> new ArrayList<>()).add(slot);
    }
    for (final var data : views) {
      final RecipeViewSlots row;
      try {
        row = ProtocolCodec.GSON.fromJson(data, RecipeViewSlots.class);
      } catch (RuntimeException invalid) {
        continue; // An optional view must never prevent opening a snapshot.
      }
      if (row == null || !row.recipeId().equals(recipe.id())) continue;
      final var viewerSlots = new HashMap<Content, List<Direction>>();
      for (final var slot : row.slots()) {
        final var role = switch (slot.role()) {
          case INPUT -> Direction.INPUT;
          case OUTPUT -> Direction.OUTPUT;
          case CATALYST -> Direction.AUXILIARY;
          case RENDER_ONLY -> null;
        };
        if (role != null) viewerSlots.computeIfAbsent(new Content(slot.kind().name(), Set.copyOf(slot.variants())),
            ignored -> new ArrayList<>()).add(role);
      }
      jsonSlots.forEach((content, matches) -> {
        final var roles = viewerSlots.getOrDefault(content, List.of());
        if (matches.size() != 1 || roles.isEmpty() || roles.size() > 1 && new HashSet<>(roles).size() == 1) return;
        final var slot = matches.getFirst();
        final var witness = votes.computeIfAbsent(key(recipe.serializer(), slot), ignored -> new Votes());
        roles.forEach(role -> witness.add(row.source(), role, recipe.id()));
      });
    }
  }

  private static Path key(final String serializer, final InferredRecipeSlots.Slot slot) {
    return new Path(serializer, slot.pointer(), slot.kind().name());
  }

  private static Content content(final InferredRecipeSlots.Slot slot, final Map<Tag, Set<String>> tags) {
    if (slot.kind().name().equals("BLOCK") || slot.referenceKey().isEmpty()
        || !(slot.display() instanceof JsonObject display) || display.has("components") || display.has("nbt")
        || display.has("nbtSnbt") || display.has("count") && slot.amountKey().isEmpty()
        || display.has("amount") && slot.amountKey().isEmpty()) return null;
    final String id = slot.reference().toString();
    final var variants = slot.referenceKey().equals("tag")
        ? tags.getOrDefault(new Tag(RuntimeData.Kind.valueOf(slot.kind().name()), id), Set.of())
        : Set.of(id);
    if (variants.isEmpty() || variants.size() > RecipeViewSlots.MAX_VARIANTS) return null;
    return new Content(slot.kind().name(), variants.stream().map(value -> new RecipeViewSlots.Variant(value, slot.amount(), false))
        .collect(java.util.stream.Collectors.toUnmodifiableSet()));
  }

  Function<InferredRecipeSlots.Slot, InferredRecipeSlots.Slot> forRecipe(final String serializer, final String id) {
    return slot -> apply(serializer, id, slot);
  }

  private InferredRecipeSlots.Slot apply(final String serializer, final String id, final InferredRecipeSlots.Slot slot) {
    final var decision = decisions.get(key(serializer, slot));
    if (decision == null) return slot;
    if (decision.roles().size() > 1)
      return slot.withViewerRole(slot.role(), false, "Recipe viewer roles conflict: " + decision.roles());
    final var observed = decision.roles().iterator().next();
    if (slot.confidence() == InferredRecipeSlots.Confidence.HIGH && observed != slot.role())
      return slot.withViewerRole(slot.role(), false, "Recipe viewer role " + observed + " contradicts serializer contract: " + slot.role());
    if (!decision.confirmed() || !decision.witnessed().contains(id) || slot.confidence() == InferredRecipeSlots.Confidence.HIGH)
      return slot;
    return slot.withViewerRole(observed, true, "");
  }

  private static final class Votes {
    private final Set<Direction> roles = EnumSet.noneOf(Direction.class);
    private final Map<RecipeViewSlots.Source, Set<String>> recipes = new EnumMap<>(RecipeViewSlots.Source.class);

    void add(final RecipeViewSlots.Source source, final Direction role, final String id) {
      roles.add(role);
      recipes.computeIfAbsent(source, ignored -> new HashSet<>()).add(id);
    }

    Decision decide() {
      final var seen = new HashSet<String>();
      boolean confirmed = false;
      for (final var ids : recipes.values()) {
        if (ids.size() >= MIN_RECIPES || ids.stream().anyMatch(seen::contains)) confirmed = true;
        seen.addAll(ids);
      }
      return new Decision(Set.copyOf(roles), Set.copyOf(seen), confirmed && roles.size() == 1);
    }
  }
}
