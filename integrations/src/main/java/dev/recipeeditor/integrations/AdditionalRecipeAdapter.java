package dev.recipeeditor.integrations;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ImportDiagnostic;
import dev.recipeeditor.core.importing.ScanStatus;
import dev.recipeeditor.integrations.api.ModdedRecipeAdapter;
import dev.recipeeditor.integrations.api.ModdedRecipeType;
import dev.recipeeditor.integrations.api.RecipeTypeCapabilities;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.*;

import java.util.*;

final class AdditionalRecipeAdapter implements ModdedRecipeAdapter {
  @Override
  public Map<ResourceLocation, ModdedRecipeType> types() {
    final var types = new LinkedHashMap<ResourceLocation, ModdedRecipeType>();
    for (final var schema : AdditionalRecipeSchema.all()) {
      final var id = ResourceLocation.parse(schema.type());
      types.put(id, new ModdedRecipeType(id, Map.of(), Map.of()));
    }
    return types;
  }

  @Override
  public RecipeParseResult parse(final RecipeParseContext context) {
    final var schema = AdditionalRecipeSchema.find(context.type().displayId()).orElseThrow();
    final var root = schema.object(context.rawJson());
    final boolean valid = schema.accepts(root, true);
    final var diagnostics = valid ? List.<ImportDiagnostic>of() : List.of(new ImportDiagnostic(ScanStatus.ERROR,
        context.source().internalPath(), "Complete and validate the fields required by " + schema.type() + "."));
    final var inputs = new ArrayList<IngredientDefinition>();
    final var outputs = new ArrayList<RecipeOutput>();
    final var groups = new ArrayList<Group>();
    final var positions = new ArrayList<Position>();
    final var properties = new LinkedHashMap<String, String>();
    final boolean shaped = schema.kind() == AdditionalRecipeSchema.Kind.SHAPED
        || schema.kind() == AdditionalRecipeSchema.Kind.NESTED_SHAPED;
    if (schema.accepts(root, false)) {
      for (final var field : schema.fields()) {
        final var slots = new ArrayList<Slot>();
        for (int i = 0; i < schema.slots(root, field); i++) {
          final String json = schema.value(root, field, i);
          slots.add(new Slot(SlotKind.ITEM, field.name(), json, i, "", ""));
          if (shaped) {
            final boolean grid = field.value() == AdditionalRecipeSchema.Value.GRID;
            positions.add(new Position(field.name(), i, grid ? i % 3 : 4, grid ? i / 3 : 1));
          }
          final var content = field.output() ? RecipeSlotContent.parseResult(json) : RecipeSlotContent.parse(json);
          if (field.output() && content.kind() == RecipeSlotContent.Kind.ITEM)
            outputs.add(new RecipeOutput.Fixed(content.id(), Math.toIntExact(content.amount()), copiedStack(schema, field), json));
          if (!field.output()) ingredient(content).ifPresent(inputs::add);
        }
        groups.add(new Group(field.name(), field.output() ? Direction.OUTPUT : Direction.INPUT, slots));
      }
      for (final String property : schema.properties())
        if (root.has(property)) properties.put(property, root.path(property).asText(root.path(property).toString()));
    }
    if (schema.fields().stream().noneMatch(AdditionalRecipeSchema.Field::output)) {
      final String result = "Determined by the items and their data in Minecraft";
      outputs.add(new RecipeOutput.Dynamic(result));
      properties.put("Result", result);
    }
    final var geometry = positions.isEmpty() ? Optional.<Geometry>empty()
        : Optional.of(new Geometry(positions, 3, 1, "Crafting grid"));
    final var layout = new RecipeMachineLayout(Style.BATCH, groups, properties, Optional.empty(), geometry, Map.of(), Map.of());
    final var recipe = new RecipeDefinition(context.id(), context.type(), inputs, outputs,
        new RecipeLayout(List.of(), Map.of(), Optional.of(layout)), List.of(), context.source(), context.rawJson(),
        valid ? RecipeParseStatus.PARTIALLY_PARSED : RecipeParseStatus.INVALID, diagnostics);
    return new RecipeParseResult(recipe, diagnostics);
  }

  private boolean copiedStack(final AdditionalRecipeSchema schema, final AdditionalRecipeSchema.Field field) {
    return switch (schema.type()) {
      case "sophisticatedbackpacks:backpack_upgrade", "sophisticatedbackpacks:smithing_backpack_upgrade" -> true;
      case "ae2:storage_cell_upgrade" -> field.name().equals("result_cell");
      default -> false;
    };
  }

  private Optional<IngredientDefinition> ingredient(final RecipeSlotContent content) {
    return switch (content.kind()) {
      case ITEM -> Optional.of(new IngredientDefinition.Item(content.id()));
      case TAG -> Optional.of(new IngredientDefinition.Tag(content.id()));
      case ALTERNATIVES -> {
        final var choices = content.alternatives().stream().map(this::ingredient).flatMap(Optional::stream).toList();
        yield choices.isEmpty() ? Optional.empty() : Optional.of(new IngredientDefinition.Alternatives(choices));
      }
      default -> Optional.empty();
    };
  }

  @Override
  public RecipeMachineLayout layout(final RecipeDefinition recipe) {
    return recipe.layout().machine().orElseGet(() -> parse(new RecipeParseContext(recipe.id(), recipe.type(),
        recipe.source(), recipe.rawJson())).recipe().layout().machine().orElseThrow());
  }

  @Override
  public RecipeTypeCapabilities capabilities(final RecipeDefinition recipe) {
    return new RecipeTypeCapabilities(Set.of(RecipeTypeCapabilities.Feature.CAN_VIEW, RecipeTypeCapabilities.Feature.CAN_EDIT,
        RecipeTypeCapabilities.Feature.CAN_EXPORT), "Verified 1.21.1 serializer contract");
  }
}
