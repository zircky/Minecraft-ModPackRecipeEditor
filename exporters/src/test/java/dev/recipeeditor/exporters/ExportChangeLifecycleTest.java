package dev.recipeeditor.exporters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

final class ExportChangeLifecycleTest {
  @TempDir Path root;

  @Test
  void excludesAndRestoresOnlyTheSelectedRevisionsWithoutCreatingExportHistory() throws Exception {
    final var fixture = new ExportFixtures(root);
    final var first = fixture.create("test:first", fixture.raw);
    final var other = fixture.create("test:other", fixture.raw);
    final var revised = fixture.create(first.id().toString(), fixture.raw.replace("\"count\":2", "\"count\":3"));
    final var store = new ExportMetadataStore();
    store.setDismissed(fixture.project, List.of(first, other), true);
    final var saved = new ExportMetadataStore().load(fixture.project);
    assertTrue(saved.dismissed(first));
    assertTrue(saved.dismissed(other));
    assertFalse(saved.dismissed(revised));
    assertTrue(saved.manifests().isEmpty());
    store.setDismissed(fixture.project, List.of(first), false);
    assertFalse(store.load(fixture.project).dismissed(first));
    assertTrue(store.load(fixture.project).dismissed(other));
  }

  @Test
  void onlyWrittenRevisionsForTheVerifiedFileAndProfileAreAcknowledged() throws Exception {
    final var fixture = new ExportFixtures(root);
    final var first = fixture.create("test:first", fixture.raw);
    final var other = fixture.create("test:other", fixture.raw);
    final var context = fixture.context(List.of(first, other), ExportFormat.KUBEJS_JAVASCRIPT);
    try (final var service = new RecipeExportService(fixture.planner)) {
      final var selected = new ExportRequest(context, Set.of(first.id()), Map.of(), List.of());
      final var plan = service.dryRun(selected).get(10, TimeUnit.SECONDS);
      assertTrue(plan.valid(), plan.diagnostics().toString());
      assertTrue(service.acknowledged(selected).get(10, TimeUnit.SECONDS).isEmpty());
      assertEquals(ExportResult.Status.SUCCESS, service.export(plan, ignored -> {}).result().get(10, TimeUnit.SECONDS).status());
    }
    try (final var reopened = new RecipeExportService(fixture.planner)) {
      final var history = reopened.workspace(fixture.project).get(10, TimeUnit.SECONDS).manifests();
      final var saved = context(fixture, List.of(first, other), history);
      assertEquals(Set.of(first.id()), reopened.acknowledged(fixture.request(saved)).get(10, TimeUnit.SECONDS));
      final var revised = fixture.create(first.id().toString(), fixture.raw.replace("\"count\":2", "\"count\":3"));
      assertTrue(reopened.acknowledged(fixture.request(context(fixture, List.of(revised, other), history)))
          .get(10, TimeUnit.SECONDS).isEmpty());
      final var untracked = new ExportProfile("otherprofile", "Other", fixture.target, ExportFormat.KUBEJS_JAVASCRIPT,
          OverwritePolicy.REFUSE, true, "1.20.1", "FORGE");
      final var different = new ExportContext(saved.modpack(), saved.originals(), saved.savedChanges(), fixture.project,
          untracked, history, Set.of(), false);
      assertTrue(reopened.acknowledged(fixture.request(different)).get(10, TimeUnit.SECONDS).isEmpty());
      Files.writeString(fixture.target.resolve(ExportTargetResolver.DEFAULT_SCRIPT), "// manually changed");
      assertTrue(reopened.acknowledged(fixture.request(saved)).get(10, TimeUnit.SECONDS).isEmpty());
    }
  }

  private ExportContext context(final ExportFixtures fixture, final List<dev.recipeeditor.recipeengine.editor.RecipeChange> changes,
                                final List<ExportManifest> manifests) {
    return fixture.context(changes, List.of(), ExportFormat.KUBEJS_JAVASCRIPT, Map.of("kubejs", "2001.6.5-build.26"),
        manifests, OverwritePolicy.OWNED_UNCHANGED);
  }
}
