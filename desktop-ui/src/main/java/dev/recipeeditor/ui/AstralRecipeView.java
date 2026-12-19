package dev.recipeeditor.ui;

import com.google.gson.*;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.registry.*;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.function.*;

/** Visual projection of a captured Astral recipe. Edits go through the dynamic draft validator. */
record AstralRecipeView(JsonObject root, DiscoveryResult discovery, TextureResourceService textures,
                        String language, Consumer<UnaryOperator<String>> change) {
  private static final Set<String> TYPES = Set.of("altar_crafting", "focal_combine", "focal_transmutation",
      "infusion", "lightwell", "liquid_interaction", "liquid_starlight", "lumen_crystallization", "lumen_generation");
  private static final List<String> TIERS = List.of("illumination", "luminance", "resonance", "radiance");

  static boolean supports(String type) {
    return type.startsWith("astralsorcery:") && TYPES.contains(type.substring(type.indexOf(':') + 1));
  }

  static void cell(JsonObject grid, String name, int index, JsonObject bridge) {
    final int width = switch (name) {
      case "pattern" -> 3;
      case "relay_pattern" -> 5;
      default -> throw new IllegalArgumentException("Invalid grid");
    };
    if (index < 0 || index >= width * width || width == 5 && index == 12)
      throw new IllegalArgumentException("Invalid altar position");
    final var rows = grid.getAsJsonArray(name);
    final var keys = grid.getAsJsonObject("key");
    final var row = new StringBuilder(rows.get(index / width).getAsString());
    final String old = String.valueOf(row.charAt(index % width));
    String symbol = " ";
    if (bridge != null) {
      symbol = keys.entrySet().stream().filter(e -> bridge.equals(e.getValue())).map(Map.Entry::getKey)
          .findFirst().orElseGet(() -> "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".chars()
              .mapToObj(c -> Character.toString((char)c)).filter(k -> !keys.has(k)).findFirst().orElseThrow());
      keys.add(symbol, bridge);
    }
    row.setCharAt(index % width, symbol.charAt(0));
    rows.set(index / width, new JsonPrimitive(row.toString()));
    for (String pattern : List.of("pattern", "relay_pattern"))
      for (var line : grid.getAsJsonArray(pattern)) if (line.getAsString().contains(old)) return;
    keys.remove(old);
  }

  private void update(Consumer<JsonObject> patch) {
    change.accept(raw -> {
      final var draft = JsonParser.parseString(raw).getAsJsonObject();
      if (!draft.equals(root)) throw new IllegalArgumentException("Recipe changed. Reopen this slot.");
      patch.accept(draft);
      return draft.toString();
    });
  }

  private static HBox row(Node... nodes) {
    final var box = new HBox(10, nodes);
    box.setAlignment(Pos.CENTER);
    return box;
  }

  private static VBox group(String name, Node... nodes) {
    final var box = new VBox(6, new Label(name));
    box.getChildren().addAll(nodes);
    box.setAlignment(Pos.CENTER);
    return box;
  }

  private void json(Node owner, String title, JsonElement value, Consumer<JsonElement> save) {
    final var dialog = new Dialog<JsonElement>();
    dialog.initOwner(owner.getScene().getWindow());
    dialog.setTitle(title);
    final var input = new TextArea(new GsonBuilder().setPrettyPrinting().create().toJson(value));
    final var error = new Label();
    dialog.getDialogPane().setContent(new VBox(6, input, error));
    dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
    final JsonElement[] result = new JsonElement[1];
    dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
      try {
        result[0] = DynamicRecipeEditor.parseFieldJson(input.getText());
        if (result[0].isJsonNull() || result[0].isJsonObject() != value.isJsonObject()
            || result[0].isJsonArray() != value.isJsonArray()) throw new IllegalArgumentException("Keep the original JSON shape");
      } catch (IllegalArgumentException invalid) {
        error.setText(invalid.getMessage());
        e.consume();
      }
    });
    dialog.setResultConverter(button -> button == ButtonType.OK ? result[0] : null);
    new UiTheme().apply(dialog).showAndWait().ifPresent(save);
  }

  private Button properties(String key) {
    final var button = new Button(key.replace('_', ' '));
    button.setOnAction(e -> json(button, key, root.get(key), next -> update(j -> j.add(key, next))));
    return button;
  }

  // A counted wrapper owns its quantity, not the inner ingredient.
  static JsonElement display(JsonElement value, boolean fluid) {
    if (value == null) return null;
    if (value.isJsonArray()) return value.deepCopy();
    final var obj = value.isJsonPrimitive() ? new JsonObject() : value.getAsJsonObject().deepCopy();
    if (value.isJsonPrimitive()) obj.add(fluid ? "fluid" : "item", value);
    if (obj.has("ingredient")) {
      final var inner = display(obj.get("ingredient"), fluid);
      if (inner.isJsonObject()) for (String key : List.of("count", "amount"))
        if (obj.has(key)) inner.getAsJsonObject().add(key, obj.get(key));
      return inner;
    }
    for (String key : List.of("id", "Name")) if (obj.has(key)) obj.add(fluid ? "fluid" : "item", obj.remove(key));
    return obj;
  }

  static JsonElement replace(JsonElement value, boolean fluid, boolean result, IngredientPicker.Selection choice) {
    if (value != null && value.isJsonPrimitive()) return new JsonPrimitive(choice.id().toString());
    final var obj = value == null ? new JsonObject() : value.getAsJsonObject().deepCopy();
    if (obj.has("ingredient")) {
      obj.add("ingredient", replace(obj.get("ingredient"), fluid, false, choice));
      obj.addProperty(fluid ? "amount" : "count", choice.amount());
    } else {
      final var key = result ? "id" : fluid ? "fluid" : "item";
      obj.remove("tag");
      obj.remove(key);
      obj.addProperty(choice.tag() ? "tag" : key, choice.id().toString());
      if (result) obj.addProperty(fluid ? "amount" : "count", choice.amount());
    }
    return obj;
  }

  private void pick(Node owner, JsonElement value, boolean fluid, boolean result, Consumer<JsonElement> save) {
    final var base = value instanceof JsonObject obj && obj.has("ingredient") ? obj.get("ingredient") : value;
    if (base instanceof JsonArray || base instanceof JsonObject obj && (obj.has("type") || obj.has("Name"))) {
      json(owner, "Edit ingredient JSON", value, save);
      return;
    }
    final var shown = display(value, fluid);
    final boolean counted = result || value instanceof JsonObject o && o.has("ingredient");
    final int limit = result && !fluid && value != null
        ? SlotCapabilityChecks.stackLimit(ResourceLocation.parse(value.getAsJsonObject().get("id").getAsString()), value, discovery)
        : 1_000_000;
    final var picker = new IngredientPicker(owner.getScene().getWindow(), discovery,
        fluid ? ResourceKind.FLUID : ResourceKind.ITEM, !result && !(value instanceof JsonPrimitive),
        counted, shown == null ? "" : shown.toString(), language, limit, false);
    picker.showAndWait().ifPresent(selection -> save.accept(replace(value, fluid, result, selection)));
  }

  private RecipeSlotView tile(JsonElement value, boolean fluid, int size) {
    final var shown = display(value, fluid);
    final var content = RecipeSlotContent.parse(shown == null ? "" : shown.toString());
    final var tile = new RecipeSlotView(content, discovery, textures, size, language, fluid ? ResourceKind.FLUID : ResourceKind.ITEM);
    if (content.id() != null) tile.missingPreviewText(content.id());
    if (value == null) tile.emptyAvailable();
    return tile;
  }

  private GridPane grid(String key, int width) {
    final var data = root.getAsJsonObject("grid");
    final var pane = new GridPane();
    pane.setId("astral-" + key);
    pane.setHgap(3);
    pane.setVgap(3);
    pane.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
    for (int i = 0; i < width * width; i++) {
      final int index = i;
      final char symbol = data.getAsJsonArray(key).get(i / width).getAsString().charAt(i % width);
      final var bridge = data.getAsJsonObject("key").getAsJsonObject(String.valueOf(symbol));
      if (width == 5 && i == 12) {
        final var center = new Label("✦");
        center.setAlignment(Pos.CENTER);
        center.setPrefSize(40, 40);
        center.setTooltip(new Tooltip("Reserved by the altar"));
        pane.add(center, 2, 2);
        continue;
      }
      final boolean fluid = bridge != null && bridge.get("type").getAsString().equals("fluid");
      final var ingredient = bridge == null ? null : bridge.get("ingredient");
      final var button = tile(ingredient, fluid, width == 3 ? 54 : 40);
      final Consumer<Boolean> choose = liquid -> {
        JsonElement initial = fluid == liquid ? ingredient : null;
        if (liquid && initial == null) {
          final var empty = new JsonObject();
          empty.add("ingredient", new JsonObject());
          empty.addProperty("amount", 1000);
          initial = empty;
        }
        pick(button, initial, liquid, false, next -> update(j -> {
          final var entry = bridge == null || fluid != liquid ? new JsonObject() : bridge.deepCopy();
          entry.addProperty("type", liquid ? "fluid" : "item");
          entry.add("ingredient", next);
          cell(j.getAsJsonObject("grid"), key, index, entry);
        }));
      };
      button.editable(() -> choose.accept(fluid), bridge == null ? null :
          () -> update(j -> cell(j.getAsJsonObject("grid"), key, index, null)));
      if (button.getContextMenu() == null) button.setContextMenu(new ContextMenu());
      final boolean replaceItem = fluid || ingredient instanceof JsonArray || ingredient instanceof JsonObject obj && obj.has("type");
      final var switchKind = new MenuItem(replaceItem ? "Replace with item" : "Use fluid");
      switchKind.setOnAction(e -> {
        if (replaceItem)
          pick(button, null, false, false, next -> update(j -> {
            final var replacement = new JsonObject();
            replacement.addProperty("type", "item");
            replacement.add("ingredient", next);
            cell(j.getAsJsonObject("grid"), key, index, replacement);
          }));
        else choose.accept(true);
      });
      button.getContextMenu().getItems().add(switchKind);
      pane.add(button, i % width, i / width);
    }
    return pane;
  }

  private Node slot(String key, int index, String child, boolean fluid, boolean result) {
    final Function<JsonObject,JsonElement> path = j -> index < 0 ? j.get(key) : j.getAsJsonArray(key).get(index);
    final var value = child == null ? path.apply(root) : path.apply(root).getAsJsonObject().get(child);
    final var button = tile(value, fluid, 52);
    button.setId("astral-" + key + "-" + index);
    button.editable(() -> pick(button, value, fluid, result, next -> update(j -> {
      if (result && !fluid && next instanceof JsonObject stack && stack.has("count") && stack.has("id")
          && stack.get("count").getAsInt() > SlotCapabilityChecks.stackLimit(
              ResourceLocation.parse(stack.get("id").getAsString()), stack, discovery))
        throw new IllegalArgumentException("Quantity exceeds stack limit");
      if (child != null) path.apply(j).getAsJsonObject().add(child, next);
      else if (index < 0) j.add(key, next);
      else j.getAsJsonArray(key).set(index, next);
    })), index >= 0 && expandable(key) && root.getAsJsonArray(key).size() > (key.equals("inputs") ? 1 : 0)
        ? () -> update(j -> j.getAsJsonArray(key).remove(index)) : null);
    return button;
  }

  private static boolean expandable(String key) {
    return Set.of("inputs", "required_additional_inputs", "required_fluid", "other_inputs").contains(key);
  }

  private Node resources(String key, boolean fluid, boolean result) {
    final var value = root.get(key);
    if (!value.isJsonArray()) return slot(key, -1, null, fluid, result);
    final var flow = new FlowPane(5, 5);
    flow.setAlignment(Pos.CENTER);
    flow.setPrefWrapLength(Math.min(5, value.getAsJsonArray().size() + 1) * 57);
    for (int i = 0; i < value.getAsJsonArray().size(); i++)
      flow.getChildren().add(slot(key, i, null, fluid, result));
    if (expandable(key)) {
      final var plus = tile(null, fluid, 52);
      plus.editable(() -> {
        final var picker = new IngredientPicker(plus.getScene().getWindow(), discovery,
            fluid ? ResourceKind.FLUID : ResourceKind.ITEM, !fluid, !key.equals("inputs"), "", language, 1_000_000, false);
        picker.showAndWait().ifPresent(choice -> update(j -> {
          final var added = new JsonObject();
          if (!fluid && !key.equals("inputs")) added.add("ingredient", new JsonObject());
          j.getAsJsonArray(key).add(replace(added, fluid, fluid, choice));
        }));
      }, null);
      flow.getChildren().add(plus);
    }
    return flow;
  }

  private Node altar() {
    final var tier = new ComboBox<String>();
    tier.getItems().addAll(TIERS);
    tier.setValue(root.get("required_type").getAsString());
    tier.setOnAction(e -> update(j -> j.addProperty("required_type", tier.getValue())));
    final var altar = new VBox(10, row(new Label("Altar tier"), tier),
        row(group("Altar  ·  3 × 3", grid("pattern", 3)), group("Relays  ·  5 × 5", grid("relay_pattern", 5)),
            new RecipeArrowView(), group("Result", resources("outputs", false, true))));
    altar.getChildren().add(row(group("Additional items", resources("required_additional_inputs", false, false)),
        group("Required fluids", resources("required_fluid", true, true))));
    if (!root.getAsJsonArray("required_lumen").isEmpty()) {
      final var flow = new FlowPane(8, 4);
      flow.setAlignment(Pos.CENTER);
      for (var lumen : root.getAsJsonArray("required_lumen")) {
        final var value = lumen.getAsJsonObject();
        flow.getChildren().add(new Label(value.get("lumen").getAsString() + " × " + value.get("amount").getAsString()));
      }
      altar.getChildren().add(group("Lumen", flow));
    }
    return altar;
  }

  private Node outputStates() {
    final var states = row();
    final var entries = root.getAsJsonArray("output_states");
    for (int i = 0; i < entries.size(); i++)
      states.getChildren().add(group("Weight " + entries.get(i).getAsJsonObject().get("weight"),
          slot("output_states", i, "data", false, false)));
    return states;
  }

  private Node lumen(String key) {
    final var value = new TextField(root.get(key).getAsString());
    value.setPrefColumnCount(20);
    final Runnable commit = () -> {
      if (value.getText().equals(root.get(key).getAsString())) return;
      final String id = value.getText().strip();
      update(j -> j.addProperty(key, ResourceLocation.parse(id).toString()));
    };
    value.setOnAction(e -> commit.run());
    value.focusedProperty().addListener((o, previous, focused) -> { if (!focused) commit.run(); });
    return group(key.replace('_', ' '), value);
  }

  Node render() {
    final var type = root.get("type").getAsString();
    final var arrow = new RecipeArrowView();
    final Node layout = switch (type) {
      case "astralsorcery:altar_crafting" -> altar();
      case "astralsorcery:focal_combine" -> row(resources("inputs", false, false), arrow, resources("outputs", false, true));
      case "astralsorcery:focal_transmutation" -> row(group("Display stack", resources("input_display_stacks", false, false)),
          arrow, group("Output states", outputStates()));
      case "astralsorcery:infusion" -> row(group("Item", resources("item_input", false, false)),
          group("Fluid", resources("fluid_input", true, false)), arrow, resources("output", false, true));
      case "astralsorcery:lightwell" -> row(resources("input", false, false), arrow,
          group("Generated fluid", resources("generated_fluid", true, false)));
      case "astralsorcery:liquid_interaction" -> row(group("Reactant A", resources("reactant_a", true, false)),
          group("Reactant B", resources("reactant_b", true, false)), arrow, slot("result", -1, "output", false, true));
      case "astralsorcery:liquid_starlight" -> row(group("Input", resources("input", false, false)),
          group("Other inputs", resources("other_inputs", false, false)), arrow, properties("output_modifiers"));
      case "astralsorcery:lumen_crystallization" -> row(resources("input", false, false), arrow, lumen("lumen_to_crystallize"));
      case "astralsorcery:lumen_generation" -> row(resources("input", false, false), arrow, lumen("produced_lumen"));
      default -> throw new IllegalArgumentException(type);
    };
    final var box = new VBox(12);
    final var info = RecipeTypePresentation.get(type, type);
    final var icon = root.has("required_type") ? info.tierIcons().getOrDefault(root.get("required_type").getAsString(), info.icon()) : info.icon();
    if (icon != null && discovery.registry().find(icon).stream().anyMatch(entry -> entry.kind() == ResourceKind.ITEM)) {
      final var item = new JsonObject();
      item.addProperty("item", icon.toString());
      final var machine = tile(item, false, 32);
      machine.setMouseTransparent(true);
      box.getChildren().add(row(machine, new Label(type.substring(type.indexOf(':') + 1).replace('_', ' '))));
    }
    box.getChildren().add(layout);
    box.setId("astral-recipe");
    box.setAlignment(Pos.CENTER);
    if (root.has("required_constellation")) box.getChildren().add(new Label("Constellation  ·  " + root.get("required_constellation").getAsString()));
    if (root.has("produced_lumen_amount")) box.getChildren().add(new Label("Amount  ·  " + root.get("produced_lumen_amount")));
    if (root.has("lumen_consumed_per_operation")) box.getChildren().add(new Label("Consumed per operation  ·  " + root.get("lumen_consumed_per_operation")));
    final var options = new FlowPane(6, 6);
    options.setAlignment(Pos.CENTER);
    for (var entry : root.entrySet()) {
      final String key = entry.getKey();
      if (expandable(key) || key.equals("outputs") || key.contains(":") || key.equals("grid") || key.equals("result") || entry.getValue().isJsonPrimitive()
          || key.equals("output_modifiers") && type.endsWith(":liquid_starlight")) continue;
      if (entry.getValue().isJsonArray() || key.equals("lumen_combination_inputs")) options.getChildren().add(properties(key));
    }
    if (!options.getChildren().isEmpty()) box.getChildren().add(options);
    return box;
  }
}
