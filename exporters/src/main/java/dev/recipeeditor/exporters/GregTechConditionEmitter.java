package dev.recipeeditor.exporters;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static dev.recipeeditor.exporters.GregTechBuilder.*;

final class GregTechConditionEmitter {
  private final GregTechBuilder builder;

  GregTechConditionEmitter(final GregTechBuilder builder) {
    this.builder = builder;
  }

  void emit(final JsonNode conditions, final ExportContext context) {
    emit(conditions, mod -> !context.modVersion(mod).equals("UNKNOWN"));
  }

  void emit(final JsonNode conditions, final java.util.function.Predicate<String> installed) {
    if (conditions.isMissingNode()) return;
    if (!conditions.isArray()) throw unsupported("recipeConditions", "expected an array");
    boolean hasResearch = false;
    for (final var node : conditions) {
      final String type = string(node.path("type"), "recipeConditions.type");
      final String path = "recipeConditions." + type;
      final boolean reverse = node.has("reverse") && Boolean.parseBoolean(bool(node.get("reverse"), path + ".reverse"));
      switch (type) {
        case "cleanroom" -> {
          fields(node, Set.of("type", "reverse", "cleanroom"), path);
          if (reverse) throw unsupported(path, "cleanroom() cannot reverse the condition");
          final var name = string(node.path("cleanroom"), path);
          builder.call("cleanroom", switch (name) {
            case "cleanroom" -> "CleanroomType.CLEANROOM";
            case "sterile_cleanroom" -> "CleanroomType.STERILE_CLEANROOM";
            default -> "CleanroomType.getByName(" + quote(name) + ")";
          });
        }
        case "dimension", "biome", "biome_tag" -> {
          fields(node, Set.of("type", "reverse", type), path);
          builder.call(type.equals("biome_tag") ? "biomeTag" : type, quote(id(node.path(type), path)), Boolean.toString(reverse));
        }
        case "pos_y" -> {
          fields(node, Set.of("type", "reverse", "min", "max"), path);
          final long min = integer(node.path("min"), Integer.MIN_VALUE, Integer.MAX_VALUE, path + ".min");
          final long max = integer(node.path("max"), min, Integer.MAX_VALUE, path + ".max");
          builder.call("posY", Long.toString(min), Long.toString(max), Boolean.toString(reverse));
        }
        case "rain", "thunder" -> {
          fields(node, Set.of("type", "reverse", "level"), path);
          final var level = node.path("level");
          if (!level.isNumber() || !Double.isFinite(level.doubleValue()) || level.doubleValue() < 0 || level.doubleValue() > 1)
            throw unsupported(path + ".level", "expected a number from 0 to 1");
          builder.call(type, level.asText(), Boolean.toString(reverse));
        }
        case "daytime" -> {
          fields(node, Set.of("type", "reverse"), path);
          builder.call("daytime", Boolean.toString(reverse));
        }
        case "environmental_hazard" -> {
          fields(node, Set.of("type", "reverse", "condition"), path);
          builder.call("environmentalHazard", quote(string(node.path("condition"), path)), Boolean.toString(reverse));
        }
        case "adjacent_fluid", "adjacent_block" -> adjacent(node, reverse, path, type.equals("adjacent_fluid"));
        case "ftb_quest", "heracles_quest", "game_stage" -> modCondition(node, type, reverse, path, installed);
        case "steam_vent" -> throw unsupported(path, "Vent is automatically managed by GregTech and has no script builder");
        case "research" -> {
          fields(node, Set.of("type", "reverse", "research"), path);
          if (reverse || hasResearch) throw unsupported(path, "reversed or separate research conditions cannot be preserved");
          research(node.path("research"), path);
          hasResearch = true;
        }
        default -> throw unsupported(path, "condition has no verified native mapping");
      }
    }
  }

  private void adjacent(final JsonNode node, final boolean reverse, final String path, final boolean fluidKind) {
    final String key = fluidKind ? "fluids" : "blocks";
    fields(node, Set.of("type", "reverse", key), path);
    final var groups = node.path(key);
    if (!groups.isArray() || groups.isEmpty()) throw unsupported(path, "expected adjacent resource groups");
    final boolean tags = groups.get(0).isTextual() && groups.get(0).textValue().startsWith("#");
    final var arguments = new ArrayList<String>();
    if (reverse) arguments.add("true");
    for (var fluid : groups) {
      if (fluid.isArray() && fluid.size() == 1) fluid = fluid.get(0);
      final String value = string(fluid, path);
      if (value.startsWith("#") != tags) throw unsupported(path, "mixed tag and fluid groups");
      if (tags) arguments.add(quote(dev.recipeeditor.core.ResourceLocation.parse(value.substring(1)).toString()));
      else if (fluidKind) arguments.add("Fluid.of(" + quote(id(fluid, path)) + ", 1).getFluid()");
      else arguments.add("Block.getBlock(" + quote(id(fluid, path)) + ")");
    }
    builder.call(fluidKind ? (tags ? "adjacentFluidTag" : "adjacentFluids") : (tags ? "adjacentBlockTag" : "adjacentBlocks"),
        arguments.toArray(String[]::new));
  }

  private void modCondition(final JsonNode node, final String type, final boolean reverse, final String path,
                            final java.util.function.Predicate<String> installed) {
    final String mod = switch (type) {
      case "ftb_quest" -> "ftbquests";
      case "game_stage" -> "gamestages";
      default -> "heracles";
    };
    if (!installed.test(mod)) throw unsupported(path, "required mod is missing: " + mod);
    final String key = type.equals("game_stage") ? "stageName" : "questId";
    fields(node, Set.of("type", "reverse", key), path);
    final String method = switch (type) {
      case "ftb_quest" -> "ftbQuest";
      case "game_stage" -> "gameStage";
      default -> "heraclesQuest";
    };
    final String value;
    if (type.equals("ftb_quest")) {
      final long quest = integer(node.path(key), Long.MIN_VALUE, Long.MAX_VALUE, path);
      if (quest == 0) throw unsupported(path, "quest ID must be nonzero");
      value = Long.toUnsignedString(quest, 16).toUpperCase(java.util.Locale.ROOT);
    } else value = string(node.path(key), path);
    builder.call(method, quote(value), Boolean.toString(reverse));
  }

  private void research(final JsonNode entries, final String path) {
    if (!entries.isArray() || entries.size() != 1)
      throw unsupported(path, "researchWithoutRecipe can link exactly one saved research reference");
    final var entry = entries.get(0);
    fields(entry, Set.of("researchId", "dataItem"), path);
    final var stack = entry.path("dataItem");
    fields(stack, Set.of("id", "Count", "tag"), path + ".dataItem");
    final var resource = quote(id(stack.path("id"), path + ".dataItem.id"));
    final long count = integer(stack.path("Count"), 1, 127, path + ".dataItem.Count");
    final String nbt = stack.has("tag") ? ", " + quote(compound(stack.get("tag"), path + ".dataItem.tag")) : "";
    builder.call("researchWithoutRecipe", quote(string(entry.path("researchId"), path + ".researchId")),
        "Item.of(" + resource + ", " + count + nbt + ")");
  }

  void data(final JsonNode data) {
    if (data.isMissingNode()) return;
    final var integers = List.of("ebf_temp", "explosives_amount", "solder_multiplier");
    final var booleans = List.of("disable_distillery", "scan_for_research", "duration_is_total_cwu", "hide_duration");
    fields(data, Set.of("ebf_temp", "explosives_amount", "solder_multiplier", "eu_to_start", "disable_distillery",
        "scan_for_research", "duration_is_total_cwu", "hide_duration"), "data");
    if (data.has("eu_to_start"))
      builder.call("fusionStartEU", Long.toString(integer(data.get("eu_to_start"), 0, 9_007_199_254_740_991L, "data.eu_to_start")));
    for (final var key : integers) if (data.has(key)) {
      final String method = switch (key) {
        case "ebf_temp" -> "blastFurnaceTemp";
        case "explosives_amount" -> "explosivesAmount";
        default -> "solderMultiplier";
      };
      builder.call(method, Long.toString(integer(data.get(key), 0, Integer.MAX_VALUE, "data." + key)));
    }
    for (final var key : booleans) if (data.has(key)) {
      final String method = switch (key) {
        case "disable_distillery" -> "disableDistilleryRecipes";
        case "scan_for_research" -> "researchScan";
        case "duration_is_total_cwu" -> "durationIsTotalCWU";
        default -> "hideDuration";
      };
      builder.call(method, nbtBool(data.get(key), "data." + key));
    }
  }

  static String compound(final JsonNode node, final String path) {
    if (node.isTextual() && node.textValue().strip().startsWith("{") && node.textValue().strip().endsWith("}"))
      return node.textValue();
    if (node.isObject()) return nbt(node, path);
    throw unsupported(path, "expected a compound NBT value");
  }

  private static String nbt(final JsonNode node, final String path) {
    if (node.isTextual()) return snbtString(node.textValue(), path);
    if (node.isObject()) {
      final var entries = new ArrayList<String>();
      node.fieldNames().forEachRemaining(key -> entries.add(snbtString(key, path) + ":" + nbt(node.get(key), path + "." + key)));
      return "{" + String.join(",", entries) + "}";
    }
    throw unsupported(path, "runtime JSON does not identify the exact NBT value type; use preserved SNBT");
  }

  private static String snbtString(final String value, final String path) {
    if (value.chars().anyMatch(c -> c < 32)) throw unsupported(path, "unverified control character in SNBT");
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  private String nbtBool(final JsonNode value, final String path) {
    if (value.isIntegralNumber()) return Boolean.toString(integer(value, 0, 1, path) == 1);
    return bool(value, path);
  }

  private String bool(final JsonNode value, final String path) {
    if (!value.isBoolean()) throw unsupported(path, "expected a boolean");
    return Boolean.toString(value.booleanValue());
  }
}
