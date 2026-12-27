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
import dev.recipeeditor.recipeengine.RecipeMachineLayout;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Group;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Slot;
import dev.recipeeditor.registry.TextureResourceService;
import dev.recipeeditor.registry.ResourceKind;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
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
  private final dev.recipeeditor.recipeengine.RecipeIndex snapshot;

  DynamicRecipeEditor() { this(null); }

  DynamicRecipeEditor(dev.recipeeditor.recipeengine.RecipeIndex snapshot) {
    this(snapshot, null);
  }

  private final Consumer<UnaryOperator<String>> change;

  DynamicRecipeEditor(dev.recipeeditor.recipeengine.RecipeIndex snapshot, Consumer<UnaryOperator<String>> change) {
    this.change = change;
    this.snapshot = snapshot;
  }

  private static final com.fasterxml.jackson.databind.ObjectReader JSON = new com.fasterxml.jackson.databind.ObjectMapper()
      .reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  static JsonElement parseFieldJson(final String text) {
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
              final ProjectSlotRoles projectRoles, final String runtimeType, final VBox advanced) {
    final var root = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
    final var content = new VBox(8);
    final String serializer = recipe.type().displayId();
    final var inferred = new ArrayList<InferredRecipeSlots.Slot>();
    final var slots = new InferredRecipeSlots().find(root, viewerRoles, recipe.id().toString(), creating);
    for (final var slot : ImplicitFluidSlots.project(root, runtimeType, discovery.registry(), slots)) {
      if (projectRoles == null || serializer.isEmpty() || !slot.pickable()) {
        inferred.add(slot);
        continue;
      }
      final var key = ProjectSlotRoles.key(serializer, slot, root);
      final var saved = projectRoles.get(key);
      inferred.add(saved != null && slot.confidence() == InferredRecipeSlots.Confidence.LOW ? slot.withUserRole(saved.role()) : slot);
    }
    final var names = new RecipeDisplayNameResolver(discovery.registry(), new RecipeTypeDisplayNameResolver());
    final var result = names.dynamic(recipe, language, discovery, inferred);
    final var quantity = RecipeDisplayNameResolver.quantity(result);
    final var heading = new Label(result.name() + quantity);
    heading.getStyleClass().add("section-title");
    result.previewOutput().ifPresent(out -> discovery.registry().find(out.id()).stream()
        .filter(entry -> entry.kind() == out.kind()).findFirst().ifPresent(entry -> {
          final var image = new ResourcePreview(entry, discovery, textures, 40, () -> heading.getScene() != null,
              preview -> {}, out.nbt(), out.components(), false);
          image.localize(heading, language, quantity);
          heading.setGraphic(image);
        }));
    heading.setId("dynamic-editor-heading");
    content.getChildren().add(heading);
    final var projection = visualSlots(recipe, inferred, discovery, textures, slotSize, language, runtimeType,
        (owner, action) -> openSlot(owner, recipe, action, discovery, language, editSlot));
    projection.ifPresent(content.getChildren()::add);
    final boolean astral = projection.map(node -> "astral-recipe".equals(node.getId())).orElse(false);
    final var represented = new java.util.HashSet<String>();
    for (final var slot : inferred) represented.add(slot.address().getFirst().key());
    root.entrySet().forEach(entry -> {
      final var key = entry.getKey();
      if (astral && (!entry.getValue().isJsonPrimitive()
          || serializer.equals("astralsorcery:focal_transmutation") && key.equals("color")
          || serializer.equals("astralsorcery:liquid_interaction") && key.equals("weight")
          || java.util.Set.of("required_constellation", "required_type", "produced_lumen",
          "lumen_to_crystallize", "generated_fluid", "fluid_input").contains(key))) return;
      if (CreateRecipeView.covered(serializer, key)) return;
      if (key.equals("type") || represented.contains(key) || key.equals("chance") &&
          inferred.stream().filter(s -> s.role() == Direction.OUTPUT).count() == 1 && entry.getValue() instanceof JsonPrimitive chance
          && chance.isNumber()) return;
      final var value = entry.getValue();
      final boolean locked = !recipeField(key) || serializer.equals("gtceu:crafting_shaped_strict");
      final var target = locked || !value.isJsonPrimitive() ? advanced : content;
      target.getChildren().add(locked ? readOnlyField(key, value)
          : field(key, value, List.of(new Field(key, -1)), discovery, language, edit));
    });
    return content;
  }

  record Action(InferredRecipeSlots.Slot slot, DynamicSlotProfile.Addition addition, UnaryOperator<String> clear, SlotChance chance, String scale) {}

  // A scalar reagent can name an item tag. Resolve only the preview, never rewrite the recipe.
  static String previewJson(InferredRecipeSlots.Slot slot, DiscoveryResult discovery) {
    if ((slot.group().equals("left_reagent") || slot.group().equals("right_reagent"))
        && slot.display() instanceof JsonObject value && value.has("item")) {
      var id = ResourceLocation.parse(value.get("item").getAsString());
      if (discovery.registry().find(id).stream().noneMatch(entry -> entry.kind() == ResourceKind.ITEM)
          && !discovery.recipes().tagIndex().members(ResourceKind.ITEM, id).isEmpty()) {
        var tag = new JsonObject();
        tag.addProperty("tag", id.toString());
        return tag.toString();
      }
    }
    return slot.display().toString();
  }

  Optional<Node> visualSlots(final RecipeDefinition recipe, final List<InferredRecipeSlots.Slot> inferred,
                             final DiscoveryResult discovery, final TextureResourceService textures, final double slotSize,
                             final String language, final String runtimeType, final java.util.function.BiConsumer<Node, Action> open) {
    final var config = RecipeTypePresentation.get(recipe.type().displayId(), runtimeType);
    if (change != null && AstralRecipeView.supports(recipe.type().displayId())) {
      final var payload = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
      try {
        return Optional.of(new AstralRecipeView(payload, discovery, textures, language, change, recipe.id(), snapshot).render());
      } catch (RuntimeException incompatible) {
        org.slf4j.LoggerFactory.getLogger(AstralRecipeView.class).warn("Unsupported Astral layout {}", recipe.id(), incompatible);
      }
    }
    final var special = CreateRecipeView.render(recipe, discovery, textures, language, change);
    if (special.isPresent()) return special;
    final var profile = DynamicSlotProfile.forRecipe(recipe, snapshot == null ? discovery.recipes() : snapshot);
    final var root = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
    final var scale = profile.scale(config, root);
    final var additions = profile.additions(root, config, inferred);
    if (inferred.isEmpty() && additions.isEmpty()) return Optional.empty();
    final var sections = new java.util.LinkedHashMap<String, List<Slot>>();
    final var roles = new java.util.HashMap<String, Direction>();
    final var addresses = new java.util.HashMap<ProcessingRecipeLayoutView.SlotAddress, Action>();
    final boolean singleOutput = inferred.stream().filter(s -> s.role() == Direction.OUTPUT).count() == 1;
    for (final var slot : inferred) {
      final var chance = SlotChance.find(root, slot, scale, singleOutput && slot.role() == Direction.OUTPUT);
      sections.computeIfAbsent(slot.group(), key -> new ArrayList<>()).add(new Slot(slot.kind(),
          slot.group() + " " + (slot.index() + 1), previewJson(slot, discovery), slot.index(), slot.roleHint(), ""));
      roles.put(slot.group(), slot.role());
      addresses.put(new ProcessingRecipeLayoutView.SlotAddress(slot.group(), slot.index(), slot.index(), false),
          new Action(slot, null, null, chance, scale));
    }
    for (final var addition : additions) {
      sections.computeIfAbsent(addition.group(), key -> new ArrayList<>()).add(new Slot(addition.kind(),
          addition.group(), "", addition.index(), "", ""));
      roles.putIfAbsent(addition.group(), addition.role());
      addresses.put(new ProcessingRecipeLayoutView.SlotAddress(addition.group(), addition.index(), -1, false),
          new Action(null, addition, null, null, scale));
    }
    final var groups = sections.entrySet().stream().map(e -> new Group(e.getKey(), roles.get(e.getKey()), e.getValue())).toList();
    final var icons = new java.util.HashMap<String, String>();
    java.util.stream.Stream.of(config.icon(), new dev.recipeeditor.recipeengine.RecipeTypeDefinition(runtimeType).location().orElse(null),
        recipe.type().location().orElse(null)).filter(java.util.Objects::nonNull)
        .filter(id -> discovery.registry().find(id).stream().anyMatch(entry -> entry.kind() == ResourceKind.ITEM))
        .findFirst().ifPresent(id -> icons.put("Machine", id.toString()));
    final var machine = new RecipeMachineLayout(RecipeMachineLayout.Style.LINEAR, groups, java.util.Map.of(),
        Optional.empty(), Optional.empty(), icons, java.util.Map.of());
    final var layout = new RecipeLayoutModel(recipe.type().displayId(), RecipeLayoutProvider.Kind.PROCESSING,
        List.of(), RecipeSlotContent.parse(""), false, java.util.Map.of(), Optional.of(machine));
    final var view = new RecipeLayoutRenderer(layout, discovery, textures, slotSize, language,
        RecipeLayoutRenderer.Mode.VIEWER, null);
    final var box = new VBox(6, view);
    view.arrange(config.layout());
    view.machineSlots((tile, address) -> {
      final var action = addresses.get(address);
      if (action == null) return;
      if (action.addition() != null) {
        tile.emptyAvailable();
        tile.editable(() -> open.accept(tile, action), null);
        return;
      }
      final var slot = action.slot();
      final var chance = action.chance();
      if (chance != null) {
        if (chance.known()) tile.showPercentage(chance.text() + "%", slotSize, slot.role() == Direction.INPUT);
        else {
          final String reason = "noData".equals(scale) ? "нет данных" : "ru_ru".equals(language) ? "шкала неизвестна" : "unknown scale";
          tile.showPercentage(chance.text(), slotSize, false);
          box.getChildren().add(new Label(slot.pointer() + " · " + chance.text() + " · " + reason));
        }
      }
      if (!slot.referenceKey().isEmpty()) tile.missingPreviewText(slot.reference());
      if (structureOnly(recipe.type().displayId(), slot))
        tile.describeTooltip("", "\n" + structureOnlyMessage(language));
      if (slot.roleConflict()) {
        tile.setOnAction(null);
        tile.setDisable(true);
      } else if (slot.pickable()) tile.editable(() -> open.accept(tile, action),
          profile.removable(root, slot, config) ? () -> open.accept(tile, new Action(slot, null, raw -> profile.remove(raw, slot, config), null, scale)) : null);
    });
    for (final var slot : inferred) {
      if (slot.structuredEditable()) {
        final var button = new Button("Edit slot JSON " + slot.pointer());
        button.setOnAction(event -> open.accept(button, new Action(slot, null, null, null, scale)));
        box.getChildren().add(button);
      } else if (slot.roleConflict()) {
        final var reason = new Label(slot.pointer() + " · " + slot.roleHint());
        reason.setWrapText(true);
        box.getChildren().add(reason);
      }
    }
    return Optional.of(box);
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

  void openSlot(final Node owner, final RecipeDefinition recipe, final Action action,
                final DiscoveryResult discovery, final String language,
                final java.util.function.BiConsumer<InferredRecipeSlots.Slot, UnaryOperator<String>> edit) {
    if (owner.getScene() == null) return;
    if (action.clear() != null) {
      edit.accept(action.slot(), action.clear());
      return;
    }
    final var seed = JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
    final var slot = action.addition() == null ? action.slot() : action.addition().append(seed);
    final var chance = action.addition() == null ? action.chance() : SlotChance.find(seed, slot, action.scale(), false);
    if (slot.amountOnly() && slot.pickable()) {
      final var dialog = new Dialog<Integer>();
      dialog.initOwner(owner.getScene().getWindow());
      dialog.setTitle("Fluid amount");
      dialog.setHeaderText(slot.reference().toString());
      final var amount = new TextField(Integer.toString(slot.amount()));
      amount.setId("ingredient-amount");
      final var error = new Label();
      dialog.getDialogPane().setContent(new VBox(6, new Label("Amount (mB)"), amount, error));
      dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
      dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
        try {
          if (Integer.parseInt(amount.getText()) < 1) throw new NumberFormatException();
        } catch (NumberFormatException invalid) {
          error.setText("Enter a positive integer up to " + Integer.MAX_VALUE);
          event.consume();
        }
      });
      dialog.setResultConverter(button -> button == ButtonType.OK ? Integer.valueOf(amount.getText()) : null);
      new UiTheme().apply(dialog).showAndWait().ifPresent(count ->
          edit.accept(slot, raw -> slot.replace(raw, slot.reference(), count, false)));
    } else if (slot.structuredEditable()) {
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
          SlotCapabilityChecks.quantityLimit(seed.toString(), slot, discovery), slot.isTag());
      if (chance != null) picker.percentage(chance);
      picker.showAndWait().ifPresent(choice -> edit.accept(slot, raw -> {
        final int amount = slot.amountKey().isEmpty() ? slot.amount() : choice.amount();
        final String base;
        if (action.addition() == null) base = raw;
        else {
          final var draft = JsonParser.parseString(raw).getAsJsonObject();
          action.addition().append(draft);
          base = draft.toString();
        }
        final String proposed = slot.replace(base, choice.id(), amount, choice.tag());
        final var changed = new InferredRecipeSlots().find(JsonParser.parseString(proposed).getAsJsonObject()).stream()
            .filter(candidate -> candidate.pointer().equals(slot.pointer())).findFirst();
        if (changed.isPresent() && amount > SlotCapabilityChecks.quantityLimit(proposed, changed.orElseThrow(), discovery))
          throw new IllegalArgumentException("Quantity exceeds the stack limit for " + choice.id());
        return chance == null || !chance.known() ? proposed : chance.write(proposed, picker.percentage());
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
