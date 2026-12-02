package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.*;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.registry.*;
import javafx.scene.control.ComboBox;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
final class InstalledModFilterTest {
  @Test
  void projectSwitchKeepsDatapackNamespacesOutOfInstalledChoices() throws Exception {
    final var old = project("create", "botania");
    final var next = project("ae2");
    try (final var textures = new TextureResourceService()) {
      FxLayoutTestSupport.run(() -> {
        assertEquals(Set.of("All", "minecraft", "gtceu", "create", "botania"), choices(old, textures));
        assertEquals(Set.of("All", "minecraft", "gtceu", "ae2"), choices(next, textures));
        assertEquals(Set.of("All", "minecraft", "gtceu", "ae2"), choices(next, textures));
      });
    }
    final var search = new ResourceBrowserViewModel(next.registry());
    assertEquals(List.of("pack_data"), search.namespaces(ResourceKind.ITEM));
    assertEquals(1, search.search(ResourceKind.ITEM, "", ResourceBrowserViewModel.FilterMode.SOURCE_MOD, "gtceu").size());
    assertTrue(search.search(ResourceKind.ITEM, "", ResourceBrowserViewModel.FilterMode.SOURCE_MOD, "pack_data").isEmpty());
    assertEquals("GregTech CEu Modern", next.installedMods().label("gtceu"));
  }

  @SuppressWarnings("unchecked")
  private Set<String> choices(final DiscoveryResult data, final TextureResourceService textures) {
    final var view = new ResourceBrowserView(data, textures, query -> {
    }, (entry, uses) -> false);
    new javafx.scene.Scene(view, 1000, 700);
    view.show(ResourceKind.ITEM);
    view.applyCss();
    view.layout();
    final var mode = view.lookupAll(".combo-box").stream().filter(ComboBox.class::isInstance).map(ComboBox.class::cast)
        .filter(box -> box.getItems().contains(ResourceBrowserViewModel.FilterMode.SOURCE_MOD)).findFirst().orElseThrow();
    final var filter = (ComboBox<String>) view.lookupAll(".combo-box").stream().filter(ComboBox.class::isInstance).map(ComboBox.class::cast)
        .filter(box -> "Resource source filter".equals(box.getAccessibleText())).findFirst().orElseThrow();
    final var namespaces = List.copyOf(filter.getItems());
    assertEquals(List.of("All", "minecraft"), namespaces.subList(0, 2));
    mode.setValue(ResourceBrowserViewModel.FilterMode.SOURCE_MOD);
    assertEquals(namespaces, filter.getItems());
    return new HashSet<>(namespaces);
  }

  private DiscoveryResult project(final String... ids) {
    final var mods = new ArrayList<ModDefinition>();
    mods.add(mod("gtceu", "GregTech CEu Modern"));
    for (final String id : ids) mods.add(mod(id, id));
    final var data = FxLayoutTestSupport.discovery();
    final var sources = List.of(new ResourceSource(SourceType.MOD_JAR, List.of("gtceu"), Path.of("fixture.jar"), "item.json", "Fixture"));
    final var entry = new RegistryEntry(ResourceLocation.parse("pack_data:component"), ResourceKind.ITEM, "Component", "", Map.of(), sources, List.of(), DiscoveryConfidence.INFERRED_FROM_RESOURCES, "Fixture");
    return new DiscoveryResult(data.selectedRoot(), new RegistryIndex(List.of(entry)), data.recipes(), List.of(), 0, new InstalledMods(mods));
  }

  private ModDefinition mod(final String id, final String name) {
    return new ModDefinition(new ModMetadata(id, name, "1", "", List.of(), List.of(), ModLoaderType.FORGE, "", ""), Path.of(id + ".jar"), ScanStatus.OK, List.of());
  }
}
