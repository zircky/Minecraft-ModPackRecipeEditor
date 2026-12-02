package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;

import java.util.*;

final class ScriptUpsert {
  private final Set<String> knownGregTechTypes;

  ScriptUpsert() {
    this(Set.of());
  }

  ScriptUpsert(final Set<String> knownGregTechTypes) {
    this.knownGregTechTypes = Set.copyOf(knownGregTechTypes);
  }
  record Result(String text, Map<ResourceLocation, String> actions, int recognized) {
  }

  private record Edit(ScriptRecipeIndex.Span range, String text) {
  }

  Result apply(final String original, final String generated, final List<PlannedRecipe> rows,
               final boolean appendOnly, final Set<String> managedIds) {
    final var current = new ScriptRecipeIndex(original, knownGregTechTypes);
    final var incoming = new ScriptRecipeIndex(generated, knownGregTechTypes);
    final var definitions = index(current);
    validate(incoming);
    if (!current.problems.isEmpty())
      throw new IllegalArgumentException(String.join("; ", current.problems.stream().distinct().limit(4).toList()));
    if (current.callbacks.stream().anyMatch(ScriptRecipeIndex.Callback::legacy))
      throw new IllegalArgumentException("This KubeJS version uses ServerEvents.recipes; convert the legacy onEvent callback first");
    final var edits = new ArrayList<Edit>();
    final var append = new StringBuilder();
    final var actions = new TreeMap<ResourceLocation, String>();
    final String newline = original.contains("\r\n") ? "\r\n" : "\n";
    for (final var row : rows) {
      final var id = row.change().id();
      final var old = definitions.getOrDefault(id, List.of());
      final var fresh = incoming.operations.stream().filter(operation -> operation.id().equals(id)).toList();
      if (fresh.isEmpty()) throw new IllegalArgumentException("Cannot index generated definition for " + id);
      if (old.isEmpty()) {
        if (current.callbacks.size() > 1)
          throw new IllegalArgumentException("Multiple recipe callbacks; choose a script with one insertion point");
        final String parameter = current.callbacks.isEmpty() ? "event" : current.callbacks.getFirst().parameter();
        final String indent = indentation(generated, fresh.getFirst().span().start());
        for (final var operation : fresh)
          append.append(indent).append(fragment(generated, operation, parameter, indent, newline)).append(newline);
        actions.put(id, row.change().type() == RecipeChangeType.DELETE ? "Remove recipe" : "Append recipe");
        continue;
      }
      if (appendOnly) throw new IllegalArgumentException("Append only: recipe " + id + " already exists");
      if (row.change().type() == RecipeChangeType.CREATE && !managedIds.contains(id.toString()))
        throw new IllegalArgumentException("CREATE would replace an existing recipe " + id);
      update(original, generated, current, id, old, fresh, edits, newline);
      actions.put(id, row.change().type() == RecipeChangeType.DELETE ? "Remove recipe" : "Update existing recipe");
    }
    if (!append.isEmpty()) {
      if (current.callbacks.isEmpty())
        edits.add(new Edit(new ScriptRecipeIndex.Span(original.length(), original.length()),
            newline + "ServerEvents.recipes(event => {" + newline + append + "});" + newline));
      else {
        final int offset = current.callbacks.getFirst().end();
        edits.add(new Edit(new ScriptRecipeIndex.Span(offset, offset), newline + append));
      }
    }
    final var result = new StringBuilder(original);
    edits.sort(Comparator.comparingInt((Edit edit) -> edit.range().start()).reversed());
    for (final var edit : edits) result.replace(edit.range().start(), edit.range().end(), edit.text());
    final String updated = result.toString();
    final var reindexed = new ScriptRecipeIndex(updated, knownGregTechTypes);
    validate(reindexed);
    if (!reindexed.problems.isEmpty()) throw new IllegalArgumentException("Updated script contains an unresolved recipe operation");
    return new Result(updated, Map.copyOf(actions), (int) current.operations.stream().filter(op -> !op.removal()).count());
  }

  private void update(final String original, final String generated, final ScriptRecipeIndex current, final ResourceLocation id,
                      final List<ScriptRecipeIndex.Operation> old, final List<ScriptRecipeIndex.Operation> fresh,
                      final List<Edit> edits, final String newline) {
    final var registration = old.stream().filter(op -> !op.removal()).findFirst().orElse(null);
    final var removal = old.stream().filter(ScriptRecipeIndex.Operation::removal).findFirst().orElse(null);
    final var replacement = fresh.stream().filter(op -> !op.removal()).findFirst().orElse(null);
    final var newRemoval = fresh.stream().filter(ScriptRecipeIndex.Operation::removal).findFirst().orElse(null);
    if (registration != null && removal != null && (registration.callback() != removal.callback() || removal.span().start() > registration.span().start()))
      throw new IllegalArgumentException("Removal and definition are not a safe pair for " + id);
    final var anchor = registration == null ? removal : registration;
    final String parameter = anchor.callback().parameter();
    final String indent = indentation(original, anchor.span().start());
    final var parts = new ArrayList<String>();
    if (newRemoval != null && (removal == null || registration == null))
      parts.add(removal == null ? fragment(generated, newRemoval, parameter, indent, newline) : fragment(original, removal, parameter, indent, newline));
    if (replacement != null) parts.add(fragment(generated, replacement, parameter, indent, newline));
    if (current.containsComment(anchor.span()))
      throw new IllegalArgumentException("Recipe " + id + " has comments inside the editable expression");
    edits.add(new Edit(anchor.span(), String.join(newline + indent, parts)));
  }

  private String indentation(final String original, final int offset) {
    final int line = original.lastIndexOf('\n', offset - 1) + 1;
    final String prefix = original.substring(line, offset);
    return prefix.isBlank() ? prefix : "";
  }

  private String fragment(final String source, final ScriptRecipeIndex.Operation operation, final String parameter,
                          final String indent, final String newline) {
    final var range = operation.span();
    final String prefix = operation.callback().parameter();
    if (!source.startsWith(prefix, range.start()))
      throw new IllegalArgumentException("Unsupported recipe receiver syntax");
    final String originalIndent = indentation(source, range.start());
    final String body = source.substring(range.start() + prefix.length(), range.end()).replace("\r\n", "\n");
    return parameter + body.replace("\n" + originalIndent, newline + indent);
  }

  private void validate(final ScriptRecipeIndex index) {
    index(index);
  }

  private Map<ResourceLocation, List<ScriptRecipeIndex.Operation>> index(final ScriptRecipeIndex index) {
    final var byId = new TreeMap<ResourceLocation, List<ScriptRecipeIndex.Operation>>();
    index.operations.forEach(operation -> byId.computeIfAbsent(operation.id(), id -> new ArrayList<>()).add(operation));
    byId.forEach((id, operations) -> {
      if (operations.stream().filter(op -> !op.removal()).count() > 1 || operations.stream().filter(ScriptRecipeIndex.Operation::removal).count() > 1)
        throw new IllegalArgumentException("Duplicate recipe operations for " + id + " at offsets " + operations.stream().map(op -> op.span().start()).toList());
    });
    return byId;
  }
}
