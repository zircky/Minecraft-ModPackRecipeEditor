package dev.recipeeditor.integrations;

import dev.recipeeditor.recipeengine.RecipeParser;
import dev.recipeeditor.recipeengine.editor.VanillaStackFormat;
import java.util.List;
public final class Vanilla1201Parsers {
    public List<RecipeParser> parsers() { return parsers(VanillaStackFormat.LEGACY_STACK); }
    public List<RecipeParser> parsers(final VanillaStackFormat schema) {
        return List.of(new ShapedRecipeParser(schema),new ShapelessRecipeParser(schema),new CookingRecipeParser(schema),
            new StonecuttingRecipeParser(schema),new SmithingRecipeParser(schema));
    }
}
