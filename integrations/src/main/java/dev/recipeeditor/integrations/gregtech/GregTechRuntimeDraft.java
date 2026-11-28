package dev.recipeeditor.integrations.gregtech;
import com.fasterxml.jackson.databind.node.*;
import dev.recipeeditor.companionprotocol.RuntimeData;
/** Explicit new-ID copy of serializable loaded state, never an original-source reconstruction. */
public final class GregTechRuntimeDraft {
    public String copyObserved753(final RuntimeData.Recipe recipe) {
        final var state=recipe.properties();
        if(!recipe.adapter().equals("gtceu-runtime-codec")||!recipe.type().startsWith("gtceu:")
                ||!recipe.serializer().equals("gtceu:machine")||state.has("runtimeVariants")||state.has("partialCodecPayload")
                ||!state.has("gtExtraction")||!state.get("gtExtraction").isJsonObject()
                ||!state.getAsJsonObject("gtExtraction").has("status")
                ||!"COMPLETE".equals(state.getAsJsonObject("gtExtraction").get("status").getAsString())
                ||!state.has("codecPayload")||!state.get("codecPayload").isJsonObject())
            throw new IllegalArgumentException("Complete unambiguous GTCEu 7.5.3 codec evidence is required");
        final var codec=state.getAsJsonObject("codecPayload");
        if(!codec.has("type")||!codec.get("type").getAsString().equals(recipe.type()))
            throw new IllegalArgumentException("GT recipe type does not match the codec payload");
        return codec.toString();
    }

    public String copy(final RuntimeData.Recipe recipe) {
        new GregTechRecipeMapper().map(recipe);
        final var root = (ObjectNode)new GregTechRecipeMapper().object(recipe.properties().toString()).deepCopy();
        if (root.has("runtimeVariants")) throw new IllegalArgumentException("Ambiguous runtime variants: choose an unambiguous source");
        for (final String key : java.util.List.of("sourceJsonAvailable", "recipeCategory", "inputEUt", "outputEUt")) root.remove(key);
        for (final String role : java.util.List.of("inputs", "outputs", "tickInputs", "tickOutputs"))
            root.path(role).forEach(values -> values.forEach(value -> { if (value instanceof ObjectNode content) content.remove("nonConsumableInput"); }));
        return root.toPrettyString();
    }
}
