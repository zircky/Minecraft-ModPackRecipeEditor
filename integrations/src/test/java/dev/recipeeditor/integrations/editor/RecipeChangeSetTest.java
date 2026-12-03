package dev.recipeeditor.integrations.editor;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import dev.recipeeditor.recipeengine.editor.RecipeEditorService;
import dev.recipeeditor.recipeengine.editor.SourceConflict;
import dev.recipeeditor.registry.SourceType;
import dev.recipeeditor.registry.TagIndex;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class RecipeChangeSetTest {
  @Test
  void restoresVerifiedRuntimeDraftAfterObjectKeyReorderingAndStillBlocksRealChanges() {
    final var id = ResourceLocation.parse("gtceu:assembler/abs_white_casing");
    final String original = """
        {"type":"gtceu:assembler","duration":60,"outputs":{"item":[{"content":{"item":"minecraft:stone"}}]}}
        """;
    final var validator = new dev.recipeeditor.recipeengine.editor.RecipeValidator(
        new dev.recipeeditor.integrations.ProjectRecipeParsers().parsers(), new dev.recipeeditor.registry.RegistryIndex(List.of()));
    final var source = new dev.recipeeditor.recipeengine.editor.RuntimeRecipeBase()
        .source(Path.of("run"), "gtceu-runtime-codec", "gtceu:assembler", "gtceu:machine");
    final var base = validator.validate(id, original, source).recipe();
    final var tags = new TagIndex(List.of());
    final var old = new RecipeEditorService(new RecipeIndex(List.of(base), tags), validator);
    old.update(id, validator.validate(id, original.replace("60", "65"), source).recipe());
    final var saved = old.persistentSnapshot();
    final var reopened = new RecipeEditorService(new RecipeIndex(List.of(), tags), validator);
    reopened.restore(saved);
    assertTrue(reopened.hasConflict(id));
    final String reordered = original.replace("\"type\":\"gtceu:assembler\",\"duration\":60",
        "\"duration\":60,\"type\":\"gtceu:assembler\"");
    final var indexed = new RecipeIndex(List.of(validator.validate(id, reordered, source).recipe()), tags);
    final var registries = new dev.recipeeditor.registry.RegistryIndex(List.of());
    reopened.applyRuntimeCatalog(registries, indexed, indexed, java.util.Set.of(), java.util.Set.of(id), "test");
    assertFalse(reopened.hasConflict(id));
    assertFalse(reopened.dirty());
    assertTrue(reopened.canChange(id));
    reopened.update(id, validator.validate(id, original.replace("60", "71"), source).recipe());
    assertTrue(reopened.effective().findById(id).getFirst().rawJson().contains("71"));
    final var different = new RecipeIndex(List.of(validator.validate(id, reordered.replace("60", "90"), source).recipe()), tags);
    reopened.applyRuntimeCatalog(registries, different, different, java.util.Set.of(), java.util.Set.of(id), "test");
    assertTrue(reopened.hasConflict(id));
  }

  @Test
  void createThenDeleteCollapsesAndUndoRestoresCreate() {
    final var service = EditorFixtures.service();
    final var id = ResourceLocation.parse("test:new");
    service.create(EditorFixtures.recipe(id.toString(), EditorFixtures.RAW));
    service.delete(id);
    assertTrue(service.snapshot().changes().isEmpty());
    service.undo();
    assertEquals(RecipeChangeType.CREATE, service.snapshot().changes().get(id).type());
  }

  @Test
  void updateResetDeleteRestore() {
    final var service = EditorFixtures.service();
    final var id = ResourceLocation.parse("test:base");
    service.update(id, EditorFixtures.recipe(id.toString(), EditorFixtures.RAW.replace("0.5", "0.9")));
    assertEquals(RecipeChangeType.UPDATE, service.snapshot().changes().get(id).type());
    service.reset(id);
    assertTrue(service.snapshot().changes().isEmpty());
    service.delete(id);
    assertEquals(RecipeChangeType.DELETE, service.snapshot().changes().get(id).type());
    service.reset(id);
    assertTrue(service.snapshot().changes().isEmpty());
    assertEquals(1, service.effective().findById(id).size());
  }

  @Test
  void snapshotIsImmutableAndPersistedDirtyStateTracksUndo() {
    final var service = EditorFixtures.service();
    service.delete(ResourceLocation.parse("test:base"));
    final var snapshot = service.persistentSnapshot();
    assertThrows(UnsupportedOperationException.class, () -> snapshot.changes().clear());
    service.markPersisted(snapshot);
    assertFalse(service.dirty());
    service.undo();
    assertTrue(service.dirty());
    service.redo();
    assertFalse(service.dirty());
  }

  @Test
  void sourceHashConflictQuarantinesChangeAndRetainsSavedRaw() {
    final var service = EditorFixtures.service();
    final var id = ResourceLocation.parse("test:base");
    service.update(id, EditorFixtures.recipe(id.toString(), EditorFixtures.RAW.replace("0.5", "0.9")));
    final var current = new RecipeEditorService(new RecipeIndex(List.of(EditorFixtures.recipe(id.toString(), EditorFixtures.RAW.replace("0.5", "0.7"))), new TagIndex(List.of())), EditorFixtures.validator());
    current.restore(service.persistentSnapshot());
    assertEquals(1, current.conflicts().size());
    assertTrue(current.snapshot().changes().isEmpty());
    assertTrue(current.effective().findById(id).getFirst().rawJson().contains("0.7"));
    assertTrue(current.persistentSnapshot().changes().get(id).replacement().getFirst().rawJson().contains("0.9"));
    assertFalse(current.dirty());
    assertThrows(IllegalStateException.class, () -> current.delete(id));
    current.discardConflict(id);
    assertTrue(current.dirty());
  }

  @Test
  void relocationRebindsAnIdenticalJarEntryAndKeepsSavedPayload() {
    final var original = jar("old/mod.jar", EditorFixtures.RAW);
    final var initial = service(original);
    initial.update(original.id(), EditorFixtures.recipe(original.id().toString(), EditorFixtures.RAW.replace("0.5", "0.9")));
    final var relocated = jar("new/mod.jar", EditorFixtures.RAW);
    final var editor = service(relocated);
    editor.restore(initial.persistentSnapshot());
    assertTrue(editor.conflicts().isEmpty());
    final var recovered = editor.persistentSnapshot().changes().get(original.id());
    assertEquals(relocated.source(), recovered.originals().getFirst().source());
    assertEquals(initial.snapshot().changes().get(original.id()).replacement(), recovered.replacement());
    assertFalse(editor.dirty());
  }

  @Test
  void missingAndAmbiguousSourcesStayBlockedUntilVerifiedReapply() {
    final var original = jar("old/mod.jar", EditorFixtures.RAW);
    final var initial = service(original);
    initial.update(original.id(), EditorFixtures.recipe(original.id().toString(), EditorFixtures.RAW.replace("0.5", "0.9")));
    final var saved = initial.persistentSnapshot();
    final var missing = service();
    missing.restore(saved);
    assertEquals(SourceConflict.Kind.SOURCE_MISSING, missing.conflicts().getFirst().kind());
    assertEquals(saved, missing.persistentSnapshot());
    assertFalse(missing.canReapplyConflict(original.id()));
    final var current = service(jar("new/mod.jar", EditorFixtures.RAW), jar("other/mod.jar", EditorFixtures.RAW));
    current.restore(saved);
    final var conflict = current.conflicts().getFirst();
    assertEquals(SourceConflict.Kind.AMBIGUOUS_SOURCE, conflict.kind());
    assertThrows(IllegalStateException.class, () -> current.reapplyConflict(original.id(), List.of()));
    current.reapplyConflict(original.id(), conflict.currentSources());
    assertEquals(2, current.snapshot().changes().get(original.id()).originals().size());
    current.undo();
    assertEquals(saved, current.persistentSnapshot());
    assertTrue(current.hasConflict(original.id()));
  }

  private RecipeDefinition jar(final String archive, final String raw) {
    return EditorFixtures.validator().validate("test:base", raw, new RecipeSource(SourceType.MOD_JAR,
        List.of("test"), Path.of(archive), "data/test/recipes/base.json", "static")).recipe();
  }

  private RecipeEditorService service(final RecipeDefinition... bases) {
    return new RecipeEditorService(new RecipeIndex(List.of(bases), new TagIndex(List.of())), EditorFixtures.validator());
  }
}
