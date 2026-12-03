package dev.recipeeditor.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.ResourceJsonReader;

import java.util.List;
import java.util.Optional;

/** Exact JSON field contracts for serializers with confirmed authoring semantics. */
public record ModdedRecipeSchema(String type, int inputCount, List<String> numericProperties) {
  private static final List<ModdedRecipeSchema> SCHEMAS = List.of(
      new ModdedRecipeSchema("ad_astra:alloying", 2, List.of("cookingtime", "energy")));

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
        && "1.15.21".equals(modVersion);
  }

  public static Optional<ModdedRecipeSchema> editable(final dev.recipeeditor.recipeengine.RecipeDefinition recipe,
                                                       final dev.recipeeditor.integrations.api.IntegrationContext context) {
    return find(recipe.type().displayId(), recipe.rawJson()).filter(schema ->
        schema.supports(context.minecraftVersion(), context.loader(), context.mods().get("ad_astra")));
  }

  public boolean matches(final JsonNode root) {
    final var inputs = root.path("ingredients");
    final var result = root.path("result");
    return root.path("type").asText().equals(type) && inputs.isArray() && inputs.size() == inputCount
        && result.path("id").isTextual() && !ResourceLocation.parse(result.path("id").asText()).toString().equals("minecraft:air")
        && positiveInt(result.path("count")) && numericProperties.stream().allMatch(name -> positiveInt(root.path(name)));
  }

  private boolean positiveInt(final JsonNode node) {
    return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() > 0;
  }

  public String replaceInput(final String raw, final int index, final String ingredient) {
    final var value = object(ingredient);
    if (value.size() != 1 || !value.path("item").isTextual() && !value.path("tag").isTextual())
      throw new IllegalArgumentException("Choose one item or item tag");
    final var root = editable(raw);
    root.withArray("ingredients").set(index, value);
    return root.toString();
  }

  public String replaceOutput(final String raw, final ResourceLocation item, final int count) {
    if (count < 1) throw new IllegalArgumentException("Result count must be positive");
    final var root = editable(raw);
    final var result = (ObjectNode) root.get("result");
    if (!result.path("id").asText().equals(item.toString()) && result.size() > 2)
      throw new IllegalArgumentException("The result contains extra stack data. Use Raw JSON to replace that item.");
    result.put("id", item.toString());
    result.put("count", count);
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
