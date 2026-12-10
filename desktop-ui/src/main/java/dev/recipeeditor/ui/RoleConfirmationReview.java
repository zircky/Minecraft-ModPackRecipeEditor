package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import dev.recipeeditor.recipeengine.editor.StoredSlotRole;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

final class RoleConfirmationReview {
  record Example(String pointer, String resource, boolean affected, Set<Direction> viewerRoles) {}
  record Row(String recipeId, String mode, List<Example> slots) {
    @Override public String toString() {
      return recipeId + (mode.isEmpty() ? "" : " · " + mode) + " · "
          + slots.stream().filter(Example::affected).count() + " matching slots";
    }
  }
  record Review(List<Row> recipes, Set<String> modes) {
    List<String> conflicts(final Direction selected) {
      return recipes.stream().filter(row -> row.slots().stream()
          .anyMatch(example -> example.viewerRoles().stream().anyMatch(role -> role != selected)))
          .map(Row::recipeId).toList();
    }
  }

  static Review inspect(final StoredSlotRole.Key key, final Collection<RuntimeData.Recipe> recipes,
                        final RecipeViewerRoles viewer) {
    final var rows = new ArrayList<Row>();
    final var modes = new TreeSet<String>();
    final var inference = new InferredRecipeSlots();
    for (final var recipe : recipes) {
      if (!key.serializer().equals(recipe.serializer())) continue;
      final var slots = new ArrayList<Example>();
      String mode = "";
      if (recipe.properties().get("codecPayload") instanceof JsonObject raw) {
        if (raw.has("mode")) {
          mode = "mode " + raw.get("mode");
          modes.add(mode);
        } else modes.add("mode unspecified");
        for (final var slot : inference.find(raw)) {
          final var other = ProjectSlotRoles.key(key.serializer(), slot, raw);
          if (!key.pointer().equals(other.pointer())) continue;
          final var observed = EnumSet.noneOf(Direction.class);
          observed.addAll(viewer.observedRoles(key.serializer(), recipe.id(), slot));
          if (slot.roleSource() == InferredRecipeSlots.RoleSource.SERIALIZER_CONTRACT
              && slot.confidence() == InferredRecipeSlots.Confidence.HIGH) observed.add(slot.role());
          slots.add(new Example(slot.pointer(), slot.display().toString(), key.equals(other), Set.copyOf(observed)));
        }
      }
      rows.add(new Row(recipe.id(), mode, List.copyOf(slots)));
    }
    rows.sort(java.util.Comparator.comparing(Row::recipeId));
    return new Review(List.copyOf(rows), Set.copyOf(modes));
  }
}
