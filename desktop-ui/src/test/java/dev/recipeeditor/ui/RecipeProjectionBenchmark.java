package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeGroupingService;
import dev.recipeeditor.recipeengine.RecipeOutput;
import dev.recipeeditor.recipeengine.RecipeTypeDefinition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * Optional CPU-only benchmark. Times prepared filtering against a catalog-wide scan on the same fixture.
 */
public final class RecipeProjectionBenchmark {
  public static void main(final String[] args) {
    final var benchmark = new RecipeProjectionBenchmark();
    benchmark.measure(3_000, false);
    for (final int size : new int[]{10_000, 55_000, 100_000, 250_000}) benchmark.measure(size, true);
  }

  private void measure(final int size, final boolean print) {
    final var fixture = recipes(size);
    final long indexStarted = System.nanoTime();
    final var rows = new PreparedRecipeRows(fixture);
    final double indexMs = ms(System.nanoTime() - indexStarted);
    final var grouping = new RecipeGroupingService();
    final long groupingStarted = System.nanoTime();
    final var groups = grouping.group(fixture, true);
    final double groupingMs = ms(System.nanoTime() - groupingStarted);
    final String type = "test:machine_3";
    final var baseline = fixture.stream().filter(recipe -> recipe.type().displayId().equals(type)).toList();
    final var prepared = rows.candidates(type, null).toList();
    if (!baseline.equals(prepared)) throw new IllegalStateException("Prepared filter differs from full scan");
    final double scan = median(() -> fixture.stream().filter(recipe -> recipe.type().displayId().equals(type)).count(), baseline.size());
    final double indexed = median(() -> rows.candidates(type, null).count(), baseline.size());
    final double groupWarm = median(() -> grouping.group(fixture, true).size(), groups.size());
    final double lookup = median(groups::size, groups.size());
    if (print) System.out.printf(Locale.ROOT, "%d,%d,%.3f,%.3f,%.3f,%.6f,%.3f,%.3f%n",
        size, groups.size(), indexMs, groupingMs, groupWarm, lookup, scan, indexed);
  }

  private List<RecipeDefinition> recipes(final int size) {
    final var base = RecipeLayoutTestFixtures.cooking();
    final var types = new RecipeTypeDefinition[20];
    for (int i = 0; i < types.length; i++) types[i] = new RecipeTypeDefinition("test:machine_" + i);
    final var results = new ArrayList<RecipeDefinition>(size);
    for (int i = 0; i < size; i++) {
      final var output = ResourceLocation.parse("test:output_" + (i % 2000));
      results.add(new RecipeDefinition(ResourceLocation.parse("test:recipe_" + i), types[i % types.length], base.inputs(),
          List.of(new RecipeOutput.Fixed(output, 1, false, "{\"item\":\"" + output + "\",\"count\":1}")),
          base.layout(), base.properties(), base.source(), base.rawJson(), base.status(), base.diagnostics()));
    }
    return results;
  }

  private double median(final LongSupplier test, final long expected) {
    final long[] timings = new long[7];
    for (int i = 0; i < timings.length; i++) {
      final long start = System.nanoTime();
      if (test.getAsLong() != expected) throw new IllegalStateException("Unexpected benchmark result");
      timings[i] = System.nanoTime() - start;
    }
    Arrays.sort(timings);
    return ms(timings[timings.length / 2]);
  }

  private double ms(final long nanos) {
    return nanos / 1_000_000.0;
  }
}
