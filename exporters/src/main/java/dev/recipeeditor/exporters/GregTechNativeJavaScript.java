package dev.recipeeditor.exporters;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeExporter;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;

import java.util.Set;

import static dev.recipeeditor.exporters.GregTechBuilder.*;

/** The Forge 1.20.1 GTCEu 7.5.3 GTRecipeSchema contract. */
final class GregTechNativeJavaScript {
  private static final Set<String> FIELDS = Set.of("type", "category", "duration", "inputs", "outputs", "tickInputs",
      "tickOutputs", "recipeConditions", "data", "inputChanceLogics", "outputChanceLogics", "tickInputChanceLogics",
      "tickOutputChanceLogics", "groupColor");
  private static final Set<String> LOGICS = Set.of("or", "and", "xor", "first");

  boolean applies(final ExportContext context) {
    return context.modpack().minecraftVersion().value().equals("1.20.1")
        && context.modpack().loader().type().name().equals("FORGE")
        && context.modVersion("gtceu").equals("7.5.3")
        && context.kubeJsVersion().equals("2001.6.5-build.26");
  }

  String generate(final RecipeDefinition definition, final ResourceLocation id,
                  final RecipeChangeType operation, final ExportContext context) {
    final var recipe = new ExportText().json(definition.rawJson());
    final var type = ResourceLocation.parse(id(recipe.path("type"), "type"));
    if (definition.type().location().filter(type::equals).isEmpty())
      throw unsupported("type", "draft type does not match the encoded machine " + type);
    final String removal = "    event.remove({id: " + quote(id.toString()) + "});\n";
    if (operation == RecipeChangeType.DELETE) return removal;
    final String schema = context.gregTechSchemas().get(type.toString());
    if ("ABSENT".equals(schema) || (!type.namespace().equals("gtceu") && !"OBSERVED".equals(schema)))
      throw unsupported("type", "GT KubeJS schema is not available for " + type);
    final String prefix = type.path() + "/";
    if (!id.equals(definition.id()) || id.namespace().equals("minecraft") || !id.path().startsWith(prefix)
        || id.path().length() == prefix.length())
      throw unsupported("id", "the schema must recreate the exact recipe ID " + id + " with prefix " + prefix);
    fields(recipe, FIELDS, "recipe");
    if (recipe.has("groupColor")) integer(recipe.get("groupColor"), -1, -1, "groupColor");
    final var builder = new GregTechBuilder();
    builder.start(type, GregTechRecipeExporter.builderArgument(type, id));
    final var ingredients = new GregTechIngredientEmitter(builder);
    ingredients.emit(recipe.path("inputs"), "inputs", true, false);
    final boolean output = ingredients.emit(recipe.path("outputs"), "outputs", false, false);
    ingredients.emit(recipe.path("tickInputs"), "tickInputs", true, true);
    final boolean tickOutput = ingredients.emit(recipe.path("tickOutputs"), "tickOutputs", false, true);
    if (!output && !tickOutput) throw unsupported("outputs", "no serializable output");
    chanceLogic(builder, recipe.path("inputChanceLogics"), "Input", false);
    chanceLogic(builder, recipe.path("outputChanceLogics"), "Output", false);
    chanceLogic(builder, recipe.path("tickInputChanceLogics"), "Input", true);
    chanceLogic(builder, recipe.path("tickOutputChanceLogics"), "Output", true);
    builder.call("duration", Long.toString(integer(recipe.path("duration"), 1, Integer.MAX_VALUE, "duration")));
    if (recipe.has("category")) builder.call("category", quote(id(recipe.get("category"), "category")));
    final var conditions = new GregTechConditionEmitter(builder);
    conditions.data(recipe.path("data"));
    conditions.emit(recipe.path("recipeConditions"), context);
    return (operation == RecipeChangeType.UPDATE ? removal : "") + builder.finish();
  }

  private void chanceLogic(final GregTechBuilder builder, final JsonNode logic, final String role, final boolean tick) {
    if (logic.isMissingNode()) return;
    final String path = (tick ? "tick" + role : role.toLowerCase(java.util.Locale.ROOT)) + "ChanceLogics";
    fields(logic, Set.of("item", "fluid"), path);
    for (final var capability : java.util.List.of("item", "fluid")) {
      if (!logic.has(capability)) continue;
      final String value = string(logic.get(capability), path + "." + capability);
      if (!LOGICS.contains(value)) throw unsupported(path + "." + capability, "unknown logic " + value);
      if (tick) builder.call("chancedTick" + role + "Logic", quote(capability), quote(value));
      else builder.call("chanced" + (capability.equals("item") ? "Item" : "Fluid") + role + "Logic", quote(value));
    }
  }
}
