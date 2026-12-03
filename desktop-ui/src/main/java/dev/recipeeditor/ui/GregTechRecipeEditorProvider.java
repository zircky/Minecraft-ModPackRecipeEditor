package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.integrations.gregtech.GregTechConditions;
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
    final var recipe = new GregTechRecipeMapper().object(context.recipe().rawJson());
    final var box = new VBox(8, new Label("Recipe Conditions"));
    final var values = recipe.path("recipeConditions");
    if (values.isArray()) for (int i = 0; i < values.size(); i++)
      box.getChildren().add(conditionRow(values.get(i), i, context));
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
    final String id = value.path("type").asText("Unknown");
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
    final var fields = new LinkedHashMap<String, TextInputControl>();
    final var layout = new VBox(8);
    for (final var field : type.fields()) {
      final var input = new TextField(original == null ? "" : conditions.display(field, original.get(field.key())));
      input.setAccessibleText(field.label());
      fields.put(field.key(), input);
      layout.getChildren().add(new Label(field.label()));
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
    final var reverse = new CheckBox(type.id().equals("daytime") ? "Night" : "Invert condition");
    reverse.setSelected(original != null && original.path("reverse").asBoolean());
    if (type.inverted()) layout.getChildren().add(reverse);
    final var error = new Label();
    error.setWrapText(true);
    layout.getChildren().add(error);
    dialog.getDialogPane().setContent(layout);
    final var result = new java.util.concurrent.atomic.AtomicReference<JsonNode>();
    dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
      try {
        final var values = new LinkedHashMap<String, String>();
        fields.forEach((key, input) -> values.put(key, input.getText()));
        result.set(conditions.condition(type, values, reverse.isSelected()));
      } catch (IllegalArgumentException invalid) {
        error.setText(invalid.getMessage());
        event.consume();
      }
    });
    dialog.setResultConverter(button -> button == ButtonType.OK ? result.get() : null);
    dialog.showAndWait().ifPresent(commit);
  }

  private void prepare(final Dialog<?> dialog, final javafx.stage.Window owner, final String title) {
    dialog.initOwner(owner);
    dialog.setTitle(title);
    dialog.getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
  }
}
