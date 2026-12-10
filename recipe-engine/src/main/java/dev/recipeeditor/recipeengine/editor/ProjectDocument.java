package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.registry.SourceType;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

public record ProjectDocument(int version, Path modpackDirectory, List<StoredRecipeChange> changes,
                              List<StoredSlotRole> slotRoles, List<StoredSlotCapability> slotCapabilities) {
  public static final int MAX_SLOT_CAPABILITIES = 50000;

  public ProjectDocument(final int version, final Path modpackDirectory, final List<StoredRecipeChange> changes,
                         final List<StoredSlotRole> slotRoles) {
    this(version, modpackDirectory, changes, slotRoles, List.of());
  }
  public ProjectDocument(final int version, final Path modpackDirectory, final List<StoredRecipeChange> changes) {
    this(version, modpackDirectory, changes, List.of());
  }

  public ProjectDocument {
    if (version != 1) throw new IllegalArgumentException("Unsupported project format version: " + version);
    Objects.requireNonNull(modpackDirectory);
    if (!modpackDirectory.isAbsolute()) throw new IllegalArgumentException("Absolute source directory required");
    changes = List.copyOf(changes);
    slotRoles = List.copyOf(slotRoles);
    slotCapabilities = List.copyOf(slotCapabilities);
    if (slotCapabilities.size() > MAX_SLOT_CAPABILITIES
        || slotCapabilities.stream().map(StoredSlotCapability::key).distinct().count() != slotCapabilities.size())
      throw new IllegalArgumentException("Invalid/duplicate stored slot capabilities");
    if (slotRoles.size() > 10000 || slotRoles.stream().map(StoredSlotRole::key).distinct().count() != slotRoles.size())
      throw new IllegalArgumentException("Invalid/duplicate confirmed slot roles");
    if (changes.size() > 10000 || changes.stream().map(StoredRecipeChange::id).distinct().count() != changes.size())
      throw new IllegalArgumentException("Invalid/duplicate change IDs");
  }

  public static ProjectDocument capture(final Path modpack, final RecipeChangeSet changes) {
    return capture(modpack, changes, List.of());
  }

  public static ProjectDocument capture(final Path modpack, final RecipeChangeSet changes, final List<StoredSlotRole> slotRoles) {
    return capture(modpack, changes, slotRoles, List.of());
  }

  public static ProjectDocument capture(final Path modpack, final RecipeChangeSet changes, final List<StoredSlotRole> slotRoles,
                                        final List<StoredSlotCapability> slotCapabilities) {
    return new ProjectDocument(1, modpack, changes.changes().values().stream().map(change -> new StoredRecipeChange(change.id(), change.type(), change.originals(),
        change.replacement().stream().map(RecipeDefinition::rawJson).toList(), change.timestamp(), change.metadata(), change.replacement().stream().map(RecipeDefinition::source).toList())).toList(),
        slotRoles, slotCapabilities);
  }

  public RecipeChangeSet materialize(final RecipeValidator validator, final Path projectFile) {
    final var values = new LinkedHashMap<dev.recipeeditor.core.ResourceLocation, RecipeChange>();
    for (final var change : changes) {
      if (values.containsKey(change.id())) throw new IllegalArgumentException("Duplicate change ID");
      final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), projectFile, "changes/" + change.id(), "User project overlay");
      final var replacements = new ArrayList<RecipeDefinition>();
      for (int index = 0; index < change.replacementJson().size(); index++) {
        final var retained = change.replacementSources().isEmpty() ? source : change.replacementSources().get(index);
        final var validation = validator.validate(change.id(), change.replacementJson().get(index), retained);
        if (!validation.valid()) throw new IllegalArgumentException("Invalid saved recipe: " + change.id());
        replacements.add(validation.recipe());
      }
      values.put(change.id(), new RecipeChange(change.id(), change.type(), change.originals(), replacements, change.timestamp(), change.metadata()));
    }
    return new RecipeChangeSet(values);
  }
}
