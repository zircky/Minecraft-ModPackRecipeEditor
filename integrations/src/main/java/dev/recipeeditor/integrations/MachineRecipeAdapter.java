package dev.recipeeditor.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.api.ModdedRecipeAdapter;
import dev.recipeeditor.integrations.api.ModdedRecipeType;
import dev.recipeeditor.integrations.api.RecipeTypeCapabilities;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.*;
import dev.recipeeditor.registry.ResourceJsonReader;

import java.util.*;

/**
 * Explicit field contracts for installed serializers. Layout evidence does not grant authoring.
 */
public final class MachineRecipeAdapter implements ModdedRecipeAdapter {
  public static final String CREATE_MIXING = "create:mixing";

  private record Field(String key, Direction direction, SlotKind kind) {
  }

  private record Extracted(RecipeMachineLayout layout, List<IngredientDefinition> inputs, List<RecipeOutput> outputs) {
  }

  private final Map<ResourceLocation, List<Field>> schemas = new LinkedHashMap<>();

  MachineRecipeAdapter(final Set<String> types) {
    this();
    schemas.keySet().removeIf(id -> !types.contains(id.toString()));
  }

  public MachineRecipeAdapter() {
    this(true);
  }

  MachineRecipeAdapter(final boolean legacyTransform) {
    final var nuclear = fields("input", "output", "inputFluids", "outputFluids", "");
    add("nuclearcraft", "accelerator_coolant alloy_smelter analyzer assembler centrifuge chemical_reactor crystallizer decay_hastener electrolyzer extractor fission_boiling fission_reactor_controller fluid_enricher fluid_infuser fuel_reprocessor fusion_coolant fusion_core gas_scrubber heat_exchanger_controller ingot_former irradiator isotope_separator kugelblitz_chamber leacher manufactory melter msr_controller nc_ore_veins nuclear_blast pressurizer pump rock_crusher steam_turbine subatomic_liquifier supercooler turbine_controller", nuclear);
    add("nuclearcraft", "target_chamber collision_chamber decay_chamber", nuclear);
    add("bloodmagic", "altar alchemytable", fields("input", "output", "", "", ""));
    add("bloodmagic", "filteralchemytable", fields("input", "output", "", "", "filter"));
    add("bloodmagic", "arc arc_potion", fields("input", "output addedoutput", "inputFluid", "", "tool"));
    add("bloodmagic", "soulforge", fields("input0 input1 input2 input3", "output", "", "", ""));
    add("create", "crushing milling cutting pressing compacting mixing splashing haunting smoking blasting", fields("ingredients", "results", "", "", ""));
    add("mekanism", "sawing", fields("input", "mainOutput main_output secondaryOutput secondary_output", "", "", ""));
    add("bloodmagic", "flask_potioncycle flask_potioneffect flask_potionfill flask_potionlength flask_potionpotency flask_potiontransform flask_potionflasktransform livingdowngrade meteor", fields("input", "output", "", "", ""));
    add("ad_astra", "alloying compressing nasa_workbench space_station_recipe", fields("ingredient ingredients", "result", "", "", ""));
    add("ad_astra", "cryo_freezing", fields("ingredient", "", "", "result", ""));
    add("ad_astra", "oxygen_loading refining", fields("", "", "input", "result", ""));
    add("farmersdelight", "cooking cutting", fields("ingredients", "result", "", "", "tool"));
    add("ae2", "charger", fields("ingredient ingredients", "result", "", "", ""));
    if (legacyTransform) add("ae2", "transform", fields("ingredient ingredients", "result", "", "", ""));
    add("ae2", "crafting_unit_transform", List.of(new Field(ModdedRecipeSchema.UPGRADE_ITEM, Direction.INPUT, SlotKind.ITEM),
        new Field(ModdedRecipeSchema.UPGRADED_BLOCK, Direction.OUTPUT, SlotKind.BLOCK)));
    add("ae2", "inscriber", fields("", "result", "", "", ""));
    add("ae2", "storage_cell_disassembly", fields(StorageCellDisassemblySchema.CELL,
        StorageCellDisassemblySchema.OUTPUTS, "", "", ""));
    add("ae2", "entropy", List.of(new Field("input.block", Direction.INPUT, SlotKind.BLOCK),
        new Field("input.fluid", Direction.INPUT, SlotKind.FLUID), new Field("output.block", Direction.OUTPUT, SlotKind.BLOCK),
        new Field("output.fluid", Direction.OUTPUT, SlotKind.FLUID), new Field("output.drops", Direction.OUTPUT, SlotKind.ITEM)));
    add("cataclysm", "weapon_fusion amethyst_bless", fields("base addition ingredients", "result", "", "", ""));
    add("expatternprovider", "circuit_cutter", fields("item_input", "output", "fluid_input", "", ""));
    add("mythicbotany", "infuser", fields("ingredients", "output", "", "", ""));
    add("mythicbotany", "rune_ritual", fields("inputs", "outputs", "", "", "center"));
    add("extrabotany", "pedestal_smash", fields("input", "output", "", "", "smash_tools"));
    add("extrabotany", "omniviolet stonesia", fields("input", "", "", "", ""));
    add("sgjourney", "advanced_crystallizing crystallizing", fields("crystal_base primary_ingredient secondary_ingredient", "output", "input_fluid", "", ""));
    add("sgjourney", "naquadah_liquidizing naquadah_heavy_liquidizing", fields("ingredient", "", "input_fluid", "output_fluid", ""));
    add("ars_nouveau", "enchanting_apparatus imbuement crush enchantment armor_upgrade reactive_enchantment spell_write",
        fields("input reagent pedestalItems", "output", "", "", ""));
    add("ars_nouveau", "glyph", fields("inputItems", "", "", "", ""));
    add("ars_nouveau", "caster_tome scry_ritual dispel_entity summon_ritual", List.of());
    add("malum", "favor_of_the_void runeworking spirit_focusing spirit_infusion spirit_transmutation spirit_repair",
        fields("input primaryInput secondaryInput extra_items repairMaterial", "output", "", "", ""));
    add("botania", "orechid orechid_ignem marimorphosis", List.of(new Field("input", Direction.INPUT, SlotKind.BLOCK),
        new Field("output", Direction.OUTPUT, SlotKind.BLOCK)));
    add("botania", "pure_daisy state_copying_pure_daisy", List.of(new Field("input", Direction.INPUT, SlotKind.BLOCK),
        new Field("output", Direction.OUTPUT, SlotKind.BLOCK)));
    add("botania", "runic_altar runic_altar_head elven_trade", fields("ingredients", "output", "", "", ""));
    add("botania", "terra_plate", fields("ingredients", "result", "", "", ""));
  }

  private List<Field> fields(final String input, final String output, final String fluidsIn, final String fluidsOut, final String catalyst) {
    final var result = new ArrayList<Field>();
    fields(result, input, Direction.INPUT, SlotKind.ITEM);
    fields(result, output, Direction.OUTPUT, SlotKind.ITEM);
    fields(result, fluidsIn, Direction.INPUT, SlotKind.FLUID);
    fields(result, fluidsOut, Direction.OUTPUT, SlotKind.FLUID);
    fields(result, catalyst, Direction.AUXILIARY, SlotKind.ITEM);
    return List.copyOf(result);
  }

  private void fields(final List<Field> into, final String keys, final Direction direction, final SlotKind kind) {
    for (final String key : keys.split(" ")) if (!key.isBlank()) into.add(new Field(key, direction, kind));
  }

  private void add(final String mod, final String types, final List<Field> fields) {
    for (final String type : types.split(" ")) schemas.put(ResourceLocation.parse(mod + ":" + type), fields);
  }

  @Override
  public Map<ResourceLocation, ModdedRecipeType> types() {
    final var types = new LinkedHashMap<ResourceLocation, ModdedRecipeType>();
    schemas.keySet().forEach(id -> types.put(id, switch (id.toString()) {
      case "ad_astra:alloying" -> new ModdedRecipeType(id, Map.of("en_us", "Alloying", "ru_ru", "Получение сплавов"),
          Map.of("en_us", "Etrionic Blast Furnace", "ru_ru", "Этрионная доменная печь"));
      case "ad_astra:compressing" -> new ModdedRecipeType(id, Map.of("en_us", "Compressing", "ru_ru", "Сжатие"),
          Map.of("en_us", "Compressor", "ru_ru", "Компрессор"));
      case ModdedRecipeSchema.CHARGER -> new ModdedRecipeType(id, Map.of("en_us", "Charger", "ru_ru", "Зарядник"),
          Map.of("en_us", "Charger", "ru_ru", "Зарядник"));
      case ModdedRecipeSchema.CRAFTING_UNIT_TRANSFORM -> new ModdedRecipeType(id,
          Map.of("en_us", "Crafting Unit Transform", "ru_ru", "Улучшение блока автокрафта"), Map.of());
      case StorageCellDisassemblySchema.TYPE -> new ModdedRecipeType(id,
          Map.of("en_us", "Storage Cell Disassembly", "ru_ru", "Разборка ячеек хранения"), Map.of());
      default -> new ModdedRecipeType(id, Map.of(), Map.of());
    }));
    return types;
  }

  @Override
  public RecipeParseResult parse(final RecipeParseContext context) {
    final var data = extract(context.type(), context.rawJson(), true);
    final String type = context.type().displayId();
    final boolean entropy = type.equals(EntropyRecipeSchema.TYPE);
    final boolean disassembly = type.equals(StorageCellDisassemblySchema.TYPE);
    final boolean missingMixingSlots = type.equals(CREATE_MIXING)
        && (data.inputs().isEmpty() || data.outputs().isEmpty());
    final boolean invalid = missingMixingSlots || (entropy || disassembly || type.equals(ModdedRecipeSchema.INSCRIBER)
        || type.equals(ModdedRecipeSchema.CHARGER) || type.equals(ModdedRecipeSchema.CRAFTING_UNIT_TRANSFORM))
        && ModdedRecipeSchema.find(type, context.rawJson()).isEmpty();
    final var diagnostics = invalid ? List.of(new dev.recipeeditor.core.importing.ImportDiagnostic(
        dev.recipeeditor.core.importing.ScanStatus.ERROR, context.source().internalPath(), missingMixingSlots
        ? "Mixing requires at least one input and one result." : entropy
        ? "Entropy requires a valid block or fluid input, a heat/cool mode, and a block, fluid or item drop output."
        : disassembly ? "Storage Cell Disassembly requires an exact cell item and at least one valid recovered item stack."
        : type.equals(ModdedRecipeSchema.CHARGER) ? "Charger requires an ingredient and a valid result stack."
        : type.equals(ModdedRecipeSchema.CRAFTING_UNIT_TRANSFORM) ? "Crafting Unit Transform requires an upgrade item and a result block."
        : "Inscriber requires a valid middle ingredient, processing mode and output item.")) : List.<dev.recipeeditor.core.importing.ImportDiagnostic>of();
    final var recipe = new RecipeDefinition(context.id(), context.type(), data.inputs(), data.outputs(),
        new RecipeLayout(List.of(), Map.of(), Optional.of(data.layout())), List.of(), context.source(), context.rawJson(),
        invalid ? RecipeParseStatus.INVALID : RecipeParseStatus.PARTIALLY_PARSED, diagnostics);
    return new RecipeParseResult(recipe, diagnostics);
  }

  @Override
  public RecipeMachineLayout layout(final RecipeDefinition recipe) {
    return recipe.layout().machine().orElseGet(() -> extract(recipe.type(), recipe.rawJson(), true).layout());
  }

  @Override
  public RecipeTypeCapabilities capabilities(final RecipeDefinition recipe) {
    if (ModdedRecipeSchema.find(recipe.type().displayId(), recipe.rawJson()).isPresent())
      return new RecipeTypeCapabilities(Set.of(RecipeTypeCapabilities.Feature.CAN_VIEW,
          RecipeTypeCapabilities.Feature.CAN_EDIT, RecipeTypeCapabilities.Feature.CAN_EXPORT),
          "Confirmed serializer fields; editing requires a compatible mod version");
    return new RecipeTypeCapabilities(Set.of(RecipeTypeCapabilities.Feature.CAN_VIEW), "Documented fields only; authoring and export are unverified");
  }

  /**
   * Generic mode accepts only explicitly typed slot objects, never guesses a string's registry.
   */
  public Optional<RecipeMachineLayout> generic(final String json) {
    try {
      final var data = extract(new RecipeTypeDefinition("mre:generic"), json, true);
      return data.layout().groups().isEmpty() ? Optional.empty() : Optional.of(data.layout());
    } catch (RuntimeException invalid) {
      return Optional.empty();
    }
  }

  public Optional<RecipeDefinition> explicitLayout(final RecipeParseContext context) {
    try {
      final var data = extract(new RecipeTypeDefinition("mre:generic"), context.rawJson(), true);
      if (data.layout().groups().isEmpty()) return Optional.empty();
      return Optional.of(new RecipeDefinition(context.id(), context.type(), data.inputs(), data.outputs(),
          new RecipeLayout(List.of(), Map.of(), Optional.of(data.layout())), List.of(), context.source(), context.rawJson(),
          RecipeParseStatus.PARTIALLY_PARSED, List.of()));
    } catch (RuntimeException invalid) {
      return Optional.empty();
    }
  }

  private Extracted extract(final RecipeTypeDefinition type, final String raw, final boolean includeStages) {
    final JsonNode root;
    try {
      root = new ResourceJsonReader().read(raw);
    } catch (java.io.IOException e) {
      throw new IllegalArgumentException(e);
    }
    final var groups = new ArrayList<Group>();
    final var inputs = new ArrayList<IngredientDefinition>();
    final var outputs = new ArrayList<RecipeOutput>();
    final var properties = new LinkedHashMap<String, String>();
    final var handled = new HashSet<String>();
    final boolean entropy = type.displayId().equals(EntropyRecipeSchema.TYPE);
    final boolean disassembly = type.displayId().equals(StorageCellDisassemblySchema.TYPE);
    final boolean charger = type.displayId().equals(ModdedRecipeSchema.CHARGER);
    final boolean craftingUnit = type.displayId().equals(ModdedRecipeSchema.CRAFTING_UNIT_TRANSFORM);
    final var schema = type.location().map(schemas::get).orElse(null);
    final var fields = schema != null ? schema : List.of(new Field("inputs", Direction.INPUT, SlotKind.ITEM),
        new Field("outputs", Direction.OUTPUT, SlotKind.ITEM), new Field("catalysts", Direction.AUXILIARY, SlotKind.ITEM));
    for (final var field : fields) {
      if (charger && field.key().equals("ingredients")) continue;
      JsonNode value = root;
      for (final String part : field.key().split("\\.")) value = value.path(part);
      if (value.isMissingNode() && !entropy && !disassembly && !charger && !craftingUnit) continue;
      final var slots = new ArrayList<Slot>();
      final var nodes = new ArrayList<JsonNode>();
      if (value.isArray() && !charger) value.forEach(nodes::add);
      else if (!value.isMissingNode()) nodes.add(value);
      int slot = 0;
      for (final var node : nodes) {
        final String label = field.key() + " " + (++slot);
        final var declared = type.displayId().startsWith("create:") ? createKind(field, node) : field.kind();
        final var prepared = slot(disassembly || craftingUnit ? namespacedItem(node) : node, declared,
            schema != null, label);
        if (prepared.isEmpty()) continue;
        final var parsed = prepared.get();
        final var indexed = new Slot(parsed.kind(), parsed.role(), parsed.rawJson(), slot - 1,
            parsed.annotation(), parsed.badge(), parsed.chanceOverlay());
        final var result = outputChance(type, field, root, node, indexed);
        slots.add(result);
        describe(result, field.direction(), inputs, outputs);
        for (final String detail : List.of("chance", "mainchance", "nonConsumable"))
          if (node.has(detail)) properties.put(label + " · " + detail, node.get(detail).toString());
      }
      if (entropy && (slots.isEmpty() || field.key().equals("output.drops"))
          || disassembly && (slots.isEmpty() || field.key().equals(StorageCellDisassemblySchema.OUTPUTS))
          || (charger || craftingUnit) && slots.isEmpty())
        slots.add(new Slot(field.kind(), field.key(), "", nodes.size(), "", ""));
      if (!slots.isEmpty()) groups.add(new Group(field.key(), field.direction(), slots));
      if (disassembly || slots.size() == nodes.size() && !nodes.isEmpty()) handled.add(field.key());
    }
    if (type.displayId().equals(ModdedRecipeSchema.INSCRIBER)) {
      for (final String key : ModdedRecipeSchema.INSCRIBER_SLOTS) {
        final var value = slot(root.path("ingredients").path(key), SlotKind.ITEM, true, key);
        groups.add(new Group(key, Direction.INPUT, List.of(value.orElseGet(() -> new Slot(SlotKind.ITEM, key, "", 0, "", "")))));
        value.ifPresent(s -> describe(s, Direction.INPUT, inputs, outputs));
      }
      if (groups.stream().noneMatch(group -> group.direction() == Direction.OUTPUT))
        groups.add(new Group("result", Direction.OUTPUT, List.of(new Slot(SlotKind.ITEM, "result", "", 0, "", ""))));
      handled.add("ingredients");
    }
    if (type.displayId().equals("mythicbotany:rune_ritual") && root.path("runes").isArray()) {
      int number = 0;
      for (final var rune : root.path("runes")) {
        final String label = "Rune " + (++number);
        slot(rune.path("rune"), SlotKind.ITEM, true, label).ifPresent(s -> {
          groups.add(new Group(label, Direction.AUXILIARY, List.of(s)));
          properties.put(label, rune.toString());
        });
      }
    }
    if (includeStages && root.path("stages").isArray() && root.path("stages").size() <= 32) {
      int stage = 0;
      for (final var node : root.path("stages")) {
        stage++;
        if (!node.isObject()) continue;
        final var layout = extract(new RecipeTypeDefinition("mre:generic"), node.toString(), false).layout();
        for (final var group : layout.groups())
          groups.add(new Group("Stage " + stage + " · " + group.label(), Direction.AUXILIARY, group.slots()));
      }
    }
    root.fields().forEachRemaining(entry -> {
      if (!entry.getKey().equals("type") && !handled.contains(entry.getKey()))
        properties.put(entry.getKey(), entry.getValue().toString());
    });
    return new Extracted(new RecipeMachineLayout(Style.BATCH, groups, properties, Optional.empty()), inputs, outputs);
  }

  private JsonNode namespacedItem(final JsonNode node) {
    final JsonNode id = node.isTextual() ? node : node.path("id");
    if (!id.isTextual() || id.asText().indexOf(':') >= 0) return node;
    final String namespaced = "minecraft:" + id.asText();
    if (node.isTextual()) return JsonNodeFactory.instance.textNode(namespaced);
    return ((com.fasterxml.jackson.databind.node.ObjectNode) node).deepCopy().put("id", namespaced);
  }

  private Slot outputChance(final RecipeTypeDefinition type, final Field field, final JsonNode root, final JsonNode node, final Slot slot) {
    if (field.direction() != Direction.OUTPUT || slot.kind() != SlotKind.ITEM) return slot;
    final String typeId = type.displayId();
    final boolean create = typeId.startsWith("create:") && field.key().equals("results");
    final boolean bloodMagic = typeId.equals("bloodmagic:arc") && field.key().equals("addedoutput");
    final JsonNode value;
    if (create) value = node.path("chance");
    else if (bloodMagic) value = node.path("mainchance");
    else if (typeId.equals("mekanism:sawing") && field.key().equals("secondaryOutput"))
      value = root.path("secondaryChance");
    else if (typeId.equals("mekanism:sawing") && field.key().equals("secondary_output"))
      value = root.path("secondary_chance");
    else return slot;
    if (!value.isNumber()) return slot;
    final var coefficient = node.path("chance");
    if (bloodMagic && !coefficient.isNumber()) return slot;
    // The ARC uses 1 for its standard tool multiplier and reads overrides from IARCTool.
    final var probability = bloodMagic ? value.decimalValue().add(coefficient.decimalValue())
        .max(java.math.BigDecimal.ZERO).min(java.math.BigDecimal.ONE) : value.decimalValue();
    final var percent = new ChanceFormat().percent(probability);
    if (percent.isEmpty()) return slot;
    final String description = bloodMagic ? "Chance with standard ARC tool (×1): " + percent
        + " · Formula: " + value.asText() + " + tool multiplier × " + coefficient.asText()
        : (create ? "Base chance per item: " : "Base chance: ") + percent;
    return new Slot(slot.kind(), slot.role(), slot.rawJson(), slot.contentIndex(),
        description, slot.badge(), percent);
  }

  private SlotKind createKind(final Field field, final JsonNode node) {
    if (node.has("fluid") || node.path("tag").isTextual() && node.path("type").asText().equals("neoforge:tag")
        || field.direction() == Direction.OUTPUT && node.path("id").isTextual() && node.path("amount").isIntegralNumber())
      return SlotKind.FLUID;
    if (node.path("type").asText().equals("neoforge:block_tag")) return SlotKind.BLOCK;
    return field.kind();
  }

  private Optional<Slot> slot(final JsonNode raw, final SlotKind declared, final boolean known, final String role) {
    if (raw == null || raw.isMissingNode() || raw.isNull()) return Optional.empty();
    if (raw.path("type").asText().equals("neoforge:difference")
        && raw.has("base") && raw.has("subtracted") && declared == SlotKind.ITEM)
      return Optional.of(new Slot(declared, role, raw.toString()));
    final var branches = raw.isArray() ? raw : switch (raw.path("type").asText()) {
      case "compound" -> raw.path("ingredients");
      case "neoforge:compound" -> raw.path("children");
      default -> com.fasterxml.jackson.databind.node.MissingNode.getInstance();
    };
    if (branches.isArray()) {
      final var alternatives = JsonNodeFactory.instance.arrayNode();
      for (final var branch : branches) {
        final var option = slot(branch, declared, known, role);
        if (option.isEmpty()) return Optional.empty();
        try {
          alternatives.add(new ResourceJsonReader().read(option.get().rawJson()));
        } catch (java.io.IOException invalid) {
          return Optional.empty();
        }
      }
      return alternatives.isEmpty() ? Optional.empty() : Optional.of(new Slot(declared, role, alternatives.toString()));
    }
    final var value = raw.path("ingredient").isObject() ? raw.path("ingredient") : raw.path("item").isObject() ? raw.path("item") :
        raw.path("type").isObject() ? raw.path("type") : raw;
    final var json = JsonNodeFactory.instance.objectNode();
    SlotKind kind = declared;
    String key = "", id = "";
    for (final String candidate : List.of("item", "fluid", "chemical", "block", "tag")) {
      if (!value.path(candidate).isTextual()) continue;
      key = candidate;
      id = value.get(candidate).asText();
      break;
    }
    if (key.isEmpty() && known) {
      if (declared == SlotKind.BLOCK && value.path("name").isTextual()) id = value.get("name").asText();
      else if (value.path("id").isTextual()) id = value.get("id").asText();
      else if (value.isTextual()) id = value.asText();
      key = declared.name().toLowerCase(Locale.ROOT);
    }
    if (id.isBlank() || id.indexOf(':') < 0) return Optional.empty();
    try {
      ResourceLocation.parse(id);
    } catch (IllegalArgumentException invalid) {
      return Optional.empty();
    }
    if (!known && key.equals("tag")) return Optional.empty();
    if (!key.equals("tag")) kind = SlotKind.valueOf(key.toUpperCase(Locale.ROOT));
    json.put(key, id);
    for (final String amount : List.of("count", "amount", "millibuckets"))
      if (raw.path(amount).isIntegralNumber() && raw.path(amount).asLong() > 0) {
        json.put("amount", raw.path(amount).asLong());
        break;
      }
    for (final String variant : List.of("nbt", "components", "dataComponents"))
      if (value.has(variant)) json.set(variant, value.get(variant));
    return Optional.of(new Slot(kind, role, json.toString()));
  }

  private void describe(final Slot slot, final Direction direction, final List<IngredientDefinition> inputs, final List<RecipeOutput> outputs) {
    final JsonNode json;
    try {
      json = new ResourceJsonReader().read(slot.rawJson());
    } catch (java.io.IOException failure) {
      return;
    }
    if (json.isArray() && direction == Direction.INPUT) {
      final var alternatives = new ArrayList<IngredientDefinition>();
      for (final var branch : json)
        describe(new Slot(slot.kind(), slot.role(), branch.toString()), direction, alternatives, outputs);
      if (!alternatives.isEmpty()) inputs.add(new IngredientDefinition.Alternatives(alternatives));
      return;
    }
    if (json.path("type").asText().equals("neoforge:difference")) {
      if (direction == Direction.INPUT) inputs.add(new IngredientDefinition.Custom("neoforge:difference", slot.rawJson()));
      return;
    }
    if (!json.isObject()) return;
    final String kind = slot.kind().name().toLowerCase(Locale.ROOT);
    final boolean tagged = json.has("tag");
    final var id = ResourceLocation.parse(json.get(tagged ? "tag" : kind).asText());
    final long amount = json.path("amount").asLong(1);
    final IngredientDefinition ingredient = slot.kind() == SlotKind.FLUID ? new IngredientDefinition.Fluid(id, tagged, amount, slot.rawJson()) :
        tagged && slot.kind() == SlotKind.ITEM ? new IngredientDefinition.Tag(id) : slot.kind() == SlotKind.ITEM ? new IngredientDefinition.Item(id) : new IngredientDefinition.Custom(kind, slot.rawJson());
    if (direction == Direction.INPUT) inputs.add(ingredient);
    if (direction == Direction.OUTPUT) {
      if (slot.kind() == SlotKind.ITEM && !tagged && amount <= Integer.MAX_VALUE)
        outputs.add(new RecipeOutput.Fixed(id, (int) amount, false, slot.rawJson()));
      else outputs.add(new RecipeOutput.Capability(kind, ingredient, slot.rawJson()));
    }
  }
}
