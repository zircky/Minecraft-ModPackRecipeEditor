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
                        String language, Consumer<UnaryOperator<String>> change,
                        ResourceLocation recipeId, RecipeIndex snapshot) {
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

  // Keep the same space above the first slot in the browser and in the draft.
  // Long warnings can still grow the header instead of covering the recipe.
  static final int INTRO_HEIGHT = 180;

  static VBox intro(VBox parent) {
    var intro = new VBox(8);
    var nodes = List.copyOf(parent.getChildren());
    parent.getChildren().setAll(intro);
    intro.getChildren().setAll(nodes);
    intro.setMinHeight(INTRO_HEIGHT - parent.getSpacing());
    return intro;
  }

  private static HBox strip(Node... nodes) {
    var strip = new HBox(12, nodes);
    strip.setAlignment(Pos.TOP_LEFT);
    strip.setMinHeight(Region.USE_PREF_SIZE);
    return strip;
  }

  private static VBox slotGroup(String name, Node node) {
    var label = new Label(name);
    label.setMinHeight(20);
    label.setPrefHeight(20);
    var box = new VBox(6, label, node);
    box.setAlignment(Pos.TOP_LEFT);
    box.setMinWidth(Region.USE_PREF_SIZE);
    box.setMaxWidth(Region.USE_PREF_SIZE);
    return box;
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
    if (shown instanceof JsonObject data && tile.getGraphic() instanceof StackPane graphic) {
      Node custom = null;
      if (data.get("components") instanceof JsonObject components && components.has("astralsorcery:lumen")) {
        var lumen = components.get("astralsorcery:lumen").getAsString();
        var symbol = icons().star(lumen, size / 2);
        StackPane.setAlignment(symbol, Pos.BOTTOM_RIGHT);
        custom = new StackPane(icons().sprite("astralsorcery:item/lumen_crystal", lumen, size - 10, null), symbol);
      } else if (data.has("item") && data.get("item").getAsString().equals("astralsorcery:lumen_crystal"))
        custom = icons().sprite("astralsorcery:item/lumen_crystal", "astralsorcery:lumen_crystal", size - 10, null);
      else if (data.has("type") && Set.of("astralsorcery:lumen_bindable", "astralsorcery:has_stored_lumen").contains(data.get("type").getAsString()))
        custom = icons().sprite("astralsorcery:item/lumen_crystal", data.get("type").getAsString(), size - 12, null);
      else if (content.id() != null && content.id().namespace().equals("astralsorcery") &&
          (content.id().path().startsWith("altar_") || Set.of("lightwell", "infuser", "lumen_array", "lumen_crystallizer", "chalice").contains(content.id().path())))
        custom = icons().machine(content.id().path(), size - 8);
      if (custom != null) {
        graphic.getChildren().set(0, custom);
        tile.describeTooltip(value + "\n", "");
      }
    }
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
      if (width == 5 && i == 12) continue;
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
      if (width == 5 && ingredient == null) button.setStyle("-fx-opacity: 0.32;");
      GridPane.setHalignment(button, javafx.geometry.HPos.CENTER);
      GridPane.setValignment(button, javafx.geometry.VPos.CENTER);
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
    flow.setAlignment(Pos.TOP_LEFT);
    int columns = key.equals("other_inputs") ? 5 :
        Math.clamp(value.getAsJsonArray().size() + (expandable(key) ? 1 : 0), 1, 5);
    int width = columns * 57 - 5;
    flow.setPrefWrapLength(width);
    flow.setMinWidth(width);
    flow.setPrefWidth(width);
    flow.setMaxWidth(width);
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

  private AstralIcons icons() {
    return new AstralIcons(discovery, textures);
  }

  private static <T extends Region> T frame(T pane) {
    pane.setStyle("-fx-background-color: #202834; -fx-border-color: #53647b; -fx-border-radius: 6; -fx-background-radius: 6; -fx-padding: 10;");
    pane.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
    return pane;
  }

  private static VBox column(Node... nodes) {
    var box = new VBox(5, nodes);
    box.setAlignment(Pos.CENTER);
    return box;
  }

  private Node altar() {
    var tier = root.get("required_type").getAsString();
    var tabs = new VBox(5);
    tabs.setAlignment(Pos.CENTER);
    var tiers = new ToggleGroup();
    var active = new HashMap<String, ToggleButton>();
    for (String level : TIERS) {
      var tab = new ToggleButton("", icons().machine("altar_" + level, 34));
      tab.setId("altar-tier-" + level);
      tab.setTooltip(new Tooltip(level));
      tab.setAccessibleText(level);
      active.put(level, tab);
      tab.setToggleGroup(tiers);
      tab.setSelected(level.equals(tier));
      tab.setOnAction(e -> {
        tiers.selectToggle(active.get(tier));
        if (!level.equals(tier)) update(j -> j.addProperty("required_type", level));
      });
      tabs.getChildren().add(tab);
    }
    var requirements = new VBox(4);
    requirements.setAlignment(Pos.CENTER_LEFT);
    var lumens = root.getAsJsonArray("required_lumen");
    int maximum = 0;
    for (var entry : lumens) maximum = Math.max(maximum, entry.getAsJsonObject().get("amount").getAsInt());
    for (int i = 0; i < Math.max(5, lumens.size()); i++) {
      var value = i < lumens.size() ? lumens.get(i).getAsJsonObject() : null;
      var id = value == null ? "" : value.get("lumen").getAsString();
      int amount = value == null ? 0 : value.get("amount").getAsInt();
      var bar = new ProgressBar(maximum <= 0 ? 0 : (double)amount / maximum);
      bar.setPrefSize(88, 9);
      bar.setId("altar-requirement-" + i);
      bar.setTooltip(new Tooltip(value == null ? "No lumen required" : id + " · " + amount + " (relative to largest requirement)"));
      var blank = new Region();
      blank.setPrefSize(20, 20);
      if (value != null) bar.setStyle("-fx-accent: " + AstralIcons.color(id));
      var line = row(value == null ? blank : icons().star(id, 20), bar, new Label(value == null ? "" : String.valueOf(amount)));
      line.setAlignment(Pos.CENTER_LEFT);
      requirements.getChildren().add(line);
    }
    var stars = row();
    for (var star : root.getAsJsonArray("required_starlight")) stars.getChildren().add(icons().star(star.getAsString(), 28));
    if (!stars.getChildren().isEmpty()) requirements.getChildren().add(stars);
    var ring = grid("relay_pattern", 5);
    ring.add(frame(grid("pattern", 3)), 2, 2);
    var board = column(icons().machine("altar_" + tier, 42), ring);
    var inputs = row(group("Additional items", resources("required_additional_inputs", false, false)),
        group("Required fluids", resources("required_fluid", true, true)));
    var left = column(requirements, tabs);
    return column(frame(row(left, board, new RecipeArrowView(), group("Result", resources("outputs", false, true)))), inputs);
  }

  private static Node sparkle(Node tile) {
    var box = new StackPane(tile);
    box.setMinSize(96, 90);
    for (int[] pos : new int[][]{{-37,-17}, {32,-32}, {40,13}, {-27,34}, {15,36}}) {
      var spark = new Label("✦");
      spark.setStyle("-fx-text-fill: #acdfff; -fx-font-size: " + (pos[0] % 2 == 0 ? 14 : 10) + "px;");
      spark.setTranslateX(pos[0]);
      spark.setTranslateY(pos[1]);
      spark.setMouseTransparent(true);
      box.getChildren().add(spark);
    }
    return box;
  }

  private Node reagent(String key) {
    return column(slot(key, -1, null, true, false), icons().machine("chalice", 38),
        new Label(root.getAsJsonObject(key).get("amount").getAsString() + " mB"));
  }

  private Node reverseArrow() {
    var arrow = new RecipeArrowView();
    arrow.setText("←");
    return arrow;
  }

  // Only the active card can change a draft. Neighbours are navigation buttons, never editors for another ID.
  Button interactionPreview(Runnable select) {
    var odds = AstralInteraction.of(recipeId, root, snapshot);
    var a = root.getAsJsonObject("reactant_a");
    var b = root.getAsJsonObject("reactant_b");
    var result = root.getAsJsonObject("result").get("output");
    var body = row(column(tile(a, true, 42), icons().machine("chalice", 28)), new RecipeArrowView(),
        column(sparkle(tile(result, false, 44)), new Label(odds.percentage(root.get("weight").getAsInt()))),
        reverseArrow(), column(tile(b, true, 42), icons().machine("chalice", 28)));
    body.setMouseTransparent(true);
    body.lookupAll("*").forEach(n -> n.setFocusTraversable(false));
    var button = new Button("", body);
    button.getStyleClass().add("astral-interaction-preview");
    button.setTooltip(new Tooltip("Open " + recipeId));
    button.setAccessibleText("Open " + recipeId);
    button.setOnAction(e -> select.run());
    return button;
  }

  private Node interaction() {
    var centre = column(sparkle(frame(new StackPane(slot("result", -1, "output", false, true)))));
    var error = new Label();
    error.setStyle("-fx-text-fill: #ffba88;");
    if (root.has("weight")) {
      var odds = AstralInteraction.of(recipeId, root, snapshot);
      int original = root.get("weight").getAsInt();
      var chance = new TextField(odds.percentage(original));
      chance.setId("interaction-chance");
      chance.setPrefColumnCount(6);
      chance.setAlignment(Pos.CENTER);
      chance.setEditable(odds.known() && odds.otherWeight() > 0);
      chance.setTooltip(new Tooltip("Chance among matching recipes. A single outcome always has 100%."));
      var weight = new TextField(String.valueOf(original));
      weight.setPrefColumnCount(4);
      weight.setId("interaction-weight");
      var dirty = new HashSet<TextField>();
      Consumer<Boolean> commit = percent -> {
        try {
          int next = percent ? odds.weight(chance.getText().strip().replaceFirst("%$", ""), original)
              : Integer.parseInt(weight.getText().strip());
          if (next < 1) throw new IllegalArgumentException("Weight must be positive");
          error.setText("");
          chance.setText(odds.percentage(next));
          weight.setText(String.valueOf(next));
          dirty.clear();
          if (next != original) update(j -> j.addProperty("weight", next));
        } catch (IllegalArgumentException | ArithmeticException invalid) {
          error.setText(invalid.getMessage());
          chance.setText(odds.percentage(original));
          weight.setText(String.valueOf(original));
          dirty.clear();
        }
      };
      for (var field : List.of(chance, weight)) {
        field.textProperty().addListener((o, old, text) -> dirty.add(field));
        field.setOnAction(e -> { if (dirty.contains(field)) commit.accept(field == chance); });
        field.focusedProperty().addListener((observable, old, focused) -> {
          if (!focused && field.getScene() != null && dirty.contains(field)) commit.accept(field == chance);
        });
      }
      centre.getChildren().addAll(chance, row(new Label("Weight"), weight));
    } else if (root.has("chance")) {
      String scale = RecipeTypePresentation.get(root.get("type").getAsString(), root.get("type").getAsString()).chanceScale();
      var spec = new SlotChance(List.of(), root.get("chance").getAsBigDecimal(), scale);
      var field = new TextField(spec.text());
      field.setEditable(spec.known());
      field.setPrefColumnCount(6);
      field.setOnAction(e -> {
        try {
          var next = spec.encode(field.getText());
          update(j -> j.addProperty("chance", next));
        } catch (IllegalArgumentException invalid) { error.setText(invalid.getMessage()); }
      });
      centre.getChildren().add(row(field, new Label(spec.known() ? "%" : "Unknown scale")));
    }
    var card = frame(row(reagent("reactant_a"), new RecipeArrowView(), centre, reverseArrow(), reagent("reactant_b")));
    card.setId("astral-interaction");
    return column(card, error);
  }

  private Node lumenButton(String key, Node graphic) {
    var id = root.get(key).getAsString();
    var button = new Button("", graphic);
    button.setId("astral-" + key);
    button.setTooltip(new Tooltip(id));
    button.setAccessibleText(id);
    button.setOnAction(event -> {
      var dialog = new TextInputDialog(id);
      dialog.initOwner(button.getScene().getWindow());
      dialog.setHeaderText(key.replace('_', ' '));
      new UiTheme().apply(dialog).showAndWait().ifPresent(next ->
          update(j -> j.addProperty(key, ResourceLocation.parse(next.strip()).toString())));
    });
    return button;
  }

  private Node lumenCard(boolean crystal) {
    var inputs = new GridPane();
    inputs.setHgap(8);
    inputs.setVgap(6);
    String key = crystal ? "lumen_to_crystallize" : "produced_lumen";
    var id = root.get(key).getAsString();
    if (crystal) {
      inputs.add(column(lumenButton(key, icons().star(id, 34)),
          new Label(root.get("lumen_consumed_per_operation").getAsString())), 0, 0);
    } else if (root.has("lumen_combination_inputs")) {
      int i = 0;
      for (var entry : root.getAsJsonObject("lumen_combination_inputs").entrySet()) {
        inputs.add(column(icons().star(entry.getKey(), 28), new Label("× " + entry.getValue().getAsString())), i % 2, i / 2);
        i++;
      }
    }
    var machine = icons().machine(crystal ? "lumen_crystallizer" : "lumen_array", 44);
    var catalyst = column(sparkle(slot("input", -1, null, false, false)), machine);
    var result = crystal ? icons().cluster(id, 56) : column(lumenButton(key, icons().star(id, 40)),
        new Label("× " + root.get("produced_lumen_amount").getAsString()));
    var card = frame(row(inputs, catalyst, new RecipeArrowView(), frame(new StackPane(result))));
    card.setId("astral-lumen-card");
    return card;
  }

  private Node modifiers() {
    var line = new FlowPane(5, 5);
    line.setPrefWrapLength(180);
    line.setMaxWidth(180);
    line.setAlignment(Pos.CENTER);
    for (var element : root.getAsJsonArray("output_modifiers")) {
      var modifier = element.getAsJsonObject();
      var type = modifier.get("type").getAsString();
      if (modifier.has("properties")) {
        for (var property : modifier.getAsJsonArray("properties")) {
          var p = property.getAsJsonObject();
          String name = p.get("data").getAsString();
          Node symbol = name.startsWith("astralsorcery:lumen_") ? icons().star(name.replace(":lumen_", ":"), 24)
              : icons().sprite("astralsorcery:item/constellation_paper", name, 24, null);
          line.getChildren().add(column(symbol, new Label("× " + p.get("weight"))));
        }
      } else if (modifier.has("result")) {
        var item = tile(modifier.get("result"), false, 44);
        item.setMouseTransparent(true);
        line.getChildren().add(item);
      } else {
        if (type.equals("astralsorcery:form_gem_crystal_cluster") || type.equals("astralsorcery:form_crystal_cluster")) {
          line.getChildren().add(icons().machine(type.contains("_gem_") ? "gem_crystal_cluster" : "celestial_crystal_cluster", 44));
          continue;
        }
        String path = switch (type) {
          case "astralsorcery:fill_lumen", "astralsorcery:bind_lumen" -> "item/lumen_crystal";
          case "astralsorcery:grow_size", "astralsorcery:merge_crystal" -> "item/celestial_crystal";
          default -> "item/constellation_paper";
        };
        line.getChildren().add(icons().sprite("astralsorcery:" + path, type, 40, null));
      }
    }
    var button = properties("output_modifiers");
    button.setText("");
    button.setGraphic(line);
    button.setTooltip(new Tooltip(root.get("output_modifiers").toString()));
    button.setAccessibleText("Edit output modifiers");
    return button;
  }

  static String argb(int color) {
    return "#%08X".formatted(color);
  }

  static int parseArgb(String text) {
    if (!text.matches("#[0-9A-Fa-f]{8}")) throw new IllegalArgumentException("Expected #AARRGGBB");
    return Integer.parseUnsignedInt(text.substring(1), 16);
  }

  private static void commitOnChange(TextField field, Runnable commit) {
    var dirty = new javafx.beans.property.SimpleBooleanProperty();
    field.textProperty().addListener((o, old, value) -> dirty.set(true));
    Runnable apply = () -> {
      if (!dirty.get()) return;
      commit.run();
      dirty.set(false);
    };
    field.setOnAction(e -> apply.run());
    field.focusedProperty().addListener((o, was, focused) -> {
      if (!focused && field.getScene() != null) apply.run();
    });
  }

  private Node colorEditor() {
    int color = root.get("color").getAsInt();
    var sample = new Region();
    sample.setPrefSize(32, 24);
    sample.setStyle("-fx-border-color: #8492a5; -fx-background-color: #%08X;".formatted(Integer.rotateLeft(color, 8)));
    var hex = new TextField(argb(color));
    hex.setId("astral-argb");
    hex.setPrefColumnCount(10);
    hex.setTooltip(new Tooltip("ARGB · #AARRGGBB"));
    Runnable commit = () -> {
      try {
        int next = parseArgb(hex.getText().strip());
        if (next != color) update(j -> j.addProperty("color", next));
      } catch (IllegalArgumentException invalid) {
        hex.setText(argb(color));
        hex.setTooltip(new Tooltip(invalid.getMessage()));
      }
    };
    commitOnChange(hex, commit);
    return row(sample, hex);
  }

  private Node transmutation() {
    var states = new FlowPane(8, 8);
    states.setAlignment(Pos.TOP_LEFT);
    states.setPrefWrapLength(270);
    var entries = root.getAsJsonArray("output_states");
    for (int i = 0; i < entries.size(); i++) {
      final int index = i;
      var original = entries.get(i).getAsJsonObject().get("weight").getAsString();
      var weight = new TextField(original);
      weight.setId("astral-weight-" + i);
      weight.setPrefColumnCount(3);
      weight.setTooltip(new Tooltip("Output weight"));
      Runnable commit = () -> {
        try {
          int value = Integer.parseInt(weight.getText().strip());
          if (value <= 0) throw new NumberFormatException();
          if (value != Integer.parseInt(original))
            update(j -> j.getAsJsonArray("output_states").get(index).getAsJsonObject().addProperty("weight", value));
        } catch (NumberFormatException invalid) {
          weight.setText(original);
          weight.setTooltip(new Tooltip("Weight must be a positive integer"));
        }
      };
      commitOnChange(weight, commit);
      var output = new VBox(6, slot("output_states", i, "data", false, false), row(new Label("Weight"), weight));
      states.getChildren().add(output);
    }
    var line = strip(slotGroup("Display stack", resources("input_display_stacks", false, false)),
        slotGroup("", new RecipeArrowView()), slotGroup("Output states", states));
    var details = strip();
    if (root.has("color")) details.getChildren().add(slotGroup("ARGB", colorEditor()));
    if (root.has("required_constellation")) details.getChildren().add(slotGroup("Constellation",
        lumenButton("required_constellation", icons().star(root.get("required_constellation").getAsString(), 34))));
    return frame(new VBox(14, line, details));
  }

  Node render() {
    final var type = root.get("type").getAsString();
    final var arrow = new RecipeArrowView();
    final Node layout = switch (type) {
      case "astralsorcery:altar_crafting" -> altar();
      case "astralsorcery:focal_combine" -> strip(resources("inputs", false, false), arrow, resources("outputs", false, true));
      case "astralsorcery:focal_transmutation" -> transmutation();
      case "astralsorcery:infusion" -> strip(slotGroup("Item", resources("item_input", false, false)),
          slotGroup("Fluid", resources("fluid_input", true, false)), slotGroup("", arrow), slotGroup("Result", resources("output", false, true)));
      case "astralsorcery:lightwell" -> strip(slotGroup("Input", resources("input", false, false)), slotGroup("", arrow),
          slotGroup("Generated fluid", resources("generated_fluid", true, false)));
      case "astralsorcery:liquid_interaction" -> interaction();
      case "astralsorcery:liquid_starlight" -> strip(slotGroup("Input", resources("input", false, false)),
          slotGroup("Other inputs", resources("other_inputs", false, false)), slotGroup("", arrow), slotGroup("Output modifiers", modifiers()));
      case "astralsorcery:lumen_crystallization" -> lumenCard(true);
      case "astralsorcery:lumen_generation" -> lumenCard(false);
      default -> throw new IllegalArgumentException(type);
    };
    final var box = new VBox(12);
    var machine = RecipeTypePresentation.get(type, type).icon();
    if (machine != null && machine.namespace().equals("astralsorcery") &&
        (type.endsWith(":infusion") || type.endsWith(":lightwell")))
      box.getChildren().add(icons().machine(machine.path(), 42));
    box.getChildren().add(layout);
    box.setId("astral-recipe");
    box.setAlignment(Pos.TOP_LEFT);
    if (!type.endsWith(":focal_transmutation") && root.has("required_constellation")) {
      var id = root.get("required_constellation").getAsString();
      box.getChildren().add(lumenButton("required_constellation", icons().star(id, 36)));
    }
    final var options = new FlowPane(6, 6);
    options.setAlignment(Pos.CENTER_LEFT);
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
