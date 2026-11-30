package dev.recipeeditor.integrations;

import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.*;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

final class Minecraft1211IntegrationTest {
    @ParameterizedTest
    @ValueSource(strings={"crafting_shaped","crafting_shapeless","smelting","blasting","smoking",
        "campfire_cooking","stonecutting","smithing_transform","smithing_trim"})
    void parsesVanillaSerializerAndPreservesOriginalPayload(final String type) {
        final var adapter=new Minecraft1211Integration();
        final var validator=new RecipeValidator(adapter.parsers(),new RegistryIndex(List.of()),adapter.layout());
        final String ingredient="{\"tag\":\"minecraft:planks\"}";
        final String fields=switch(type) {
            case "crafting_shaped" -> "\"pattern\":[\"X\"],\"key\":{\"X\":"+ingredient+"}";
            case "crafting_shapeless" -> "\"ingredients\":["+ingredient+"]";
            case "smithing_transform","smithing_trim" -> "\"template\":"+ingredient+",\"base\":"+ingredient+",\"addition\":"+ingredient;
            default -> "\"ingredient\":"+ingredient;
        };
        final String raw="{\"type\":\"minecraft:"+type+"\","+fields+
            (type.equals("smithing_trim")?"":",\"result\":{\"id\":\"minecraft:stone\",\"count\":3}")+"}";
        final var source=new RecipeSource(SourceType.LOCAL_RESOURCE,List.of(),Path.of("."),"recipe.json","test");
        final var recipe=validator.validate("test:output",raw,source).recipe();
        assertEquals(RecipeParseStatus.PARSED,recipe.status(),recipe.diagnostics().toString());
        assertEquals(raw,recipe.rawJson());
        assertInstanceOf(IngredientDefinition.Tag.class,recipe.inputs().getFirst());
        if(type.equals("smithing_trim"))assertInstanceOf(RecipeOutput.Dynamic.class,recipe.outputs().getFirst());
        else assertEquals(3,assertInstanceOf(RecipeOutput.Fixed.class,recipe.outputs().getFirst()).count());
    }
}
