package dev.recipeeditor.integrations.gregtech;

import java.util.Map;

public record GregTechConditionHelp(String description, String parameters, Map<String, String> example) {
  private static final Map<String, GregTechConditionHelp> HELP = Map.ofEntries(
      Map.entry("biome", example("Requires the machine to be in the selected biome.", "Enter a registered biome ID.", "biome", "minecraft:plains")),
      Map.entry("biome_tag", example("Requires the machine's biome to match a tag.", "Enter the biome tag ID without #.", "biome_tag", "minecraft:is_overworld")),
      Map.entry("dimension", example("Restricts the dimension where the machine can run the recipe.", "Enter a registered dimension ID.", "dimension", "minecraft:overworld")),
      Map.entry("pos_y", new GregTechConditionHelp("Restricts the machine's Y coordinate to an inclusive range.", "Enter two integer heights in ascending order.", Map.of("min", "120", "max", "130"))),
      Map.entry("rain", example("Requires at least the specified rain intensity.", "Use a number between 0 and 1.", "level", "0.5")),
      Map.entry("thunder", example("Requires at least the specified thunder intensity.", "Use a number between 0 and 1.", "level", "0.5")),
      Map.entry("daytime", new GregTechConditionHelp("Restricts the recipe to day or night.", "Choose the required time of day.", Map.of())),
      Map.entry("adjacent_fluid", example("Requires matching fluids adjacent to the machine.", "Choose fluid IDs or #tags. Use one kind per condition.", "fluids", "minecraft:water")),
      Map.entry("adjacent_block", example("Requires matching blocks adjacent to the machine.", "Choose block IDs or #tags. Use one kind per condition.", "blocks", "minecraft:stone")),
      Map.entry("cleanroom", example("Requires the machine to receive the selected cleanroom type.", "Choose a cleanroom type compatible with the machine.", "cleanroom", "cleanroom")),
      Map.entry("environmental_hazard", example("Requires the environmental medical condition checked by GregTech.", "Enter the installed medical condition ID shown by GregTech.", "condition", "asbestosis")),
      Map.entry("ftb_quest", example("Checks completion of an FTB Quests quest.", "Use the quest's nonzero hexadecimal ID.", "questId", "2A")),
      Map.entry("game_stage", example("Checks a Game Stages stage.", "Use the exact stage name from the modpack.", "stageName", "example_stage")),
      Map.entry("heracles_quest", example("Checks completion of a Heracles quest.", "Use the exact quest ID from the modpack.", "questId", "example_quest")));

  public static GregTechConditionHelp forType(final GregTechConditions.Type type) {
    return HELP.get(type.id());
  }

  private static GregTechConditionHelp example(final String description, final String parameters, final String key, final String value) {
    return new GregTechConditionHelp(description, parameters, Map.of(key, value));
  }
}
