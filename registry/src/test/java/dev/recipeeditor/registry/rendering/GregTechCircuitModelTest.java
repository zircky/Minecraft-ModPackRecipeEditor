package dev.recipeeditor.registry.rendering;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.registry.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

final class GregTechCircuitModelTest {
  @Test
  void resolvesDistinctConfiguredSpritesAndRejectsUnsupportedPredicates() {
    final var resolver = new GregTechCircuitModel();
    final var item = ResourceLocation.parse("gtceu:programmed_circuit");
    final String overrides = """
        {"parent":"minecraft:item/generated","overrides":[
          {"predicate":{"gtceu:circuit":0},"model":"gtceu:item/programmed_circuit/0"},
          {"predicate":{"gtceu:circuit":0.04},"model":"gtceu:item/programmed_circuit/4"},
          {"predicate":{"gtceu:circuit":0.06},"model":"gtceu:item/programmed_circuit/6"}]}
        """;
    final var catalog = catalog(overrides);
    final var four = resolver.resolve(catalog, item, "{Configuration:4}").orElseThrow();
    assertTrue(four.layers().getFirst().source().internalPath().endsWith("/4.png"));
    final var six = resolver.resolve(catalog, item, "{Configuration:6}").orElseThrow();
    assertTrue(six.layers().getFirst().source().internalPath().endsWith("/6.png"));
    final var modern = resolver.resolveComponents(catalog, item, "{\"gtceu:circuit_config\":6}").orElseThrow();
    assertTrue(modern.layers().getFirst().source().internalPath().endsWith("/6.png"));
    assertTrue(resolver.resolveComponents(catalog, item, "{\"gtceu:circuit_config\":33}").isEmpty());
    assertTrue(resolver.resolveComponents(catalog, item, "{\"gtceu:circuit_config\":6,\"other:variant\":1}").isEmpty());
    assertTrue(resolver.resolve(catalog, item, "{Configuration:33}").isEmpty());
    assertTrue(resolver.resolve(catalog, item, "{Configuration:4,other:1}").isEmpty());
    assertTrue(resolver.resolve(catalog(overrides.replace("0.04", "0.04,\"other:property\":1")), item, "{Configuration:4}").isEmpty());
  }

  private ResourceAssetCatalog catalog(final String overrides) {
    final var documents = new java.util.ArrayList<ResourceDocument>();
    documents.add(new ResourceDocument(source("models/item/programmed_circuit.json"), overrides));
    final var textures = new java.util.ArrayList<ResourceSource>();
    for (final int configuration : List.of(0, 4, 6)) {
      documents.add(new ResourceDocument(source("models/item/programmed_circuit/" + configuration + ".json"),
          "{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"gtceu:item/programmed_circuit/" + configuration + "\"}}"));
      textures.add(source("textures/item/programmed_circuit/" + configuration + ".png"));
    }
    return new ResourceAssetCatalog(new ResourceScanResult(documents, textures, List.of()));
  }

  private ResourceSource source(final String path) {
    return new ResourceSource(SourceType.MOD_JAR, List.of("gtceu"), Path.of("gtceu.jar"), "assets/gtceu/" + path, "fixture");
  }
}
