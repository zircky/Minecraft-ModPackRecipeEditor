package dev.recipeeditor.ui;

import com.google.gson.*;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.registry.*;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.math.*;
import java.util.*;
import java.util.function.*;

record CreateRecipeView(JsonObject root, DiscoveryResult discovery, TextureResourceService textures,
                        String language, Consumer<UnaryOperator<String>> change) {
  static final String GRID = "create:mechanical_crafting", SEQUENCE = "create:sequenced_assembly";

  static boolean covered(String type, String key) {
    return GRID.equals(type) && Set.of("key", "pattern", "result").contains(key)
        || SEQUENCE.equals(type) && Set.of("sequence", "ingredient", "transitional_item", "loops", "results").contains(key);
  }

  static Optional<Node> render(RecipeDefinition recipe, DiscoveryResult discovery, TextureResourceService textures,
                               String language, Consumer<UnaryOperator<String>> change) {
    final var type = recipe.type().displayId();
    if (change == null || !(GRID.equals(type) || SEQUENCE.equals(type))) return Optional.empty();
    final var root = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
    final var view = new CreateRecipeView(root, discovery, textures, language, change);
    try {
      final var content = GRID.equals(type) ? view.grid() : view.sequence();
      content.setId(GRID.equals(type) ? "mechanical-grid" : "assembly-sequence");
      content.setAlignment(Pos.CENTER);
      return Optional.of(content);
    } catch (IllegalArgumentException | ClassCastException | IllegalStateException | NullPointerException | IndexOutOfBoundsException invalidShape) {
      org.slf4j.LoggerFactory.getLogger(CreateRecipeView.class).warn("Unexpected Create shape {}", recipe.id(), invalidShape);
      return Optional.empty();
    }
  }

  private void update(Consumer<JsonObject> patch) {
    change.accept(raw -> {
      final var copy = JsonParser.parseString(raw).getAsJsonObject();
      if (!root.equals(copy)) throw new IllegalArgumentException("Recipe changed. Reopen the slot.");
      patch.accept(copy);
      return copy.toString();
    });
  }

  static void cell(JsonObject recipe, int index, JsonElement ingredient) {
    final var pattern = recipe.getAsJsonArray("pattern");
    final int width = pattern.get(0).getAsString().length();
    final var key = recipe.getAsJsonObject("key");
    String symbol = " ";
    if (ingredient != null) {
      symbol = key.entrySet().stream().filter(e -> ingredient.equals(e.getValue())).map(Map.Entry::getKey)
          .findFirst().orElseGet(() -> {
            for (char ch = 'A'; ch < Character.MAX_VALUE; ch++)
              if (!key.has(String.valueOf(ch))) return String.valueOf(ch);
            throw new IllegalArgumentException("No free symbol");
          });
      key.add(symbol, ingredient);
    }
    final int y = index / width;
    final var row = new StringBuilder(pattern.get(y).getAsString());
    row.setCharAt(index % width, symbol.charAt(0));
    pattern.set(y, new JsonPrimitive(row.toString()));
    prune(recipe);
  }

  static void resize(JsonObject recipe, int dy, int dx) {
    final var rows = recipe.getAsJsonArray("pattern");
    final int height = rows.size() + dy, width = rows.get(0).getAsString().length() + dx;
    if (height < 1 || height > 9 || width < 1 || width > 9) throw new IllegalArgumentException("Grid size must be 1 to 9");
    final var pattern = new JsonArray();
    for (int i = 0; i < height; i++)
      pattern.add(((i < rows.size() ? rows.get(i).getAsString() : "") + " ".repeat(width)).substring(0, width));
    recipe.add("pattern", pattern);
    prune(recipe);
  }

  private static void prune(JsonObject recipe) {
    final var used = new StringBuilder();
    recipe.getAsJsonArray("pattern").forEach(row -> used.append(row.getAsString()));
    recipe.getAsJsonObject("key").keySet().removeIf(k -> used.indexOf(k) < 0);
  }

  private Button resizeButton(String text, int dy, int dx, boolean disabled) {
    final var button = new Button(text);
    button.setDisable(disabled);
    button.setOnAction(event -> update(j -> resize(j, dy, dx)));
    return button;
  }

  private VBox grid() {
    final var pattern = root.getAsJsonArray("pattern");
    final int rows = pattern.size(), cols = pattern.get(0).getAsString().length();
    if (cols == 0 || cols > 9 || rows > 9) throw new IllegalArgumentException("Invalid grid dimensions");
    final var cells = new ArrayList<String>();
    for (var row : pattern) {
      if (row.getAsString().length() != cols) throw new IllegalArgumentException("Uneven pattern");
      for (char ch : row.getAsString().toCharArray())
        cells.add(ch == ' ' ? "" : root.getAsJsonObject("key").get(String.valueOf(ch)).toString());
    }
    final var owner = new VBox(12);
    final var pane = new ShapedCraftingEditorView(cells, discovery, textures, Math.clamp(360 / cols, 40, 56), language,
        index -> {
          final var picker = new IngredientPicker(owner.getScene().getWindow(), discovery, ResourceKind.ITEM, true, false, cells.get(index), language);
          picker.showAndWait().ifPresent(choice -> update(j -> cell(j, index, JsonParser.parseString(choice.json()))));
        }, index -> update(j -> cell(j, index, null)), rows, cols);
    final var controls = row(resizeButton("+ Row", 1, 0, rows == 9), resizeButton("- Row", -1, 0, rows == 1),
        resizeButton("+ Column", 0, 1, cols == 9), resizeButton("- Column", 0, -1, cols == 1));
    owner.getChildren().addAll(title("Mechanical crafting", GRID), row(pane, new RecipeArrowView(),
        resource(j -> j.getAsJsonObject("result"), true, 60)), controls);
    return owner;
  }

  private static HBox row(Node... nodes) {
    final var box = new HBox(9, nodes);
    box.setAlignment(Pos.CENTER);
    return box;
  }

  private Label title(String name, String type) {
    final var title = new Label(name);
    title.getStyleClass().add("section-title");
    final var icon = RecipeTypePresentation.get(type, type).icon();
    if (icon != null) title.setGraphic(icon(icon.toString(), 32));
    return title;
  }

  private Node icon(String id, int size) {
    final var tile = new RecipeSlotView(RecipeSlotContent.parse("{\"item\":\"" + id + "\"}"), discovery, textures, size, language);
    tile.setMouseTransparent(true);
    return tile;
  }

  private RecipeSlotView resource(Function<JsonObject, JsonObject> path, boolean result, int size) {
    final var value = path.apply(root);
    final boolean fluid = value.has("fluid") || value.has("amount") && !value.has("item");
    final var kind = fluid ? ResourceKind.FLUID : ResourceKind.ITEM;
    final var display = value.deepCopy();
    if (display.has("id")) display.add(fluid ? "fluid" : "item", display.remove("id"));
    if (fluid) display.remove("type");
    final var content = RecipeSlotContent.parse(display.toString());
    final var tile = new RecipeSlotView(content, discovery, textures, size, language, kind);
    tile.setId("create-resource");
    if (fluid && content.id() != null) tile.missingPreviewText(content.id());
    tile.editable(() -> {
      final var picker = new IngredientPicker(tile.getScene().getWindow(), discovery, kind, !result, result || fluid,
          display.toString(), language, result && !fluid ? SlotCapabilityChecks.stackLimit(content.id(), value, discovery) : 1_000_000, false);
      picker.showAndWait().ifPresent(choice -> update(j -> {
        final var object = path.apply(j);
        if (result && !fluid && choice.amount() > SlotCapabilityChecks.stackLimit(choice.id(), object, discovery))
          throw new IllegalArgumentException("Quantity exceeds stack limit");
        final var key = object.has("id") ? "id" : fluid ? "fluid" : "item";
        object.remove("tag");
        object.remove(key);
        object.addProperty(choice.tag() ? "tag" : key, choice.id().toString());
        final String amount = fluid ? "amount" : "count";
        if ((result || fluid) && (object.has(amount) || choice.amount() != 1)) object.addProperty(amount, choice.amount());
      }));
    }, null);
    return tile;
  }

  static BigDecimal weight(JsonObject output) {
    return output.has("chance") ? output.get("chance").getAsBigDecimal() : BigDecimal.ONE;
  }

  static BigDecimal total(JsonArray outputs) {
    BigDecimal sum = BigDecimal.ZERO;
    for (var output : outputs) sum = sum.add(weight(output.getAsJsonObject()));
    return sum;
  }

  static String percent(JsonObject output, BigDecimal total) {
    return total.signum() <= 0 ? "—" : weight(output).movePointRight(2).divide(total, 2, RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString() + "%";
  }

  private TextField number(String label, BigDecimal initial, Consumer<BigDecimal> apply, boolean loops) {
    final var field = new TextField(initial.stripTrailingZeros().toPlainString());
    field.setPrefColumnCount(4);
    field.setMaxWidth(58);
    field.setTooltip(new Tooltip(label));
    final Runnable commit = () -> {
      try {
        if (!field.getText().matches(loops ? "[0-9]+" : "[0-9]+([.,][0-9]+)?")) throw new IllegalArgumentException();
        final var value = new BigDecimal(field.getText().replace(',', '.'));
        if (loops ? value.intValueExact() < 0 : value.signum() < 0 || !Float.isFinite(value.floatValue()))
          throw new IllegalArgumentException();
        if (value.compareTo(initial) != 0) apply.accept(value);
      } catch (IllegalArgumentException | ArithmeticException invalid) {
        field.setText(initial.toPlainString());
        field.setTooltip(new Tooltip("Invalid " + label));
      }
    };
    field.setOnAction(e -> {
      if (field.isFocused()) field.getParent().requestFocus();
      else commit.run();
    });
    field.focusedProperty().addListener((o, old, focused) -> { if (!focused) commit.run(); });
    return field;
  }

  private VBox sequence() {
    final var steps = root.getAsJsonArray("sequence");
    final var outputs = root.getAsJsonArray("results");
    final var repeat = number("Loops", root.has("loops") ? root.get("loops").getAsBigDecimal() : BigDecimal.ONE,
        n -> update(j -> j.addProperty("loops", n.intValueExact())), true);
    repeat.setId("assembly-loops");
    final var box = new VBox(8, title("Sequence", SEQUENCE), row(new Label("Input"),
        resource(j -> j.getAsJsonObject("ingredient"), false, 48), new RecipeArrowView(), new Label("Transitional"),
        resource(j -> j.getAsJsonObject("transitional_item"), true, 48), new Label("×"), repeat));
    for (int i = 0; i < steps.size(); i++) box.getChildren().add(step(i));
    final var sum = total(outputs);
    final var flow = new FlowPane(6, 6);
    flow.setAlignment(Pos.CENTER);
    for (int i = 0; i < outputs.size(); i++) {
      final int index = i;
      final Function<JsonObject, JsonObject> path = j -> j.getAsJsonArray("results").get(index).getAsJsonObject();
      final var stack = path.apply(root);
      final var input = number("Weight", weight(stack), value -> {
        if (sum.subtract(weight(stack)).add(value).signum() <= 0) throw new IllegalArgumentException();
        update(j -> path.apply(j).addProperty("chance", value));
      }, false);
      input.setId("weight-" + index);
      final var column = new VBox(3, resource(path, true, 46), new Label(percent(stack, sum)), input);
      column.setAlignment(Pos.CENTER);
      flow.getChildren().add(column);
    }
    box.getChildren().addAll(new Label("Results   ·   Probability   /   Weight"), flow);
    return box;
  }

  private HBox step(int index) {
    final Function<JsonObject, JsonObject> step = j -> j.getAsJsonArray("sequence").get(index).getAsJsonObject();
    final var data = step.apply(root);
    final var type = data.get("type").getAsString();
    final String[] action = action(type);
    final var label = new Label((index + 1) + "   " + action[0]);
    final var card = row(label);
    label.setMinWidth(98);
    if (!action[1].isEmpty()) card.getChildren().add(icon(action[1], 36));
    return populate(card, step, data);
  }

  static String[] action(String type) {
    return switch (type) {
      case "create:deploying" -> new String[]{"↓ Deploy", "create:deployer"};
      case "create:pressing" -> new String[]{"⇓ Press", "create:mechanical_press"};
      case "create:cutting" -> new String[]{"✂ Cut", "create:mechanical_saw"};
      case "create:filling" -> new String[]{"◒ Fill", "create:spout"};
      default -> new String[]{type, ""};
    };
  }

  private HBox populate(HBox card, Function<JsonObject, JsonObject> step, JsonObject data) {
    card.setStyle("-fx-background-color: rgba(128,148,170,0.12); -fx-background-radius: 6; -fx-padding: 6;");
    for (String key : List.of("ingredients", "results")) {
      if (key.equals("results")) card.getChildren().add(new RecipeArrowView());
      final var entries = data.getAsJsonArray(key);
      for (int i = 0; i < entries.size(); i++) {
        final int position = i;
        final Function<JsonObject, JsonElement> entry = j -> step.apply(j).getAsJsonArray(key).get(position);
        if (entries.get(i) instanceof JsonArray choices) {
          for (int k = 0; k < choices.size(); k++) {
            if (k > 0) card.getChildren().add(new Label("or"));
            final int option = k;
            card.getChildren().add(resource(j -> entry.apply(j).getAsJsonArray().get(option).getAsJsonObject(), false, 38));
          }
        } else card.getChildren().add(resource(j -> entry.apply(j).getAsJsonObject(), key.equals("results"), 42));
      }
    }
    return card;
  }
}
