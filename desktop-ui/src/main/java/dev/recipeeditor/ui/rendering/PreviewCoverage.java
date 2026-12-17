package dev.recipeeditor.ui.rendering;

import dev.recipeeditor.companionprotocol.ItemPreviewRequest;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.registry.SourceType;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

import static dev.recipeeditor.ui.rendering.PersistentItemPreviews.Status.*;

/**
 * Aggregates decoded cache evidence for unique registered default stacks and observed variants.
 */
final class PreviewCoverage {
  private final int defaults, variants;
  private final Map<ResourceLocation, String> forms = new HashMap<>();
  private final Map<ResourceLocation, String> ownershipGroups = new HashMap<>();
  private final Map<String, InventoryPreviewProvider.Coverage> groups = new HashMap<>();
  private final Map<PersistentItemPreviews.Status, Integer> counts = new EnumMap<>(PersistentItemPreviews.Status.class);
  private int localized, fluidTargets, fluidReady, contentCached;

  PreviewCoverage(final RegistryIndex registry, final int defaults, final int variants) {
    this.defaults = defaults;
    this.variants = variants;
    registry.materials().forEach(material -> material.forms().stream().filter(form -> form.kind() == ResourceKind.ITEM)
        .forEach(form -> forms.putIfAbsent(form.resourceId(), form.prefix())));
    registry.entries(ResourceKind.ITEM).forEach(entry -> {
      final var modIds = entry.sources().stream().filter(source -> source.type() == SourceType.MOD_JAR)
          .flatMap(source -> source.modIds().stream()).distinct().limit(2).toList();
      final String group = switch (modIds.size()) {
        case 0 -> "Unknown Ownership";
        case 1 -> "Physical Mod Owner / " + modIds.getFirst();
        default -> "Ambiguous Ownership";
      };
      ownershipGroups.put(entry.id(), group);
    });
  }

  void record(final ItemPreviewRequest request, final PersistentItemPreviews.Status state, final boolean translated, final int delta) {
    counts.merge(state, delta, Integer::sum);
    if (state == NOT_RENDERABLE) return;
    if (translated) localized += delta;
    final var id = ResourceLocation.parse(request.resourceId());
    record("Registry Namespace / " + id.namespace(), state, delta);
    record(ownershipGroups.getOrDefault(id, "Unknown Ownership"), state, delta);
    final var form = forms.get(id);
    if (form != null) record("Material form / " + form, state, delta);
  }

  private void record(final String group, final PersistentItemPreviews.Status state, final int delta) {
    groups.compute(group, (key, current) -> (current == null ? new InventoryPreviewProvider.Coverage(0, 0, 0, 0, 0) : current).add(state, delta));
  }

  InventoryPreviewProvider.CollectionProgress report(final int processed) {
    return new InventoryPreviewProvider.CollectionProgress(defaults + variants, defaults, variants, count(READY), count(NOT_COLLECTED),
        count(FAILED), count(CORRUPTED), count(STALE), count(UNSUPPORTED), count(TEMPORARILY_UNAVAILABLE), localized,
        processed, Map.copyOf(groups), fluidTargets, fluidReady, count(NOT_RENDERABLE), count(INCOMPATIBLE), contentCached);
  }

  void contentCached() {
    contentCached++;
  }

  void fluidTargets(final int count) {
    fluidTargets = count;
  }

  void fluidReady() {
    fluidReady++;
  }

  private int count(final PersistentItemPreviews.Status state) {
    return counts.getOrDefault(state, 0);
  }
}
