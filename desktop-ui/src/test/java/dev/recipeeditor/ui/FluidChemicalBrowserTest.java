package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FluidChemicalBrowserTest {
  private RegistryEntry fluid(String id, Map<String, String> metadata) {
    return new RegistryEntry(ResourceLocation.parse(id), ResourceKind.FLUID, id, "", Map.of(), List.of(), List.of(),
        DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "test", ResourceVisual.unavailable(ResourceVisual.Status.TEXTURE_NOT_FOUND, "test"), metadata);
  }

  @Test void flagsOverridePairedNamesAndUnpairedIdsRemainVisible() {
    var water = fluid("mod:water", Map.of());
    var model = new ResourceBrowserViewModel(new RegistryIndex(List.of(water, fluid("minecraft:empty", Map.of()))));
    for (String id : List.of("mod:flowing_water", "mod:water_flowing", "mod:water_flow")) {
      assertTrue(model.flowing(fluid(id, Map.of())));
      assertFalse(model.flowing(fluid(id, Map.of("source", "true"))));
    }
    assertTrue(model.flowing(fluid("other:liquid", Map.of("isSource", "false"))));
    assertFalse(model.flowing(fluid("mod:flowing_water", Map.of("isSource", "true"))));
    assertFalse(model.flowing(fluid("other:water_flow", Map.of())));
    assertTrue(model.flowing(fluid("other:liquid", Map.of("flowing", "true"))));
    for (var mode : ResourceBrowserViewModel.FilterMode.values()) {
      assertEquals(List.of(water), model.search(ResourceKind.FLUID, "", mode, ""));
      assertEquals(List.of(water), model.search(ResourceKind.FLUID, "", mode, "mod"));
    }
  }

  @Test void chemicalsUseMetadataAndTranslatedNames() {
    var chemical = new RegistryEntry(ResourceLocation.parse("mod:pink"), ResourceKind.CHEMICAL, "mod:pink", "",
        Map.of("en_us", "Pink Pigment"), List.of(), List.of(), DiscoveryConfidence.CONFIRMED_BY_RUNTIME, "test",
        ResourceVisual.unavailable(ResourceVisual.Status.TEXTURE_NOT_FOUND, "test"), Map.of("color", "ff0099"));
    var model = new ResourceBrowserViewModel(new RegistryIndex(List.of(chemical)));
    assertEquals(List.of(chemical), model.search(ResourceKind.CHEMICAL, "pigment", ResourceBrowserViewModel.FilterMode.SOURCE_MOD, "mod"));
    assertTrue(model.details(chemical, "en_us").contains("ff0099"));
    assertEquals("Pigment (name)", model.chemicalType(chemical));
  }
}
