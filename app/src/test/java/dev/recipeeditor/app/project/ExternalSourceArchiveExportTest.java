package dev.recipeeditor.app.project;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.MinecraftVersion;
import dev.recipeeditor.core.importing.ModLoaderDefinition;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.exporters.*;
import dev.recipeeditor.integrations.Minecraft1211Integration;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.StaticRecipeScanner;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

final class ExternalSourceArchiveExportTest {
  @TempDir
  Path launcher;

  @Test
  void verifiedExternalJarSurvivesCompleteCompassExportAndTargetChecks() throws Exception {
    final var instance = Files.createDirectories(launcher.resolve("instances/Test"));
    final var game = Files.createDirectory(instance.resolve("minecraft"));
    final var world = Files.createDirectories(game.resolve("saves/Test/datapacks"));
    Files.writeString(world.resolveSibling("level.dat"), "fixture");
    Files.writeString(instance.resolve("mmc-pack.json"), """
        {"components":[{"uid":"net.minecraft","version":"1.21.1"}]}
        """);
    final var archive = writeClientArchive();
    final var originalArchive = Files.readAllBytes(archive);
    final var format = new Minecraft1211Integration();
    final var pack = new ModpackDefinition(instance, game, "Prism", new MinecraftVersion("1.21.1", List.of()),
        new ModLoaderDefinition(ModLoaderType.NEOFORGE, "21.1.268", List.of()), List.of());
    final var scan = new ResourceScanner(new DiscoveryLimits(), format.layout()).scan(pack, progress -> {
    });
    final var definitions = new StaticRecipeScanner(format.parsers(), format.layout()).scan(scan.documents(), new ArrayList<>());
    final var realArchive = archive.toRealPath();
    final var base = definitions.stream().filter(recipe -> recipe.source().archivePath().equals(realArchive)).findFirst().orElseThrow();
    assertEquals(SourceType.VANILLA_ASSET, base.source().type());
    final var originals = new RecipeIndex(List.of(base), new TagIndex(List.of()));
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var editor = new RecipeEditorService(originals, validator);
    final var edited = new RecipeFormService(format.vanillaSchema()).replaceResult(base.rawJson(), base.id(), 2);
    editor.update(base.id(), validator.validate(base.id(), edited, base.source()).recipe());
    final var project = launcher.resolve("project.json");
    try (var persistence = new FileProjectPersistence();
         var service = new RecipeExportService(new ExportPlanner(List.of(new DatapackRecipeExporter(), new KubeJsRecipeExporter()), new ExportValidator(validator)))) {
      persistence.save(project, ProjectDocument.capture(instance, editor.persistentSnapshot())).get(10, TimeUnit.SECONDS);
      final var saved = persistence.load(project).get(10, TimeUnit.SECONDS).materialize(validator, project);
      final var profile = new ExportProfile("phase39test", "Compass", world, ExportFormat.DATAPACK, OverwritePolicy.REFUSE, true, "1.21.1", "NEOFORGE");
      final String relative = "custom_recipes/data/minecraft/recipe/compass.json";
      final var dry = plan(service, pack, originals, saved, project, profile, false);
      assertTrue(dry.previewable(), dry.diagnostics().toString());
      assertFalse(dry.valid());
      assertEquals(edited + "\n", dry.files().get(relative));
      assertFalse(Files.exists(world.resolve("custom_recipes")));
      assertTrue(dry.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.SOURCE_DIRECTORY_CONSENT_REQUIRED));
      assertEquals(ExportResult.Status.FAILED, service.export(dry, progress -> {
      }).result().get(10, TimeUnit.SECONDS).status());
      final var ready = plan(service, pack, originals, saved, project, profile, true);
      assertTrue(ready.valid(), ready.diagnostics().toString());
      assertEquals(ExportResult.Status.SUCCESS, service.export(ready, progress -> {
      }).result().get(10, TimeUnit.SECONDS).status());
      assertEquals(edited + "\n", Files.readString(world.resolve(relative)));
      final var rescanned = new ResourceScanner(new DiscoveryLimits(), format.layout()).scan(pack, progress -> {
      });
      final var withDatapack = new RecipeIndex(new StaticRecipeScanner(format.parsers(), format.layout())
          .scan(rescanned.documents(), new ArrayList<>()).stream().filter(recipe -> recipe.source().archivePath().equals(realArchive)
              || recipe.source().type() == SourceType.DATAPACK).toList(), new TagIndex(List.of()));
      assertEquals(2, withDatapack.findById(base.id()).size());
      final var evidence = service.workspace(project).get(10, TimeUnit.SECONDS);
      assertTrue(evidence.recognizesExportedUpdate(base.id().toString(), edited));
      final var editable = new RecipeEditorService(withDatapack, validator);
      editable.excludeOwnedExports(evidence.verifiedJsonSources(game));
      editable.restore(saved);
      assertTrue(editable.canChange(base.id()));
      assertEquals(List.of(OriginalRecipeReference.from(base)), editable.snapshot().changes().get(base.id()).originals());
      final var reopened = new RecipeEditorService(withDatapack, validator);
      reopened.restore(saved);
      assertTrue(reopened.conflicts().isEmpty());
      assertEquals(2, reopened.snapshot().changes().get(base.id()).originals().size());
      final var staging = Files.createDirectory(launcher.resolve("staging"));
      final var kube = new ExportProfile("phase39test", "Compass JSON", staging, ExportFormat.KUBEJS_JSON, OverwritePolicy.REFUSE,
          true, "1.21.1", "NEOFORGE");
      final var context = new ExportContext(pack, withDatapack, reopened.reconcileSaved(saved), project, kube,
          List.of(), Set.of(), false, Map.of(), true);
      final var request = new ExportRequest(context, Set.of(base.id()), Map.of(), List.of());
      final var data = service.dryRun(request).get(10, TimeUnit.SECONDS);
      final String dataFile = "kubejs/data/minecraft/recipe/compass.json";
      assertTrue(data.valid(), data.diagnostics().toString());
      assertEquals(Set.of(dataFile), data.files().keySet());
      assertFalse(Files.exists(staging.resolve(dataFile)));
      assertEquals(ExportResult.Status.SUCCESS, service.export(data, progress -> {
      }).result().get(10, TimeUnit.SECONDS).status());
      assertEquals(edited + "\n", Files.readString(staging.resolve(dataFile)));
      assertArrayEquals(originalArchive, Files.readAllBytes(archive));
      Files.write(archive, new byte[]{0}, StandardOpenOption.APPEND);
      final var modified = plan(service, pack, originals, saved, project, profile, true);
      assertFalse(modified.valid());
      assertTrue(modified.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.EXPORT_SOURCE_CONFLICT));
    }
  }

  private ExportPlan plan(final RecipeExportService service, final ModpackDefinition pack, final RecipeIndex originals,
                          final RecipeChangeSet saved, final Path project, final ExportProfile profile, final boolean consent) throws Exception {
    final var context = new ExportContext(pack, originals, saved, project, profile, List.of(), Set.of(), consent);
    return service.dryRun(new ExportRequest(context, Set.of(ResourceLocation.parse("minecraft:compass")), Map.of(), List.of()))
        .get(10, TimeUnit.SECONDS);
  }

  private Path writeClientArchive() throws Exception {
    final var folder = Files.createDirectories(launcher.resolve("libraries/com/mojang/minecraft/1.21.1"));
    final var archive = folder.resolve("minecraft-1.21.1-client.jar");
    try (final var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
      zip.putNextEntry(new ZipEntry("data/minecraft/recipe/compass.json"));
      zip.write("""
          {"type":"minecraft:crafting_shaped","pattern":[" I ","IRI"," I "],
           "key":{"I":{"item":"minecraft:iron_ingot"},"R":{"item":"minecraft:redstone"}},
           "result":{"id":"minecraft:compass"}}
          """.getBytes(StandardCharsets.UTF_8));
      zip.closeEntry();
    }
    final String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(archive)));
    final var meta = Files.createDirectories(launcher.resolve("meta/net.minecraft"));
    Files.writeString(meta.resolve("1.21.1.json"), """
        {"uid":"net.minecraft","version":"1.21.1","mainJar":{"name":"com.mojang:minecraft:1.21.1:client",
         "downloads":{"artifact":{"sha1":"%s","size":%d}}}}
        """.formatted(hash, Files.size(archive)));
    return archive;
  }
}
