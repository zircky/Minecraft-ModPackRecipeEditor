package dev.recipeeditor.exporters;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.integrations.gregtech.GregTech8Profile;
import dev.recipeeditor.integrations.gregtech.GregTechAmountRange;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeExporter;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeMapper;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeValidator;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import dev.recipeeditor.recipeengine.editor.RuntimeRecipeBase;

import java.util.List;
import java.util.Set;
import java.util.ArrayList;

import static dev.recipeeditor.exporters.GregTechBuilder.*;

final class GregTech8Export {
  private static final Set<String> SCRIPT_FIELDS = Set.of("type", "category", "duration", "inputs", "outputs",
      "tickInputs", "tickOutputs", "data", "recipeConditions");

  boolean applies(final ExportContext context) {
    return GregTech8Profile.platform(IntegrationContext.from(context.modpack()));
  }

  boolean recognizes(final RecipeChange change, final ExportContext context) {
    return applies(context) && context.definitions(change).stream().anyMatch(recipe -> {
      final String type = recipe.type().displayId();
      return type.startsWith("gtceu:") || new GregTech8Profile().matchesDraft(recipe.source(), type)
          || new RuntimeRecipeBase().matches(recipe.source(), GregTech8Profile.RUNTIME_ADAPTER, type, type);
    });
  }

  String checkJson(final RecipeChange change, final ExportContext context) {
    try {
      codec(change, context);
      return "";
    } catch (IllegalArgumentException invalid) {
      return invalid.getMessage();
    }
  }

  private JsonNode codec(final RecipeChange change, final ExportContext context) {
    final var definitions = context.definitions(change);
    if (definitions.size() != 1) throw unsupported("definition", "one unambiguous GT8 recipe required");
    final var definition = definitions.getFirst();
    final String type = definition.type().displayId();
    final var source = definition.source();
    if (!type.startsWith("gtceu:") && !context.gregTechSchemas().containsKey(type))
      throw unsupported("type", "addon recipe type is not in the captured machine registry: " + type);
    if (!new GregTech8Profile().matchesDraft(source, type)
        && !new RuntimeRecipeBase().matches(source, GregTech8Profile.RUNTIME_ADAPTER, type, type))
      throw unsupported("definition", "a verified GT8 runtime recipe or captured machine draft is required");
    final var mapper = new GregTechRecipeMapper();
    final var root = mapper.object(definition.rawJson());
    if (!root.path("type").asText().equals(type) || !definition.id().equals(change.id()))
      throw unsupported("type", "draft does not match the recipe ID or machine type");
    id(root.path("category"), "category");
    integer(root.path("duration"), 1, Integer.MAX_VALUE, "duration");
    final var errors = new GregTechRecipeValidator().validate(mapper.map(definition)).stream()
        .filter(issue -> issue.severity() == dev.recipeeditor.recipeengine.editor.ValidationIssue.Severity.ERROR).toList();
    if (!errors.isEmpty()) throw unsupported("definition", errors.toString());
    for (final String role : List.of("inputs", "outputs", "tickInputs", "tickOutputs")) {
      final var group = root.path(role);
      if (group.isMissingNode()) continue;
      group.fieldNames().forEachRemaining(ResourceLocation::parse);
      for (final String cap : List.of("item", "fluid", "eu"))
        if (group.has(cap)) throw unsupported(role + "." + cap, "expected a namespaced GT8 capability");
    }
    return root;
  }

  String script(final RecipeChange change, final ExportContext context) {
    if (!GregTech8Profile.VERSION.equals(context.modVersion("gtceu")))
      throw unsupported("schema", "Unverified native GTCEu builder. Choose KubeJS JSON or Datapack JSON.");
    if (!GregTech8Profile.KUBEJS.equals(context.kubeJsVersion()))
      throw unsupported("schema", "expected KubeJS " + GregTech8Profile.KUBEJS);
    final var root = codec(change, context);
    final var recipeId = change.id();
    final var type = ResourceLocation.parse(root.get("type").asText());
    final String removal = "    event.remove({id: " + quote(recipeId.toString()) + "});\n";
    if (change.type() == RecipeChangeType.DELETE) return removal;
    if ("ABSENT".equals(context.gregTechSchemas().get(type.toString()))
        || !type.namespace().equals("gtceu") && !"OBSERVED".equals(context.gregTechSchemas().get(type.toString())))
      throw unsupported("schema", "GT8 KubeJS schema is not confirmed for " + type);
    if (type.toString().equals("gtceu:scanner") || type.toString().equals("gtceu:research_station")
        || type.toString().equals("gtceu:assembly_line") && java.util.stream.StreamSupport
            .stream(root.path("recipeConditions").spliterator(), false)
            .anyMatch(condition -> condition.path("type").asText().equals("gtceu:research"))) {
      // A codec-backed registration preserves research components and never runs a generator for an already explicit linked recipe.
      return (change.type() == RecipeChangeType.UPDATE ? removal : "") + "    event.custom("
          + root + ").id(" + quote(recipeId.toString()) + ");\n";
    }
    final String prefix = type.path() + "/";
    if (!recipeId.path().startsWith(prefix) || recipeId.path().length() <= prefix.length()
        || Set.of("kubejs", "minecraft").contains(recipeId.namespace()))
      throw unsupported("id", "native builder would change " + recipeId);
    fields(root, SCRIPT_FIELDS, "recipe");
    if (!root.path("category").asText().equals(type.toString()))
      throw unsupported("category", "only the machine default category is mapped");
    final var builder = new GregTechBuilder();
    builder.start(type, GregTechRecipeExporter.builderArgument(type, recipeId));
    for (final String role : List.of("inputs", "outputs", "tickInputs", "tickOutputs"))
      emitRole(builder, root.path(role), role);
    if (root.path("outputs").isEmpty() && root.path("tickOutputs").isEmpty())
      throw unsupported("outputs", "machine recipe requires an output");
    builder.call("duration", root.get("duration").asText());
    final var data = root.path("data");
    if (!data.isMissingNode()) {
      fields(data, Set.of("ebf_temp", "eu_to_start"), "data");
      if (data.has("ebf_temp")) builder.call("blastFurnaceTemp",
          Long.toString(integer(data.get("ebf_temp"), 1, Integer.MAX_VALUE, "data.ebf_temp")));
      if (data.has("eu_to_start")) builder.call("fusionStartEU",
          Long.toString(integer(data.get("eu_to_start"), 1, 9_007_199_254_740_991L, "data.eu_to_start")));
    }
    for (final var condition : root.path("recipeConditions")) emitCondition(builder, condition,
        IntegrationContext.from(context.modpack()).mods().keySet());
    return (change.type() == RecipeChangeType.UPDATE ? removal : "") + builder.finish();
  }

  private void emitRole(final GregTechBuilder builder, final JsonNode group, final String role) {
    if (group.isMissingNode()) return;
    fields(group, Set.of("gtceu:item", "gtceu:fluid", "gtceu:eu", "gtceu:cwu"), role);
    final boolean input = role.equals("inputs") || role.equals("tickInputs");
    final boolean tick = role.startsWith("tick");
    group.fields().forEachRemaining(entry -> {
      final String kind = entry.getKey().substring(6);
      final boolean resource = Set.of("item", "fluid").contains(kind);
      final String path = role + "." + entry.getKey();
      if (!resource && entry.getValue().size() != 1)
        throw unsupported(path, "expected exactly one energy or computation entry");
      if (resource && tick && !entry.getValue().isEmpty()) builder.call("perTick", "true");
      for (final var slot : entry.getValue()) {
        if (resource) emitSlot(builder, slot, kind, input, path);
        else emitEnergy(builder, slot, kind, input, tick, path);
      }
      if (resource && tick && !entry.getValue().isEmpty()) builder.call("perTick", "false");
    });
  }

  private void emitEnergy(final GregTechBuilder builder, final JsonNode slot, final String kind,
                          final boolean input, final boolean tick, final String path) {
    fields(slot, Set.of("content"), path);
    final long maximum = kind.equals("eu") ? 9_007_199_254_740_991L : Integer.MAX_VALUE;
    final String value = Long.toString(integer(slot.path("content"), 1, maximum, path));
    if (kind.equals("eu")) {
      if (tick) builder.call("EUt", input ? value : "-" + value, "1");
      else builder.call(input ? "inputEU" : "outputEU", value, "1");
    } else if (input) builder.call(tick ? "CWUt" : "inputCWU", value);
    else if (!tick) builder.call("outputCWU", value);
    else throw unsupported(path, "tick computation output has no verified builder mapping");
  }

  private void emitSlot(final GregTechBuilder builder, final JsonNode slot, final String kind,
                        final boolean input, final String path) {
    fields(slot, Set.of("content", "chance", "maxChance"), path);
    final int maximum = 10_000;
    if (slot.has("maxChance")) integer(slot.get("maxChance"), maximum, maximum, path + ".maxChance");
    final long chance = slot.has("chance") ? integer(slot.get("chance"), 0, maximum, path + ".chance") : maximum;
    final boolean item = kind.equals("item");
    final var content = slot.path("content");
    final String amountKey = item ? "count" : "amount";
    fields(content, Set.of("ingredient", amountKey), path + ".content");
    final long amount = integer(content.path(amountKey), 1, Integer.MAX_VALUE, path + "." + amountKey);
    final var ingredient = content.path("ingredient");
    final var range = GregTechAmountRange.inspect(ingredient);
    if (range.isPresent()) {
      if (amount != 1 || chance != maximum) throw unsupported(path, "range multiplier or chance has no native mapping");
      emitRange(builder, range.get(), ingredient.path("inner"), input, kind, path);
      return;
    }
    if (item && "gtceu:circuit".equals(ingredient.path("type").asText())) {
      fields(ingredient, Set.of("type", "configuration"), path + ".circuit");
      if (!input || amount != 1 || chance != 0) throw unsupported(path, "circuit must be a non-consumable input");
      builder.call("circuit", Long.toString(integer(ingredient.path("configuration"), 0, 32, path + ".configuration")));
      return;
    }
    fields(ingredient, Set.of(kind, "tag"), path + ".ingredient");
    if (ingredient.size() != 1) throw unsupported(path, "exact resource or single tag required");
    final boolean tag = ingredient.has("tag");
    final String reference = id(ingredient.path(tag ? "tag" : kind), path);
    final String expression;
    if (tag && !item) {
      expression = "Java.loadClass('net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient').of("
          + tag("FLUID", reference) + ", " + amount + ")";
    } else if (tag && !input) {
      expression = "Java.loadClass('net.neoforged.neoforge.common.crafting.SizedIngredient').of("
          + tag("ITEM", reference) + ", " + amount + ")";
    } else if (item) {
      expression = quote((amount == 1 ? "" : amount + "x ") + (tag ? "#" : "") + reference);
    } else {
      expression = "Fluid.of(" + quote(reference) + ", " + amount + ")";
    }
    if (chance == maximum)
      builder.call(item ? input ? "itemInputs" : "itemOutputs" : input ? "inputFluids" : "outputFluids", expression);
    else if (chance == 0 && input) builder.call(item ? "notConsumableItem" : "notConsumableFluid", expression);
    else if (chance > 0)
      builder.call("chanced" + (item ? "" : "Fluid") + (input ? "Input" : "Output"), expression, Long.toString(chance));
    else throw unsupported(path, "zero output chance has no verified native builder mapping");
  }

  private void emitRange(final GregTechBuilder builder, final GregTechAmountRange range, final JsonNode inner,
                         final boolean input, final String kind, final String path) {
    fields(inner, Set.of(kind), path + ".inner");
    final String ref = quote(id(inner.path(kind), path + ".inner"));
    final boolean item = kind.equals("item");
    if (!item && !input) throw unsupported(path, "scripting conversion for ranged fluid output requires runtime verification");
    final String method = item ? (input ? "itemInputsRanged" : "outputItemsRanged") : "inputFluidsRanged";
    final String expression = item ? (input ? ref : "Ingredient.of(" + ref + ")") : "Fluid.of(" + ref + ", 1)";
    builder.call(method, expression, Integer.toString(range.minimum()), Integer.toString(range.maximum()));
  }

  void emitCondition(final GregTechBuilder builder, final JsonNode condition, final Set<String> installedMods) {
    final String type = condition.path("type").asText();
    if (condition.has("reverse") && !condition.path("reverse").isBoolean())
      throw unsupported("condition.reverse", "expected a boolean");
    final boolean reverse = condition.path("reverse").asBoolean();
    switch (type) {
      case "gtceu:biome", "gtceu:dimension" -> {
        final String key = type.substring(6);
        fields(condition, Set.of("type", "reverse", key), "condition");
        builder.call(key, quote(id(condition.path(key), key)), Boolean.toString(reverse));
      }
      case "gtceu:biome_tag" -> {
        fields(condition, Set.of("type", "reverse", "biome_tag"), "condition");
        builder.call("biomeTag", tag("BIOME", id(condition.path("biome_tag"), "biome_tag")), Boolean.toString(reverse));
      }
      case "gtceu:adjacent_block", "gtceu:adjacent_fluid" ->
          emitAdjacent(builder, condition, type.endsWith("fluid"), reverse);
      case "gtceu:daytime" -> {
        fields(condition, Set.of("type", "reverse"), "condition");
        builder.call("daytime", Boolean.toString(reverse));
      }
      case "gtceu:pos_y" -> {
        fields(condition, Set.of("type", "min", "max", "reverse"), "condition");
        final long min = integer(condition.path("min"), Integer.MIN_VALUE, Integer.MAX_VALUE, "min");
        final long max = integer(condition.path("max"), min, Integer.MAX_VALUE, "max");
        builder.call("posY", Long.toString(min), Long.toString(max), Boolean.toString(reverse));
      }
      case "gtceu:rain", "gtceu:thunder" -> {
        fields(condition, Set.of("type", "level", "reverse"), "condition");
        final var level = condition.path("level");
        if (!level.isNumber() || level.doubleValue() < 0 || level.doubleValue() > 1)
          throw unsupported("condition.level", "expected a value between 0 and 1");
        builder.call(type.substring(6), level.asText(), Boolean.toString(reverse));
      }
      case "gtceu:ftb_quest", "gtceu:heracles_quest" -> {
        fields(condition, Set.of("type", "questId", "reverse"), "condition");
        final boolean ftb = type.equals("gtceu:ftb_quest");
        final String dependency = ftb ? "ftbquests" : "heracles";
        if (!installedMods.contains(dependency)) throw unsupported("condition", "requires " + dependency);
        final String quest = ftb
            ? Long.toUnsignedString(integer(condition.path("questId"), Long.MIN_VALUE, Long.MAX_VALUE, "questId"), 16)
            : string(condition.path("questId"), "questId");
        builder.call(ftb ? "ftbQuest" : "heraclesQuest", quote(quest), Boolean.toString(reverse));
      }
      case "gtceu:cleanroom" -> {
        fields(condition, Set.of("type", "cleanroom"), "condition");
        final String cleanroom = string(condition.path("cleanroom"), "cleanroom");
        builder.call("cleanroom", "Java.loadClass('com.gregtechceu.gtceu.api.machine.multiblock.CleanroomType').getByName("
            + quote(cleanroom) + ")");
      }
      case "gtceu:environmental_hazard" -> {
        fields(condition, Set.of("type", "condition", "reverse"), "condition");
        builder.call("environmentalHazard",
            "Java.loadClass('com.gregtechceu.gtceu.api.registry.GTRegistries').MEDICAL_CONDITIONS.get("
                + resourceLocation(id(condition.path("condition"), "condition")) + ")", Boolean.toString(reverse));
      }
      default -> throw unsupported("recipeConditions", "no lossless native mapping for " + type);
    }
  }

  private void emitAdjacent(final GregTechBuilder builder, final JsonNode condition, final boolean fluid, final boolean reverse) {
    final String key = fluid ? "fluids" : "blocks";
    final String registry = fluid ? "FLUID" : "BLOCK";
    fields(condition, Set.of("type", "reverse", key), "condition");
    final var groups = condition.path(key);
    if (!groups.isArray() || groups.isEmpty()) throw unsupported(key, "expected adjacent registry groups");
    final boolean tags = groups.path(0).isTextual() && groups.path(0).asText().startsWith("#");
    final var args = new ArrayList<String>();
    args.add(Boolean.toString(reverse));
    final var tagKeys = new ArrayList<String>();
    for (final var group : groups) {
      if (tags && group.isTextual() && group.asText().startsWith("#"))
        tagKeys.add(tag(registry, ResourceLocation.parse(group.asText().substring(1)).toString()));
      else if (!tags && group.isArray() && group.size() == 1)
        args.add("Java.loadClass('net.minecraft.core.registries.BuiltInRegistries')." + registry
            + ".get(" + resourceLocation(id(group.path(0), key)) + ")");
      else throw unsupported(key, "mixed holder sets or grouped alternatives require codec JSON");
    }
    if (tags) args.add("[" + String.join(", ", tagKeys) + "]");
    final String method = tags ? (fluid ? "adjacentFluidTag" : "adjacentBlockTag") : (fluid ? "adjacentFluids" : "adjacentBlocks");
    builder.call(method, args.toArray(String[]::new));
  }

  private String tag(final String registry, final String id) {
    return "Java.loadClass('net.minecraft.tags.TagKey').create(Java.loadClass('net.minecraft.core.registries.Registries')."
        + registry + ", " + resourceLocation(id) + ")";
  }

  private String resourceLocation(final String id) {
    return "Java.loadClass('net.minecraft.resources.ResourceLocation').parse(" + quote(id) + ")";
  }
}
