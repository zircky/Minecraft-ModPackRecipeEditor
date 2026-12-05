package dev.recipeeditor.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeSlotContent;
import dev.recipeeditor.recipeengine.RecipeSlotState;
import dev.recipeeditor.recipeengine.editor.RecipeFormService;
import dev.recipeeditor.recipeengine.editor.VanillaStackFormat;
import dev.recipeeditor.registry.ResourceJsonReader;

import java.io.IOException;
import java.util.*;

/** Serializer contracts exercised by the 1.21.1 NeoForge snapshot. */
public record AdditionalRecipeSchema(String type, String version, String runtimeType, String runtimeClass, Kind kind,
                                     List<Field> fields, List<String> properties) {
  public enum Kind { SPECIAL, DIRECT, SHAPED, NESTED_SHAPED }
  public enum Value { EXACT, INGREDIENT, INGREDIENTS, STACK, GRID }
  public record Field(String name, Value value, boolean output) {}

  public static final List<String> CATEGORIES = List.of("misc", "building", "redstone", "equipment");
  private static final String CRAFTING = "minecraft:crafting";
  private static final String SMITHING = "minecraft:smithing";
  private static final Map<String, AdditionalRecipeSchema> SCHEMAS = catalog();

  private static Map<String, AdditionalRecipeSchema> catalog() {
    final var entries = new LinkedHashMap<String, AdditionalRecipeSchema>();
    final String vanilla = "net.minecraft.world.item.crafting.";
    Map.of("crafting_special_bannerduplicate", "BannerDuplicateRecipe",
        "crafting_special_bookcloning", "BookCloningRecipe", "crafting_decorated_pot", "DecoratedPotRecipe",
        "crafting_special_repairitem", "RepairItemRecipe", "crafting_special_shielddecoration", "ShieldDecorationRecipe",
        "crafting_special_shulkerboxcoloring", "ShulkerBoxColoring", "crafting_special_suspiciousstew", "SuspiciousStewRecipe",
        "crafting_special_tippedarrow", "TippedArrowRecipe").forEach((id, clazz) ->
        special(entries, "minecraft:" + id, "", vanilla + clazz));
    final String backpacks = "net.p3pp3rf1y.sophisticatedbackpacks.crafting.";
    final String core = "net.p3pp3rf1y.sophisticatedcore.crafting.";
    final String twilight = "twilightforest.item.recipe.";
    special(entries, "sophisticatedbackpacks:backpack_dye", "3.26.23", backpacks + "BackpackDyeRecipe");
    special(entries, "sophisticatedcore:ender_linker_endpoint", "1.5.44", core + "EnderLinkerEndpointRecipe");
    special(entries, "sophisticatedcore:ender_linker_clear", "1.5.44", core + "EnderLinkerClearRecipe");
    special(entries, "sophisticatedcore:upgrade_clear", "1.5.44", core + "UpgradeClearRecipe");
    special(entries, "twilightforest:casket_repair_recipe", "4.8.3345", twilight + "CasketRepairRecipe");
    special(entries, "twilightforest:emperors_cloth_recipe", "4.8.3345", twilight + "EmperorsClothRecipe");
    add(entries, "ae2:quartz_cutting", "19.2.20", CRAFTING, "appeng.recipes.quartzcutting.QuartzCuttingRecipe",
        Kind.DIRECT, List.of(), field("ingredients", Value.INGREDIENTS), result("result", Value.STACK));
    add(entries, "ae2:transform", "19.2.20", "ae2:transform", "appeng.recipes.transform.TransformRecipe",
        Kind.DIRECT, List.of("circumstance"), field("ingredients", Value.INGREDIENTS), result("result", Value.STACK));
    add(entries, "ae2:storage_cell_upgrade", "19.2.20", CRAFTING, "appeng.recipes.game.StorageCellUpgradeRecipe",
        Kind.DIRECT, List.of(), field("input_cell", Value.EXACT), field("input_component", Value.EXACT),
        result("result_cell", Value.EXACT), result("result_component", Value.EXACT));
    add(entries, "sophisticatedbackpacks:basic_backpack", "3.26.23", CRAFTING, backpacks + "BasicBackpackRecipe",
        Kind.SHAPED, List.of("category"), field("grid", Value.GRID), result("result", Value.STACK));
    add(entries, "sophisticatedbackpacks:backpack_upgrade", "3.26.23", CRAFTING, backpacks + "BackpackUpgradeRecipe",
        Kind.SHAPED, List.of("category"), field("grid", Value.GRID), result("result", Value.STACK));
    add(entries, "sophisticatedbackpacks:smithing_backpack_upgrade", "3.26.23", SMITHING,
        backpacks + "SmithingBackpackUpgradeRecipe", Kind.DIRECT, List.of(), field("template", Value.INGREDIENT),
        field("base", Value.INGREDIENT), field("addition", Value.INGREDIENT), result("result", Value.STACK));
    add(entries, "twilightforest:travellers_gear_modifier_shaped_recipe", "4.8.3345", CRAFTING,
        twilight + "travellers.TravellersGearModifierShapedRecipe", Kind.NESTED_SHAPED, List.of("modifier_key", "is_rotated"),
        field("grid", Value.GRID));
    add(entries, "twilightforest:no_template_smithing", "4.8.3345", SMITHING, twilight + "NoTemplateSmithingRecipe",
        Kind.DIRECT, List.of("additional_data"), field("base", Value.INGREDIENT), field("addition", Value.INGREDIENT));
    add(entries, "twilightforest:scepter_repair", "4.8.3345", CRAFTING, twilight + "ScepterRepairRecipe",
        Kind.DIRECT, List.of("durability"), field("scepter", Value.EXACT), field("repair_ingredients", Value.INGREDIENTS));
    return Collections.unmodifiableMap(entries);
  }

  private static Field field(final String name, final Value value) { return new Field(name, value, false); }
  private static Field result(final String name, final Value value) { return new Field(name, value, true); }
  private static void special(final Map<String, AdditionalRecipeSchema> entries, final String type, final String version,
                              final String clazz) {
    add(entries, type, version, CRAFTING, clazz, Kind.SPECIAL, List.of("category"));
  }
  private static void add(final Map<String, AdditionalRecipeSchema> entries, final String type, final String version,
                          final String runtimeType, final String clazz, final Kind kind, final List<String> properties,
                          final Field... fields) {
    entries.put(type, new AdditionalRecipeSchema(type, version, runtimeType, clazz, kind, List.of(fields), properties));
  }

  public static Optional<AdditionalRecipeSchema> find(final String type) { return Optional.ofNullable(SCHEMAS.get(type)); }
  public static Collection<AdditionalRecipeSchema> all() { return SCHEMAS.values(); }

  public Optional<Field> field(final String name) {
    return fields.stream().filter(field -> field.name().equals(name)).findFirst();
  }

  public String template() {
    final var root = JsonNodeFactory.instance.objectNode().put("type", type);
    if (properties.contains("category")) root.put("category", "misc");
    if (properties.contains("is_rotated")) root.put("is_rotated", false);
    if (properties.contains("additional_data")) root.putObject("additional_data");
    for (final var field : fields) {
      if (field.value() == Value.INGREDIENTS) root.putArray(field.name());
      if (field.value() == Value.GRID) {
        final var grid = kind == Kind.NESTED_SHAPED ? root.putObject("pattern") : root;
        grid.putArray("pattern");
        grid.putObject("key");
      }
    }
    return root.toString();
  }

  boolean accepts(final JsonNode root, final boolean complete) {
    if (!type.equals(root.path("type").asText())) return false;
    if (!checkProperties(root, complete)) return false;
    for (final var field : fields) {
      final var value = root.path(field.name());
      if (field.value() == Value.GRID) {
        if (!validGrid(grid(root), complete)) return false;
      } else if (value.isMissingNode()) {
        if (complete) return false;
      } else if (!validField(field, value, complete)) return false;
    }
    return true;
  }

  private boolean checkProperties(final JsonNode root, final boolean complete) {
    for (final String name : properties) {
      final var value = root.path(name);
      if (value.isMissingNode()) {
        if (complete && Set.of("modifier_key", "durability", "additional_data").contains(name)) return false;
        continue;
      }
      final boolean valid = switch (name) {
        case "category" -> CATEGORIES.contains(value.asText());
        case "is_rotated" -> value.isBoolean();
        case "modifier_key" -> exact(value);
        case "durability" -> value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0;
        case "additional_data" -> value.isObject();
        case "circumstance" -> value.isObject() && (value.path("type").asText().equals("explosion")
            || value.path("type").asText().equals("fluid") && exact(value.path("tag")));
        default -> false;
      };
      if (!valid) return false;
    }
    return true;
  }

  private boolean validField(final Field field, final JsonNode node, final boolean complete) {
    return switch (field.value()) {
      case EXACT -> exact(node);
      case INGREDIENT -> ingredient(node);
      case INGREDIENTS -> node.isArray() && (!complete || !node.isEmpty()) && node.size() <= maxIngredients()
          && ingredients(node);
      case STACK -> node.isObject() && exact(node.path("id"))
          && (!node.has("count") || node.path("count").isIntegralNumber() && node.path("count").canConvertToInt()
              && node.path("count").intValue() > 0 && node.path("count").intValue() <= 99)
          && (!node.has("components") || node.path("components").isObject());
      case GRID -> false;
    };
  }

  private boolean ingredient(final JsonNode node) {
    if (node.isArray()) return !node.isEmpty() && ingredients(node);
    if (!node.isObject()) return false;
    return RecipeSlotContent.parse(node.toString()).state() == RecipeSlotState.FILLED;
  }

  private boolean ingredients(final JsonNode array) {
    for (final var node : array) if (!ingredient(node)) return false;
    return true;
  }

  private boolean exact(final JsonNode node) {
    if (!node.isTextual()) return false;
    try { return !ResourceLocation.parse(node.asText()).toString().equals("minecraft:air"); }
    catch (IllegalArgumentException badId) { return false; }
  }

  private boolean validGrid(final JsonNode grid, final boolean complete) {
    final var pattern = grid.path("pattern");
    final var keys = grid.path("key");
    if (!pattern.isArray() || !keys.isObject() || pattern.size() > 3) return false;
    if (pattern.isEmpty()) return !complete && keys.isEmpty();
    final var symbols = new HashSet<String>();
    final int width = pattern.get(0).asText().length();
    if (width < 1 || width > 3) return false;
    for (final var row : pattern) {
      if (!row.isTextual() || row.asText().length() != width) return false;
      for (final char symbol : row.asText().toCharArray()) if (symbol != ' ') symbols.add(String.valueOf(symbol));
    }
    return !symbols.isEmpty() && symbols.size() == keys.size()
        && symbols.stream().allMatch(key -> keys.has(key) && ingredient(keys.get(key)));
  }

  private JsonNode grid(final JsonNode root) { return kind == Kind.NESTED_SHAPED ? root.path("pattern") : root; }

  public String value(final JsonNode root, final Field field, final int index) {
    final var node = root.path(field.name());
    return switch (field.value()) {
      case GRID -> forms().grid(grid(root).toString()).get(index);
      case EXACT -> node.isTextual() ? JsonNodeFactory.instance.objectNode().set("item", node).toString() : "";
      case INGREDIENTS -> node.has(index) ? node.get(index).toString() : "";
      default -> node.isMissingNode() ? "" : node.toString();
    };
  }

  public String replace(final String raw, final Field field, final int index, final String ingredient,
                        final ResourceLocation item, final int count) {
    final var root = object(raw);
    switch (field.value()) {
      case GRID -> {
        final var recipeGrid = grid(root);
        final var slots = new ArrayList<>(forms().grid(recipeGrid.toString()));
        slots.set(index, ingredient);
        final var updated = object(forms().shaped(recipeGrid.toString(), slots));
        if (kind == Kind.NESTED_SHAPED) root.set("pattern", updated);
        else { root.set("key", updated.get("key")); root.set("pattern", updated.get("pattern")); }
      }
      case EXACT -> root.put(field.name(), item.toString());
      case INGREDIENT -> root.set(field.name(), read(ingredient));
      case INGREDIENTS -> {
        final var list = root.withArray(field.name());
        if (ingredient.isEmpty() && index < list.size()) list.remove(index);
        else if (index == list.size()) list.add(read(ingredient));
        else list.set(index, read(ingredient));
      }
      case STACK -> {
        final var stack = root.withObjectProperty(field.name());
        if (!stack.isEmpty() && !stack.path("id").asText().equals(item.toString())
            && stack.properties().stream().anyMatch(entry -> !Set.of("id", "count").contains(entry.getKey())))
          throw new IllegalArgumentException("Remove the previous stack's extra data in Raw JSON before changing the item.");
        stack.put("id", item.toString()).put("count", count);
      }
    }
    if (!accepts(root, false)) throw new IllegalArgumentException("Value does not match " + type);
    return root.toString();
  }

  public String replaceProperty(final String raw, final String property, final String value) {
    if (!properties.contains(property)) throw new IllegalArgumentException("Unknown property");
    final var root = object(raw);
    if (property.equals("category") || property.equals("modifier_key")) root.put(property, value);
    else if (property.equals("circumstance") && value.isBlank()) root.remove(property);
    else root.set(property, read(value));
    if (!accepts(root, false)) throw new IllegalArgumentException("Invalid " + property);
    return root.toString();
  }

  int slots(final JsonNode root, final Field field) {
    return switch (field.value()) {
      case GRID -> 9;
      case INGREDIENTS -> Math.min(maxIngredients(), root.path(field.name()).size() + 1);
      default -> 1;
    };
  }

  private int maxIngredients() { return type.equals("ae2:quartz_cutting") ? 9 : Integer.MAX_VALUE; }

  private RecipeFormService forms() { return new RecipeFormService(VanillaStackFormat.COMPONENT_STACK); }
  public ObjectNode object(final String raw) {
    if (read(raw) instanceof ObjectNode root) return root;
    throw new IllegalArgumentException("Expected a recipe object");
  }
  private JsonNode read(final String raw) {
    try { return new ResourceJsonReader().read(raw); }
    catch (IOException invalid) { throw new IllegalArgumentException("Invalid JSON", invalid); }
  }
}
