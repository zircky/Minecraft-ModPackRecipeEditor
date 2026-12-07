package dev.recipeeditor.exporters;

import dev.recipeeditor.core.io.SafeFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Detects competing on-disk JSON definitions. Which packs are enabled is a world property. */
final class RecipeLoadOrder {
  private record Destination(PlannedRecipe row, String recipePath, Path output) {}

  List<ExportDiagnostic> check(final ExportContext context, final Path game, final Path target, final List<PlannedRecipe> rows)
      throws IOException {
    final var destinations = rows.stream().filter(row -> !row.targetFiles().isEmpty())
        .filter(row -> row.format() == ExportFormat.DATAPACK
            || row.exportMode().equals(KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name()))
        .map(row -> new Destination(row, new RecipeDataPathResolver().resolve(context.modpack().minecraftVersion().value(),
            row.change().id()), target.resolve(row.targetFiles().getFirst()).normalize())).toList();
    if (destinations.isEmpty()) return List.of();
    final var diagnostics = new ArrayList<ExportDiagnostic>();
    final var kube = game.resolve("kubejs");
    final var saves = game.resolve("saves");
    final var datapacks = new ArrayList<Path>();
    if (Files.isDirectory(saves, NOFOLLOW_LINKS)) {
      for (final var world : children(saves)) {
        if (!Files.isDirectory(world, NOFOLLOW_LINKS)) continue;
        final var folder = world.resolve("datapacks");
        if (Files.isDirectory(folder, NOFOLLOW_LINKS)) datapacks.addAll(children(folder));
      }
    }
    for (final var destination : destinations) {
      SafeFiles.checkCancelled();
      final var definition = kube.resolve(destination.recipePath());
      if (!definition.equals(destination.output()) && present(kube, definition))
        diagnostics.add(warning(destination, game.relativize(definition).toString()));
    }
    for (final var pack : datapacks) {
      SafeFiles.checkCancelled();
      final var relevant = destinations.stream().filter(destination -> {
        final var output = destination.output();
        return !output.startsWith(saves) || output.startsWith(pack.getParent());
      }).toList();
      if (relevant.isEmpty()) continue;
      if (Files.isDirectory(pack, NOFOLLOW_LINKS)) {
        for (final var destination : relevant) {
          final var definition = pack.resolve(destination.recipePath());
          if (!definition.equals(destination.output()) && present(pack, definition))
            diagnostics.add(warning(destination, game.relativize(definition).toString()));
        }
      } else if (Files.isRegularFile(pack, NOFOLLOW_LINKS) && pack.toString().endsWith(".zip")) {
        try (final var zip = new ZipFile(pack.toFile())) {
          for (final var destination : relevant) {
            final var entry = zip.getEntry(destination.recipePath());
            if (entry != null && !entry.isDirectory())
              diagnostics.add(warning(destination, game.relativize(pack) + "!/" + destination.recipePath()));
          }
        } catch (java.util.zip.ZipException unreadable) {
          // Minecraft cannot load an invalid archive.
        }
      }
    }
    return List.copyOf(diagnostics);
  }

  private List<Path> children(final Path directory) throws IOException {
    try (final var paths = Files.list(directory)) {
      return paths.sorted().toList();
    }
  }

  private boolean present(final Path root, final Path file) throws IOException {
    if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return false;
    for (var folder = file.getParent(); folder != null && folder.startsWith(root); folder = folder.getParent())
      if (Files.isSymbolicLink(folder)) return false;
    return file.toRealPath().startsWith(root.toRealPath());
  }

  private ExportDiagnostic warning(final Destination destination, final String path) {
    return new ExportDiagnostic(ExportDiagnostic.Level.WARNING, ExportDiagnostic.Code.RECIPE_LOAD_ORDER,
        "Another JSON definition of " + destination.row().change().id() + " exists in " + path
            + ". The enabled packs and load order determine which definition Minecraft uses.",
        List.of(destination.row().change().id()), destination.row().format(),
        "Review the competing definition and the world's enabled packs before installing the export", path);
  }
}
