package dev.recipeeditor.integrations.gregtech;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.OptionalInt;

/** The circuit codec remains a selector in the recipe. The stack is only its preview. */
public final class GregTechCircuit {
    public static final String TYPE = "gtceu:circuit";
    public static final String PREVIEW_ITEM = "gtceu:programmed_circuit";
    // Public IntCircuitIngredient constants in the verified Forge 1.20.1 implementations.
    public static final int MIN = 0;
    public static final int MAX = 32;

    public OptionalInt configuration(final JsonNode value) {
        final var configuration = value.path("configuration");
        return TYPE.equals(value.path("type").asText()) && configuration.isIntegralNumber()
                && configuration.canConvertToInt() && accepts(configuration.intValue())
                ? OptionalInt.of(configuration.intValue()) : OptionalInt.empty();
    }

    public boolean accepts(final int value) {
        return value >= MIN && value <= MAX;
    }
}
