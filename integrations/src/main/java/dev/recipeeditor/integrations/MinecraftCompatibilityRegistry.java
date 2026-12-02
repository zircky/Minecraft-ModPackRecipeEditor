package dev.recipeeditor.integrations;

import dev.recipeeditor.core.importing.MinecraftCompatibilityPolicy;
import dev.recipeeditor.registry.ResourceLayout;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import static dev.recipeeditor.integrations.RecipeFormatAdapter.Generation.DATAPACK;
import static dev.recipeeditor.integrations.RecipeFormatAdapter.Generation.MODERN_DATAPACK;

/**
 * Selects a format from explicit release metadata. Overlapping adapters fail closed.
 */
public final class MinecraftCompatibilityRegistry {
  private static final MinecraftCompatibilityPolicy POLICY = new MinecraftCompatibilityPolicy();
  private static final MinecraftCompatibilityPolicy.Release SINGULAR_DATAPACK = new MinecraftCompatibilityPolicy.Release(1, 21, 0);
  private final List<RecipeFormatAdapter> adapters;

  public MinecraftCompatibilityRegistry() {
    this(List.of(
        new Minecraft1201Integration(),
        new Minecraft1211Integration(),
        new DiscoveryFormat(DATAPACK, version -> !version.equals("1.20.1") && discoveryLayout(version, false),
            new ResourceLayout("data", "recipes")),
        new DiscoveryFormat(MODERN_DATAPACK, version -> !version.equals("1.21.1") && discoveryLayout(version, true),
            new ResourceLayout("data", "recipe"))));
  }

  public MinecraftCompatibilityRegistry(final List<RecipeFormatAdapter> adapters) {
    this.adapters = List.copyOf(adapters);
  }

  public Optional<RecipeFormatAdapter> find(final String version) {
    if (POLICY.eligibility(version) != MinecraftCompatibilityPolicy.Eligibility.ELIGIBLE) return Optional.empty();
    final var matches = adapters.stream().filter(adapter -> adapter.supports(version)).toList();
    if (matches.size() != 1) return Optional.empty();
    return Optional.of(matches.getFirst());
  }

  private static boolean discoveryLayout(final String version, final boolean modern) {
    return POLICY.parse(version).map(parsed -> (parsed.release().compareTo(SINGULAR_DATAPACK) >= 0) == modern)
        .orElse(false);
  }

  private record DiscoveryFormat(Generation generation, Predicate<String> versions, ResourceLayout layout)
      implements RecipeFormatAdapter {
    @Override
    public boolean supports(final String version) {
      return versions.test(version);
    }
  }
}
