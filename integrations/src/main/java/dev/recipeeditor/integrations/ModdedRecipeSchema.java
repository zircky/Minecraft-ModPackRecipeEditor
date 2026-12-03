package dev.recipeeditor.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.ResourceJsonReader;

import java.util.List;
import java.util.Optional;

/** Exact JSON field contracts for serializers with confirmed authoring semantics. */
public record ModdedRecipeSchema(String type, String modVersion, String inputField, int inputCount,
                                 String resultId, String resultAmount, List<String> numericProperties) {
  private static final List<ModdedRecipeSchema> SCHEMAS = List.of(
      new ModdedRecipeSchema("ad_astra:alloying", "1.15.21", "ingredients", 2, "id", "count", List.of("cookingtime", "energy")),
      new ModdedRecipeSchema("ad_astra:compressing", "1.15.21", "ingredient", 1, "id", "count", List.of("cookingtime", "energy")),
      new ModdedRecipeSchema("ad_astra:cryo_freezing", "1.15.21", "ingredient", 1, "fluid", "millibuckets", List.of("cookingtime", "energy")),
      new ModdedRecipeSchema("ae2:charger", "15.4.12", "ingredient", 1, "item", "", List.of()));

  public ModdedRecipeSchema {
    numericProperties = List.copyOf(numericProperties);
  }

  public static Optional<ModdedRecipeSchema> find(final String type, final String raw) {
    return SCHEMAS.stream().filter(schema -> schema.type().equals(type))
        .filter(schema -> {
          try {
            return schema.matches(schema.object(raw));
          } catch (IllegalArgumentException invalid) {
            return false;
          }
        }).findFirst();
  }

  public boolean supports(final String minecraft, final dev.recipeeditor.core.importing.ModLoaderType loader,
                          final String modVersion) {
    return minecraft.equals("1.20.1") && loader == dev.recipeeditor.core.importing.ModLoaderType.FORGE
        && this.modVersion.equals(modVersion);
  }

  public static boolean declared(final String type) {
    return SCHEMAS.stream().anyMatch(schema -> schema.type.equals(type));
  }

  public static List<ModdedRecipeSchema> available(final dev.recipeeditor.integrations.api.IntegrationContext context) {
    return SCHEMAS.stream().filter(schema -> schema.supports(context.minecraftVersion(), context.loader(),
        context.mods().get(schema.modId()))).toList();
  }

  public String modId() {
    return ResourceLocation.parse(type).namespace();
  }

  public boolean fluidOutput() {
    return resultId.equals("fluid");
  }

  public static Optional<ModdedRecipeSchema> editable(final dev.recipeeditor.recipeengine.RecipeDefinition recipe,
                                                       final dev.recipeeditor.integrations.api.IntegrationContext context) {
    return find(recipe.type().displayId(), recipe.rawJson()).filter(schema ->
        schema.supports(context.minecraftVersion(), context.loader(), context.mods().get(schema.modId())));
  }

  public boolean matches(final JsonNode root) {
    final var inputs = root.path(inputField);
    final var result = root.path("result");
    return root.path("type").asText().equals(type)
        && (inputCount == 1 ? inputs.isObject() || inputs.isArray() && !inputs.isEmpty() : inputs.isArray() && inputs.size() == inputCount)
        && result.path(resultId).isTextual()
        && !ResourceLocation.parse(result.path(resultId).asText()).toString().equals("minecraft:air")
        && (resultAmount.isEmpty() || positiveInt(result.path(resultAmount)))
        && numericProperties.stream().allMatch(name -> positiveInt(root.path(name)));
  }

  private boolean positiveInt(final JsonNode node) {
    return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() > 0;
  }

  public String replaceInput(final String raw, final int index, final String ingredient) {
    final var value = object(ingredient);
    if (value.size() != 1 || !value.path("item").isTextual() && !value.path("tag").isTextual())
      throw new IllegalArgumentException("Choose one item or item tag");
    final var root = editable(raw);
    if (inputCount == 1) {
      if (index != 0) throw new IllegalArgumentException("Unknown ingredient slot");
      root.set(inputField, value);
    } else root.withArray(inputField).set(index, value);
    return root.toString();
  }

  public String replaceOutput(final String raw, final ResourceLocation item, final int count) {
    if (count < 1 || resultAmount.isEmpty() && count != 1)
      throw new IllegalArgumentException("Unsupported result count");
    final var root = editable(raw);
    final var result = (ObjectNode) root.get("result");
    if (!result.path(resultId).asText().equals(item.toString()) && result.size() > (resultAmount.isEmpty() ? 1 : 2))
      throw new IllegalArgumentException("The result contains extra stack data. Use Raw JSON to replace that item.");
    result.put(resultId, item.toString());
    if (!resultAmount.isEmpty()) result.put(resultAmount, count);
    return root.toString();
  }

  public String replaceProperty(final String raw, final String field, final int value) {
    if (!numericProperties.contains(field) || value < 1)
      throw new IllegalArgumentException("Enter a positive integer for " + field);
    return editable(raw).put(field, value).toString();
  }

  private ObjectNode editable(final String raw) {
    final var root = object(raw);
    if (!matches(root)) throw new IllegalArgumentException("Recipe no longer matches the confirmed schema");
    return root;
  }

  private ObjectNode object(final String raw) {
    try {
      if (new ResourceJsonReader().read(raw) instanceof ObjectNode node) return node;
      throw new IllegalArgumentException("Expected recipe JSON object");
    } catch (java.io.IOException invalid) {
      throw new IllegalArgumentException("Invalid recipe JSON", invalid);
    }
  }
}
