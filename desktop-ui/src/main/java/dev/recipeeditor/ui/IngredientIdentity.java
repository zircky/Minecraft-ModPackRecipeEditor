package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.registry.ResourceKind;

import java.util.List;

/** Dialog-local identity. A tag is selected from evidence, never inferred from an item ID. */
final class IngredientIdentity {
  private final DiscoveryResult discovery;
  private final ResourceKind kind;
  private final boolean allowTag;
  private ResourceLocation item, tag;
  private boolean tagMode, global;
  private List<ResourceLocation> matching = List.of();

  IngredientIdentity(final DiscoveryResult discovery, final ResourceKind kind, final boolean allowTag) {
    this.discovery = discovery;
    this.kind = kind;
    this.allowTag = allowTag;
  }

  void load(final RecipeSlotContent value) {
    item = null;
    tag = null;
    global = allowTag && value.kind() == RecipeSlotContent.Kind.TAG;
    tagMode = global;
    matching = List.of();
    if (global) {
      final var members = discovery.recipes().tagIndex().members(kind, value.id()).stream()
          .filter(this::registered).limit(2).toList();
      if (members.size() == 1) selectItem(members.getFirst());
      tag = value.id();
    } else if (value.id() != null && value.kind() != RecipeSlotContent.Kind.TAG) selectItem(value.id());
  }

  void selectItem(final ResourceLocation selected) {
    item = selected;
    global = false;
    matching = allowTag ? discovery.recipes().tagIndex().containing(kind, item).stream()
        .filter(this::validTag).sorted().toList() : List.of();
    if (tag == null || !matching.contains(tag)) tag = matching.size() == 1 ? matching.getFirst() : null;
    if (matching.isEmpty()) tagMode = false;
  }

  void global(final boolean value) {
    global = allowTag && value;
    if (global) {
      tagMode = true;
      tag = null;
    } else {
      tagMode = false;
      tag = matching.size() == 1 ? matching.getFirst() : null;
    }
  }

  void tagMode(final boolean value) {
    tagMode = value && canSelectTag();
    if (!tagMode && global) global(false);
  }

  void selectTag(final ResourceLocation selected) {
    if (selected != null && (global || matching.contains(selected))) tag = selected;
  }

  boolean global() { return global; }
  boolean tagMode() { return tagMode; }
  boolean canSelectTag() { return allowTag && (global || !matching.isEmpty()); }
  ResourceLocation item() { return item; }
  ResourceLocation tag() { return tag; }
  ResourceLocation location() { return tagMode ? tag : item; }
  List<ResourceLocation> matching() { return matching; }

  boolean validTag(final ResourceLocation id) {
    return id != null && discovery.recipes().tagIndex().members(kind, id).stream()
        .anyMatch(this::registered);
  }

  boolean registered(final ResourceLocation id) {
    return id != null && !(id.namespace().equals("minecraft") &&
        (id.path().equals("air") || id.path().equals("cave_air") || id.path().equals("void_air")))
        && discovery.registry().find(id).stream().anyMatch(entry -> entry.kind() == kind);
  }

  String issue() {
    if (!tagMode) return registered(item) ? "" : "Select a registered " + (kind == ResourceKind.FLUID ? "fluid" : "item") + ".";
    if (tag == null) return "Select a tag from the list.";
    if (!discovery.recipes().tagIndex().hasTag(kind, tag)) return "Tag is absent from the current project's index.";
    if (!validTag(tag)) return "Tag has no registered members in this project.";
    if (!global && !matching.contains(tag)) return "The selected resource does not belong to this tag.";
    return "";
  }
}
