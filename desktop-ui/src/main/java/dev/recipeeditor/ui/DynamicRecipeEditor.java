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
              final java.util.function.Function<InferredRecipeSlots.Slot,
                  java.util.concurrent.CompletableFuture<java.util.Set<SlotCapabilityChecks.Action>>> capabilities,
              final java.util.function.BiConsumer<InferredRecipeSlots.Slot, UnaryOperator<String>> editSlot,
              final ProjectSlotRoles projectRoles, final Runnable refresh, final boolean liveValidation,
              final java.util.Collection<dev.recipeeditor.companionprotocol.RuntimeData.Recipe> roleExamples) {
    final var root = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
    final var content = new VBox(8, new Label(recipe.type().displayId()),
        new Label("Fields observed in this recipe · Save checks the game serializer"));
    final var inference = new InferredRecipeSlots();
    final var roleActions = new FlowPane(8, 6);
    final var shownActions = new java.util.HashSet<dev.recipeeditor.recipeengine.editor.StoredSlotRole.Key>();
    final var inferred = new java.util.ArrayList<InferredRecipeSlots.Slot>();
    final String serializer = root.get("type") instanceof com.google.gson.JsonPrimitive type && type.isString()
        ? type.getAsString() : "";
    for (final var slot : inference.find(root, viewerRoles, recipe.id().toString(), creating)) {
      if (projectRoles == null || serializer.isEmpty() || slot.referenceKey().isEmpty()) {
        inferred.add(slot);
        continue;
      }
      final var key = ProjectSlotRoles.key(serializer, slot, root);
      final var saved = projectRoles.get(key);
      inferred.add(saved != null && slot.confidence() == InferredRecipeSlots.Confidence.LOW ? slot.withUserRole(saved.role()) : slot);
      if (!creating && (saved != null || slot.confidence() == InferredRecipeSlots.Confidence.LOW) && shownActions.add(key)) {
        final var button = new Button((saved == null ? "Confirm role " : "Revoke confirmed role ") + key.pointer());
        button.setTooltip(new Tooltip("Applies to matching slots in " + key.serializer() + " throughout this project"));
        button.setOnAction(event -> {
          if (saved == null) {
            final var review = RoleConfirmationReview.inspect(key, roleExamples, viewerRoles);
            final var selected = confirmRole(button, key, slot, review);
            if (selected.isEmpty()) return;
            projectRoles.confirm(key, selected.orElseThrow());
          } else projectRoles.revert(key);
          refresh.run();
        });
        roleActions.getChildren().add(button);
      }
    }
    final var readOnlyFields = new java.util.HashSet<String>();
    // Resource edits go through the guarded slot actions, including when every probe fails.
    for (final var slot : inferred) readOnlyFields.add(slot.address().getFirst().key());
    inference.layout(inferred).ifPresent(machine -> {
      final var layout = new RecipeLayoutModel(recipe.type().displayId(), RecipeLayoutProvider.Kind.PROCESSING,
          List.of(), RecipeSlotContent.parse(""), false, java.util.Map.of(), Optional.of(machine));
      final var view = new RecipeLayoutRenderer(layout, discovery, textures, slotSize, language,
          RecipeLayoutRenderer.Mode.VIEWER, null);
      final var addresses = new java.util.HashMap<ProcessingRecipeLayoutView.SlotAddress, InferredRecipeSlots.Slot>();
      for (final var slot : inferred)
        addresses.put(new ProcessingRecipeLayoutView.SlotAddress(slot.group(), slot.index(), slot.index(), false), slot);
      view.machineSlots((slot, address) -> {
        final var target = addresses.get(address);
        if (target != null && target.editable()) capabilities.apply(target).thenAccept(allowed -> {
          final Runnable enable = () -> {
            if (allowed.isEmpty()) {
              if (!liveValidation) slot.describeTooltip("", "\nNo matching saved successful check. Verify in Minecraft.");
              return;
            }
            if (structureOnly(serializer, target))
              slot.describeTooltip("", "\n" + structureOnlyMessage(language));
            slot.editable(() -> pickInferredResource(slot, target, discovery, language, allowed,
                SlotCapabilityChecks.quantityLimit(recipe.rawJson(), target, discovery), editSlot), null);
          };
          if (javafx.application.Platform.isFxApplicationThread()) enable.run();
          else javafx.application.Platform.runLater(enable);
        });
      });
      content.getChildren().add(view);
    });
    if (!roleActions.getChildren().isEmpty()) content.getChildren().add(roleActions);
    root.entrySet().stream().filter(entry -> !entry.getKey().equals("type")).forEach(entry ->
        content.getChildren().add((!recipeField(entry.getKey()) || serializer.equals("gtceu:crafting_shaped_strict")
            || readOnlyFields.contains(entry.getKey()))
            ? readOnlyField(entry.getKey() + " · read-only selector", entry.getValue())
            : field(entry.getKey(), entry.getValue(), List.of(new Field(entry.getKey(), -1)), discovery, language, edit)));
    return content;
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

  private void pickInferredResource(final Node owner, final InferredRecipeSlots.Slot target,
                                    final DiscoveryResult discovery, final String language,
                                    final java.util.Set<SlotCapabilityChecks.Action> allowed,
                                    final int maximum,
                                    final java.util.function.BiConsumer<InferredRecipeSlots.Slot, UnaryOperator<String>> edit) {
    if (owner.getScene() == null) return;
    final var labels = java.util.Map.of("Replace resource", SlotCapabilityChecks.Action.REPLACE,
        "Change quantity", SlotCapabilityChecks.Action.QUANTITY,
        target.kind() == dev.recipeeditor.recipeengine.RecipeMachineLayout.SlotKind.CHEMICAL ? "Use chemical tag" : "Use item tag",
        SlotCapabilityChecks.Action.ITEM_TO_TAG);
    final var available = labels.keySet().stream().filter(label -> allowed.contains(labels.get(label))).sorted().toList();
    final var window = owner.getScene().getWindow();
    final var operation = available.size() == 1 ? Optional.of(available.getFirst()) : chooseOperation(window, available);
    if (operation.isEmpty()) return;
    final var action = labels.get(operation.get());
    final var kind = ResourceKind.valueOf(target.kind().name());
    final boolean tag = target.isTag();
    if (action == SlotCapabilityChecks.Action.QUANTITY) {
      final var dialog = new javafx.scene.control.TextInputDialog(Integer.toString(target.amount()));
      dialog.initOwner(window);
      new UiTheme().apply(dialog.getDialogPane());
      dialog.setTitle("Change quantity");
      dialog.setHeaderText("Allowed quantity: 1–" + maximum);
      dialog.showAndWait().map(String::strip).filter(value -> value.matches("[1-9][0-9]{0,6}"))
          .map(Integer::parseInt).filter(amount -> amount <= maximum)
          .ifPresent(amount -> edit.accept(target, raw -> target.replace(raw, target.reference(), amount, tag)));
      return;
    }
    final boolean chooseTag = tag || action == SlotCapabilityChecks.Action.ITEM_TO_TAG;
    new IngredientPicker(window, discovery, kind, chooseTag, false, target.display().toString(), language).showAndWait()
        .filter(choice -> choice.tag() == chooseTag)
        .ifPresent(choice -> edit.accept(target, raw -> target.replace(raw, choice.id(), target.amount(), choice.tag())));
  }

  private Optional<String> chooseOperation(final javafx.stage.Window owner, final List<String> choices) {
    final var dialog = new javafx.scene.control.ChoiceDialog<>(choices.getFirst(), choices);
    dialog.initOwner(owner);
    new UiTheme().apply(dialog.getDialogPane());
    dialog.setTitle("Edit slot");
    dialog.setHeaderText(null);
    return dialog.showAndWait();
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
      final var apply = new Button("Apply");
      apply.setOnAction(event -> {
        try {
          final var next = primitive.isNumber() ? new JsonPrimitive(new java.math.BigDecimal(input.getText()))
              : new JsonPrimitive(input.getText());
          replace(edit, path, next);
        } catch (NumberFormatException invalid) {
          input.selectAll();
        }
      });
      return new HBox(6, new Label(label), input, apply);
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
      final var apply = new Button("Apply JSON value");
      apply.setOnAction(event -> edit.accept(raw -> updated(raw, path, JsonParser.parseString(input.getText()))));
      fields.getChildren().addAll(input, apply);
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
