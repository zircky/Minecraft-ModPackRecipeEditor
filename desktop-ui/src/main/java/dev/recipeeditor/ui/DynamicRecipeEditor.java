package dev.recipeeditor.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeSlotContent;
import dev.recipeeditor.registry.TextureResourceService;
import dev.recipeeditor.registry.ResourceKind;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.ListView;
import javafx.scene.control.Tooltip;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

final class DynamicRecipeEditor {
  private static final com.fasterxml.jackson.databind.ObjectReader JSON = new com.fasterxml.jackson.databind.ObjectMapper()
      .reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  private static JsonElement parseFieldJson(final String text) {
    try {
      final var value = JSON.readTree(text);
      if (value.isMissingNode()) throw new IllegalArgumentException("Enter a JSON value");
      return JsonParser.parseString(text);
    } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
      throw new IllegalArgumentException(invalid.getOriginalMessage(), invalid);
    }
  }
  static boolean hasEditableFields(final JsonObject root) {
    return root.keySet().stream().anyMatch(DynamicRecipeEditor::recipeField);
  }

  private static boolean recipeField(final String name) {
    return !name.equals("type") && !name.equals("neoforge:conditions") && !name.equals("forge:conditions");
  }

  private record Field(String key, int index) {
    JsonElement get(final JsonElement node) {
      return key == null ? node.getAsJsonArray().get(index) : node.getAsJsonObject().get(key);
    }

    void set(final JsonElement node, final JsonElement value) {
      if (key == null) node.getAsJsonArray().set(index, value);
      else node.getAsJsonObject().add(key, value);
    }
  }

  Node create(final RecipeDefinition recipe, final DiscoveryResult discovery, final TextureResourceService textures,
              final double slotSize, final String language, final RecipeViewerRoles viewerRoles, final boolean creating,
              final Consumer<UnaryOperator<String>> edit,
              final java.util.function.BiConsumer<InferredRecipeSlots.Slot, UnaryOperator<String>> editSlot,
              final ProjectSlotRoles projectRoles, final Runnable refresh,
              final java.util.Collection<dev.recipeeditor.companionprotocol.RuntimeData.Recipe> roleExamples) {
    final var root = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
    final var content = new VBox(8, new Label(recipe.type().displayId()),
        new Label("Fields observed in this recipe · Save checks the game serializer"));
    final String serializer = recipe.type().displayId();
    final var inferred = new ArrayList<InferredRecipeSlots.Slot>();
    final var roleChoices = new java.util.LinkedHashMap<dev.recipeeditor.recipeengine.editor.StoredSlotRole.Key, InferredRecipeSlots.Slot>();
    int unconfirmed = 0;
    for (final var slot : new InferredRecipeSlots().find(root, viewerRoles, recipe.id().toString(), creating)) {
      if (projectRoles == null || serializer.isEmpty() || !slot.pickable()) {
        inferred.add(slot);
        continue;
      }
      final var key = ProjectSlotRoles.key(serializer, slot, root);
      final var saved = projectRoles.get(key);
      inferred.add(saved != null && slot.confidence() == InferredRecipeSlots.Confidence.LOW ? slot.withUserRole(saved.role()) : slot);
      if (!creating && (saved != null || slot.confidence() == InferredRecipeSlots.Confidence.LOW)) {
        roleChoices.putIfAbsent(key, slot);
        if (saved == null) unconfirmed++;
      }
    }
    visualSlots(recipe, inferred, discovery, textures, slotSize, language,
        (owner, slot) -> openSlot(owner, recipe, slot, discovery, language, editSlot)).ifPresent(content.getChildren()::add);
    if (!roleChoices.isEmpty())
      content.getChildren().add(roleBanner(serializer, unconfirmed, roleChoices, projectRoles, refresh, roleExamples, viewerRoles));
    final var readOnlyFields = new java.util.HashSet<String>();
    for (final var slot : inferred) readOnlyFields.add(slot.address().getFirst().key());
    root.entrySet().stream().filter(entry -> !entry.getKey().equals("type")).forEach(entry ->
        content.getChildren().add((!recipeField(entry.getKey()) || serializer.equals("gtceu:crafting_shaped_strict")
            || readOnlyFields.contains(entry.getKey()))
            ? readOnlyField(entry.getKey() + " · read-only selector", entry.getValue())
            : field(entry.getKey(), entry.getValue(), List.of(new Field(entry.getKey(), -1)), discovery, language, edit)));
    return content;
  }

  private Node roleBanner(final String serializer, final int unconfirmed,
                          final java.util.Map<dev.recipeeditor.recipeengine.editor.StoredSlotRole.Key, InferredRecipeSlots.Slot> choices,
                          final ProjectSlotRoles projectRoles, final Runnable refresh,
                          final java.util.Collection<dev.recipeeditor.companionprotocol.RuntimeData.Recipe> examples,
                          final RecipeViewerRoles roles) {
    final var paths = new ComboBox<dev.recipeeditor.recipeengine.editor.StoredSlotRole.Key>();
    paths.setAccessibleText("Slot paths");
    paths.getItems().setAll(choices.keySet());
    paths.setConverter(new javafx.util.StringConverter<>() {
      @Override public String toString(final dev.recipeeditor.recipeengine.editor.StoredSlotRole.Key key) {
        return key == null ? "" : key.pointer();
      }
      @Override public dev.recipeeditor.recipeengine.editor.StoredSlotRole.Key fromString(final String path) {
        return choices.keySet().stream().filter(key -> key.pointer().equals(path)).findFirst().orElse(null);
      }
    });
    final var action = new Button();
    final var info = new Label(unconfirmed == 0 ? "Confirmed slot roles for " + serializer
        : "Unconfirmed slot roles for " + serializer + " (" + unconfirmed + " slots)");
    info.setWrapText(true);
    paths.valueProperty().addListener((ignored, previous, key) ->
        action.setText(projectRoles.get(key) == null ? "Confirm for type" : "Revoke confirmation"));
    paths.getSelectionModel().selectFirst();
    action.setOnAction(event -> {
      final var key = paths.getValue();
      if (projectRoles.get(key) == null) {
        final var review = RoleConfirmationReview.inspect(key, examples, roles);
        final var selected = confirmRole(action, key, choices.get(key), review);
        if (selected.isEmpty()) return;
        projectRoles.confirm(key, selected.orElseThrow());
      } else projectRoles.revert(key);
      refresh.run();
    });
    return new FlowPane(8, 4, info, paths, action);
  }

  Optional<Node> visualSlots(final RecipeDefinition recipe, final List<InferredRecipeSlots.Slot> inferred,
                             final DiscoveryResult discovery, final TextureResourceService textures, final double slotSize,
                             final String language, final java.util.function.BiConsumer<Node, InferredRecipeSlots.Slot> open) {
    return new InferredRecipeSlots().layout(inferred).map(machine -> {
      final var layout = new RecipeLayoutModel(recipe.type().displayId(), RecipeLayoutProvider.Kind.PROCESSING,
          List.of(), RecipeSlotContent.parse(""), false, java.util.Map.of(), Optional.of(machine));
      final var view = new RecipeLayoutRenderer(layout, discovery, textures, slotSize, language,
          RecipeLayoutRenderer.Mode.VIEWER, null);
      final var addresses = new java.util.HashMap<ProcessingRecipeLayoutView.SlotAddress, InferredRecipeSlots.Slot>();
      for (final var slot : inferred)
        addresses.put(new ProcessingRecipeLayoutView.SlotAddress(slot.group(), slot.index(), slot.index(), false), slot);
      view.machineSlots((tile, address) -> {
        final var slot = addresses.get(address);
        if (slot == null) return;
        if (structureOnly(recipe.type().displayId(), slot))
          tile.describeTooltip("", "\n" + structureOnlyMessage(language));
        if (slot.pickable()) tile.editable(() -> open.accept(tile, slot), null);
      });
      final var box = new VBox(6, view);
      for (final var slot : inferred) {
        if (slot.structuredEditable()) {
          final var button = new Button("Edit slot JSON " + slot.pointer());
          button.setOnAction(event -> open.accept(button, slot));
          box.getChildren().add(button);
        } else if (slot.roleConflict()) {
          final var reason = new Label(slot.pointer() + " · " + slot.roleHint());
          reason.setWrapText(true);
          box.getChildren().add(reason);
        }
      }
      return box;
    });
  }

  static boolean structureOnly(final String serializer, final InferredRecipeSlots.Slot slot) {
    return slot.isTag() && (serializer.equals("immersiveengineering:generator_fuel") && slot.pointer().equals("/fluidTag")
        || serializer.equals("immersiveengineering:mineral_mix") && (slot.pointer().startsWith("/ores/")
            || slot.pointer().startsWith("/spoils/")));
  }

  static String structureOnlyMessage(final String language) {
    return "ru_ru".equalsIgnoreCase(language)
        ? "Проверено только по структуре. Сериализатор принимает отсутствующие теги."
        : "Checked for structure only. The serializer accepts unresolved tags.";
  }

  private Optional<dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction> confirmRole(final Button owner,
      final dev.recipeeditor.recipeengine.editor.StoredSlotRole.Key key, final InferredRecipeSlots.Slot slot,
      final RoleConfirmationReview.Review review) {
    final var dialog = new Dialog<dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction>();
    if (owner.getScene() != null && owner.getScene().getWindow() != null) dialog.initOwner(owner.getScene().getWindow());
    dialog.setTitle("Confirm slot role");
    dialog.setHeaderText(key.serializer() + " · " + key.pointer());
    final var choice = new ComboBox<dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction>();
    choice.getItems().setAll(dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction.values());
    choice.setValue(slot.role());
    final var rows = new ListView<RoleConfirmationReview.Row>();
    rows.getItems().setAll(review.recipes());
    rows.setPrefHeight(170);
    final var examples = new ListView<String>();
    examples.setPrefHeight(125);
    rows.getSelectionModel().selectedItemProperty().addListener((ignored, previous, row) -> {
      if (row == null) examples.getItems().clear();
      else examples.getItems().setAll(row.slots().stream().map(example ->
          example.pointer() + " · " + example.resource() + " · "
              + (example.affected() ? "matches schema" : "different schema")
              + (example.viewerRoles().isEmpty() ? "" : " · recorded roles " + example.viewerRoles())).toList());
    });
    rows.getSelectionModel().selectFirst();
    final var warning = new Label();
    warning.setWrapText(true);
    final Runnable updateWarning = () -> {
      final var conflicts = review.conflicts(choice.getValue());
      warning.setText((review.modes().size() > 1 ? "Recipe modes differ: " + String.join(", ", new java.util.TreeSet<>(review.modes())) + ". " : "")
          + (conflicts.isEmpty() ? "" : "Conflicting recorded roles in " + conflicts.size() + " recipes, including "
              + String.join(", ", conflicts.stream().limit(3).toList()) + "."));
    };
    choice.valueProperty().addListener((ignored, before, after) -> updateWarning.run());
    updateWarning.run();
    final var panel = new VBox(8, new Label("Role for matching recipes in this project"), choice, warning,
        new Label("Recipes with this serializer · " + review.recipes().size()), rows, new Label("Slot examples"), examples);
    panel.setPrefWidth(610);
    dialog.getDialogPane().setContent(panel);
    final var confirm = new ButtonType("Confirm role", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
    dialog.getDialogPane().getButtonTypes().setAll(confirm, ButtonType.CANCEL);
    dialog.setResultConverter(button -> button == confirm ? choice.getValue() : null);
    return new UiTheme().apply(dialog).showAndWait();
  }

  Node createMixing(final RecipeDefinition recipe, final DiscoveryResult discovery, final TextureResourceService textures,
                    final double slotSize, final String language, final Consumer<UnaryOperator<String>> edit) {
    final var root = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
    final var content = new VBox(8, new Label("Mechanical Mixer"));
    recipe.layout().machine().filter(machine -> !machine.groups().isEmpty()).ifPresent(machine -> {
      final var layout = new RecipeLayoutModel(recipe.type().displayId(), RecipeLayoutProvider.Kind.PROCESSING,
          List.of(), RecipeSlotContent.parse(""), false, java.util.Map.of(), Optional.of(machine));
      final var view = new RecipeLayoutRenderer(layout, discovery, textures, slotSize, language,
          RecipeLayoutRenderer.Mode.VIEWER, null);
      configureMixing(view, root, (group, index, kind, slot) -> pickMixing(slot, root, group, index, kind, discovery, language, edit),
          (group, index) -> edit.accept(raw -> replaceMixing(raw, group, index, null)));
      content.getChildren().add(view);
    });
    final var add = new FlowPane(8, 6);
    for (final String group : List.of("ingredients", "results")) {
      for (final ResourceKind kind : List.of(ResourceKind.ITEM, ResourceKind.FLUID)) {
        final var button = new Button("Add " + (kind == ResourceKind.ITEM ? "item" : "fluid")
            + (group.equals("ingredients") ? " input" : " output"));
        button.setOnAction(event -> pickMixing(button, root, group, -1, kind, discovery, language, edit));
        add.getChildren().add(button);
      }
    }
    final var heat = new ComboBox<String>();
    heat.getItems().setAll("none", "heated", "superheated");
    heat.setValue(root.has("heat_requirement") ? root.get("heat_requirement").getAsString() : "none");
    heat.setOnAction(event -> edit.accept(raw -> {
      final var draft = JsonParser.parseString(raw).getAsJsonObject();
      if (heat.getValue().equals("none")) draft.remove("heat_requirement");
      else draft.addProperty("heat_requirement", heat.getValue());
      return draft.toString();
    }));
    content.getChildren().addAll(add, new HBox(6, new Label("Heat requirement"), heat));
    return content;
  }

  interface MixingSlotEdit {
    void edit(String group, int index, ResourceKind kind, RecipeSlotView slot);
  }

  void configureMixing(final RecipeLayoutRenderer view, final JsonObject root, final MixingSlotEdit edit,
                       final java.util.function.BiConsumer<String, Integer> clear) {
    view.machineSlots((slot, address) -> {
      final String group = address.group();
      final int index = address.recipeIndex();
      if (!root.has(group) || !root.get(group).isJsonArray() || index < 0 || index >= root.getAsJsonArray(group).size()) return;
      final var entry = root.getAsJsonArray(group).get(index);
      final var kind = mixingKind(entry);
      if (kind != null) slot.editable(() -> edit.edit(group, index, kind, slot),
          clear == null ? null : () -> clear.accept(group, index));
    });
  }

  private ResourceKind mixingKind(final JsonElement entry) {
    if (entry instanceof JsonArray options) return options.size() == 1 ? mixingKind(options.get(0)) : null;
    if (!(entry instanceof JsonObject node)) return null;
    final String type = node.has("type") && node.get("type").isJsonPrimitive() ? node.get("type").getAsString() : "";
    if (type.equals("neoforge:block_tag")) return ResourceKind.BLOCK;
    if (node.has("fluid") || type.equals("neoforge:tag") || node.has("id") && node.has("amount")) return ResourceKind.FLUID;
    return node.has("item") || node.has("tag") || node.has("id") ? ResourceKind.ITEM : null;
  }

  void pickMixing(final Node owner, final JsonObject root, final String group, final int index, final ResourceKind kind,
                  final DiscoveryResult discovery, final String language, final Consumer<UnaryOperator<String>> edit) {
    if (owner.getScene() == null) return;
    final boolean input = group.equals("ingredients");
    final var entry = index < 0 ? new JsonObject() : root.getAsJsonArray(group).get(index);
    final var value = entry instanceof JsonArray options ? options.get(0).getAsJsonObject() : entry.getAsJsonObject();
    final var initial = value.deepCopy();
    if (initial.has("id")) initial.add(kind == ResourceKind.FLUID ? "fluid" : "item", initial.remove("id"));
    new IngredientPicker(owner.getScene().getWindow(), discovery, kind, input,
        !input || kind == ResourceKind.FLUID, initial.toString(), language).showAndWait().ifPresent(choice -> {
          if (kind == ResourceKind.BLOCK && !choice.tag()) return;
          final var changed = mixingSelection(value, input, kind, choice.id(), choice.tag(), choice.amount());
          final var replacement = entry instanceof JsonArray ? new JsonArray() : null;
          if (replacement != null) replacement.add(changed);
          edit.accept(raw -> replaceMixing(raw, group, index, replacement == null ? changed : replacement));
        });
  }

  JsonObject mixingSelection(final JsonObject original, final boolean input, final ResourceKind kind,
                             final ResourceLocation id, final boolean tag, final int amount) {
    final var value = original.deepCopy();
    final String key = !input ? "id" : tag ? "tag" : kind == ResourceKind.FLUID ? "fluid" : "item";
    for (final String field : List.of("id", "item", "fluid", "tag")) if (!field.equals(key)) value.remove(field);
    value.addProperty(key, id.toString());
    if (kind == ResourceKind.FLUID) {
      value.addProperty("amount", amount);
      if (input) value.addProperty("type", tag ? "neoforge:tag" : "neoforge:single");
    } else if (kind == ResourceKind.BLOCK) {
      value.addProperty("type", "neoforge:block_tag");
    } else if (!input && (amount != 1 || value.has("count"))) value.addProperty("count", amount);
    return value;
  }

  private String replaceMixing(final String raw, final String group, final int index, final JsonElement value) {
    final var draft = JsonParser.parseString(raw).getAsJsonObject();
    final var items = draft.getAsJsonArray(group);
    if (index < 0) items.add(value);
    else if (value == null) items.remove(index);
    else items.set(index, value);
    return draft.toString();
  }

  void openSlot(final Node owner, final RecipeDefinition recipe, final InferredRecipeSlots.Slot slot,
                final DiscoveryResult discovery, final String language,
                final java.util.function.BiConsumer<InferredRecipeSlots.Slot, UnaryOperator<String>> edit) {
    if (owner.getScene() == null) return;
    if (slot.structuredEditable()) {
      final var dialog = new Dialog<JsonElement>();
      dialog.initOwner(owner.getScene().getWindow());
      dialog.setTitle("Edit slot JSON");
      dialog.setHeaderText(slot.pointer());
      final var input = new TextArea(slot.valueIn(recipe.rawJson()).toString());
      final var error = new Label();
      error.setWrapText(true);
      dialog.getDialogPane().setContent(new VBox(8, input, error));
      dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
      final var result = new JsonElement[1];
      dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
        try {
          result[0] = parseFieldJson(input.getText());
          slot.replaceStructured(recipe.rawJson(), result[0]);
        } catch (com.google.gson.JsonParseException | IllegalArgumentException invalid) {
          error.setText(invalid.getMessage());
          event.consume();
        }
      });
      dialog.setResultConverter(button -> button == ButtonType.OK ? result[0] : null);
      new UiTheme().apply(dialog).showAndWait().ifPresent(value -> edit.accept(slot, raw -> slot.replaceStructured(raw, value)));
    } else if (slot.pickable()) {
      final var picker = new IngredientPicker(owner.getScene().getWindow(), discovery, ResourceKind.valueOf(slot.kind().name()),
          slot.allowsTag(), !slot.amountKey().isEmpty() && !slot.amountAddress().isEmpty(), slot.display().toString(), language,
          SlotCapabilityChecks.quantityLimit(recipe.rawJson(), slot, discovery), slot.isTag());
      picker.showAndWait().ifPresent(choice -> edit.accept(slot, raw -> {
        final int amount = slot.amountKey().isEmpty() ? slot.amount() : choice.amount();
        final String proposed = slot.replace(raw, choice.id(), amount, choice.tag());
        final var changed = new InferredRecipeSlots().find(JsonParser.parseString(proposed).getAsJsonObject()).stream()
            .filter(candidate -> candidate.pointer().equals(slot.pointer())).findFirst();
        if (changed.isPresent() && amount > SlotCapabilityChecks.quantityLimit(proposed, changed.orElseThrow(), discovery))
          throw new IllegalArgumentException("Quantity exceeds the stack limit for " + choice.id());
        return proposed;
      }));
    }
  }

  private Node field(final String label, final JsonElement value, final List<Field> path, final DiscoveryResult discovery,
                     final String language, final Consumer<UnaryOperator<String>> edit) {
    if (InferredRecipeSlots.containsCompositeSelector(value)) return readOnlyField(label + " · compound ingredient", value);
    if (value instanceof JsonPrimitive primitive && primitive.isBoolean()) {
      final var toggle = new CheckBox(label);
      toggle.setSelected(primitive.getAsBoolean());
      toggle.setOnAction(event -> replace(edit, path, new JsonPrimitive(toggle.isSelected())));
      return toggle;
    }
    if (value instanceof JsonPrimitive primitive) {
      final var input = new TextField(primitive.getAsString());
      final var committed = new javafx.beans.property.SimpleStringProperty(input.getText());
      final Runnable commit = () -> {
        if (input.getText().equals(committed.get())) return;
        try {
          final var next = primitive.isNumber() ? new JsonPrimitive(new java.math.BigDecimal(input.getText().strip()))
              : new JsonPrimitive(input.getText());
          committed.set(input.getText());
          replace(edit, path, next);
        } catch (NumberFormatException invalid) {
          input.setText(committed.get());
          input.selectAll();
        }
      };
      input.setOnAction(event -> commit.run());
      input.focusedProperty().addListener((ignored, previous, focused) -> { if (!focused) commit.run(); });
      return new HBox(6, new Label(label), input);
    }
    final var section = new TitledPane(label, null);
    section.setExpanded(false);
    section.expandedProperty().addListener((property, previous, expanded) -> {
      if (expanded && section.getContent() == null)
        section.setContent(collection(value, path, discovery, language, edit));
    });
    return section;
  }

  private TitledPane readOnlyField(final String label, final JsonElement value) {
    final var raw = new TextArea(value.toString());
    raw.setEditable(false);
    raw.setPrefRowCount(3);
    final var section = new TitledPane(label, raw);
    section.setExpanded(false);
    return section;
  }

  private VBox collection(final JsonElement value, final List<Field> path, final DiscoveryResult discovery,
                          final String language, final Consumer<UnaryOperator<String>> edit) {
    final var fields = new VBox(6);
    if (value instanceof JsonObject object && path.size() < 6 && object.size() <= 48) {
      object.entrySet().forEach(entry -> fields.getChildren().add(field(entry.getKey(), entry.getValue(),
          child(path, new Field(entry.getKey(), -1)), discovery, language, edit)));
      addResourcePicker(object, fields, path, discovery, language, edit, "item", ResourceKind.ITEM);
      addResourcePicker(object, fields, path, discovery, language, edit, "fluid", ResourceKind.FLUID);
    } else if (value instanceof JsonArray array && path.size() < 6 && array.size() <= 48) {
      for (int index = 0; index < array.size(); index++) {
        final int slot = index;
        final var entry = array.get(index);
        final var row = new HBox(6, field(Integer.toString(index + 1), entry,
            child(path, new Field(null, index)), discovery, language, edit));
        if (InferredRecipeSlots.containsCompositeSelector(entry)) {
          fields.getChildren().add(row);
          continue;
        }
        final var remove = new Button("Remove");
        remove.setOnAction(event -> edit.accept(raw -> {
          final var json = JsonParser.parseString(raw);
          locate(json, path).getAsJsonArray().remove(slot);
          return json.toString();
        }));
        row.getChildren().add(remove);
        fields.getChildren().add(row);
      }
      if (!array.isEmpty() && !InferredRecipeSlots.containsCompositeSelector(array.get(array.size() - 1))) {
        final var copy = new Button("Duplicate last entry");
        copy.setOnAction(event -> edit.accept(raw -> {
          final var json = JsonParser.parseString(raw);
          final var items = locate(json, path).getAsJsonArray();
          items.add(items.get(items.size() - 1).deepCopy());
          return json.toString();
        }));
        fields.getChildren().add(copy);
      }
    } else {
      final var input = new TextArea(value.toString());
      input.setPrefRowCount(3);
      final var issue = new Label();
      issue.setWrapText(true);
      final var committed = new javafx.beans.property.SimpleStringProperty(input.getText());
      final Runnable commit = () -> {
        if (input.getText().equals(committed.get())) return;
        try {
          final var next = parseFieldJson(input.getText());
          committed.set(input.getText());
          issue.setText("");
          replace(edit, path, next);
        } catch (IllegalArgumentException invalid) {
          issue.setText(invalid.getMessage());
        }
      };
      input.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, event -> {
        if (event.getCode() == javafx.scene.input.KeyCode.ENTER && !event.isShiftDown()) {
          commit.run();
          event.consume();
        }
      });
      input.focusedProperty().addListener((ignored, previous, focused) -> { if (!focused) commit.run(); });
      fields.getChildren().addAll(input, issue);
    }
    return fields;
  }

  private void addResourcePicker(final JsonObject object, final VBox fields, final List<Field> path,
                                 final DiscoveryResult discovery, final String language,
                                 final Consumer<UnaryOperator<String>> edit, final String key, final ResourceKind kind) {
    if (!(object.get(key) instanceof JsonPrimitive value) || !value.isString()) return;
    try {
      final var id = ResourceLocation.parse(value.getAsString());
      if (discovery.registry().find(id).stream().noneMatch(entry -> entry.kind() == kind)) return;
    } catch (IllegalArgumentException invalid) {
      return;
    }
    final var select = new Button(kind == ResourceKind.FLUID ? "Pick fluid reference" : "Pick ingredient");
    select.setOnAction(event -> new IngredientPicker(select.getScene().getWindow(), discovery, kind, false, false,
        object.toString(), language).showAndWait().ifPresent(choice ->
            replace(edit, child(path, new Field(key, -1)), new JsonPrimitive(choice.id().toString()))));
    fields.getChildren().add(select);
  }

  private List<Field> child(final List<Field> path, final Field field) {
    final var next = new ArrayList<>(path);
    next.add(field);
    return List.copyOf(next);
  }

  private void replace(final Consumer<UnaryOperator<String>> edit, final List<Field> path, final JsonElement value) {
    edit.accept(raw -> updated(raw, path, value));
  }

  private String updated(final String raw, final List<Field> path, final JsonElement value) {
    final var json = JsonParser.parseString(raw);
    path.getLast().set(locate(json, path.subList(0, path.size() - 1)), value);
    return json.toString();
  }

  private JsonElement locate(final JsonElement json, final List<Field> path) {
    JsonElement value = json;
    for (final var step : path) value = step.get(value);
    return value;
  }
}
