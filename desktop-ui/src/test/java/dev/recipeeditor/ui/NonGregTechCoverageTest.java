package dev.recipeeditor.ui;

import dev.recipeeditor.companionclient.ModpackFingerprint;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionclient.SqliteSnapshotStore;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.ProjectRecipeParsers;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeIndex;
import dev.recipeeditor.recipeengine.RecipeMachineLayout;
import dev.recipeeditor.recipeengine.StaticRecipeScanner;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("external")
@EnabledIfSystemProperty(named = "runtimeSnapshotFile", matches = ".+")
final class NonGregTechCoverageTest {
  private record Key(String type, String serializer) {
  }

  private record Totals(long count, long nativeLayout, long generic, long properties, long inputs, long outputs,
                        long editable) {
    Totals add(final Optional<RecipeLayoutModel> layout, final RecipeDefinition recipe, final boolean safe) {
      final var machine = layout.flatMap(RecipeLayoutModel::machine);
      final boolean available = layout.isPresent();
      final boolean seenInputs = available && (!recipe.inputs().isEmpty() || !layout.get().inputs().isEmpty()
          || machine.stream().flatMap(model -> model.groups().stream()).anyMatch(group -> group.direction() == RecipeMachineLayout.Direction.INPUT));
      final boolean seenOutputs = available && (!recipe.outputs().isEmpty()
          || machine.stream().flatMap(model -> model.groups().stream()).anyMatch(group -> group.direction() == RecipeMachineLayout.Direction.OUTPUT));
      final boolean seenProperties = available && (!recipe.properties().isEmpty() || !layout.get().parameters().isEmpty()
          || machine.filter(model -> !model.properties().isEmpty()).isPresent());
      return new Totals(count + 1, nativeLayout + (available && machine.isEmpty() ? 1 : 0), generic + (machine.isPresent() ? 1 : 0),
          properties + (seenProperties ? 1 : 0), inputs + (seenInputs ? 1 : 0), outputs + (seenOutputs ? 1 : 0), editable + (safe ? 1 : 0));
    }
  }

  @Test
  void auditsEveryObservedNonGregTechRecipeAndWritesSerializerLevelCoverage() throws Exception {
    final var file = Path.of(System.getProperty("runtimeSnapshotFile"));
    final var store = new SqliteSnapshotStore(file.getParent().getParent());
    final var snapshot = store.loadLatest(new ModpackFingerprint(file.getParent().getFileName().toString())).orElseThrow();
    final var tags = new TagIndex(List.of());
    final var parsers = new ProjectRecipeParsers().parsers();
    final var originals = new RecipeIndex(new StaticRecipeScanner(parsers, ResourceLayout.minecraft1201()).scan(documents(Path.of(snapshot.environment().sourceInstance())),
        new ArrayList<>()), tags);
    final var context = new IntegrationContext(snapshot.environment().minecraftVersion(), ModLoaderType.FORGE,
        snapshot.mods().stream().collect(java.util.stream.Collectors.toMap(mod -> mod.id(), mod -> mod.version())), Map.of());
    final var catalog = new RuntimeRecipeCatalog().prepare(new RecipeMergeService().merge(originals, snapshot), snapshot, tags,
        new RecipeValidator(parsers, new RegistryIndex(List.of())), context);
    final var resolver = new RecipeLayoutResolver();
    final var counts = new TreeMap<Key, Totals>(Comparator.comparing(Key::type).thenComparing(Key::serializer));
    final var sources = new HashMap<Key, Set<String>>();
    int excluded = 0;
    for (final var entry : catalog.evidence().values()) {
      final var runtime = entry.runtime();
      if (runtime.type().startsWith("gtceu:") || runtime.serializer().startsWith("gtceu:") || runtime.adapter().startsWith("gtceu-")
          || runtime.runtimeClass().startsWith("com.gregtechceu.gtceu.")) {
        excluded++;
        continue;
      }
      final var key = new Key(runtime.type(), runtime.serializer());
      final var recipe = catalog.visible().findById(entry.id()).getFirst();
      final var layout = resolver.resolve(recipe);
      counts.compute(key, (ignored, old) -> (old == null ? new Totals(0, 0, 0, 0, 0, 0, 0) : old)
          .add(layout, recipe, !catalog.authorable().findById(entry.id()).isEmpty() && !catalog.incompatible().contains(entry.id())));
      sources.computeIfAbsent(key, ignored -> new TreeSet<>()).addAll(entry.provenance().candidateSourceModIds());
    }
    final long nonRecipes = snapshot.recipes().stream().filter(recipe ->
        !dev.recipeeditor.recipeengine.RecipeTypeDefinition.isRecipe(recipe.type())
            || !dev.recipeeditor.recipeengine.RecipeTypeDefinition.isRecipe(recipe.serializer())).count();
    assertEquals(snapshot.recipes().size(), nonRecipes + excluded + counts.values().stream().mapToLong(Totals::count).sum());
    assertTrue(counts.entrySet().stream().anyMatch(row -> row.getKey().serializer().equals("nuclearcraft:melter") && row.getValue().outputs() > 0));
    final var lines = new ArrayList<String>();
    lines.add("Observed type\tSerializer\tStatic source candidates\tRecipes\tNative layout\tProcessing layout\tWithout layout\tInputs seen\tOutputs seen\tProperties seen\tVerified draft base\tExport\tReason for missing layouts");
    counts.forEach((key, n) -> {
      final long missing = n.count() - n.nativeLayout() - n.generic();
      final var ids = sources.get(key);
      lines.add(String.join("\t", key.type(), key.serializer(), ids.isEmpty() ? "UNKNOWN" : String.join(",", ids),
          "" + n.count(), "" + n.nativeLayout(), "" + n.generic(), "" + missing, "" + n.inputs(), "" + n.outputs(), "" + n.properties(), "" + n.editable(),
          n.editable() > 0 ? "Validate specific operation in Export Wizard" : "No verified runtime draft",
          missing == 0 ? "—" : "No recognized semantic layout in preserved evidence"));
    });
    lines.add("# Excluded GTCEu recipe rows: " + excluded);
    lines.add("# Observed non-GTCEu types: " + counts.keySet().stream().map(Key::type).distinct().count());
    lines.add("# Observed type/serializer pairs: " + counts.size());
    Files.write(Files.createDirectories(Path.of("build", "phase25")).resolve("ISG_RECIPE_COVERAGE.tsv"), lines);
  }

  private List<ResourceDocument> documents(final Path instance) throws Exception {
    final var result = new ArrayList<ResourceDocument>();
    try (final var jars = Files.list(instance.resolve("mods"))) {
      for (final var jar : jars.filter(path -> path.getFileName().toString().endsWith(".jar")).sorted().toList()) {
        try (final var zip = new ZipFile(jar.toFile())) {
          final var modIds = new ArrayList<String>();
          final var manifest = zip.getEntry("META-INF/mods.toml");
          if (manifest != null && manifest.getSize() <= 65536) {
            try (final var input = zip.getInputStream(manifest)) {
              final var text = new String(dev.recipeeditor.core.io.SafeFiles.read(input, 65536), StandardCharsets.UTF_8);
              final var sections = java.util.regex.Pattern.compile("(?ms)^\\s*\\[\\[mods\\]\\]\\s*(.*?)(?=^\\s*\\[|\\z)").matcher(text);
              while (sections.find()) {
                final var id = java.util.regex.Pattern.compile("(?m)^\\s*modId\\s*=\\s*[\"']([a-z0-9_]+)[\"']").matcher(sections.group(1));
                if (id.find()) modIds.add(id.group(1));
              }
            }
          }
          for (final var entry : zip.stream().filter(e -> e.getName().matches("data/[^/]+/recipes/.+\\.json")
              && e.getSize() >= 0 && e.getSize() <= 65536).toList()) {
            try (final var data = zip.getInputStream(entry)) {
              final var bytes = dev.recipeeditor.core.io.SafeFiles.read(data, 65536);
              final var source = new ResourceSource(SourceType.MOD_JAR, modIds, jar, entry.getName(), "ISG archive audit");
              result.add(new ResourceDocument(source, new String(bytes, StandardCharsets.UTF_8)));
            }
          }
        }
      }
    }
    return result;
  }
}
