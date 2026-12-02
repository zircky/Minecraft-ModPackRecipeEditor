package dev.recipeeditor.registry;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class RegistrySearchService {
  private final RegistryIndex index;

  public RegistrySearchService(final RegistryIndex index) {
    this.index = Objects.requireNonNull(index);
  }

  public List<RegistryEntry> search(final ResourceKind kind, final String query, final String modId) {
    final String text = query.toLowerCase(Locale.ROOT).strip();
    return index.entries(kind).stream().filter(e -> modId.isEmpty() || fromMod(e, modId))
        .filter(e -> e.id().toString().contains(text) || e.displayName().toLowerCase(Locale.ROOT).contains(text)
            || e.localizedNames().values().stream().anyMatch(n -> n.toLowerCase(Locale.ROOT).contains(text))).toList();
  }

  public boolean fromMod(final RegistryEntry entry, final String modId) {
    return entry.sources().stream().anyMatch(source -> source.modIds().contains(modId)
        || modId.equals("minecraft") && source.type() == SourceType.VANILLA_ASSET);
  }
}
