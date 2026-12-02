package dev.recipeeditor.exporters;

import com.google.gson.JsonParser;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

final class AutoExportFormatResolutionTest {
  @TempDir
  Path root;

  @ParameterizedTest
  @ValueSource(strings = {"7.5.3", "8.0.0-SNAPSHOT+e24b238"})
  void resolvesTwoAutoclaveUpdatesIntoOneScriptAndPreservesTheCodec(final String version) throws Exception {
    final var fixture = new ExportFixtures(root);
    final var a = fixture.original("gtceu:autoclave/lapotron_gem_water", autoclave("lapotron_gem", false));
    final var b = fixture.original("gtceu:autoclave/raw_crystal_chip_emerald", autoclave("raw_crystal_chip", true));
    final var changes = List.of(fixture.change(a, RecipeChangeType.UPDATE, a.rawJson().replace("\"chance\":1000", "\"chance\":2500")),
        fixture.change(b, RecipeChangeType.UPDATE, b.rawJson().replace("\"count\":1", "\"count\":2")));
    final var baseline = fixture.context(changes, List.of(a, b), ExportFormat.AUTO,
        Map.of("gtceu", version, "kubejs", "2001.6.5-build.26", "gtna", "0.5.2"), List.of(), OverwritePolicy.REFUSE);
    final String folder = "kubejs/server_scripts/gregtech";
    final var settings = new ExportTargetSettings(new ExportTarget(folder, "autoclave"), new ExportTarget(),
        new ExportTarget(), new ExportTarget(), "", Map.of());
    final var profile = new ExportProfile("testprofile", "Autoclave", fixture.target, ExportFormat.AUTO, OverwritePolicy.REFUSE,
        true, "1.20.1", "FORGE", KubeJsExportMode.AUTO, settings);
    final var context = new ExportContext(baseline.modpack(), baseline.originals(), baseline.savedChanges(), fixture.project,
        profile, List.of(), Set.of(), false);
    try (final var service = new RecipeExportService(fixture.planner)) {
      final var plan = service.dryRun(fixture.request(context)).get(10, TimeUnit.SECONDS);
      assertTrue(plan.valid(), plan.diagnostics().toString());
      final String target = folder + "/autoclave.js";
      assertEquals(Set.of(target), plan.files().keySet());
      for (final var row : plan.recipes()) {
        assertEquals(ExportFormat.AUTO, row.requestedFormat());
        assertEquals(Optional.of(ExportFormat.KUBEJS), row.resolvedFormat());
        assertEquals("KUBEJS_JAVASCRIPT", row.exportMode());
        assertEquals(List.of(target), row.targetFiles());
      }
      final String script = plan.files().get(target);
      assertEquals(1, script.split("ServerEvents\\.recipes", -1).length - 1);
      assertTrue(script.contains("gtceu:autoclave/lapotron_gem_water"));
      assertTrue(script.contains("gtceu:autoclave/raw_crystal_chip_emerald"));
      if (version.equals("7.5.3")) {
        assertFalse(script.contains("JSON.parse"));
        assertTrue(script.contains(".chancedOutput('gtceu:lapotron_gem', 2500, 0)"));
        assertTrue(script.contains(".chancedOutput('2x gtceu:raw_crystal_chip', 1000, 0)"));
        assertTrue(script.contains(".inputFluids('#forge:water 1000')"));
        assertTrue(script.contains(".cleanroom(CleanroomType.CLEANROOM)"));
      } else {
        final var payloads = Pattern.compile("JSON\\.parse\\((\".*\")\\)\\);").matcher(script).results()
            .map(match -> JsonParser.parseString(JsonParser.parseString(match.group(1)).getAsString())).toList();
        assertEquals(changes.stream().map(change -> JsonParser.parseString(change.replacement().getFirst().rawJson())).toList(), payloads);
      }
      assertFalse(Files.exists(fixture.target.resolve(folder)));
      assertEquals(ExportResult.Status.SUCCESS, service.export(plan, ignored -> {
      }).result().get(10, TimeUnit.SECONDS).status());
      assertEquals(script, Files.readString(fixture.target.resolve(target)));
    }
  }

  @Test
  void missingKubeJsLeavesAnUnresolvedRowAndNoTarget() throws Exception {
    final var f = new ExportFixtures(root);
    final var change = f.create("gtceu:autoclave/test", autoclave("lapotron_gem", false));
    final var context = f.context(List.of(change), List.of(), ExportFormat.AUTO, Map.of("gtceu", "7.5.3"), List.of(), OverwritePolicy.REFUSE);
    final var plan = f.planner.plan(f.request(context));
    assertFalse(plan.valid());
    final var row = plan.recipes().getFirst();
    assertEquals(ExportFormat.AUTO, row.requestedFormat());
    assertTrue(row.resolvedFormat().isEmpty());
    assertTrue(row.targetFiles().isEmpty());
    assertTrue(plan.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.KUBEJS_NOT_INSTALLED));
    assertEquals(ExportTargetResolver.State.FORMAT_UNRESOLVED, f.planner.inspectTarget(f.request(context), change).state());
  }

  @Test
  void unknownConditionRemainsBlockedWithSpecificDiagnostic() throws Exception {
    final var f = new ExportFixtures(root);
    final var change = f.create("gtceu:autoclave/test", autoclave("raw_crystal_chip", true).replace("\"type\":\"cleanroom\"", "\"type\":\"addon_condition\""));
    final var context = f.context(List.of(change), List.of(), ExportFormat.AUTO,
        Map.of("gtceu", "7.5.3", "kubejs", "2001.6.5-build.26"), List.of(), OverwritePolicy.REFUSE);
    final var plan = f.planner.plan(f.request(context));
    assertFalse(plan.valid());
    assertTrue(plan.files().isEmpty());
    assertTrue(plan.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.UNSUPPORTED_RECIPE_PROPERTY
        && d.message().contains("addon_condition")), plan.diagnostics().toString());
  }

  @Test
  void missingDependencyCanOnlyBeExplicitlyPreparedInStaging() throws Exception {
    final var f = new ExportFixtures(root);
    final var change = f.create("gtceu:autoclave/test", autoclave("lapotron_gem", false));
    final var baseline = f.context(List.of(change), List.of(), ExportFormat.KUBEJS,
        Map.of("gtceu", "7.5.3"), List.of(), OverwritePolicy.REFUSE);
    final var staged = new ExportContext(baseline.modpack(), baseline.originals(), baseline.savedChanges(), f.project,
        baseline.profile(), List.of(), Set.of(), false, Map.of(), true);
    final var plan = f.planner.plan(f.request(staged));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    assertEquals("KUBEJS_JAVASCRIPT", plan.recipes().getFirst().exportMode());
    assertTrue(plan.diagnostics().stream().anyMatch(d -> d.message().contains("GENERATED — DEPENDENCY REQUIRED")));
    final var direct = new ExportProfile("testprofile", "Source", f.source, ExportFormat.KUBEJS, OverwritePolicy.REFUSE,
        true, "1.20.1", "FORGE");
    final var denied = new ExportContext(staged.modpack(), staged.originals(), staged.savedChanges(), f.project,
        direct, List.of(), Set.of(), true, Map.of(), true);
    assertFalse(f.planner.plan(f.request(denied)).valid());
  }

  @Test
  void ancestorRootStillRequiresConsentForARecipeFileInsideTheModpack() throws Exception {
    final var f = new ExportFixtures(root);
    final var change = f.create("test:vanilla", f.raw);
    final var baseline = f.context(List.of(change), ExportFormat.KUBEJS);
    final var targets = new ExportTargetSettings(new ExportTarget("source/kubejs/server_scripts", "test"),
        new ExportTarget(), new ExportTarget(), new ExportTarget(), "", Map.of());
    final var profile = new ExportProfile("testprofile", "Consent", root, ExportFormat.KUBEJS, OverwritePolicy.REFUSE,
        true, "1.20.1", "FORGE", KubeJsExportMode.JAVASCRIPT, targets);
    final var context = new ExportContext(baseline.modpack(), baseline.originals(), baseline.savedChanges(), baseline.projectFile(),
        profile, List.of(), Set.of(), false);
    final var plan = f.planner.plan(f.request(context));
    assertFalse(plan.valid());
    assertTrue(plan.previewable());
    assertTrue(plan.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.SOURCE_DIRECTORY_CONSENT_REQUIRED));
    assertFalse(Files.exists(f.source.resolve("kubejs")));
  }

  private String autoclave(final String result, final boolean cleanroom) {
    return """
        {"type":"gtceu:autoclave","category":"gtceu:autoclave","duration":1800,
        %s
        "tickInputs":{"eu":[{"content":480}]},
        "inputs":{"item":[{"content":{"type":"gtceu:sized","count":15,"ingredient":{"tag":"forge:dusts/lapotron"}}}],
        "fluid":[{"content":{"amount":1000,"value":[{"tag":"forge:water"}]}}]},
        "outputs":{"item":[{"content":{"type":"gtceu:sized","count":1,"ingredient":{"item":"gtceu:%s"}},"chance":1000}]}}
        """.formatted(cleanroom ? "\"recipeConditions\":[{\"cleanroom\":\"cleanroom\",\"type\":\"cleanroom\"}]," : "", result);
  }
}
