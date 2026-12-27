package dev.recipeeditor.exporters;

import dev.recipeeditor.core.importing.*;
import dev.recipeeditor.integrations.Minecraft1211Integration;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.SourceType;
import dev.recipeeditor.registry.TagIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class ManualExportFormatSelectionTest {
  @TempDir
  Path root;

  @Test
  void manualModernFormatsProduceDifferentTargetsFromTheSameSavedUpdate() throws Exception {
    final var f = new ExportFixtures(root);
    final var context = context(f, "2101.7.2-build.381", ExportFormat.AUTO, Map.of(), false);
    final var id = context.savedChanges().changes().keySet().iterator().next();
    for (final var format : List.of(ExportFormat.AUTO, ExportFormat.DATAPACK, ExportFormat.KUBEJS_JSON, ExportFormat.KUBEJS_JAVASCRIPT)) {
      final var plan = f.planner.plan(new ExportRequest(context, Set.of(id), Map.of(), List.of(), format));
      assertTrue(plan.valid(), plan.diagnostics().toString());
      final var row = plan.recipes().getFirst();
      assertEquals(format, row.requestedFormat());
      assertEquals(format == ExportFormat.AUTO ? ExportFormat.DATAPACK : format, row.resolvedFormat().orElseThrow());
      assertEquals(Set.of(ExportFormat.DATAPACK, ExportFormat.KUBEJS_JSON, ExportFormat.KUBEJS_JAVASCRIPT), Set.copyOf(row.alternatives()));
      final String target = row.targetFiles().getFirst();
      final String output = plan.files().get(target);
      if (format == ExportFormat.KUBEJS_JAVASCRIPT) {
        assertEquals("kubejs/server_scripts/custom/compass_changes.js", target);
        assertTrue(output.contains("event.remove({id: \"minecraft:compass\"})"));
        assertTrue(output.contains(".id(\"minecraft:compass\")"));
        assertTrue(output.contains("minecraft:custom_data"));
      } else {
        assertEquals((format == ExportFormat.KUBEJS_JSON ? "kubejs" : "vanilla_changes") + "/data/minecraft/recipe/compass.json", target);
        assertEquals(2, new ExportText().json(output).at("/result/count").asInt());
        assertEquals("c:ingots/iron", new ExportText().json(output).at("/ingredients/0/tag").asText());
      }
      assertFalse(Files.exists(f.target.resolve(target)));
    }
    final var metadata = new ExportMetadataStore();
    metadata.saveProfile(f.project, context.profile());
    assertEquals("vanilla_changes", metadata.load(f.project).profiles().getFirst().targets().datapack().folder());
  }

  @Test
  void prioritizesManualChoiceThenAutoOverridesAndCompatibleProfile() throws Exception {
    final var f = new ExportFixtures(root);
    final var profile = context(f, "2101.7.2-build.381", ExportFormat.KUBEJS_JSON, Map.of(), false);
    final var id = profile.savedChanges().changes().keySet().iterator().next();
    assertEquals(ExportFormat.KUBEJS_JSON, resolved(f, profile, ExportFormat.AUTO));
    assertEquals(ExportFormat.DATAPACK, resolved(f, profile, ExportFormat.DATAPACK));
    final var overrides = Map.of(id, new ExportTargetOverride(ExportFormat.KUBEJS_JAVASCRIPT, new ExportTarget()));
    assertEquals(ExportFormat.DATAPACK, resolved(f,
        context(f, "2101.7.2-build.381", ExportFormat.KUBEJS_JSON, overrides, false), ExportFormat.DATAPACK));
    assertEquals(ExportFormat.KUBEJS_JAVASCRIPT, resolved(f,
        context(f, "2101.7.2-build.381", ExportFormat.KUBEJS_JSON, overrides, false), ExportFormat.AUTO));
  }

  @Test
  void switchingFormatsWithASavedDatapackOverrideWritesOnlyCurrentArtifacts() throws Exception {
    final var f = new ExportFixtures(root);
    final var id = dev.recipeeditor.core.ResourceLocation.parse("minecraft:compass");
    final var original = context(f, "2101.7.2-build.381", ExportFormat.DATAPACK,
        Map.of(id, new ExportTargetOverride(ExportFormat.DATAPACK, new ExportTarget("old_pack", "compass"))), false);
    final var metadata = new ExportMetadataStore();
    metadata.saveProfile(f.project, original.profile());
    final var restored = metadata.load(f.project).profiles().getFirst();
    final var baseline = new ExportContext(original.modpack(), original.originals(), original.savedChanges(), f.project,
        restored, List.of(), Set.of(), false);
    try (var service = new RecipeExportService(f.planner)) {
      final var pack = plan(service, baseline, id, ExportFormat.DATAPACK);
      assertEquals(Set.of("vanilla_changes/pack.mcmeta", "vanilla_changes/data/minecraft/recipe/compass.json"), pack.files().keySet());
      assertEquals(ExportResult.Status.SUCCESS, service.export(pack, progress -> {
      }).result().get().status());
      final var afterPack = new ExportContext(baseline.modpack(), baseline.originals(), baseline.savedChanges(), f.project,
          restored, metadata.load(f.project).manifests(), Set.of(), false);
      final var js = plan(service, afterPack, id, ExportFormat.KUBEJS_JAVASCRIPT);
      final String script = "kubejs/server_scripts/custom/compass_changes.js";
      assertEquals(Set.of(script), js.files().keySet());
      assertTrue(js.obsoleteFiles().isEmpty());
      final var stale = new ExportPlan(js.request(), pack.recipes(), js.files(), js.expectedHashes(), js.obsoleteFiles(), js.diagnostics());
      assertEquals(ExportResult.Status.FAILED, service.export(stale, progress -> {
      }).result().get().status());
      assertFalse(Files.exists(f.target.resolve(script)));
      assertEquals(ExportResult.Status.SUCCESS, service.export(js, progress -> {
      }).result().get().status());
      assertEquals(js.files().get(script), Files.readString(f.target.resolve(script)));
      final var afterJs = new ExportContext(baseline.modpack(), baseline.originals(), baseline.savedChanges(), f.project,
          restored, metadata.load(f.project).manifests(), Set.of(), false);
      final var back = plan(service, afterJs, id, ExportFormat.DATAPACK);
      assertEquals(pack.files(), back.files());
      assertTrue(back.obsoleteFiles().isEmpty());
      assertEquals(Set.of("kubejs/data/minecraft/recipe/compass.json"), plan(service, afterJs, id, ExportFormat.KUBEJS_JSON).files().keySet());
    }
  }

  private ExportPlan plan(final RecipeExportService service, final ExportContext context,
                          final dev.recipeeditor.core.ResourceLocation id, final ExportFormat format) throws Exception {
    final var plan = service.dryRun(new ExportRequest(context, Set.of(id), Map.of(), List.of(), format)).get();
    assertTrue(plan.valid(), plan.diagnostics().toString());
    assertEquals(format, plan.recipes().getFirst().format());
    return plan;
  }

  @Test
  void refusesUnavailableManualFormatAndSupportsExplicitStaging() throws Exception {
    final var f = new ExportFixtures(root);
    Files.createDirectories(f.source.resolve("kubejs/server_scripts"));
    final var absent = context(f, "", ExportFormat.KUBEJS_JSON, Map.of(), false);
    final var id = absent.savedChanges().changes().keySet().iterator().next();
    assertEquals(ExportFormat.DATAPACK, resolved(f, absent, ExportFormat.AUTO));
    final var invalid = f.planner.plan(new ExportRequest(absent, Set.of(id), Map.of(), List.of(), ExportFormat.KUBEJS_JAVASCRIPT));
    assertTrue(invalid.recipes().getFirst().resolvedFormat().isEmpty());
    assertTrue(invalid.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.KUBEJS_NOT_INSTALLED));
    final var staged = context(f, "", ExportFormat.AUTO, Map.of(), true);
    final var plan = f.planner.plan(new ExportRequest(staged, Set.of(id), Map.of(), List.of(), ExportFormat.KUBEJS_JAVASCRIPT));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    assertTrue(plan.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.EXPORT_MISSING_DEPENDENCY));
    for (final var version : List.of("2101.7.2-build.999", "2001.6.5-build.26")) {
      final var context = context(f, version, ExportFormat.AUTO, Map.of(), false);
      final var denied = f.planner.plan(new ExportRequest(context, Set.of(id), Map.of(), List.of(), ExportFormat.KUBEJS_JAVASCRIPT));
      final var code = version.startsWith("2101.") ? ExportDiagnostic.Code.KUBEJS_COMPATIBILITY_NOT_VERIFIED :
          ExportDiagnostic.Code.KUBEJS_VERSION_UNSUPPORTED;
      assertTrue(denied.diagnostics().stream().anyMatch(d -> d.code() == code));
      if (version.startsWith("2101.")) {
        var json = f.planner.plan(new ExportRequest(context, Set.of(id), Map.of(), List.of(), ExportFormat.KUBEJS_JSON));
        assertEquals(ExportFormat.KUBEJS_JSON, json.recipes().getFirst().resolvedFormat().orElseThrow());
        assertTrue(json.diagnostics().stream().anyMatch(d -> d.code() == code && d.level() == ExportDiagnostic.Level.WARNING));
      }
    }
  }

  @Test
  void movingFromTheOldGeneratedPackNameKeepsExistingFiles() throws Exception {
    final var f = new ExportFixtures(root);
    final var original = f.context(List.of(f.create("test:compass", f.raw)), ExportFormat.DATAPACK);
    final var id = original.savedChanges().changes().keySet().iterator().next();
    final String previous = "datapacks/recipe_editor_testprofile/data/test/recipes/compass.json";
    final var oldFile = f.target.resolve(previous);
    Files.createDirectories(oldFile.getParent());
    Files.writeString(oldFile, "previous contents");
    final var manifest = new ExportManifest("testprofile", f.target, Set.of(ExportFormat.DATAPACK), "1.20.1", Instant.EPOCH,
        Map.of(previous, ExportText.hash("previous contents")), List.of(id.toString()), "GENERATED_RUNTIME_UNVERIFIED");
    final var context = new ExportContext(original.modpack(), original.originals(), original.savedChanges(), f.project,
        original.profile(), List.of(manifest), Set.of(), false);
    final var plan = f.planner.plan(f.request(context));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    assertEquals(List.of("custom_recipes/data/test/recipes/compass.json"), plan.recipes().getFirst().targetFiles());
    assertTrue(plan.obsoleteFiles().isEmpty());
    new ExportFileWriter().write(plan, new ExportControl(), progress -> {
    }, () -> {
    });
    assertEquals("previous contents", Files.readString(oldFile));
  }

  private ExportFormat resolved(final ExportFixtures f, final ExportContext context, final ExportFormat global) {
    return f.planner.plan(new ExportRequest(context, context.savedChanges().changes().keySet(), Map.of(), List.of(), global))
        .recipes().getFirst().resolvedFormat().orElseThrow();
  }

  private ExportContext context(final ExportFixtures f, final String kubeVersion, final ExportFormat preferred,
                                final Map<dev.recipeeditor.core.ResourceLocation, ExportTargetOverride> overrides, final boolean staging) throws Exception {
    final var integration = new Minecraft1211Integration();
    final var validator = new RecipeValidator(integration.parsers(), new RegistryIndex(List.of()), integration.layout());
    final String path = "data/minecraft/recipe/compass.json";
    final String raw = """
        {"type":"minecraft:crafting_shapeless","ingredients":[{"tag":"c:ingots/iron"}],
         "result":{"id":"minecraft:compass","count":1,"components":{"minecraft:custom_data":{"test":true}}}}
        """;
    final var file = f.source.resolve(path);
    Files.createDirectories(file.getParent());
    Files.writeString(file, raw);
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), f.source, path, "fixture");
    final var base = validator.validate("minecraft:compass", raw, source).recipe();
    final var edited = validator.validate(base.id(), raw.replace("\"count\":1", "\"count\":2"), source).recipe();
    final var change = new RecipeChange(base.id(), RecipeChangeType.UPDATE, List.of(OriginalRecipeReference.from(base)), List.of(edited), Instant.EPOCH, Map.of());
    final var jar = f.source.resolve("kubejs.jar");
    final var mod = new ModMetadata("kubejs", "KubeJS", kubeVersion, "", List.of(), List.of(), ModLoaderType.NEOFORGE, "fixture", "");
    final var jars = kubeVersion.isEmpty() ? List.<ModScanResult>of() :
        List.of(new ModScanResult(jar, List.of(new ModDefinition(mod, jar, ScanStatus.OK, List.of())), ScanStatus.OK, List.of()));
    final var pack = new ModpackDefinition(f.source, f.source, "Prism", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()), jars);
    final var targets = new ExportTargetSettings(new ExportTarget("kubejs/server_scripts/custom", "compass_changes"), new ExportTarget(),
        new ExportTarget("vanilla_changes", ""), new ExportTarget(), "", overrides);
    final var profile = new ExportProfile("testprofile", "Manual", f.target, preferred, OverwritePolicy.REFUSE, true, "1.21.1", "NEOFORGE", KubeJsExportMode.AUTO, targets);
    return new ExportContext(pack, new RecipeIndex(List.of(base), new TagIndex(List.of())), new RecipeChangeSet(Map.of(base.id(), change)),
        f.project, profile, List.of(), Set.of(), false, Map.of(), staging);
  }
}
