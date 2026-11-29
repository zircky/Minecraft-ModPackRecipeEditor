package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.registry.ResourceJsonReader;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class VanillaRecipeConversionTest {
    private final VanillaRecipeConversion conversion = new VanillaRecipeConversion();
    private final String shaped = """
            {"type":"minecraft:crafting_shaped","pattern":["AB"],
             "key":{"A":{"item":"minecraft:iron_ore"},"B":{"tag":"forge:ores/copper"}},
             "result":{"item":"minecraft:iron_ingot"}}
            """;

    @Test void multipleInputsRequireAnExplicitChoiceAndThePreviewListsTheRest() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> conversion.preview(shaped, "minecraft:smelting", -1));
        final var preview = conversion.preview(shaped, "minecraft:smelting", 1);
        final var json = new ResourceJsonReader().read(preview.json());
        assertEquals("minecraft:smelting", json.path("type").asText());
        assertEquals("forge:ores/copper", json.path("ingredient").path("tag").asText());
        assertEquals("minecraft:iron_ingot", json.path("result").asText());
        assertEquals(200, json.path("cookingtime").asInt());
        assertEquals(0.0, json.path("experience").asDouble());
        assertEquals(1, preview.unmapped().size());
        assertTrue(preview.unmapped().getFirst().contains("minecraft:iron_ore"));
        assertTrue(json.path("key").isMissingNode());
    }

    @Test void cookingRejectsAnUnrepresentableStackWithoutDroppingMetadata() {
        final var stack = shaped.replace("\"item\":\"minecraft:iron_ingot\"", "\"item\":\"minecraft:iron_ingot\",\"count\":2");
        final var variant = shaped.replace("\"item\":\"minecraft:iron_ingot\"", "\"item\":\"minecraft:iron_ingot\",\"nbt\":\"{test:1}\"");
        assertThrows(IllegalArgumentException.class, () -> conversion.preview(stack, "minecraft:smelting", 0));
        assertThrows(IllegalArgumentException.class, () -> conversion.preview(variant, "minecraft:smelting", 0));
        assertTrue(conversion.targets("minecraft:smithing_trim").isEmpty());
    }
}
