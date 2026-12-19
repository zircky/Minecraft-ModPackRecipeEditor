package dev.recipeeditor.ui;

import dev.recipeeditor.integrations.StorageCellDisassemblySchema;
import dev.recipeeditor.integrations.ModdedRecipeSchema;
import dev.recipeeditor.recipeengine.RecipeSlotContent;
import dev.recipeeditor.recipeengine.RecipeSlotState;

import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeMachineLayout;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.*;
import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.*;

import java.util.*;

/**
 * Variable machine sections reuse slot textures/tooltips without pretending to be crafting grids.
 */
final class ProcessingRecipeLayoutView extends VBox {
  record SlotAddress(String group, int index, int recipeIndex, boolean perTick) {
  }

  private final Map<RecipeSlotView, SlotAddress> addresses = new LinkedHashMap<>();

  void configureSlots(final java.util.function.BiConsumer<RecipeSlotView, SlotAddress> configure) {
    addresses.forEach(configure);
  }

  ProcessingRecipeLayoutView(final RecipeMachineLayout model, final DiscoveryResult discovery, final TextureResourceService textures,
                             final double size, final String language) {
    setSpacing(14);
    setAlignment(Pos.TOP_CENTER);
    getStyleClass().add("processing-recipe-layout");
    if (model.groups().isEmpty() && model.brew().isEmpty()) {
      properties(model, discovery, textures);
      return;
    }
    if (model.geometry().isPresent()) {
      nativeGrid(model, discovery, textures, size, language);
      properties(model, discovery, textures);
      return;
    }
    final var inputs = new VBox(12);
    inputs.setAlignment(Pos.CENTER);
    final var outputs = new VBox(12);
    outputs.setAlignment(Pos.CENTER);
    for (final var group : model.groups()) {
      final Node section = section(group, discovery, textures, size, language);
      if (group.direction() == Direction.OUTPUT) outputs.getChildren().add(section);
      else if (group.direction() == Direction.INPUT) inputs.getChildren().add(section);
    }
    model.brew().ifPresent(brew -> {
      final var title = new Label((language.equals("ru_ru") ? "Напиток: " : "Brew: ") + brew.displayName(language));
      title.getStyleClass().add("section-title");
      final var evidence = new Label("Brew ID: " + brew.id() + "\nDeclared registry reference; effects, mana cost and container require runtime evidence");
      evidence.setWrapText(true);
      evidence.setMaxWidth(340);
      outputs.getChildren().add(new VBox(8, new Label("BREW RESULT"), title, evidence));
    });
    if (model.style() == Style.BREWING) {
      final var arrow = new RecipeArrowView();
      arrow.setRotate(90);
      getChildren().addAll(inputs, arrow, outputs);
    } else {
      final var row = new HBox(18, inputs, new RecipeArrowView(), outputs);
      row.setAlignment(Pos.CENTER);
      getChildren().add(row);
    }
    for (final var group : model.groups())
      if (group.direction() == Direction.AUXILIARY)
        getChildren().add(section(group, discovery, textures, size, language));
    properties(model, discovery, textures);
  }

  void arrange(final List<String> order) {
    if (order.isEmpty()) return;
    final var groups = new LinkedHashMap<String, VBox>();
    addresses.forEach((slot, address) -> {
      if (slot.getParent() instanceof FlowPane flow && flow.getParent() instanceof VBox section)
        groups.putIfAbsent("/" + address.group().replace("~", "~0").replace("/", "~1"), section);
    });
    if (groups.isEmpty() || !order.containsAll(groups.keySet())) return;
    final var row = new HBox(16);
    row.setAlignment(Pos.CENTER);
    for (final String path : order) {
      if (path.equals("->")) row.getChildren().add(new RecipeArrowView());
      else if (groups.containsKey(path)) {
        final var section = groups.get(path);
        final var flow = (FlowPane) section.getChildren().getLast();
        flow.setPrefWrapLength(flow.getChildren().size() * (flow.getChildren().getFirst().prefWidth(-1) + 6));
        row.getChildren().add(section);
      }
    }
    getChildren().setAll(row);
  }

  private void nativeGrid(final RecipeMachineLayout model, final DiscoveryResult discovery, final TextureResourceService textures,
                          final double size, final String language) {
    final var geometry = model.geometry().orElseThrow();
    final var grid = new GridPane(4, 4);
    final boolean assemblyLine = geometry.source().equals("Assembly Line");
    grid.setAlignment(Pos.CENTER);
    grid.getStyleClass().add("gregtech-native-layout");
    for (int column = 0; column < geometry.width(); column++)
      grid.getColumnConstraints().add(new ColumnConstraints(size));
    for (int row = 0; row < geometry.height(); row++) grid.getRowConstraints().add(new RowConstraints(size));
    final var indexed = new HashMap<String, Map<Integer, Slot>>();
    final var directions = new HashMap<String, Direction>();
    for (final var group : model.groups()) {
      final var slots = new HashMap<Integer, Slot>();
      group.slots().forEach(slot -> slots.put(slot.contentIndex(), slot));
      indexed.put(group.label(), slots);
      directions.put(group.label(), group.direction());
    }
    for (final var position : geometry.slots()) {
      final boolean output = directions.get(position.group()) == Direction.OUTPUT
          || !directions.containsKey(position.group()) && position.group().endsWith(" outputs");
      final var slots = indexed.get(position.group());
      final var value = slots == null ? null : slots.remove(position.index());
      final var kind = position.group().startsWith("Fluid ") ? SlotKind.FLUID : SlotKind.ITEM;
      final var display = value == null ? new Slot(kind, position.group() + " #" + (position.index() + 1), "") : value;
      final var node = slot(display, output, discovery, textures, size, language);
      addresses.put(node, address(position.group(), position.index(), display));
      grid.add(node, position.column(), position.row());
      if (assemblyLine && output && geometry.slots().stream()
          .filter(candidate -> directions.get(candidate.group()) == Direction.OUTPUT).count() == 1) {
        GridPane.setRowSpan(node, geometry.height());
        GridPane.setValignment(node, javafx.geometry.VPos.CENTER);
      }
    }
    final var arrow = new RecipeArrowView();
    grid.add(arrow, geometry.arrowColumn(), geometry.arrowRow());
    if (assemblyLine) {
      GridPane.setRowSpan(arrow, geometry.height());
      GridPane.setValignment(arrow, javafx.geometry.VPos.CENTER);
    }
    GridPane.setHalignment(arrow, javafx.geometry.HPos.CENTER);
    final var scroll = new ScrollPane(grid);
    scroll.setFitToWidth(true);
    scroll.setPannable(true);
    scroll.setMaxHeight(460);
    scroll.setPrefViewportHeight(Math.min(438, geometry.height() * (size + 4)));
    scroll.getStyleClass().add("gregtech-layout-scroll");
    scroll.setAccessibleText(geometry.source());
    getChildren().add(scroll);
    for (final var group : model.groups()) {
      final var remaining = indexed.get(group.label());
      if (!remaining.isEmpty()) getChildren().add(section(new Group(group.label(), group.direction(),
          group.slots().stream().filter(value -> remaining.containsKey(value.contentIndex())).toList()), discovery, textures, size, language));
    }
  }

  private void properties(final RecipeMachineLayout model, final DiscoveryResult discovery, final TextureResourceService textures) {
    final var rows = new VBox(5);
    rows.setAlignment(Pos.TOP_LEFT);
    rows.setMaxWidth(USE_PREF_SIZE);
    rows.setId("recipe-machine-properties");
    model.properties().forEach((name, value) -> {
      final var text = new Label(name + ": " + (value.length() > 240 ? value.substring(0, 240) + "… (full value in Raw JSON)" : value));
      text.setWrapText(true);
      text.setMaxWidth(600);
      addIcon(model.icons().get(name), discovery, textures, 24).ifPresent(text::setGraphic);
      final var rgb = model.colors().get(name);
      if (name.startsWith("Energy ") && value.contains(" · ")) {
        final int separator = value.lastIndexOf(" · ");
        final var usage = new Label(name + ": " + value.substring(0, separator));
        final var tier = new Label(value.substring(separator));
        if (rgb != null) tier.setTextFill(javafx.scene.paint.Color.rgb(rgb >> 16, (rgb >> 8) & 255, rgb & 255));
        final var row = new HBox(usage, tier);
        row.setAlignment(Pos.CENTER_LEFT);
        rows.getChildren().add(row);
        return;
      }
      if (rgb != null) {
        final var badge = new javafx.scene.shape.Circle(5, javafx.scene.paint.Color.rgb(rgb >> 16, (rgb >> 8) & 255, rgb & 255));
        badge.setStroke(javafx.scene.paint.Color.LIGHTGRAY);
        text.setGraphic(badge);
      }
      rows.getChildren().add(text);
    });
    if (!rows.getChildren().isEmpty()) getChildren().add(rows);
  }

  private Optional<Node> addIcon(final String rawId, final DiscoveryResult discovery, final TextureResourceService textures, final int size) {
    if (rawId == null) return Optional.empty();
    try {
      final var id = dev.recipeeditor.core.ResourceLocation.parse(rawId);
      return discovery.registry().find(id).stream().filter(entry -> entry.kind() == ResourceKind.ITEM || entry.kind() == ResourceKind.BLOCK)
          .findFirst().map(entry -> new ResourcePreview(entry, discovery, textures, size, () -> getScene() != null, preview -> {
          }));
    } catch (IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  private Node section(final Group group, final DiscoveryResult discovery, final TextureResourceService textures, final double size, final String language) {
    final var slots = new FlowPane(6, 6);
    slots.setAlignment(Pos.CENTER);
    slots.setPrefWrapLength((size + 6) * 4);
    slots.setMaxWidth((size + 6) * 4);
    for (final var value : group.slots()) {
      final var node = slot(value, group.direction() == Direction.OUTPUT, discovery, textures, size, language);
      addresses.put(node, address(group.label(), value.contentIndex(), value));
      slots.getChildren().add(node);
    }
    final String label = switch (group.label()) {
      case StorageCellDisassemblySchema.CELL -> language.equals("ru_ru") ? "Ячейка" : "Storage cell";
      case StorageCellDisassemblySchema.OUTPUTS -> language.equals("ru_ru") ? "Возвращаемые предметы" : "Recovered items";
      case ModdedRecipeSchema.UPGRADE_ITEM -> language.equals("ru_ru") ? "Предмет улучшения" : "Upgrade item";
      case ModdedRecipeSchema.UPGRADED_BLOCK -> language.equals("ru_ru") ? "Улучшенный блок" : "Upgraded block";
      default -> group.label().replace('_', ' ');
    };
    final var box = new VBox(8, new Label(label), slots);
    box.setAlignment(Pos.CENTER);
    return box;
  }

  private SlotAddress address(final String group, final int index, final Slot slot) {
    return new SlotAddress(group, index, slot.rawJson().isBlank() ? -1 : slot.recipeIndex(), slot.perTick());
  }

  private RecipeSlotView slot(final Slot value, final boolean output, final DiscoveryResult discovery,
                              final TextureResourceService textures, final double size, final String language) {
    RecipeSlotContent content = output && value.kind() == SlotKind.ITEM
        ? RecipeSlotContent.parseResult(value.rawJson()) : RecipeSlotContent.parse(value.rawJson());
    final var kind = ResourceKind.valueOf(value.kind().name());
    if (value.kind() == SlotKind.CHEMICAL && content.kind() == RecipeSlotContent.Kind.TAG)
      content = new RecipeSlotContent(RecipeSlotContent.Kind.CHEMICAL, content.id(), content.amount(), List.of(), RecipeSlotState.UNKNOWN);
    final var slot = new RecipeSlotView(content, discovery, textures, size, language, kind, value.perTick());
    slot.setOnAction(event -> slot.setSelected(false));
    slot.getStyleClass().add(output ? "recipe-output-slot" : "recipe-input-slot");
    if (kind == ResourceKind.FLUID) slot.getStyleClass().add("recipe-fluid-tank");
    slot.setAccessibleText(value.role() + " · " + value.kind() + (value.annotation().isBlank() ? "" : " · " + value.annotation().strip()));
    slot.describeTooltip(value.kind() == SlotKind.BLOCK ? "Block-state catalyst\n" + value.rawJson() + "\n" : "",
        value.annotation().isBlank() ? "" : "\n" + value.annotation().strip());
    slot.showChance(value.chanceOverlay(), size, !output);
    if (!value.badge().isBlank() && slot.getGraphic() instanceof StackPane graphic) {
      final var badge = new Label(value.badge());
      badge.getStyleClass().add("slot-quantity");
      StackPane.setAlignment(badge, Pos.BOTTOM_LEFT);
      graphic.getChildren().add(badge);
    }
    return slot;
  }
}
