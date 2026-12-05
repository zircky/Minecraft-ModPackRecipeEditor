package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.GregTechMachineCatalog;
import dev.recipeeditor.recipeengine.RecipeSlotContent;
import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.function.Consumer;

final class GregTechResearchEditor {
  private final GregTechResearch research = new GregTechResearch();
  private final RecipeEditorContext context;
  private final List<GregTechResearch.Link> observed;
  private final TextureResourceService textures;
  private final List<GregTechMachineCatalog.Machine> machines;
  private final Consumer<GregTechResearch.Link> stage;

  GregTechResearchEditor(final RecipeEditorContext context, final List<GregTechResearch.Link> observed,
      final TextureResourceService textures, final List<GregTechMachineCatalog.Machine> machines,
      final Consumer<GregTechResearch.Link> stage) {
    this.context = context;
    this.observed = observed;
    this.textures = textures;
    this.machines = machines;
    this.stage = stage;
  }

  Node condition(final JsonNode condition, final int index) {
    final var result = new VBox(8);
    final boolean modern = condition.path("type").asText().equals("gtceu:research");
    final var entries = condition.path("research");
    for (final var entry : entries) {
      final var key = research.key(entry, modern);
      final var saved = entry.path(modern ? "data_item" : "dataItem");
      final var matches = observed.stream().filter(link -> link.key().equals(key) && link.modern() == modern
          && GregTechResearch.item(link.carrier()).equals(GregTechResearch.item(saved))).toList();
      if (matches.size() == 1) {
        final var link = matches.getFirst();
        result.getChildren().add(details(link, index, condition, entries.size() == 1));
        final var edit = new Button("Edit research");
        edit.setDisable(entries.size() != 1);
        edit.setOnAction(event -> edit(edit, link, index, condition, null));
        result.getChildren().add(edit);
      } else {
        result.getChildren().addAll(new Label("Existing Research Reference · " + key.id()),
            slot("Recorded data item", stack(saved, false), null),
            new Label(matches.isEmpty() ? "Linked research recipe unavailable" : "Several recipes match this research reference"));
      }
    }
    final var remove = new Button("Remove research condition");
    remove.setOnAction(event -> context.changeCondition().accept(index, null));
    result.getChildren().add(remove);
    return result;
  }

  Node add() {
    final var add = new Button("+ Add research");
    add.setDisable(observed.isEmpty());
    add.setOnAction(event -> {
      final var choices = new ChoiceDialog<>(observed.getFirst().recipe().id().toString(),
          observed.stream().map(link -> link.recipe().id().toString()).distinct().sorted().toList());
      choices.initOwner(add.getScene().getWindow());
      choices.setTitle("Choose a research recipe");
      new UiTheme().apply(choices);
      choices.showAndWait().flatMap(id -> observed.stream().filter(link -> link.recipe().id().toString().equals(id)).findFirst())
          .ifPresent(link -> edit(add, link, -1, null, null));
    });
    return add;
  }

  private Node details(final GregTechResearch.Link link, final int index, final JsonNode condition, final boolean editable) {
    final var machine = machines.stream().filter(value -> value.id().equals(link.recipe().type().location().orElseThrow())).findFirst();
    final var known = machine.stream().flatMap(value -> value.registeredMachines().stream())
        .filter(value -> value.relationshipStatus().equals("OBSERVED")).toList();
    final var title = new HBox(8);
    final String icon = known.size() == 1 ? known.getFirst().id().toString()
        : machine.map(value -> value.metadata().getOrDefault("gt.presentation.icon", "")).orElse("");
    if (!icon.isBlank()) title.getChildren().add(slot("", "{\"item\":\"" + icon + "\"}", null));
    final String categoryName = link.station() ? "Research Station" : "Scanner";
    final var registry = context.discovery().registry();
    final String machineName = known.size() == 1 ? registry.find(known.getFirst().id()).stream()
        .filter(entry -> entry.kind() == ResourceKind.ITEM).findFirst()
        .map(entry -> new ResourceBrowserViewModel(registry).displayName(entry, context.language()))
        .orElse(known.getFirst().label()) : categoryName;
    title.getChildren().add(new Label(machineName));
    if (known.size() != 1) title.getChildren().add(new Label("Specific machine unverified"));
    final var properties = new java.util.HashMap<String, String>();
    new dev.recipeeditor.integrations.gregtech.GregTechPresentation(machine.map(GregTechMachineCatalog.Machine::metadata)
        .orElse(java.util.Map.of())).describe(properties, new java.util.HashMap<>(), new java.util.HashMap<>(),
        com.google.gson.JsonParser.parseString(link.payload().toString()).getAsJsonObject(), new com.google.gson.JsonObject());
    final String energy = properties.getOrDefault("Energy usage", voltage(link) + " EU/t");
    return new VBox(8, title, new Label(link.key().id()),
        new HBox(8, slot("Research item", stack(link.subject(), false),
                editable ? () -> edit(title, link, index, condition, PickSlot.SUBJECT) : null),
            slot("Data item", stack(link.carrier(), false),
                editable ? () -> edit(title, link, index, condition, PickSlot.CARRIER) : null), new RecipeArrowView(),
            slot("Result", stack(link.result(), true), null)),
        new Label((link.station() ? "Total CWU · " : "Duration (ticks) · ") + link.payload().path("duration").asInt()
            + "   Energy · " + energy + (link.station() ? "   CWU/t · " + computation(link) : "")));
  }

  private enum PickSlot { SUBJECT, CARRIER }

  private void edit(final Node owner, final GregTechResearch.Link original, final int index, final JsonNode condition,
                    final PickSlot firstSlot) {
    final var dialog = new Dialog<GregTechResearch.Link>();
    dialog.initOwner(owner.getScene().getWindow());
    dialog.setTitle("Edit research for this Assembly Line recipe");
    new UiTheme().apply(dialog);
    dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
    final var subject = new javafx.beans.property.SimpleObjectProperty<>(ResourceLocation.parse(GregTechResearch.item(original.subject())));
    final var medium = new javafx.beans.property.SimpleObjectProperty<>(original);
    final var duration = new TextField(original.payload().path("duration").asText());
    final var energy = new TextField(Long.toString(voltage(original)));
    final var cwu = new TextField(Integer.toString(computation(original)));
    final var preview = new VBox();
    final var compatible = observed.stream().filter(link -> link.modern() == original.modern() && link.station() == original.station())
        .map(link -> GregTechResearch.item(link.carrier())).collect(java.util.stream.Collectors.toSet());
    final var message = new Label();
    final Runnable pickSubject = () ->
            new IngredientPicker(dialog.getDialogPane().getScene().getWindow(), context.discovery(),
                ResourceKind.ITEM, false, false, subject.get().toString().equals(GregTechResearch.item(original.subject()))
                    ? stack(original.subject(), false) : "{\"item\":\"" + subject.get() + "\"}", context.language())
                .showAndWait().ifPresent(choice -> subject.set(choice.id()));
    final Runnable pickCarrier = () ->
            new IngredientPicker(dialog.getDialogPane().getScene().getWindow(), carrierRegistry(compatible),
                ResourceKind.ITEM, false, false, stack(medium.get().carrier(), false), context.language())
                .showAndWait().ifPresent(choice -> {
                  final var carrier = observed.stream().filter(link -> link.modern() == original.modern()
                      && link.station() == original.station() && GregTechResearch.item(link.carrier()).equals(choice.id().toString())).findFirst();
                  if (carrier.isPresent()) {
                    medium.set(carrier.get());
                    message.setText("");
                  } else message.setText("Choose an observed data item for this research type.");
                });
    final Runnable render = () -> preview.getChildren().setAll(new HBox(8,
        slot("Research item", "{\"item\":\"" + subject.get() + "\"}", pickSubject),
        slot("Data item", stack(medium.get().carrier(), false), pickCarrier),
        new RecipeArrowView(), slot("Result", stack(medium.get().result(), true), null)));
    subject.addListener((o, a, b) -> render.run());
    medium.addListener((o, a, b) -> render.run());
    render.run();
    final var content = new VBox(8, preview, new HBox(8, new Label(original.station() ? "Total CWU" : "Duration (ticks)"), duration),
        new HBox(8, new Label("EU/t"), energy), message);
    if (original.station()) content.getChildren().add(new HBox(8, new Label("CWU/t"), cwu));
    dialog.getDialogPane().setContent(content);
    final var pending = new java.util.concurrent.atomic.AtomicReference<GregTechResearch.Link>();
    dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
      try {
        final int time = Integer.parseInt(duration.getText());
        final long eu = Long.parseLong(energy.getText());
        final int computation = Integer.parseInt(cwu.getText());
        if (time <= 0 || eu <= 0 || original.station() && computation <= 0)
          throw new IllegalArgumentException("Use positive research parameters.");
        pending.set(research.fork(original, medium.get(), context.recipe().id(), subject.get(), time, eu, computation));
      } catch (RuntimeException invalid) {
        message.setText(invalid.getMessage() == null ? "This research could not be edited." : invalid.getMessage());
        event.consume();
      }
    });
    dialog.setResultConverter(button -> button == ButtonType.OK ? pending.get() : null);
    if (firstSlot != null) dialog.setOnShown(event -> javafx.application.Platform.runLater(
        firstSlot == PickSlot.SUBJECT ? pickSubject : pickCarrier));
    dialog.showAndWait().ifPresent(link -> {
      stage.accept(link);
      context.changeCondition().accept(index, research.updateReference(condition, link));
    });
  }

  private dev.recipeeditor.recipeengine.DiscoveryResult carrierRegistry(final java.util.Set<String> allowed) {
    final var discovery = context.discovery();
    final var registry = new dev.recipeeditor.registry.RegistryIndex(discovery.registry().entries(ResourceKind.ITEM).stream()
        .filter(entry -> allowed.contains(entry.id().toString())).toList());
    return new dev.recipeeditor.recipeengine.DiscoveryResult(discovery.selectedRoot(), registry, discovery.recipes(),
        discovery.diagnostics(), discovery.elapsedMillis(), discovery.installedMods());
  }

  private Node slot(final String label, final String json, final Runnable pick) {
    final var slot = new RecipeSlotView(RecipeSlotContent.parse(json), context.discovery(), textures, 48, context.language(), ResourceKind.ITEM);
    if (pick != null) slot.editable(pick, null);
    return new VBox(4, new Label(label), slot);
  }

  private String stack(final JsonNode input, final boolean output) {
    final var node = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
        .put("item", GregTechResearch.item(input));
    if (input.has("components")) node.set("components", input.get("components"));
    if (input.has("nbt")) node.set("nbt", input.get("nbt"));
    if (input.has("tag")) node.put("nbt", input.get("tag").toString());
    if (output && input.has("count")) node.set("count", input.get("count"));
    return node.toString();
  }

  private long voltage(final GregTechResearch.Link link) {
    final var content = link.payload().path("tickInputs").path(link.capability("eu")).path(0).path("content");
    return content.isObject() ? content.path("voltage").asLong() : content.asLong();
  }

  private int computation(final GregTechResearch.Link link) {
    return link.payload().path("tickInputs").path(link.capability("cwu")).path(0).path("content").asInt();
  }
}
