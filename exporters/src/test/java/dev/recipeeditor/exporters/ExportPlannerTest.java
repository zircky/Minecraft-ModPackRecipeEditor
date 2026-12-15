package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class ExportPlannerTest {
  @Test
  void emptySelectionDoesNotValidateOrRemovePreviousFiles() throws Exception {
    final var fixtures = new ExportFixtures(root);
    final var previous = fixtures.plan(List.of(fixtures.create("test:old", fixtures.raw)), ExportFormat.DATAPACK);
    final var context = fixtures.context(List.of(), List.of(), ExportFormat.AUTO, Map.of(),
        List.of(fixtures.manifest(previous)), OverwritePolicy.OWNED_UNCHANGED);
    final var empty = fixtures.planner.plan(fixtures.request(context));
    assertTrue(empty.empty());
    assertFalse(empty.valid());
    assertTrue(empty.diagnostics().isEmpty());
    assertTrue(empty.recipes().isEmpty());
    assertTrue(empty.files().isEmpty());
    assertTrue(empty.obsoleteFiles().isEmpty());
  }

  @TempDir
  Path root;

  @Test
  void warnsAboutCompetingDatapackAndKubeJsJsonWithoutBlockingStaging() throws Exception {
    final var f = new ExportFixtures(root);
    final String path = "data/test/recipes/shared.json";
    final var packs = f.source.resolve("saves/test-world/datapacks");
    final var worldPack = packs.resolve("other-pack").resolve(path);
    Files.createDirectories(worldPack.getParent());
    Files.writeString(worldPack, f.raw);
    final var kube = f.source.resolve("kubejs").resolve(path);
    Files.createDirectories(kube.getParent());
    Files.writeString(kube, f.raw);
    final var archive = packs.resolve("also-installed.zip");
    try (final var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(archive))) {
      zip.putNextEntry(new java.util.zip.ZipEntry(path));
      zip.write(f.raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    final var script = f.source.resolve("kubejs/server_scripts/overrides/remove.js");
    Files.createDirectories(script.getParent());
    Files.writeString(script, "ServerEvents.recipes(event => { event.remove({id: 'test:shared'}); });");
    final var plan = f.plan(List.of(f.create("test:shared", f.raw), f.create("test:unique", f.raw)), ExportFormat.DATAPACK);
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final var warnings = plan.diagnostics().stream().filter(d -> d.code() == ExportDiagnostic.Code.RECIPE_LOAD_ORDER).toList();
    assertEquals(4, warnings.size());
    assertTrue(warnings.stream().allMatch(warning -> warning.recipeIds().equals(List.of(ResourceLocation.parse("test:shared")))));
    assertTrue(warnings.stream().anyMatch(warning -> warning.target().contains("other-pack")));
    assertTrue(warnings.stream().anyMatch(warning -> warning.target().contains("kubejs")));
    assertTrue(warnings.stream().anyMatch(warning -> warning.target().contains("also-installed.zip")));
    assertTrue(warnings.stream().anyMatch(warning -> warning.message().contains("remove.js") && warning.message().contains("explicit")));
  }

  @Test
  void findsAcaciaInScriptAndReportsBroadFiltersInTheExportPlan() throws Exception {
    final var f = new ExportFixtures(root);
    final var scripts = Files.createDirectories(f.source.resolve("kubejs/server_scripts/gregtech"));
    Files.writeString(scripts.resolve("test3.js"), """
        ServerEvents.recipes(event => {
          event.remove({id: 'gtceu:assembler/acacia_boat'});
          event.recipes.gtceu.assembler('gtceu:acacia_boat').itemOutputs('minecraft:acacia_boat');
          event.replaceInput({id: 'gtceu:assembler/acacia_boat'}, 'minecraft:stick', 'minecraft:bamboo');
          event.custom({type: 'test:machine'}).id('test:custom');
          event.shaped('minecraft:stick', ['X'], {X: 'minecraft:bamboo'}).id('test:shaped');
          event.remove({output: 'minecraft:acacia_boat'});
          event.remove({mod: 'gtceu'});
          event.remove({type: 'minecraft:crafting_shaped'});
        });
        """);
    final var id = "gtceu:assembler/acacia_boat";
    final var plan = f.plan(List.of(f.create(id, f.raw), f.create("test:custom", f.raw),
        f.create("test:shaped", f.raw), f.create("test:unrelated", f.raw)), ExportFormat.DATAPACK);
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final var exact = plan.diagnostics().stream().filter(d -> d.code() == ExportDiagnostic.Code.RECIPE_LOAD_ORDER).toList();
    assertEquals(Set.of(id, "test:custom", "test:shaped"), exact.stream().flatMap(d -> d.recipeIds().stream())
        .map(ResourceLocation::toString).collect(java.util.stream.Collectors.toSet()));
    assertTrue(exact.stream().allMatch(d -> d.target().endsWith("test3.js")));
    assertTrue(exact.stream().anyMatch(d -> d.message().contains("replaceInput")));
    assertTrue(plan.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.KUBEJS_SCRIPT_COVERAGE
        && d.recipeIds().isEmpty() && d.message().contains("remove by output, mod or type")));
  }

  @Test
  void findsExplicitOperationsInAnotherScriptWithoutGuessingBroadOrComputedIds() throws Exception {
    final var f = new ExportFixtures(root);
    final var scripts = Files.createDirectories(f.source.resolve("kubejs/server_scripts/local/automation"));
    Files.writeString(scripts.resolve("rewrite_conveyors.js"), """
        ServerEvents.recipes(recipes => {
          const id = 'factory:conveyors/computed';
          recipes.remove({id});
          recipes.remove({id: 'factory:conveyors/obsolete'});
          recipes.replaceInput({id: 'factory:conveyors/iron'}, 'minecraft:iron_ingot', 'minecraft:copper_ingot');
          recipes.shaped('minecraft:lever', ['P'], {P: 'minecraft:stick'}).id('factory:conveyors/lever');
          recipes.remove({output: 'minecraft:lever'});
          recipes.remove({mod: 'factory'});
          recipes.remove({type: 'minecraft:crafting_shaped'});
        });
        """);
    final var plan = f.plan(List.of("obsolete", "iron", "lever", "computed").stream()
        .map(name -> f.create("factory:conveyors/" + name, f.raw)).toList(), ExportFormat.DATAPACK);
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final var warnings = plan.diagnostics().stream().filter(d -> d.code() == ExportDiagnostic.Code.RECIPE_LOAD_ORDER).toList();
    assertEquals(Set.of("factory:conveyors/obsolete", "factory:conveyors/iron", "factory:conveyors/lever"),
        warnings.stream().flatMap(d -> d.recipeIds().stream()).map(ResourceLocation::toString)
            .collect(java.util.stream.Collectors.toSet()));
    assertTrue(warnings.stream().allMatch(d -> d.target().endsWith("rewrite_conveyors.js")));
    assertTrue(plan.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.KUBEJS_SCRIPT_COVERAGE
        && d.message().contains("computed IDs")));
  }

  @Test
  void autoPrefersDatapackButExposesAlternativesAndPerRecipeChoice() throws Exception {
    final var f = new ExportFixtures(root);
    final var c = f.create("crafttweaker:new", f.raw);
    final var ctx = f.context(List.of(c), ExportFormat.AUTO);
    final var p = f.planner.plan(f.request(ctx));
    assertTrue(p.valid());
    assertEquals(ExportFormat.DATAPACK, p.recipes().getFirst().format());
    assertEquals(4, p.recipes().getFirst().alternatives().size());
    assertTrue(p.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.EXPORT_AMBIGUOUS_CHOICE));
    final var manual = f.planner.plan(new ExportRequest(ctx, Set.of(c.id()), Map.of(c.id(), ExportFormat.KUBEJS), List.of()));
    assertTrue(manual.valid());
    assertEquals(ExportFormat.KUBEJS, manual.recipes().getFirst().format());
  }

  @Test
  void autoRoutesDeletionAndNeverSilentlyDropsUnsupported() throws Exception {
    final var f = new ExportFixtures(root);
    final var base = f.original("test:base", f.raw);
    final var c = f.change(base, RecipeChangeType.DELETE, "");
    final var ctx = f.context(List.of(c), List.of(base), ExportFormat.AUTO, Map.of("kubejs", "2001.6.4-build.120"), List.of(), OverwritePolicy.REFUSE);
    final var p = f.planner.plan(f.request(ctx));
    assertTrue(p.valid(), p.diagnostics().toString());
    assertEquals(ExportFormat.KUBEJS, p.recipes().getFirst().format());
    final var invalid = f.plan(List.of(f.create("test:unknown", "{\"type\":\"unknown:recipe\"}"), f.create("test:new", f.raw)), ExportFormat.AUTO);
    assertFalse(invalid.valid());
    assertEquals(2, invalid.recipes().size());
  }

  @Test
  void absentDependenciesLeaveDeletionUnsupported() throws Exception {
    final var f = new ExportFixtures(root);
    final var base = f.original("test:base", f.raw);
    final var ctx = f.context(List.of(f.change(base, RecipeChangeType.DELETE, "")), List.of(base), ExportFormat.AUTO, Map.of(), List.of(), OverwritePolicy.REFUSE);
    assertFalse(f.planner.plan(f.request(ctx)).valid());
  }

  @Test
  void profileMismatchAndUnsafeOutputAreRejected() throws Exception {
    final var f = new ExportFixtures(root);
    final var ctx = f.context(List.of(f.create("test:new", f.raw)), ExportFormat.AUTO);
    final var wrong = new ExportProfile("testprofile", "Wrong", f.target, ExportFormat.AUTO, OverwritePolicy.REFUSE, true, "1.21", "FORGE");
    final var bad = new ExportContext(ctx.modpack(), ctx.originals(), ctx.savedChanges(), ctx.projectFile(), wrong, List.of(), Set.of(), false);
    assertTrue(f.planner.plan(f.request(bad)).diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.EXPORT_VERSION_MISMATCH));
    assertThrows(IllegalArgumentException.class, () -> new ExportProfile("testprofile", "Bad", f.target, ExportFormat.AUTO, OverwritePolicy.OWNED_UNCHANGED, false, "1.20.1", "FORGE"));
  }

  @Test
  void selectedIdsAreExactAndUnchangedCopyIsExplicit() throws Exception {
    final var f = new ExportFixtures(root);
    final var c = f.create("test:new", f.raw);
    final var base = f.original("test:base", f.raw);
    final var ctx = f.context(List.of(c), List.of(base), ExportFormat.DATAPACK, Map.of(), List.of(), OverwritePolicy.REFUSE);
    assertFalse(f.planner.plan(new ExportRequest(ctx, Set.of(), Map.of(), List.of())).valid());
    final var p = f.planner.plan(new ExportRequest(ctx, Set.of(), Map.of(), List.of(base)));
    assertTrue(p.valid(), p.diagnostics().toString());
    assertEquals(List.of(base.id()), p.recipes().stream().map(r -> r.change().id()).toList());
    assertEquals(1, ctx.savedChanges().changes().size());
    assertFalse(f.planner.plan(new ExportRequest(ctx, Set.of(ResourceLocation.parse("test:unsaved")), Map.of(), List.of())).valid());
  }

  @Test
  void thousandCreatesUseOneGroupedScript() throws Exception {
    final var f = new ExportFixtures(root);
    final var changes = java.util.stream.IntStream.range(0, 1000).mapToObj(i -> f.create("test:batch/recipe_" + i, f.raw)).toList();
    final var p = f.plan(changes, ExportFormat.KUBEJS);
    assertTrue(p.valid(), p.diagnostics().toString());
    assertEquals(1000, p.recipes().size());
    assertEquals(1, p.files().size());
  }

  @Test
  void changedOriginalOnDiskAndBlockedChangesPreventExport() throws Exception {
    final var f = new ExportFixtures(root);
    final var base = f.original("test:base", f.raw);
    final var c = f.change(base, RecipeChangeType.DELETE, "");
    final var ctx = f.context(List.of(c), List.of(base), ExportFormat.KUBEJS, Map.of("kubejs", "2001.6.4-build.120"), List.of(), OverwritePolicy.REFUSE);
    Files.writeString(f.source.resolve(base.source().internalPath()), "{}");
    assertFalse(f.planner.plan(f.request(ctx)).valid());
  }
}
