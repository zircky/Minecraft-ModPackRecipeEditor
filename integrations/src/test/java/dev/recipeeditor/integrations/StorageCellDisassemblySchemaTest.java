package dev.recipeeditor.integrations;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.recipeengine.IngredientDefinition;
import dev.recipeeditor.recipeengine.RecipeOutput;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.recipeengine.editor.RecipeValidator;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.ResourceJsonReader;
import dev.recipeeditor.registry.SourceType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static dev.recipeeditor.integrations.StorageCellDisassemblySchema.*;
import static org.junit.jupiter.api.Assertions.*;

final class StorageCellDisassemblySchemaTest {
  @Test
  void validatesDraftAndEditsOrderedStacksWithoutLosingComponents() throws Exception {
    final var integration = new IntegrationContext("1.21.1", ModLoaderType.NEOFORGE, Map.of("ae2", "19.2.20"), Map.of());
    final var schema = ModdedRecipeSchema.available(integration).stream()
        .filter(ModdedRecipeSchema::storageCellDisassembly).findFirst().orElseThrow();
    final var format = new Minecraft1211Integration();
    final var validator = new RecipeValidator(format.parsers(), new RegistryIndex(List.of()), format.layout());
    final var source = new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), Path.of("project.json"), "", "Draft");
    final String id = "ae2:cell_upgrade/item_storage_cell_16k";
    final var cell = ResourceLocation.parse("ae2:item_storage_cell_16k");
    final var housing = ResourceLocation.parse("ae2:item_cell_housing");
    final var component = ResourceLocation.parse("ae2:cell_component_16k");

    final String draft = schema.emptyDraft().orElseThrow();
    assertFalse(validator.validate(id, draft, source).valid());
    final String withCell = schema.replaceDisassemblySlot(draft, CELL, 0, cell, 1);
    assertFalse(validator.validate(id, withCell, source).valid());
    final String withHousing = schema.replaceDisassemblySlot(withCell, OUTPUTS, 0, housing, 1);
    final String complete = schema.replaceDisassemblySlot(withHousing, OUTPUTS, 1, component, 1);
    final var recipe = validator.validate(id, complete, source);
    assertTrue(recipe.valid(), recipe.issues().toString());
    assertEquals(List.of(new IngredientDefinition.Item(cell)), recipe.recipe().inputs());
    assertEquals(List.of(housing, component), recipe.recipe().outputs().stream()
        .map(RecipeOutput.Fixed.class::cast).map(RecipeOutput.Fixed::id).toList());
    assertEquals(3, recipe.recipe().layout().machine().orElseThrow().groups().get(1).slots().size());

    final String stackData = complete.replace("\"id\":\"ae2:cell_component_16k\"",
        "\"id\":\"ae2:cell_component_16k\",\"components\":{\"minecraft:repair_cost\":2}");
    final String changed = schema.replaceDisassemblySlot(stackData, OUTPUTS, 1, component, 3);
    final var surviving = new ResourceJsonReader().read(schema.replaceDisassemblySlot(changed, OUTPUTS, 0, null, 0));
    assertEquals(1, surviving.path(OUTPUTS).size());
    assertEquals(3, surviving.at("/cell_disassembly_items/0/count").asInt());
    assertEquals(2, surviving.at("/cell_disassembly_items/0/components/minecraft:repair_cost").asInt());
    assertThrows(IllegalArgumentException.class, () -> schema.replaceDisassemblySlot(changed, OUTPUTS, 1, component, 100));
  }
}
