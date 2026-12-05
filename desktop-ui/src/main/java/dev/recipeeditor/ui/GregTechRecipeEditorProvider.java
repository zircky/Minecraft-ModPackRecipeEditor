package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.integrations.gregtech.GregTechConditions;
import dev.recipeeditor.integrations.gregtech.GregTechConditionHelp;
import dev.recipeeditor.integrations.gregtech.GregTechIntegration;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeMapper;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeParser;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeParseContext;
import dev.recipeeditor.recipeengine.RecipeParseStatus;
import dev.recipeeditor.registry.ResourceKind;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.LinkedHashMap;
import java.util.function.BiConsumer;

public final class GregTechRecipeEditorProvider implements RecipeEditorProvider {
  private final GregTechConditions conditions = new GregTechConditions();

  @Override
  public boolean supports(final RecipeDefinition recipe, final IntegrationContext context) {
    return recipe.status() != RecipeParseStatus.UNSUPPORTED && recipe.status() != RecipeParseStatus.INVALID
        && new GregTechRecipeParser().supports(new RecipeParseContext(recipe.id(), recipe.type(), recipe.source(), recipe.rawJson()))
        && new GregTechIntegration().capabilities(context).enabled("Visual Editing");
  }

  @Override
  public Node createEditor(final RecipeEditorContext context) {
    return createEditor(context, null);
  }

  Node createEditor(final RecipeEditorContext context, final GregTechResearchEditor research) {
    final var recipe = new GregTechRecipeMapper().object(context.recipe().rawJson());
    final var box = new VBox(8, new Label("Recipe Conditions"));
    final var values = recipe.path("recipeConditions");
    boolean hasResearch = false;
    if (values.isArray()) for (int i = 0; i < values.size(); i++) {
      final var value = values.get(i);
      final String type = value.path("type").asText();
      final boolean researchCondition = type.equals("research") || type.equals("gtceu:research");
      hasResearch |= researchCondition;
      box.getChildren().add(researchCondition && research != null ? research.condition(value, i) : conditionRow(value, i, context));
    }
    if (research != null && !hasResearch && context.recipe().type().displayId().equals("gtceu:assembly_line"))
      box.getChildren().add(research.add());
    final var available = conditions.available(context.integration());
    if (!available.isEmpty()) {
      final var add = new Button("+ Add condition");
      add.setOnAction(event -> {
        if (box.getScene() == null) return;
        final var window = box.getScene().getWindow();
        final var choices = available.stream().map(GregTechConditions.Type::title).toList();
        final var dialog = new ChoiceDialog<>(choices.getFirst(), choices);
        prepare(dialog, window, "Add Condition");
        dialog.showAndWait().flatMap(choice -> available.stream().filter(type -> type.title().equals(choice)).findFirst())
            .ifPresent(type -> edit(window, context, type, null, value -> context.changeCondition().accept(-1, value)));
      });
      box.getChildren().add(add);
    }
    final var special = new VBox(6, new Label("Machine-specific properties"));
    if (recipe.has("category")) special.getChildren().add(new Label("Recipe category: " + recipe.path("category").asText()));
    if (recipe.path("data").has("eu_to_start") && !context.recipe().type().displayId().equals("gtceu:fusion_reactor"))
      special.getChildren().add(new Label("Fusion start energy: " + recipe.path("data").path("eu_to_start").asText()));
    final var unknown = new Label("Additional data and unknown conditions are preserved in Raw JSON.");
    unknown.setWrapText(true);
    box.getChildren().addAll(special, unknown);
    return box;
  }

  private Node conditionRow(final JsonNode value, final int index, final RecipeEditorContext context) {
    final String id = value.path("type").asText("Unknown").replaceFirst("^gtceu:", "");
    final var descriptor = conditions.editable(value, context.integration());
    final String name = descriptor.map(GregTechConditions.Type::title).orElse(switch (id) {
      case "steam_vent" -> "Vent (managed by GregTech)";
      case "research" -> "Research (existing reference)";
      case "eu_to_start" -> "Fusion Start EU (existing condition)";
      default -> id + " (read-only)";
    });
    final var label = new Label(name + " · " + (id.equals("daytime") ? (value.path("reverse").asBoolean() ? "Night" : "Day") : value.toString()));
    label.setWrapText(true);
    final var row = new HBox(8, label);
    descriptor.ifPresent(type -> {
      final var edit = new Button("Edit");
      edit.setOnAction(event -> {
        if (row.getScene() != null)
          edit(row.getScene().getWindow(), context, type, value, changed -> context.changeCondition().accept(index, changed));
      });
      final var remove = new Button("Remove");
      remove.setOnAction(event -> context.changeCondition().accept(index, null));
      row.getChildren().addAll(edit, remove);
    });
    return row;
  }

  private void edit(final javafx.stage.Window owner, final RecipeEditorContext context, final GregTechConditions.Type type, final JsonNode original,
                    final java.util.function.Consumer<JsonNode> commit) {
    final var dialog = new Dialog<JsonNode>();
    prepare(dialog, owner, type.title());
    dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
    final var fields = new LinkedHashMap<String, javafx.beans.value.ObservableValue<String>>();
    final var help = GregTechConditionHelp.forType(type);
    final var description = new Label(help.description());
    description.setWrapText(true);
    final var hints = new Label(help.parameters());
    hints.setWrapText(true);
    final var layout = new VBox(8, description, hints);
    layout.setPrefWidth(470);
    for (final var field : type.fields()) {
      final var input = new TextField(original == null ? "" : conditions.display(field, original.get(field.key())));
      input.setAccessibleText(field.label());
      layout.getChildren().add(new Label(field.label()));
      if (java.util.Set.of("biome", "biome_tag", "dimension").contains(type.id())) {
        final var select = new WorldRegistrySelector(context.worldRegistry(), type.id(), input.getText());
        fields.put(field.key(), select.selection());
        layout.getChildren().add(select);
        continue;
      }
      if (type.id().equals("cleanroom")) {
        final var choices = cleanrooms(context);
        final var select = new ComboBox<String>(javafx.collections.FXCollections.observableArrayList(choices.keySet()));
        final String current = input.getText();
        if (!current.isBlank() && !choices.containsKey(current)) select.getItems().add(current);
        select.setConverter(new javafx.util.StringConverter<>() {
          @Override public String toString(final String id) { return id == null ? "" : choices.getOrDefault(id, id); }
          @Override public String fromString(final String label) { return label; }
        });
        select.setAccessibleText(field.label());
        select.setValue(current.isBlank() ? select.getItems().stream().findFirst().orElse(null) : current);
        fields.put(field.key(), select.valueProperty());
        layout.getChildren().add(select);
        continue;
      }
      fields.put(field.key(), input.textProperty());
      if (field.kind() == GregTechConditions.Kind.ADJACENT) {
        final var kind = type.id().equals("adjacent_fluid") ? ResourceKind.FLUID : ResourceKind.BLOCK;
        final var pick = new Button("Choose…");
        pick.setOnAction(event -> new IngredientPicker(dialog.getDialogPane().getScene().getWindow(), context.discovery(),
                kind, true, false, "", context.language()).showAndWait().ifPresent(selection -> {
          final String reference = (selection.tag() ? "#" : "") + selection.id();
          input.setText(input.getText().isBlank() ? reference : input.getText() + ", " + reference);
        }));
        layout.getChildren().add(new HBox(8, input, pick));
      } else layout.getChildren().add(input);
    }
    final var reverse = new CheckBox("Invert condition");
    reverse.setSelected(original != null && original.path("reverse").asBoolean());
    final var time = new ComboBox<>(javafx.collections.FXCollections.observableArrayList("Day", "Night"));
    time.setValue(reverse.isSelected() ? "Night" : "Day");
    if (type.id().equals("daytime")) {
      reverse.selectedProperty().bind(time.valueProperty().isEqualTo("Night"));
      layout.getChildren().add(time);
    } else if (type.inverted()) layout.getChildren().add(reverse);
    final boolean gt8 = new dev.recipeeditor.integrations.gregtech.GregTech8Profile().matches(context.integration());
    final var example = new Label(preview(conditions.condition(type, help.example(), false, context.integration()), context, gt8));
    example.setWrapText(true);
    final var generated = new Label();
    generated.setWrapText(true);
    final var error = new Label();
    error.setWrapText(true);
    error.getStyleClass().add("validation-error");
    layout.getChildren().addAll(new Label("KubeJS example"), example,
        new Label("Generated JavaScript"), generated, error);
    dialog.getDialogPane().setContent(layout);
    final var result = new java.util.concurrent.atomic.AtomicReference<JsonNode>();
    final var ok = dialog.getDialogPane().lookupButton(ButtonType.OK);
    final Runnable validate = () -> {
      try {
        final var values = new LinkedHashMap<String, String>();
        fields.forEach((key, input) -> values.put(key, java.util.Objects.toString(input.getValue(), "")));
        final var condition = conditions.condition(type, values, reverse.isSelected(), context.integration());
        generated.setText(preview(condition, context, gt8));
        result.set(condition);
        error.setText("");
        ok.setDisable(false);
      } catch (IllegalArgumentException invalid) {
        generated.setText("");
        result.set(null);
        error.setText(invalid.getMessage());
        ok.setDisable(true);
      }
    };
    fields.values().forEach(field -> field.addListener((observable, before, after) -> validate.run()));
    reverse.selectedProperty().addListener((observable, before, after) -> validate.run());
    validate.run();
    dialog.setResultConverter(button -> button == ButtonType.OK ? result.get() : null);
    dialog.showAndWait().ifPresent(commit);
  }

  private String preview(final JsonNode condition, final RecipeEditorContext context, final boolean gt8) {
    final var emitter = new dev.recipeeditor.exporters.GregTechConditionPreview();
    final var installed = context.integration().mods().keySet();
    if (!gt8) return emitter.render(condition, installed);
    try {
      return emitter.renderGt8(condition, installed);
    } catch (IllegalArgumentException unavailable) {
      return unavailable.getMessage() + ". Use codec JSON.";
    }
  }

  private java.util.Map<String, String> cleanrooms(final RecipeEditorContext context) {
    final var result = new LinkedHashMap<String, String>();
    final String captured = context.machineMetadata().get("gt.presentation.cleanrooms");
    if (captured != null) {
      try {
        com.google.gson.JsonParser.parseString(captured).getAsJsonObject().entrySet().stream()
            .sorted(java.util.Map.Entry.comparingByKey()).forEach(entry -> {
              if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString())
                result.put(entry.getKey(), entry.getValue().getAsString());
            });
      } catch (RuntimeException invalid) {
        result.clear();
      }
    }
    if (result.isEmpty() && !new dev.recipeeditor.integrations.gregtech.GregTech8Profile().matches(context.integration())) {
      result.put("cleanroom", "Cleanroom");
      result.put("sterile_cleanroom", "Sterile Cleanroom");
    }
    return result;
  }

  private void prepare(final Dialog<?> dialog, final javafx.stage.Window owner, final String title) {
    dialog.initOwner(owner);
    dialog.setTitle(title);
    dialog.getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
  }
}
