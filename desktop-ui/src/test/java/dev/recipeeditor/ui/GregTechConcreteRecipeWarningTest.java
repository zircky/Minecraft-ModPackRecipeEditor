package dev.recipeeditor.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.recipeeditor.companionprotocol.RuntimeData;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GregTechConcreteRecipeWarningTest {
  @Test
  void warnsOnlyForObservedGeneratedShapesAndDistinguishesOutputDrift() {
    final var extractor = recipe("gtceu:extractor/extract_blue_concrete", "gtceu:extractor",
        "{\"inputs\":{\"gtceu:item\":[{\"content\":{\"ingredient\":{\"tag\":\"c:storage_blocks/concrete\"}}}]}}");
    assertTrue(GregTechConcreteRecipeWarning.describe(extractor).orElseThrow().contains("ID can change"));
    final var unrelated = recipe("gtceu:extractor/extract_blue_concrete", "gtceu:extractor", "{}");
    assertTrue(GregTechConcreteRecipeWarning.describe(unrelated).isEmpty());
    final var casting = recipe("gtceu:fluid_solidifier/solidify_concrete_block", "gtceu:fluid_solidifier",
        "{\"inputs\":[{\"tag\":\"c:concrete\"},{\"item\":\"gtceu:block_casting_mold\"}]}");
    assertTrue(GregTechConcreteRecipeWarning.describe(casting).orElseThrow().contains("output variant can change"));
  }

  private static RuntimeData.Recipe recipe(final String id, final String type, final String payload) {
    final var properties = new JsonObject();
    properties.add("codecPayload", JsonParser.parseString(payload));
    return new RuntimeData.Recipe(id, type, type, "fixture", "fixture", RuntimeData.Support.SUPPORTED, properties, "fixture", List.of());
  }
}
