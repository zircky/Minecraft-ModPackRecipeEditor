package dev.recipeeditor.ui;

import com.google.gson.JsonParser;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.exporters.ExportDiagnostic;
import dev.recipeeditor.exporters.ExportPlan;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;

import java.util.HashMap;
import java.util.stream.Collectors;

final class ExportRuntimeCheck {
  String describe(final ExportPlan exported, final RuntimeData.Snapshot snapshot) {
    final var observed = new HashMap<String, RuntimeData.Recipe>();
    snapshot.recipes().forEach(recipe -> observed.put(recipe.id(), recipe));
    return exported.recipes().stream().map(row -> {
      final var change = row.change();
      final String id = change.id().toString();
      final var live = observed.get(id);
      if (change.type() == RecipeChangeType.DELETE && live == null) return id + " — Applied (removed)";
      final String emitted = row.targetFiles().stream().filter(path -> path.endsWith(".json"))
          .map(exported.files()::get).filter(java.util.Objects::nonNull).findFirst()
          .orElseGet(() -> change.replacement().isEmpty() ? "" : change.replacement().getFirst().rawJson());
      final var authored = emitted.isEmpty() ? null : JsonParser.parseString(emitted).getAsJsonObject();
      final boolean conditional = authored != null && (authored.has("neoforge:conditions") || authored.has("forge:conditions"));
      if (live == null) return id + " — Not found" + (conditional ? " · loader conditions may have excluded it" : "");
      final var codec = live.properties().get("codecPayload");
      if (authored != null) {
        authored.remove("neoforge:conditions");
        authored.remove("forge:conditions");
        if (codec == null) return id + " — Cannot verify · installed serializer supplied no codecPayload";
        if (authored.equals(codec)) return id + " — Applied";
      }
      final var competing = exported.diagnostics().stream()
          .filter(note -> note.code() == ExportDiagnostic.Code.RECIPE_LOAD_ORDER && note.recipeIds().contains(change.id()))
          .map(ExportDiagnostic::target).filter(path -> !path.isBlank()).distinct().collect(Collectors.joining(", "));
      return id + (change.type() == RecipeChangeType.DELETE ? " — Still present" : " — Runtime payload differs")
          + (competing.isEmpty() ? " · winning source unknown" : " · possible override: " + competing);
    }).collect(Collectors.joining("\n"));
  }
}
