package dev.recipeeditor.recipeengine.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.ResourceJsonReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** Converts the verified Vanilla 1.20.1 serializers without changing a recipe ID. */
public final class VanillaRecipeConversion {
    private static final String SHAPED = "minecraft:crafting_shaped";
    private static final String SHAPELESS = "minecraft:crafting_shapeless";
    private static final String STONECUTTING = "minecraft:stonecutting";
    private static final Set<String> COOKING = Set.of("minecraft:smelting", "minecraft:blasting",
            "minecraft:smoking", "minecraft:campfire_cooking");
    private final RecipeFormService forms;
    private final VanillaStackFormat schema;
    public VanillaRecipeConversion() { this(VanillaStackFormat.LEGACY_STACK); }
    public VanillaRecipeConversion(final VanillaStackFormat schema) { this.schema=schema; forms=new RecipeFormService(schema); }

    public List<String> targets(final String type) {
        if (!supported(type)) return List.of();
        return forms.types().stream().filter(target -> !type.equals(target) && supported(target)).toList();
    }

    public List<String> inputs(final String raw) {
        return switch (forms.type(raw)) {
            case SHAPED -> forms.grid(raw).stream().filter(value -> !value.isBlank()).toList();
            case SHAPELESS -> forms.ingredientList(raw);
            default -> List.of(forms.fields(raw).getOrDefault("ingredient", "{}"));
        };
    }

    public boolean needsInputChoice(final String target, final List<String> inputs) {
        return !crafting(target) && inputs.size() > 1;
    }

    public record Preview(String json, List<String> unmapped) {
        public Preview { unmapped = List.copyOf(unmapped); }
    }

    public Preview preview(final String raw, final String target, final int keepInput) {
        final String source = forms.type(raw);
        if (!targets(source).contains(target)) throw new IllegalArgumentException("No verified conversion to " + target);
        final var inputs = inputs(raw);
        if (inputs.isEmpty() || inputs.size() > 9) throw new IllegalArgumentException("The source must have 1–9 inputs");
        if (needsInputChoice(target, inputs) && (keepInput < 0 || keepInput >= inputs.size()))
            throw new IllegalArgumentException("Select the input to retain");
        final var root = readObject(raw);
        final var unmapped = new ArrayList<String>();
        final var output = root.path("result");
        final var item = ResourceLocation.parse(output.isTextual() ? output.asText() : output.path(schema.resultId()).asText());
        final int count = output.isObject() ? output.path("count").asInt(1) : root.path("count").asInt(1);
        if (!schema.componentStack() && !crafting(target) && output.isObject() && output.size() > (output.has("count") ? 2 : 1))
            throw new IllegalArgumentException("The target cannot encode this output's extra metadata");
        if (!schema.componentStack() && COOKING.contains(target) && count != 1)
            throw new IllegalArgumentException("Cooking produces one item. Set the output count to 1 before converting.");
        root.put("type", target);
        root.remove(List.of("key", "pattern", "ingredients", "ingredient", "count"));
        if (!COOKING.contains(target)) {
            removeProperty(root, "cookingtime", unmapped);
            removeProperty(root, "experience", unmapped);
        } else {
            if (!root.has("cookingtime")) root.put("cookingtime", target.equals("minecraft:smelting") ? 200 :
                    target.equals("minecraft:campfire_cooking") ? 600 : 100);
            if (!root.has("experience")) root.put("experience", 0.0);
        }
        if (!(crafting(source) && crafting(target) || COOKING.contains(source) && COOKING.contains(target)))
            removeProperty(root, "category", unmapped);
        if (!SHAPED.equals(target)) removeProperty(root, "show_notification", unmapped);
        String converted = root.toString();
        if (SHAPED.equals(target)) {
            final var grid = new ArrayList<>(Collections.nCopies(9, ""));
            for (int index = 0; index < inputs.size(); index++) grid.set(index, inputs.get(index));
            converted = forms.shaped(converted, grid);
        } else if (SHAPELESS.equals(target)) {
            converted = forms.shapeless(converted, inputs);
        } else {
            final int keep = inputs.size() == 1 ? 0 : keepInput;
            converted = forms.patch(converted, "ingredient", inputs.get(keep));
            for (int index = 0; index < inputs.size(); index++)
                if (index != keep) unmapped.add("Input " + (index + 1) + " · " + inputs.get(index));
            if (!schema.componentStack() && COOKING.contains(target)) return new Preview(forms.patch(converted, "result", '"' + item.toString() + '"'), unmapped);
        }
        return new Preview(forms.result(converted, item, count), unmapped);
    }

    private void removeProperty(final ObjectNode root, final String name, final List<String> unmapped) {
        final JsonNode value = root.remove(name);
        if (value != null) unmapped.add(name + " · " + value);
    }

    private boolean crafting(final String type) { return SHAPED.equals(type) || SHAPELESS.equals(type); }
    private boolean supported(final String type) { return crafting(type) || STONECUTTING.equals(type) || COOKING.contains(type); }

    private ObjectNode readObject(final String raw) {
        try {
            if (new ResourceJsonReader().read(raw) instanceof ObjectNode object) return object;
            throw new IllegalArgumentException("Recipe JSON must be an object");
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Invalid recipe JSON", invalid);
        }
    }
}
