package dev.recipeeditor.registry.rendering;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.ModelTextureResolver;
import dev.recipeeditor.registry.ResourceAssetCatalog;
import dev.recipeeditor.registry.ResourceJsonReader;
import dev.recipeeditor.registry.ResourceVisual;

import java.io.IOException;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Resolves the exact programmed circuit sprite from observed GTCEu model predicates.
 */
public final class GregTechCircuitModel {
  private static final Pattern CONFIGURATION = Pattern.compile("\\{Configuration:([0-9]{1,2})}");
  private final ResourceLocation item = new ResourceLocation("gtceu", "programmed_circuit");

  public Optional<ResourceVisual> resolve(final ResourceAssetCatalog assets, final ResourceLocation id, final String nbt) {
    if (!item.equals(id)) return Optional.empty();
    final var configuration = CONFIGURATION.matcher(nbt);
    if (!configuration.matches()) return Optional.empty();
    final int number = Integer.parseInt(configuration.group(1));
    return model(assets, id, number);
  }

  public Optional<ResourceVisual> resolveComponents(final ResourceAssetCatalog assets, final ResourceLocation id, final String components) {
    if (!item.equals(id)) return Optional.empty();
    try {
      final var patch = new ResourceJsonReader().read(components);
      if (patch == null || !patch.isObject() || patch.size() != 1) return Optional.empty();
      final var configuration = patch.path("gtceu:circuit_config");
      if (!configuration.isIntegralNumber() || !configuration.canConvertToInt()) return Optional.empty();
      return model(assets, id, configuration.intValue());
    } catch (IOException | IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  private Optional<ResourceVisual> model(final ResourceAssetCatalog assets, final ResourceLocation id, final int number) {
    if (number < 0 || number > 32) return Optional.empty();
    final var docs = assets.modelDefinitions(new ResourceLocation(id.namespace(), "item/" + id.path()));
    if (docs.size() != 1) return Optional.empty();
    try {
      final var base = new ResourceJsonReader().read(docs.getFirst().text());
      if (base.has("loader") || !base.path("overrides").isArray()) return Optional.empty();
      String selected = null;
      for (final var override : base.path("overrides")) {
        final var predicate = override.path("predicate");
        final var threshold = predicate.path("gtceu:circuit");
        if (predicate.size() != 1 || !threshold.isNumber() || !override.path("model").isTextual())
          return Optional.empty();
        if (number / 100f >= threshold.floatValue()) selected = override.get("model").textValue();
      }
      if (selected == null) return Optional.empty();
      final var visual = new ModelTextureResolver(assets).model(selected);
      return visual.status() == ResourceVisual.Status.READY && visual.explanation().equals("Generated item layers")
          ? Optional.of(visual) : Optional.empty();
    } catch (IOException | IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }
}
