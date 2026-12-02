package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeTypeDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

final class PreparedRecipeRowsTest {
  @Test
  void updatesBothTypeBucketsAndKeepsUnchangedDefinitions() {
    final var first = RecipeLayoutTestFixtures.cooking();
    final var nextId = ResourceLocation.parse("test:second");
    final var second = copy(first, nextId, "gtceu:assembler");
    final var projection = new PreparedRecipeRows(List.of(first, second));
    assertSame(first, projection.candidates(first.type().displayId(), null).findFirst().orElseThrow());
    assertEquals(List.of(second), projection.candidates("gtceu:assembler", Set.of(nextId)).toList());
    final var changed = copy(first, first.id(), "gtceu:autoclave");
    assertEquals(List.of(first), projection.replace(first.id(), List.of(changed)));
    assertEquals(List.of("gtceu:assembler", "gtceu:autoclave"), projection.types());
    assertEquals(List.of(second), projection.candidates("gtceu:assembler", null).toList());
    assertEquals(List.of(changed), projection.candidates("", Set.of(changed.id())).toList());
    projection.replace(first.id(), List.of());
    assertEquals(List.of("gtceu:assembler"), projection.types());
  }

  private RecipeDefinition copy(final RecipeDefinition base, final ResourceLocation id, final String type) {
    return new RecipeDefinition(id, new RecipeTypeDefinition(type), base.inputs(), base.outputs(), base.layout(),
        base.properties(), base.source(), base.rawJson(), base.status(), base.diagnostics());
  }
}
