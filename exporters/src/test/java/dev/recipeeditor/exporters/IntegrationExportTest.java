package dev.recipeeditor.exporters;

import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@org.junit.jupiter.api.Tag("integration")
final class IntegrationExportTest {
  @TempDir
  Path root;
  private final String json = """
      {"type":"gtceu:assembler","duration":100,
      "inputs":{"item":[{"content":{"type":"gtceu:sized","count":2,"ingredient":{"tag":"forge:ingots/iron"}},"chance":0,"maxChance":10000,"tierChanceBoost":0}],
                "fluid":[{"content":{"amount":100,"value":[{"tag":"forge:water"}]}}]},
      "outputs":{"item":[{"content":{"item":"minecraft:iron_ingot"},"chance":5000,"maxChance":10000,"tierChanceBoost":100}]},
      "tickInputs":{"eu":[{"content":30}]}}
      """;

  @Test
  void chanceFluidNonConsumableAndAllThreeOperationsUseExistingExportPlan() throws Exception {
    final var fixtures = new ExportFixtures(root);
    final var original = fixtures.original("test:assembler/old", json);
    final var update = fixtures.change(original, RecipeChangeType.UPDATE, json.replace("100,", "240,"));
    final var create = fixtures.create("test:assembler/new", json);
    final var plan = fixtures.planner.plan(fixtures.request(fixtures.context(List.of(update, create), List.of(original), ExportFormat.KUBEJS, Map.of("gtceu", "7.1.4", "kubejs", "2001.6.4-build.120"), List.of(), OverwritePolicy.REFUSE)));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    final var script = plan.files().values().iterator().next();
    assertTrue(script.contains("event.remove"));
    assertTrue(script.contains("tierChanceBoost"));
    assertTrue(script.contains("forge:water"));
    assertTrue(script.contains("chance"));
    final var deletion = fixtures.change(original, RecipeChangeType.DELETE, "");
    assertTrue(fixtures.planner.plan(fixtures.request(fixtures.context(List.of(deletion), List.of(original), ExportFormat.KUBEJS, Map.of("gtceu", "7.1.4", "kubejs", "2001.6.4-build.120"), List.of(), OverwritePolicy.REFUSE))).valid());
  }

  @Test
  void legacyBuilderUsesTheNestedNameAndRemovesTheFullGregTechId() throws Exception {
    final var fixtures = new ExportFixtures(root);
    final var original = fixtures.original("gtceu:assembler/boats/acacia_boat", json);
    final var update = fixtures.change(original, RecipeChangeType.UPDATE, json.replace("\"duration\":100", "\"duration\":101"));
    final var context = fixtures.context(List.of(update), List.of(original), ExportFormat.KUBEJS_JAVASCRIPT,
        Map.of("gtceu", "7.1.4", "kubejs", "2001.6.4-build.120"), List.of(), OverwritePolicy.REFUSE);
    final var plan = fixtures.planner.plan(fixtures.request(context));

    assertTrue(plan.valid(), plan.diagnostics().toString());
    final String script = plan.files().get(ExportTargetResolver.DEFAULT_SCRIPT);
    assertTrue(script.contains("event.remove({id: \"gtceu:assembler/boats/acacia_boat\"});"), script);
    assertTrue(script.contains("event.recipes.gtceu.assembler(\"boats/acacia_boat\")"), script);
  }

  @Test
  void idRewriteIsRejectedAndEnergyUsesPinnedKubeJsObjectEncoding() throws Exception {
    final var mapper = new dev.recipeeditor.integrations.gregtech.GregTechRecipeMapper();
    final var exporter = new dev.recipeeditor.integrations.gregtech.GregTechRecipeExporter();
    final var model = mapper.map(dev.recipeeditor.core.ResourceLocation.parse("test:assembler/energy"), json, false);
    final String script = exporter.generate(model, "test:assembler/energy", false);
    assertTrue(script.contains("event.recipes.gtceu.assembler"));
    assertTrue(script.contains("voltage"));
    assertTrue(script.contains("amperage"));
    assertFalse(script.contains(".id("));
    assertThrows(IllegalArgumentException.class, () -> exporter.generate(model, "test:renamed", false));
    assertFalse(exporter.unsupported(mapper.map(dev.recipeeditor.core.ResourceLocation.parse("test:missing_prefix"), json, false)).isEmpty());
  }

  @Test
  void unknownNestedPropertyAndMissingDependencyNeverPermitLossyExport() throws Exception {
    final var fixtures = new ExportFixtures(root);
    final var unknown = fixtures.create("test:assembler/custom", json.replace("\"duration\":100", "\"duration\":100,\"unknown\":{\"x\":1}"));
    assertFalse(fixtures.plan(List.of(unknown), ExportFormat.KUBEJS).valid());
    final var known = fixtures.create("test:assembler/known", json);
    assertFalse(fixtures.planner.plan(fixtures.request(fixtures.context(List.of(known), List.of(), ExportFormat.KUBEJS, Map.of("gtceu", "7.1.4"), List.of(), OverwritePolicy.REFUSE))).valid());
    assertFalse(fixtures.plan(List.of(known), ExportFormat.CRAFTTWEAKER).valid());
  }

  @Test
  void gregTechJavaScriptAndVanillaDatapackWriteToCustomTargetsInOnePlan() throws Exception {
    final var f = new ExportFixtures(root);
    final var greg = f.create("test:assembler/chanced", json);
    final var vanilla = f.create("test:iron_block", f.raw);
    final var base = f.context(List.of(greg, vanilla), ExportFormat.AUTO);
    final var settings = new ExportTargetSettings(new ExportTarget("kubejs/server_scripts/gregtech", "factory"),
        new ExportTarget(), new ExportTarget("datapacks/vanilla", ""), new ExportTarget(), "", Map.of());
    final var p = base.profile();
    final var profile = new ExportProfile(p.id(), p.name(), p.targetDirectory(), p.preferredFormat(), p.overwritePolicy(),
        p.backups(), p.minecraftVersion(), p.loader(), p.kubeJsMode(), settings);
    final var context = new ExportContext(base.modpack(), base.originals(), base.savedChanges(), base.projectFile(),
        profile, List.of(), Set.of(), false);
    final var plan = f.planner.plan(f.request(context));
    assertTrue(plan.valid(), plan.diagnostics().toString());
    new ExportFileWriter().write(plan, new ExportControl(), ignored -> {
    }, () -> {
    });
    final String script = Files.readString(f.target.resolve("kubejs/server_scripts/gregtech/factory.js"));
    assertTrue(script.contains("event.recipes.gtceu.assembler"));
    assertTrue(script.contains("tierChanceBoost"));
    assertTrue(script.contains("event.recipes.gtceu.assembler(\"test:chanced\")"));
    assertEquals(f.raw + "\n", Files.readString(f.target.resolve("datapacks/vanilla/data/test/recipes/iron_block.json")));
  }
}
