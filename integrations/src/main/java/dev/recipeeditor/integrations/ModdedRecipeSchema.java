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
  public static final String CHARGER = "ae2:charger";
  public static final String CRAFTING_UNIT_TRANSFORM = "ae2:crafting_unit_transform";
  public static final String UPGRADE_ITEM = "upgrade_item";
  public static final String UPGRADED_BLOCK = "upgraded_block";
  public static final String INSCRIBER = "ae2:inscriber";
  public static final String INSCRIBER_NEOFORGE_PROJECTION = "ae2-inscriber-neoforge-1.21.1";
  public static final List<String> INSCRIBER_SLOTS = List.of("top", "middle", "bottom");
  public static final List<String> INSCRIBER_MODES = List.of("inscribe", "press");
  private static final List<ModdedRecipeSchema> SCHEMAS = java.util.stream.Stream.concat(java.util.stream.Stream.of(
      new ModdedRecipeSchema("ad_astra:alloying", "1.15.21", "ingredients", 2, "id", "count", List.of("cookingtime", "energy")),
      new ModdedRecipeSchema("ad_astra:compressing", "1.15.21", "ingredient", 1, "id", "count", List.of("cookingtime", "energy")),
      new ModdedRecipeSchema("ad_astra:cryo_freezing", "1.15.21", "ingredient", 1, "fluid", "millibuckets", List.of("cookingtime", "energy")),
      new ModdedRecipeSchema(CHARGER, "15.4.12", "ingredient", 1, "item", "", List.of()),
      new ModdedRecipeSchema(CHARGER, "19.2.20", "ingredient", 1, "id", "count", List.of()),
      new ModdedRecipeSchema(CRAFTING_UNIT_TRANSFORM, "19.2.20", UPGRADE_ITEM, 1, UPGRADED_BLOCK, "", List.of()),
      new ModdedRecipeSchema(INSCRIBER, "15.4.12", "ingredients", 3, "item", "count", List.of()),
      new ModdedRecipeSchema(INSCRIBER, "19.2.20", "ingredients", 3, "id", "count", List.of()),
      new ModdedRecipeSchema(EntropyRecipeSchema.TYPE, "15.4.12", "input", 2, "item", "count", List.of()),
      new ModdedRecipeSchema(EntropyRecipeSchema.TYPE, "19.2.20", "input", 2, "id", "count", List.of()),
      new ModdedRecipeSchema(StorageCellDisassemblySchema.TYPE, "19.2.20", StorageCellDisassemblySchema.CELL,
          1, "id", "count", List.of())), AdditionalRecipeSchema.all().stream().map(schema ->
      new ModdedRecipeSchema(schema.type(), schema.version(), "", 0, "id", "count", List.of()))).toList();

  public ModdedRecipeSchema {
    numericProperties = List.copyOf(numericProperties);
  }

  public static Optional<ModdedRecipeSchema> find(final String type, final String raw) {
    return find(SCHEMAS, type, raw);
  }

  public static Optional<ModdedRecipeSchema> find(final String type, final String raw,
      final dev.recipeeditor.integrations.api.IntegrationContext context) {
    return find(candidates(context), type, raw);
  }

  private static Optional<ModdedRecipeSchema> find(final List<ModdedRecipeSchema> schemas, final String type, final String raw) {
    return schemas.stream().filter(schema -> schema.type().equals(type))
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
    return platform(minecraft, loader) && (modId().equals("minecraft") || this.modVersion.equals(modVersion));
  }

  private boolean platform(String minecraft, dev.recipeeditor.core.importing.ModLoaderType loader) {
    if (additional().isPresent() || craftingUnitTransform()
        || (inscriber() || entropy() || storageCellDisassembly() || charger()) && resultId.equals("id"))
      return minecraft.equals("1.21.1") && loader == dev.recipeeditor.core.importing.ModLoaderType.NEOFORGE;
    return minecraft.equals("1.20.1") && loader == dev.recipeeditor.core.importing.ModLoaderType.FORGE;
  }

  // Existing data can prove the shape. Blank templates still require the known authoring profile.
  private static List<ModdedRecipeSchema> candidates(dev.recipeeditor.integrations.api.IntegrationContext context) {
    return SCHEMAS.stream().filter(schema -> schema.modId().equals("minecraft") || context.mods().containsKey(schema.modId()))
        .filter(schema -> schema.platform(context.minecraftVersion(), context.loader())).toList();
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

  public boolean inscriber() {
    return type.equals(INSCRIBER);
  }

  public boolean charger() {
    return type.equals(CHARGER);
  }

  public boolean craftingUnitTransform() {
    return type.equals(CRAFTING_UNIT_TRANSFORM);
  }

  public boolean entropy() {
    return type.equals(EntropyRecipeSchema.TYPE);
  }

  public boolean storageCellDisassembly() {
    return type.equals(StorageCellDisassemblySchema.TYPE);
  }

  public List<String> modes() {
    return inscriber() ? INSCRIBER_MODES : entropy() ? EntropyRecipeSchema.MODES : List.of();
  }

  public Optional<String> emptyDraft() {
    if (additional().isPresent()) return additional().map(AdditionalRecipeSchema::template);
    if (charger()) return Optional.of("{\"type\":\"ae2:charger\",\"result\":{}}");
    if (craftingUnitTransform()) return Optional.of("{\"type\":\"ae2:crafting_unit_transform\"}");
    if (inscriber()) return Optional.of("{\"type\":\"ae2:inscriber\",\"mode\":\"inscribe\",\"ingredients\":{},\"result\":{}}");
    if (entropy()) return Optional.of("{\"type\":\"ae2:entropy\",\"mode\":\"heat\",\"input\":{},\"output\":{}}");
    if (storageCellDisassembly()) return Optional.of(new StorageCellDisassemblySchema().emptyDraft());
    return Optional.empty();
  }

  public static Optional<String> neoForgeProjection(final String type) {
    if (AdditionalRecipeSchema.find(type).isPresent()) return Optional.of("verified-special-1.21.1");
    return switch (type) {
      case CHARGER -> Optional.of("ae2-charger-neoforge-1.21.1");
      case CRAFTING_UNIT_TRANSFORM -> Optional.of("ae2-crafting-unit-transform-neoforge-1.21.1");
      case INSCRIBER -> Optional.of(INSCRIBER_NEOFORGE_PROJECTION);
      case EntropyRecipeSchema.TYPE -> Optional.of("ae2-entropy-neoforge-1.21.1");
      case StorageCellDisassemblySchema.TYPE -> Optional.of("ae2-storage-cell-disassembly-neoforge-1.21.1");
      default -> Optional.empty();
    };
  }

  public static Optional<ModdedRecipeSchema> editable(final dev.recipeeditor.recipeengine.RecipeDefinition recipe,
                                                       final dev.recipeeditor.integrations.api.IntegrationContext context) {
    return candidates(context).stream().filter(schema -> schema.type().equals(recipe.type().displayId()))
        .filter(schema -> {
          try {
            final var root = schema.object(recipe.rawJson());
            return schema.acceptsDraft(root);
          } catch (IllegalArgumentException invalid) {
            return false;
          }
        }).findFirst();
  }

  public boolean matches(final JsonNode root) {
    final var additional = additional();
    if (additional.isPresent()) return additional.get().accepts(root, true);
    if (entropy()) return new EntropyRecipeSchema().complete(root, resultId);
    if (storageCellDisassembly()) return new StorageCellDisassemblySchema().complete(root);
    final var inputs = root.path(inputField);
    final var result = root.path("result");
    if (charger()) return chargerDraft(root) && root.has(inputField) && validExactId(result.path(resultId));
    if (craftingUnitTransform()) return craftingUnitDraft(root) && root.has(UPGRADE_ITEM) && root.has(UPGRADED_BLOCK);
    if (inscriber()) return inscriberDraft(root) && ingredient(inputs.path("middle")) && result.path(resultId).isTextual()
        && !ResourceLocation.parse(result.path(resultId).asText()).toString().equals("minecraft:air")
        && (!result.has("count") || positiveInt(result.path("count")));
    return root.path("type").asText().equals(type)
        && (inputCount == 1 ? inputs.isObject() || inputs.isArray() && !inputs.isEmpty() : inputs.isArray() && inputs.size() == inputCount)
        && result.path(resultId).isTextual()
        && !ResourceLocation.parse(result.path(resultId).asText()).toString().equals("minecraft:air")
        && (resultAmount.isEmpty() || positiveInt(result.path(resultAmount)))
        && numericProperties.stream().allMatch(name -> positiveInt(root.path(name)));
  }

  private boolean chargerDraft(final JsonNode root) {
    final var result = root.path("result");
    return type.equals(root.path("type").asText()) && result.isObject()
        && (!root.has(inputField) || ingredient(root.path(inputField)))
        && !result.has(resultId.equals("id") ? "item" : "id")
        && (!result.has(resultId) || validExactId(result.path(resultId)))
        && (!result.has("count") || positiveInt(result.path("count"))
            && result.path("count").asInt() <= (resultAmount.isEmpty() ? 1 : 99))
        && (!result.has("components") || result.path("components").isObject());
  }

  private boolean craftingUnitDraft(final JsonNode root) {
    return type.equals(root.path("type").asText())
        && (!root.has(UPGRADE_ITEM) || validExactId(root.path(UPGRADE_ITEM)))
        && (!root.has(UPGRADED_BLOCK) || validExactId(root.path(UPGRADED_BLOCK)));
  }

  private boolean validExactId(final JsonNode node) {
    return node.isTextual() && !ResourceLocation.parse(node.asText()).toString().equals("minecraft:air");
  }

  public String replaceCraftingUnitPart(final String raw, final String slot, final ResourceLocation id) {
    if (!craftingUnitTransform() || !slot.equals(UPGRADE_ITEM) && !slot.equals(UPGRADED_BLOCK)
        || id.toString().equals("minecraft:air"))
      throw new IllegalArgumentException("Choose an exact upgrade item or result block");
    return editable(raw).put(slot, id.toString()).toString();
  }

  private boolean inscriberDraft(final JsonNode root) {
    if (!root.path("type").asText().equals(type) || !INSCRIBER_MODES.contains(root.path("mode").asText())
        || !root.path(inputField).isObject() || !root.path("result").isObject()) return false;
    final var result = root.path("result");
    if (result.has(resultId.equals("id") ? "item" : "id")) return false;
    return INSCRIBER_SLOTS.stream().allMatch(key -> !root.path(inputField).has(key) || ingredient(root.path(inputField).path(key)));
  }

  private static boolean ingredient(final JsonNode node) {
    if (node.isArray()) {
      if (node.isEmpty()) return false;
      for (final var entry : node) if (!entry.isObject() || !ingredient(entry)) return false;
      return true;
    }
    if (!node.isObject() || node.size() != 1 || !node.path("item").isTextual() && !node.path("tag").isTextual()) return false;
    ResourceLocation.parse(node.elements().next().asText());
    return true;
  }

  public String replaceInscriberInput(final String raw, final String slot, final String ingredient) {
    if (!inscriber() || !INSCRIBER_SLOTS.contains(slot)) throw new IllegalArgumentException("Unknown Inscriber slot");
    final var root = editable(raw);
    final var inputs = (ObjectNode) root.get(inputField);
    if (ingredient == null) inputs.remove(slot);
    else {
      final var value = object(ingredient);
      if (!ingredient(value)) throw new IllegalArgumentException("Choose an item or item tag");
      inputs.set(slot, value);
    }
    return root.toString();
  }

  public String replaceMode(final String raw, final String mode) {
    if (!modes().contains(mode)) throw new IllegalArgumentException("Invalid recipe processing mode");
    return editable(raw).put("mode", mode).toString();
  }

  public String replaceEntropySlot(final String raw, final EntropyRecipeSchema.Slot slot, final int index,
      final ResourceLocation id, final int count) {
    if (!entropy()) throw new IllegalArgumentException("Expected AE2 Entropy recipe");
    final var root = editable(raw);
    new EntropyRecipeSchema().replace(root, slot, index, id, count, resultId);
    return root.toString();
  }

  public String replaceDisassemblySlot(final String raw, final String slot, final int index,
      final ResourceLocation id, final int count) {
    if (!storageCellDisassembly()) throw new IllegalArgumentException("Expected AE2 Storage Cell Disassembly");
    final var root = editable(raw);
    new StorageCellDisassemblySchema().replace(root, slot, index, id, count);
    return root.toString();
  }

  private boolean positiveInt(final JsonNode node) {
    return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() > 0;
  }

  public String replaceInput(final String raw, final int index, final String ingredient) {
    final var value = charger() ? read(ingredient) : object(ingredient);
    if (charger() ? !ingredient(value)
        : value.size() != 1 || !value.path("item").isTextual() && !value.path("tag").isTextual())
      throw new IllegalArgumentException("Choose a valid item or item tag");
    final var root = editable(raw);
    if (inputCount == 1) {
      if (index != 0) throw new IllegalArgumentException("Unknown ingredient slot");
      root.set(inputField, value);
    } else root.withArray(inputField).set(index, value);
    return root.toString();
  }

  public String replaceOutput(final String raw, final ResourceLocation item, final int count) {
    if (count < 1 || resultAmount.isEmpty() && count != 1 || charger() && count > 99)
      throw new IllegalArgumentException("Unsupported result count");
    final var root = editable(raw);
    final var result = (ObjectNode) root.get("result");
    final int stackFields = (result.has(resultId) ? 1 : 0) + (!resultAmount.isEmpty() && result.has(resultAmount) ? 1 : 0);
    if ((!result.has(resultId) || !ResourceLocation.parse(result.path(resultId).asText()).equals(item)) && result.size() > stackFields)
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
    if (!acceptsDraft(root)) throw new IllegalArgumentException("Recipe no longer matches the confirmed schema");
    return root;
  }

  private boolean acceptsDraft(final JsonNode root) {
    final var additional = additional();
    if (additional.isPresent()) return additional.get().accepts(root, false);
    if (charger()) return chargerDraft(root);
    if (craftingUnitTransform()) return craftingUnitDraft(root);
    if (inscriber()) return inscriberDraft(root);
    if (entropy()) return new EntropyRecipeSchema().draft(root, resultId);
    if (storageCellDisassembly()) return new StorageCellDisassemblySchema().draft(root);
    return matches(root);
  }

  public Optional<AdditionalRecipeSchema> additional() {
    return AdditionalRecipeSchema.find(type);
  }

  private ObjectNode object(final String raw) {
    if (read(raw) instanceof ObjectNode node) return node;
    throw new IllegalArgumentException("Expected recipe JSON object");
  }

  private JsonNode read(final String raw) {
    try {
      return new ResourceJsonReader().read(raw);
    } catch (java.io.IOException invalid) {
      throw new IllegalArgumentException("Invalid recipe JSON", invalid);
    }
  }
}
