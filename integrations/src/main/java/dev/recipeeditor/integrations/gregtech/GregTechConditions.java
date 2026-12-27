package dev.recipeeditor.integrations.gregtech;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.integrations.api.IntegrationContext;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The authorable subset of the Forge 1.20.1 GregTech 7.5.3 condition codecs. */
public final class GregTechConditions {
  public enum Kind { ID, TEXT, INTEGER, LEVEL, ADJACENT, QUEST }
  public record Field(String key, String label, Kind kind) {}
  public record Type(String id, String title, String dependency, boolean inverted, List<Field> fields) {
    public Type {
      fields = List.copyOf(fields);
    }
  }

  private static final List<Type> TYPES = List.of(
      type("biome", "Biome", "biome", "Biome ID", Kind.ID),
      type("biome_tag", "Biome Tag", "biome_tag", "Biome tag ID", Kind.ID),
      type("dimension", "Dimension", "dimension", "Dimension ID", Kind.ID),
      new Type("pos_y", "Y Position", "", true, List.of(new Field("min", "Minimum Y", Kind.INTEGER), new Field("max", "Maximum Y", Kind.INTEGER))),
      type("rain", "Rain", "level", "Minimum rain level", Kind.LEVEL),
      type("thunder", "Thunder", "level", "Minimum thunder level", Kind.LEVEL),
      new Type("daytime", "Daytime", "", true, List.of()),
      type("adjacent_fluid", "Adjacent Fluids / Tags", "fluids", "Fluid IDs or #tags (comma separated)", Kind.ADJACENT),
      type("adjacent_block", "Adjacent Blocks / Tags", "blocks", "Block IDs or #tags (comma separated)", Kind.ADJACENT),
      new Type("cleanroom", "Cleanroom", "", false, List.of(new Field("cleanroom", "Cleanroom type", Kind.TEXT))),
      type("environmental_hazard", "Environmental Hazard", "condition", "Medical condition ID", Kind.TEXT),
      new Type("ftb_quest", "FTB Quest", "ftbquests", true, List.of(new Field("questId", "Quest ID (hexadecimal)", Kind.QUEST))),
      new Type("game_stage", "Game Stage", "gamestages", true, List.of(new Field("stageName", "Stage name", Kind.TEXT))),
      new Type("heracles_quest", "Heracles Quest", "heracles", true, List.of(new Field("questId", "Quest ID", Kind.TEXT))));

  private static Type type(final String id, final String title, final String key, final String label, final Kind kind) {
    return new Type(id, title, "", true, List.of(new Field(key, label, kind)));
  }

  public List<Type> available(final IntegrationContext context) {
    if (new GregTech8Profile().matches(context))
      return TYPES.stream().filter(type -> !type.id().equals("game_stage"))
          .filter(type -> type.dependency().isEmpty() || context.mods().containsKey(type.dependency())).toList();
    if (!context.minecraftVersion().equals("1.20.1") || context.loader() != ModLoaderType.FORGE
        || !"7.5.3".equals(context.mods().get("gtceu"))) return List.of();
    return TYPES.stream().filter(type -> type.dependency().isEmpty() || context.mods().containsKey(type.dependency())).toList();
  }

  public Optional<Type> editable(final JsonNode condition, final IntegrationContext context) {
    boolean forge = context.loader() == ModLoaderType.FORGE && context.minecraftVersion().equals("1.20.1")
        && context.mods().containsKey("gtceu");
    if (!forge && !GregTech8Profile.platform(context)) return Optional.empty();
    // Existing conditions can demonstrate their own shape. New conditions use available().
    return TYPES.stream().filter(type -> type.dependency().isEmpty() || context.mods().containsKey(type.dependency()))
        .filter(type -> forge || !type.id().equals("game_stage"))
        .filter(type -> typeId(type, context).equals(condition.path("type").asText()))
        .filter(type -> {
          try {
            final var values = new java.util.LinkedHashMap<String, String>();
            for (final var field : type.fields()) values.put(field.key(), display(field, condition.get(field.key())));
            final var roundTrip = condition(type, values, condition.path("reverse").asBoolean(), context);
            if (condition.has("reverse") && condition.get("reverse").isBoolean())
              roundTrip.put("reverse", condition.get("reverse").booleanValue());
            return new GregTechRecipeMapper().object(roundTrip.toString()).equals(condition);
          } catch (IllegalArgumentException invalid) {
            return false;
          }
        }).findFirst();
  }

  public String display(final Field field, final JsonNode value) {
    if (value == null) return "";
    return switch (field.kind()) {
      case QUEST -> Long.toUnsignedString(value.longValue(), 16).toUpperCase(java.util.Locale.ROOT);
      case ADJACENT -> {
        final var values = new java.util.ArrayList<String>();
        for (final var group : value) {
          if (group.isTextual()) values.add(group.textValue());
          else if (group.isArray() && group.size() == 1 && group.get(0).isTextual()) values.add(group.get(0).textValue());
          else throw new IllegalArgumentException("Grouped alternatives are preserved as read-only");
        }
        yield String.join(", ", values);
      }
      default -> value.asText();
    };
  }

  public ObjectNode condition(final Type type, final Map<String, String> values, final boolean reverse) {
    final var node = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("type", type.id());
    if (reverse && type.inverted()) node.put("reverse", true);
    for (final var field : type.fields()) {
      final String value = values.getOrDefault(field.key(), "").strip();
      if (value.isEmpty()) throw new IllegalArgumentException(field.label() + " is required");
      switch (field.kind()) {
        case ID -> node.put(field.key(), ResourceLocation.parse(value).toString());
        case TEXT -> node.put(field.key(), value);
        case INTEGER -> node.put(field.key(), Integer.parseInt(value));
        case LEVEL -> {
          final double level = Double.parseDouble(value);
          if (!Double.isFinite(level) || level < 0 || level > 1) throw new IllegalArgumentException("Level must be from 0 to 1");
          node.put(field.key(), level);
        }
        case QUEST -> {
          final long quest = Long.parseUnsignedLong(value, 16);
          if (quest == 0) throw new IllegalArgumentException("Quest ID must be nonzero");
          node.put(field.key(), quest);
        }
        case ADJACENT -> {
          final var groups = node.putArray(field.key());
          final boolean tags = value.startsWith("#");
          for (final String part : value.split(",", -1)) {
            final String id = part.strip();
            if (id.startsWith("#") != tags) throw new IllegalArgumentException("Use only resource IDs or only tags in one condition");
            if (tags) groups.add("#" + ResourceLocation.parse(id.substring(1)));
            else groups.addArray().add(ResourceLocation.parse(id).toString());
          }
        }
      }
    }
    if (node.has("min") && node.path("min").intValue() > node.path("max").intValue())
      throw new IllegalArgumentException("Minimum Y must not exceed maximum Y");
    return node;
  }

  public ObjectNode condition(final Type type, final Map<String, String> values, final boolean reverse,
                              final IntegrationContext context) {
    final var node = condition(type, values, reverse);
    node.put("type", typeId(type, context));
    return node;
  }

  private String typeId(final Type type, final IntegrationContext context) {
    return GregTech8Profile.platform(context) ? "gtceu:" + type.id() : type.id();
  }

  public String replace(final String raw, final int index, final JsonNode condition) {
    final var root = (ObjectNode) new GregTechRecipeMapper().object(raw).deepCopy();
    final var conditions = root.withArray("recipeConditions");
    if (index == -1 && condition != null) conditions.add(condition);
    else if (index < 0 || index >= conditions.size()) throw new IllegalArgumentException("Condition no longer exists");
    else if (condition == null) conditions.remove(index);
    else conditions.set(index, condition);
    return root.toPrettyString();
  }
}
