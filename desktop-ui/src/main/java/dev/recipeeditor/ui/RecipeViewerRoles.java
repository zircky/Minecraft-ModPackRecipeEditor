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
  static final RecipeViewerRoles EMPTY = new RecipeViewerRoles(Map.of(), Map.of());

  private record Path(String serializer, String pointer, String kind) {}
  private record Content(String kind, Set<RecipeViewSlots.Variant> variants) {}
  private record Witness(Set<Direction> roles, Set<Direction> sharedRoles, String problem, String observedValue,
                         boolean viewerConflict) {
    Witness(final Set<Direction> roles, final Set<Direction> sharedRoles, final String problem, final String observedValue) {
      this(roles, sharedRoles, problem, observedValue, false);
    }
  }
  private record Tag(RuntimeData.Kind kind, String id) {}
  private final Map<String, Map<Path, Witness>> recipes;
  private final Map<Path, Direction> templates;

  private RecipeViewerRoles(final Map<String, Map<Path, Witness>> recipes, final Map<Path, Direction> templates) {
    this.recipes = Map.copyOf(recipes);
    this.templates = Map.copyOf(templates);
  }

  static RecipeViewerRoles from(final RuntimeData.Snapshot snapshot) {
    return from(snapshot, new InferredRecipeSlots());
  }

  static RecipeViewerRoles from(final RuntimeData.Snapshot snapshot, final InferredRecipeSlots inferred) {
    final var tags = new HashMap<Tag, Set<String>>();
    snapshot.tags().forEach(tag -> tags.put(new Tag(tag.kind(), tag.id()), Set.copyOf(tag.entries())));
    final var recipes = new HashMap<String, Map<Path, Witness>>();
    final var votes = new HashMap<Path, Votes>();
    for (final var recipe : snapshot.recipes()) {
      dev.recipeeditor.core.io.SafeFiles.checkCancelled();
      if (recipe.hasProperty(RecipeViewSlots.CAPABILITY)
          && recipe.property("codecPayload") instanceof JsonObject payload
          && new com.google.gson.JsonPrimitive(recipe.serializer()).equals(payload.get("type"))
          && !recipe.hasProperty("runtimeVariants")) {
        final var slots = inferred.find(payload);
        if (slots.isEmpty() || recipe.viewerRowsJson() == null) continue;
        final var witnesses = collect(recipe, payload, slots, tags);
        recipes.put(recipe.id(), witnesses);
        witnesses.forEach((path, witness) -> {
          if (witness.problem().isEmpty() || witness.roles().size() > 1)
            votes.computeIfAbsent(path, ignored -> new Votes()).add(witness.roles());
        });
      }
    }
    final var templates = new HashMap<Path, Direction>();
    votes.forEach((path, value) -> {
      if (value.roles.size() == 1 && value.examples >= MIN_RECIPES)
        templates.put(path, value.roles.iterator().next());
    });
    return recipes.isEmpty() ? EMPTY : new RecipeViewerRoles(recipes, templates);
  }

  private static Map<Path, Witness> collect(final RuntimeData.Recipe recipe, final JsonObject payload,
      final List<InferredRecipeSlots.Slot> slots, final Map<Tag, Set<String>> tags) {
    final var witnesses = new HashMap<Path, Witness>();
    final var jsonSlots = new HashMap<Content, List<InferredRecipeSlots.Slot>>();
    for (final var slot : slots) {
      final var content = content(slot, payload, tags);
      if (content != null) {
        jsonSlots.computeIfAbsent(content, ignored -> new ArrayList<>()).add(slot);
      } else {
        witnesses.put(key(recipe.serializer(), slot), new Witness(Set.of(), Set.of(), unsupported(slot), slot.display().toString()));
      }
    }
    if (jsonSlots.isEmpty()) return Map.copyOf(witnesses);
    final RecipeViewSlots[] views;
    try {
      views = ProtocolCodec.GSON.fromJson(recipe.viewerRowsJson(), RecipeViewSlots[].class);
    } catch (RuntimeException malformed) {
      // Older snapshots could contain a malformed observation beside valid rows.
      return collectRows(recipe, witnesses, jsonSlots, legacyRows(recipe));
    }
    return collectRows(recipe, witnesses, jsonSlots, Arrays.asList(views));
  }

  private static List<RecipeViewSlots> legacyRows(final RuntimeData.Recipe recipe) {
    final var rows = new ArrayList<RecipeViewSlots>();
    if (recipe.property(RecipeViewSlots.CAPABILITY) instanceof JsonArray views) {
      for (final var element : views) {
        try {
          rows.add(ProtocolCodec.GSON.fromJson(element, RecipeViewSlots.class));
        } catch (RuntimeException malformed) {
          // Optional viewer rows do not block opening the recipe catalog.
        }
      }
    }
    return rows;
  }

  private static Map<Path, Witness> collectRows(final RuntimeData.Recipe recipe, final Map<Path, Witness> witnesses,
      final Map<Content, List<InferredRecipeSlots.Slot>> jsonSlots, final List<RecipeViewSlots> views) {
    if (views.stream().filter(Objects::nonNull).filter(view -> recipe.id().equals(view.recipeId()))
        .anyMatch(view -> view.slots().stream().anyMatch(slot -> slot.role() != RecipeViewSlots.Role.RENDER_ONLY
            && slot.hasTruncatedVariants()))) {
      jsonSlots.values().forEach(slots -> slots.forEach(slot -> witnesses.put(key(recipe.serializer(), slot),
          new Witness(Set.of(), Set.of(), "Recipe viewer truncated its ingredient alternatives", slot.display().toString()))));
      return Map.copyOf(witnesses);
    }
    final var matched = new HashMap<Content, EnumSet<Direction>>();
    final var sourceRoles = new HashMap<Content, EnumMap<RecipeViewSlots.Source, EnumSet<Direction>>>();
    final var quantitiesDiffer = new HashSet<Content>();
    final var expectedResources = new HashMap<Content, List<Content>>();
    jsonSlots.keySet().forEach(content -> expectedResources.computeIfAbsent(withoutAmount(content), ignored -> new ArrayList<>()).add(content));
    final var ambiguousMultiplicity = new HashSet<Content>();
    for (final var row : views) {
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
      viewerSlots.keySet().forEach(content -> {
        final var comparable = expectedResources.get(withoutAmount(content));
        if (comparable != null) quantitiesDiffer.addAll(comparable);
      });
      jsonSlots.forEach((content, matches) -> {
        final var roles = viewerSlots.getOrDefault(content, List.of());
        if (roles.isEmpty()) return;
        final var directions = EnumSet.copyOf(roles);
        if (directions.size() > 1 || matches.size() <= roles.size()) {
          matched.computeIfAbsent(content, ignored -> EnumSet.noneOf(Direction.class)).addAll(directions);
          sourceRoles.computeIfAbsent(content, ignored -> new EnumMap<>(RecipeViewSlots.Source.class))
              .computeIfAbsent(row.source(), ignored -> EnumSet.noneOf(Direction.class)).addAll(directions);
        } else ambiguousMultiplicity.add(content);
      });
    }
    jsonSlots.forEach((content, matches) -> {
      final Set<Direction> roles = matched.getOrDefault(content, EnumSet.noneOf(Direction.class));
      final String reason;
      final var perSource = sourceRoles.getOrDefault(content, new EnumMap<>(RecipeViewSlots.Source.class));
      final var emi = perSource.getOrDefault(RecipeViewSlots.Source.emi, EnumSet.noneOf(Direction.class));
      final var jei = perSource.getOrDefault(RecipeViewSlots.Source.jei, EnumSet.noneOf(Direction.class));
      final boolean viewerConflict = !emi.isEmpty() && !jei.isEmpty() && java.util.Collections.disjoint(emi, jei);
      if (viewerConflict)
        reason = "EMI and JEI disagree on the slot role: " + perSource;
      else if (roles.size() > 1) reason = "Resource occurs in several recipe viewer roles: " + sourceRoles.get(content);
      else if (roles.size() == 1 && !ambiguousMultiplicity.contains(content)) reason = "";
      else if (ambiguousMultiplicity.contains(content)) reason = "Repeated value cannot be assigned to every JSON path";
      else if (quantitiesDiffer.contains(content)) reason = "Recipe viewer quantity differs";
      else reason = "Recipe viewer did not expose the same resource or complete alternatives";
      final var shared = EnumSet.noneOf(Direction.class);
      if (!ambiguousMultiplicity.contains(content)) {
        shared.addAll(roles);
        sourceRoles.getOrDefault(content, new EnumMap<>(RecipeViewSlots.Source.class)).values().forEach(shared::retainAll);
        shared.removeIf(role -> matches.stream().filter(slot -> slot.hasExplicitFieldRole() && slot.role() == role).count() != 1);
      }
      for (final var slot : matches)
        witnesses.put(key(recipe.serializer(), slot),
            new Witness(Set.copyOf(roles), Set.copyOf(shared), reason, slot.display().toString(), viewerConflict));
    });
    return Map.copyOf(witnesses);
  }

  private static Content withoutAmount(final Content content) {
    return new Content(content.kind(), content.variants().stream()
        .map(variant -> new RecipeViewSlots.Variant(variant.id(), 1, variant.components()))
        .collect(java.util.stream.Collectors.toUnmodifiableSet()));
  }

  private static Path key(final String serializer, final InferredRecipeSlots.Slot slot) {
    return new Path(serializer, slot.pointer(), slot.kind().name());
  }

  private static String unsupported(final InferredRecipeSlots.Slot slot) {
    if (slot.kind().name().equals("BLOCK")) return "Block registry identity is unavailable in the recipe viewer";
    if (slot.display() instanceof JsonArray) return "Full alternatives could not be verified";
    if (InferredRecipeSlots.isComposite(slot.display())) return "Compound ingredient has no exact viewer representation";
    if (slot.referenceKey().isEmpty()) return "Selector has no comparable resource reference";
    final var display = slot.display().getAsJsonObject();
    if (display.has("components") || display.has("nbt") || display.has("nbtSnbt"))
      return "Stack components or NBT cannot be compared";
    if (slot.amountKey().isEmpty() && (display.has("count") || display.has("amount")))
      return "Quantity lies outside the comparable range";
    return "Tag membership is unavailable or exceeds the viewer variant limit";
  }

  private static Content content(final InferredRecipeSlots.Slot slot, final JsonObject payload,
                                 final Map<Tag, Set<String>> tags) {
    if (slot.kind().name().equals("BLOCK")) return null;
    if (slot.display() instanceof JsonArray alternatives) {
      final var variants = new HashSet<RecipeViewSlots.Variant>();
      for (final var alternative : alternatives) {
        if (!(alternative instanceof JsonObject object)) return null;
        final var members = variants(slot.kind().name(), object, tags, 0, 0);
        if (members.isEmpty()) return null;
        variants.addAll(members);
        if (variants.size() > RecipeViewSlots.MAX_VARIANTS) return null;
      }
      return variants.isEmpty() ? null : new Content(slot.kind().name(), Set.copyOf(variants));
    }
    if (InferredRecipeSlots.isComposite(slot.display())) {
      final var amount = wrappedAmount(slot, payload);
      if (amount < 0) return null;
      final var members = variants(slot.kind().name(), slot.display().getAsJsonObject(), tags, amount, 0);
      return members.isEmpty() || members.size() > RecipeViewSlots.MAX_VARIANTS ? null : new Content(slot.kind().name(), members);
    }
    if (slot.referenceKey().isEmpty()
        || !(slot.display() instanceof JsonObject display) || display.has("components") || display.has("nbt")
        || display.has("nbtSnbt") || display.has("count") && slot.amountKey().isEmpty()
        || display.has("amount") && slot.amountKey().isEmpty()) return null;
    final String id = slot.reference().toString();
    final var variants = slot.isTag()
        ? tags.getOrDefault(new Tag(RuntimeData.Kind.valueOf(slot.kind().name()), id), Set.of())
        : Set.of(id);
    if (variants.isEmpty() || variants.size() > RecipeViewSlots.MAX_VARIANTS) return null;
    return new Content(slot.kind().name(), variants.stream().map(value -> new RecipeViewSlots.Variant(value, slot.amount(), false))
        .collect(java.util.stream.Collectors.toUnmodifiableSet()));
  }

  private static long wrappedAmount(final InferredRecipeSlots.Slot slot, final JsonObject payload) {
    com.google.gson.JsonElement node = payload;
    for (final var step : slot.address()) node = step.get(node);
    if (!(node instanceof JsonObject outer) || !(outer.get("content") instanceof JsonObject body)
        || !body.has("ingredient")) return 0;
    final var quantity = body.get(slot.kind().name().equals("FLUID") ? "amount" : "count");
    return quantity == null ? 0 : exactAmount(quantity);
  }

  private static long exactAmount(final com.google.gson.JsonElement value) {
    if (!(value instanceof com.google.gson.JsonPrimitive number) || !number.isNumber()) return -1;
    try {
      final long amount = number.getAsBigDecimal().longValueExact();
      return amount > 0 ? amount : -1;
    } catch (ArithmeticException unsupported) {
      return -1;
    }
  }

  private static Set<RecipeViewSlots.Variant> variants(final String kind, final JsonObject object,
      final Map<Tag, Set<String>> tags, final long forcedAmount, final int depth) {
    if (depth > 5) return Set.of();
    if (object.get("type") instanceof com.google.gson.JsonPrimitive type) {
      final String codec = type.getAsString();
      if (Set.of("neoforge:intersection", "neoforge:compound", "neoforge:difference").contains(codec)) {
        if (!kind.equals("ITEM")) return Set.of();
        final var children = new ArrayList<com.google.gson.JsonElement>();
        if (codec.equals("neoforge:difference") && object.keySet().equals(Set.of("type", "base", "subtracted"))) {
          children.add(object.get("base"));
          children.add(object.get("subtracted"));
        } else if (!codec.equals("neoforge:difference") && object.keySet().equals(Set.of("type", "children"))
            && object.get("children") instanceof JsonArray values && values.size() <= 64) {
          values.forEach(children::add);
        }
        if (children.isEmpty()) return Set.of();
        final var members = new HashSet<RecipeViewSlots.Variant>();
        boolean first = true;
        for (final var child : children) {
          if (!(child instanceof JsonObject selector)) return Set.of();
          final var part = variants(kind, selector, tags, forcedAmount, depth + 1);
          if (part.isEmpty()) return Set.of();
          if (first || codec.equals("neoforge:compound")) members.addAll(part);
          else if (codec.equals("neoforge:intersection")) members.retainAll(part);
          else members.removeAll(part);
          if (members.size() > 4096) return Set.of();
          first = false;
        }
        return Set.copyOf(members);
      }
    }
    final boolean fluid = kind.equals("FLUID");
    final String key = fluid ? "fluid" : "item";
    if (!Set.of(key, "tag", fluid ? "amount" : "count", "type").containsAll(object.keySet())
        || object.has(key) == object.has("tag")) return Set.of();
    if (object.has("type") && !(fluid && object.get("type") instanceof com.google.gson.JsonPrimitive type
        && Set.of("neoforge:single", "neoforge:tag").contains(type.getAsString()))) return Set.of();
    final String id = dev.recipeeditor.core.ResourceLocation.parse(object.get(object.has("tag") ? "tag" : key).getAsString()).toString();
    final String amountKey = fluid ? "amount" : "count";
    final long amount = object.has(amountKey) ? exactAmount(object.get(amountKey)) : forcedAmount == 0 ? 1 : forcedAmount;
    if (amount < 0 || forcedAmount > 0 && amount != forcedAmount) return Set.of();
    final var ids = object.has("tag") ? tags.getOrDefault(new Tag(RuntimeData.Kind.valueOf(kind), id), Set.of()) : Set.of(id);
    if (ids.size() > 4096) return Set.of();
    return ids.stream().map(value -> new RecipeViewSlots.Variant(value, amount, false))
        .collect(java.util.stream.Collectors.toUnmodifiableSet());
  }

  Function<InferredRecipeSlots.Slot, InferredRecipeSlots.Slot> forRecipe(final String serializer, final String id,
                                                                        final boolean creating) {
    if (creating) return slot -> {
      final var template = templates.get(key(serializer, slot));
      if (template == null || slot.confidence() == InferredRecipeSlots.Confidence.HIGH
          || slot.hasExplicitFieldRole() && template != slot.role()) return slot;
      return slot.withViewerRole(template, true, "");
    };
    final var byPath = recipes.getOrDefault(id, Map.of());
    return slot -> apply(byPath.get(key(serializer, slot)), slot);
  }

  Set<Direction> observedRoles(final String serializer, final String recipeId, final InferredRecipeSlots.Slot slot) {
    final var witness = recipes.getOrDefault(recipeId, Map.of()).get(key(serializer, slot));
    return witness == null || !witness.observedValue().equals(slot.display().toString()) ? Set.of() : witness.roles();
  }

  private InferredRecipeSlots.Slot apply(final Witness witness, final InferredRecipeSlots.Slot slot) {
    if (!slot.diagnostic().isEmpty() && slot.referenceKey().isEmpty()) return slot;
    if (witness == null) return slot.confidence() == InferredRecipeSlots.Confidence.LOW && this != EMPTY
        ? slot.withViewerRole(slot.role(), false, "No recipe viewer evidence for this path") : slot;
    if (!witness.observedValue().equals(slot.display().toString()))
      return slot.confidence() == InferredRecipeSlots.Confidence.HIGH ? slot
          : slot.withViewerRole(slot.role(), false, "Recipe viewer did not observe the current slot value");
    if (witness.viewerConflict()) return slot.withRoleConflict(witness.problem());
    if (witness.roles().size() > 1) {
      final boolean corroborated = slot.hasExplicitFieldRole() && witness.sharedRoles().contains(slot.role());
      return slot.withViewerRole(slot.role(), corroborated, corroborated ? "" : witness.problem());
    }
    if (!witness.problem().isEmpty()) return slot.confidence() == InferredRecipeSlots.Confidence.HIGH
        ? slot : slot.withViewerRole(slot.role(), false, witness.problem());
    final var observed = witness.roles().iterator().next();
    if (observed != slot.role()) {
      if (slot.confidence() == InferredRecipeSlots.Confidence.HIGH)
        return slot.withRoleConflict("Recipe viewer role " + observed + " contradicts serializer contract: " + slot.role());
      if (slot.hasExplicitFieldRole())
        return slot.withRoleConflict("Recipe viewer role " + observed + " conflicts with the field role: " + slot.role());
    }
    return slot.confidence() == InferredRecipeSlots.Confidence.HIGH ? slot : slot.withViewerRole(observed, true, "");
  }

  private static final class Votes {
    private final Set<Direction> roles = EnumSet.noneOf(Direction.class);
    private int examples;

    void add(final Set<Direction> votes) {
      roles.addAll(votes);
      if (votes.size() == 1) examples++;
    }
  }
}
