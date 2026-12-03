package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.registry.RegistryEntry;
import dev.recipeeditor.registry.ResourceKind;

import java.util.*;

final class RecipeIngredientPreviewResolver {
  record Candidate(RegistryEntry entry, String nbt, String components) {}
  record Selection(List<Candidate> candidates, boolean resolved) {}

  Selection resolve(final RecipeSlotContent content, final DiscoveryResult discovery, final ResourceKind tagKind) {
    return switch (content.kind()) {
      case ITEM, BLOCK, FLUID, TAG -> direct(content, discovery, tagKind);
      case ALTERNATIVES -> alternatives(content, discovery, tagKind);
      case DIFFERENCE -> difference(content, discovery, tagKind);
      case INTERSECTION -> intersection(content, discovery, tagKind);
      default -> new Selection(List.of(), false);
    };
  }

  private Selection direct(final RecipeSlotContent content, final DiscoveryResult discovery, final ResourceKind tagKind) {
    if (content.id() == null) return new Selection(List.of(), false);
    final var kind = switch (content.kind()) {
      case TAG -> tagKind;
      case BLOCK -> ResourceKind.BLOCK;
      case FLUID -> ResourceKind.FLUID;
      default -> ResourceKind.ITEM;
    };
    final var index = discovery.recipes().tagIndex();
    final boolean tag = content.kind() == RecipeSlotContent.Kind.TAG;
    final Set<ResourceLocation> ids = tag ? index.members(kind, content.id()) : Set.of(content.id());
    final var candidates = ids.stream()
        .sorted(Comparator.comparing((ResourceLocation id) -> !id.namespace().equals("minecraft")).thenComparing(id -> id))
        .map(id -> discovery.registry().find(id).stream().filter(entry -> entry.kind() == kind).findFirst())
        .flatMap(Optional::stream).map(entry -> new Candidate(entry, content.nbt(), content.components())).toList();
    return new Selection(candidates, tag ? index.hasTag(kind, content.id()) : !candidates.isEmpty());
  }

  private Selection alternatives(final RecipeSlotContent content, final DiscoveryResult discovery, final ResourceKind tagKind) {
    final var choices = content.alternatives().stream().map(value -> resolve(value, discovery, tagKind)).toList();
    return new Selection(choices.stream().flatMap(value -> value.candidates().stream()).distinct().toList(),
        choices.stream().allMatch(Selection::resolved));
  }

  private Selection difference(final RecipeSlotContent content, final DiscoveryResult discovery, final ResourceKind tagKind) {
    if (content.alternatives().size() != 2) return new Selection(List.of(), false);
    final var base = resolve(content.alternatives().getFirst(), discovery, tagKind);
    final var subtracted = resolve(content.alternatives().getLast(), discovery, tagKind);
    if (!base.resolved() || !subtracted.resolved()
        || base.candidates().stream().anyMatch(this::hasVariant)
        || subtracted.candidates().stream().anyMatch(this::hasVariant))
      return new Selection(List.of(), false);
    final var excluded = new HashSet<>(subtracted.candidates());
    return new Selection(base.candidates().stream().filter(candidate -> !excluded.contains(candidate)).toList(), true);
  }

  private boolean hasVariant(final Candidate candidate) {
    return !candidate.nbt().isEmpty() || !candidate.components().isEmpty();
  }

  private Selection intersection(final RecipeSlotContent content, final DiscoveryResult discovery, final ResourceKind tagKind) {
    if (content.alternatives().size() < 2) return new Selection(List.of(), false);
    final var children = content.alternatives().stream().map(child -> resolve(child, discovery, tagKind)).toList();
    if (children.stream().anyMatch(child -> !child.resolved() || child.candidates().stream().anyMatch(this::hasVariant)))
      return new Selection(List.of(), false);
    final var shared = new LinkedHashSet<>(children.getFirst().candidates());
    for (final var child : children.subList(1, children.size())) shared.retainAll(new HashSet<>(child.candidates()));
    return new Selection(List.copyOf(shared), true);
  }
}
