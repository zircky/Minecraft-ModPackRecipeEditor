package dev.recipeeditor.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.MachineRecipeAdapter;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeSlotContent;
import dev.recipeeditor.registry.TextureResourceService;
import dev.recipeeditor.registry.ResourceKind;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

final class DynamicRecipeEditor {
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
              final double slotSize, final String language, final Consumer<UnaryOperator<String>> edit) {
    final var root = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
    final var content = new VBox(8, new Label(recipe.type().displayId()),
        new Label("Fields observed in this recipe · Save checks the game serializer"));
    new MachineRecipeAdapter().generic(recipe.rawJson()).ifPresent(machine -> {
      final var layout = new RecipeLayoutModel(recipe.type().displayId(), RecipeLayoutProvider.Kind.PROCESSING,
          List.of(), RecipeSlotContent.parse(""), false, java.util.Map.of(), Optional.of(machine));
      final var view = new RecipeLayoutRenderer(layout, discovery, textures, slotSize, language,
          RecipeLayoutRenderer.Mode.VIEWER, null);
      view.machineSlots((slot, address) -> resourcePath(root, address.group(), address.recipeIndex()).ifPresent(reference ->
          slot.editable(() -> pickResource(slot, reference, discovery, language, edit), null)));
      content.getChildren().add(view);
    });
    root.entrySet().stream().filter(entry -> !entry.getKey().equals("type")).forEach(entry ->
        content.getChildren().add(field(entry.getKey(), entry.getValue(), List.of(new Field(entry.getKey(), -1)),
            discovery, language, edit)));
    return content;
  }

  private record ResourceReference(List<Field> path, ResourceKind kind, String original) {}

  private Optional<ResourceReference> resourcePath(final JsonObject root, final String group, final int index) {
    final var source = root.get(group);
    if (source == null || index < 0) return Optional.empty();
    final var groupPath = List.of(new Field(group, -1));
    if (source instanceof JsonArray array && index < array.size() && array.get(index) instanceof JsonObject node)
      return resourcePath(node, child(groupPath, new Field(null, index)));
    return index == 0 && source instanceof JsonObject node ? resourcePath(node, groupPath) : Optional.empty();
  }

  private Optional<ResourceReference> resourcePath(final JsonObject node, final List<Field> path) {
    final var item = node.get("item");
    final var fluid = node.get("fluid");
    if (item instanceof JsonPrimitive value && value.isString() && fluid == null)
      return Optional.of(new ResourceReference(child(path, new Field("item", -1)), ResourceKind.ITEM, node.toString()));
    if (fluid instanceof JsonPrimitive value && value.isString() && item == null)
      return Optional.of(new ResourceReference(child(path, new Field("fluid", -1)), ResourceKind.FLUID, node.toString()));
    return Optional.empty();
  }

  private void pickResource(final Node owner, final ResourceReference reference, final DiscoveryResult discovery,
                            final String language, final Consumer<UnaryOperator<String>> edit) {
    if (owner.getScene() == null) return;
    new IngredientPicker(owner.getScene().getWindow(), discovery, reference.kind(), false, false,
        reference.original(), language).showAndWait().ifPresent(choice ->
            replace(edit, reference.path(), new JsonPrimitive(choice.id().toString())));
  }

  private Node field(final String label, final JsonElement value, final List<Field> path, final DiscoveryResult discovery,
                     final String language, final Consumer<UnaryOperator<String>> edit) {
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
        final var remove = new Button("Remove");
        remove.setOnAction(event -> edit.accept(raw -> {
          final var json = JsonParser.parseString(raw);
          locate(json, path).getAsJsonArray().remove(slot);
          return json.toString();
        }));
        fields.getChildren().add(new HBox(6, field(Integer.toString(index + 1), array.get(index),
            child(path, new Field(null, index)), discovery, language, edit), remove));
      }
      if (!array.isEmpty()) {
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
