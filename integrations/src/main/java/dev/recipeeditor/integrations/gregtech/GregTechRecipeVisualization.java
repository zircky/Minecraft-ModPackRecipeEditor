package dev.recipeeditor.integrations.gregtech;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ImportDiagnostic;
import dev.recipeeditor.core.importing.ScanStatus;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.*;

import java.util.*;

/** Normalizes observed GTCEu definitions for the shared recipe renderer. */
public final class GregTechRecipeVisualization {
  public boolean supports(final RuntimeData.Recipe recipe) {
    return recipe.adapter().startsWith("gtceu-") || recipe.serializer().equals("gtceu:machine")
        || recipe.runtimeClass().equals("com.gregtechceu.gtceu.api.recipe.GTRecipe");
  }

  public Optional<RecipeDefinition> project(final ResourceLocation id, final RuntimeData.Recipe observed,
                                     final JsonObject state, final RecipeSource source, final GregTechPresentation presentation) {
    if (!supports(observed) || observed.type().equals("UNKNOWN")) return Optional.empty();
    return project(id, observed.type(), state, source, presentation);
  }

  public Optional<RecipeDefinition> project(final ResourceLocation id, final String type, final JsonObject state,
                                     final RecipeSource source, final GregTechPresentation presentation) {
    final var payload = object(state.get("codecPayload")).orElse(state);
    final var captured = object(state.get("visualPayload")).orElseGet(JsonObject::new);
    final var inputs = new ArrayList<IngredientDefinition>();
    final var outputs = new ArrayList<RecipeOutput>();
    final var groups = new LinkedHashMap<String, Group>();
    final var properties = new LinkedHashMap<String, String>();
    final var diagnostics = new ArrayList<ImportDiagnostic>();
    for (final String role : List.of("inputs", "outputs", "tickInputs", "tickOutputs")) {
      final var merged = new LinkedHashMap<String, JsonElement>();
      object(payload.get(role)).ifPresent(roles -> roles.entrySet().forEach(e -> merged.put(capabilityName(e.getKey()), e.getValue())));
      object(captured.get(role)).ifPresent(roles -> roles.entrySet().forEach(e -> merged.put(capabilityName(e.getKey()), e.getValue())));
      for (final var cap : merged.entrySet()) {
        if (!cap.getValue().isJsonArray()) continue;
        final String capability = cap.getKey();
        final boolean input = role.equals("inputs") || role.equals("tickInputs");
        final boolean tick = role.startsWith("tick");
        final String direction = (tick ? "Tick " : "") + (input ? "inputs" : "outputs");
        if (capability.equals("eu")) {
          if (!cap.getValue().getAsJsonArray().isEmpty() && !tick)
            note(diagnostics, source, "One-time energy " + direction + " preserved in Raw JSON");
          continue;
        }
        if (!capability.equals("item") && !capability.equals("fluid")) {
          if (!cap.getValue().getAsJsonArray().isEmpty())
            note(diagnostics, source, "Unresolved " + direction + " capability " + cap.getKey());
          continue;
        }
        final var slots = new ArrayList<Slot>();
        final boolean fluid = capability.equals("fluid");
        int index = 0;
        for (final var entry : cap.getValue().getAsJsonArray()) {
          index++;
          try {
            final var content = object(entry).orElseThrow();
            final var value = content.get("content");
            final boolean sized = sized(value, fluid);
            final var circle = fluid ? OptionalInt.empty() : circuit(sized ? value.getAsJsonObject().get("ingredient") : value);
            final var json = circle.isPresent() ? circuitPreview(circle.getAsInt(), sized && !value.getAsJsonObject().has("type"))
                : slot(value, fluid, 0);
            final String slotJson = json.toString();
            final var typed = RecipeSlotContent.parse(slotJson);
            if (typed.state() == RecipeSlotState.UNKNOWN || typed.state() == RecipeSlotState.INVALID) {
              throw new IllegalArgumentException("Unresolved slot");
            }
            final String label = capability + " " + direction + " #" + index;
            final var chance = chance(content, input, presentation.defaultChanceScale());
            final String annotation = (circle.isPresent() ? "Integrated Circuit · Configuration " + circle.getAsInt() : "")
                + (chance.description().isEmpty() ? "" : "\n" + chance.description());
            slots.add(new Slot(fluid ? SlotKind.FLUID : SlotKind.ITEM, label, slotJson, index - 1, annotation,
                circle.isPresent() ? Integer.toString(circle.getAsInt()) : "",
                chance.badge()));
            final var ingredient = switch (typed.kind()) {
              case INTERSECTION -> new IngredientDefinition.Custom("neoforge:intersection", value.toString());
              default -> circle.isPresent() ? new IngredientDefinition.Custom(GregTechCircuit.TYPE, value.toString()) : ingredient(typed, fluid, 0);
            };
            if (input) inputs.add(ingredient);
            else {
              final var details = content.deepCopy();
              if (tick) details.addProperty("outputRole", role);
              final String chanceKey = tick ? "tickOutputChanceLogics" : "outputChanceLogics";
              final var logic = object(captured.get(chanceKey)).or(() -> object(payload.get(chanceKey)));
              logic.map(row -> row.has(capability) ? row.get(capability) : row.get("gtceu:" + capability))
                  .ifPresent(valueLogic -> details.add("outputChanceLogic", valueLogic));
              if (typed.kind() == RecipeSlotContent.Kind.ITEM) {
                final var stack = json.getAsJsonObject().deepCopy();
                for (final String field : List.of("chance", "maxChance", "tierChanceBoost", "outputRole", "outputChanceLogic"))
                  if (details.has(field)) stack.add(field, details.get(field));
                outputs.add(new RecipeOutput.Fixed(typed.id(), Math.toIntExact(typed.amount()), false, stack.toString()));
              } else {
                // Use the normalized stack for grouping. The complete serializer payload remains on RecipeDefinition.
                details.add("content", json);
                outputs.add(new RecipeOutput.Capability(capability, ingredient, details.toString()));
              }
            }
          } catch (IllegalArgumentException | IllegalStateException | NoSuchElementException |
                   ArithmeticException invalid) {
            final String label = capability + " " + direction + " #" + index;
            note(diagnostics, source, "Unresolved " + label);
            slots.add(new Slot(fluid ? SlotKind.FLUID : SlotKind.ITEM, label, entry.toString(), index - 1,
                "Unrecognized ingredient format. See Raw JSON.", "", ""));
            if (input) inputs.add(new IngredientDefinition.Unknown(entry.toString()));
            else outputs.add(new RecipeOutput.Dynamic("Unresolved " + label));
          }
        }
        if (!slots.isEmpty()) addSlots(groups, (fluid ? "Fluid " : "Item ") + (input ? "inputs" : "outputs"),
            input ? Direction.INPUT : Direction.OUTPUT, slots, tick);
      }
    }
    final var icons = new HashMap<String, String>();
    final var colors = new HashMap<String, Integer>();
    presentation.describe(properties, icons, colors, payload, captured);
    for (final String key : List.of("dataSnbt", "inputChanceLogics", "outputChanceLogics", "tickInputChanceLogics", "tickOutputChanceLogics", "kubejs:actions"))
      if (payload.has(key) || captured.has(key)) note(diagnostics, source, key + " preserved in Raw JSON");
    if (groups.isEmpty() && properties.isEmpty() && diagnostics.isEmpty()) return Optional.empty();
    final var layout = new RecipeMachineLayout(Style.BATCH, List.copyOf(groups.values()), properties,
        Optional.empty(), presentation.geometry(type), icons, colors);
    final var fields = properties.entrySet().stream().map(entry -> new RecipeProperty(entry.getKey(), entry.getValue())).toList();
    return Optional.of(new RecipeDefinition(id, new RecipeTypeDefinition(type), inputs, outputs,
        new RecipeLayout(List.of(), Map.of(), Optional.of(layout)), fields, source, state.toString(), RecipeParseStatus.PARTIALLY_PARSED, diagnostics));
  }

  private void addSlots(final Map<String, Group> groups, final String label, final Direction direction,
                        final List<Slot> slots, final boolean tick) {
    final var existing = groups.get(label);
    if (existing == null && !tick) {
      groups.put(label, new Group(label, direction, slots));
      return;
    }
    final var merged = new ArrayList<Slot>();
    if (existing != null) merged.addAll(existing.slots());
    for (final var slot : slots) {
      merged.add(new Slot(slot.kind(), slot.role(), slot.rawJson(), merged.size(), slot.annotation(),
          slot.badge(), slot.chanceOverlay(), tick, slot.contentIndex()));
    }
    groups.put(label, new Group(label, direction, merged));
  }

  private void note(final List<ImportDiagnostic> diagnostics, final RecipeSource source, final String message) {
    diagnostics.add(new ImportDiagnostic(ScanStatus.WARNING, source.internalPath(), message));
  }

  private static String capabilityName(final String key) {
    return key.startsWith("gtceu:") ? key.substring("gtceu:".length()) : key;
  }

  private OptionalInt circuit(final JsonElement value) {
    if (object(value).filter(node -> node.has("type") && node.get("type").isJsonPrimitive()
        && GregTechCircuit.TYPE.equals(node.get("type").getAsString())).isEmpty()) return OptionalInt.empty();
    return new GregTechCircuit().configuration(new GregTechRecipeMapper().object(value.toString()));
  }

  private JsonObject circuitPreview(final int configuration, final boolean components) {
    final var visual = new JsonObject();
    visual.addProperty("item", GregTechCircuit.PREVIEW_ITEM);
    if (components) {
      final var patch = new JsonObject();
      patch.addProperty("gtceu:circuit_config", configuration);
      visual.add("components", patch);
    } else visual.addProperty("nbtSnbt", "{Configuration:" + configuration + "}");
    return visual;
  }

  private JsonElement slot(final JsonElement value, final boolean fluid, final int depth) {
    if (value == null || depth > 8) throw new IllegalArgumentException("Unrecognized slot structure");
    if (value.isJsonArray()) {
      final var alternatives = new JsonArray();
      value.getAsJsonArray().forEach(choice -> alternatives.add(slot(choice, fluid, depth + 1)));
      return alternatives.size() == 1 ? alternatives.get(0) : alternatives;
    }
    if (!value.isJsonObject()) return reference(value, fluid);
    final var original = value.getAsJsonObject();
    if (sized(original, fluid))
      return quantity(slot(original.get("ingredient"), fluid, depth + 1), fluid ? "amount" : "count", original);
    if (fluid && original.has("value") && original.has("amount")) {
      final var raw = original.get("value");
      if (!raw.isJsonArray()) return quantity(reference(raw, true), "amount", original);
      final var alternatives = new JsonArray();
      raw.getAsJsonArray().forEach(choice -> alternatives.add(quantity(reference(choice, true), "amount", original)));
      return alternatives.size() == 1 ? alternatives.get(0) : alternatives;
    }
    return reference(value, fluid);
  }

  private boolean sized(final JsonElement value, final boolean fluid) {
    return object(value).filter(wrapper -> wrapper.has("ingredient") && wrapper.has(fluid ? "amount" : "count")
        && (fluid ? !wrapper.has("type") : !wrapper.has("type")
            || new com.google.gson.JsonPrimitive("gtceu:sized").equals(wrapper.get("type")))).isPresent();
  }

  private JsonObject reference(final JsonElement value, final boolean fluid) {
    final var result = new JsonObject();
    if (value.isJsonObject()) {
      final var object = value.getAsJsonObject();
      if (object.has("type")) {
        final var type = object.get("type");
        if (new com.google.gson.JsonPrimitive("gtceu:int_provider").equals(type) && object.has("inner"))
          return reference(object.get("inner"), fluid);
        if (new com.google.gson.JsonPrimitive("gtceu:components").equals(type)) {
          final var holders = object.get(fluid ? "fluids" : "items");
          if (holders != null && holders.isJsonPrimitive()) return reference(holders, fluid);
          if (holders instanceof JsonArray alternatives && alternatives.size() == 1) return reference(alternatives.get(0), fluid);
        }
        if (!fluid && new com.google.gson.JsonPrimitive("neoforge:intersection").equals(type))
          return object.deepCopy();
        if (!fluid && new com.google.gson.JsonPrimitive("neoforge:components").equals(type)
            && object.has("items") && object.get("items").isJsonPrimitive()
            && object.get("items").getAsJsonPrimitive().isString()
            && !object.get("items").getAsString().startsWith("#")
            && object.has("components") && object.get("components").isJsonObject()) {
          result.add("item", object.get("items"));
          result.add("components", object.get("components"));
          return result;
        }
        if (fluid || !new com.google.gson.JsonPrimitive("forge:nbt").equals(type) || !object.has("item"))
          throw new IllegalArgumentException("Specialized ingredient codec");
      }
      for (final String key : List.of(fluid ? "fluid" : "item", "tag", "nbt", "nbtSnbt", "count", "amount", "components"))
        if (object.has(key)) result.add(key, object.get(key));
    } else if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
      final String id = value.getAsString();
      result.addProperty(id.startsWith("#") ? "tag" : fluid ? "fluid" : "item", id.startsWith("#") ? id.substring(1) : id);
    }
    return result;
  }

  private JsonElement quantity(final JsonElement value, final String key, final JsonObject wrapper) {
    final var amount = wrapper.get(key);
    if (!amount.isJsonPrimitive() || !amount.getAsJsonPrimitive().isNumber() || !amount.getAsString().matches("[1-9][0-9]*"))
      throw new IllegalArgumentException("Quantity is not fixed");
    if (value.isJsonArray()) value.getAsJsonArray().forEach(choice -> quantity(choice, key, wrapper));
    else {
      value.getAsJsonObject().add(key, amount);
      if (wrapper.has("nbt")) value.getAsJsonObject().add("nbt", wrapper.get("nbt"));
    }
    return value;
  }

  private IngredientDefinition ingredient(final RecipeSlotContent slot, final boolean fluid, final int depth) {
    if (depth > 8) return new IngredientDefinition.Unknown(slot.toString());
    return switch (slot.kind()) {
      case ALTERNATIVES ->
          new IngredientDefinition.Alternatives(slot.alternatives().stream().map(choice -> ingredient(choice, fluid, depth + 1)).toList());
      case FLUID -> new IngredientDefinition.Fluid(slot.id(), false, slot.amount(), slot.toString());
      case ITEM, TAG -> {
        if (fluid) yield new IngredientDefinition.Fluid(slot.id(), true, slot.amount(), slot.toString());
        final var value = slot.kind() == RecipeSlotContent.Kind.TAG ? new IngredientDefinition.Tag(slot.id()) : new IngredientDefinition.Item(slot.id());
        yield slot.amount() == 1 && slot.nbt().isEmpty() && slot.components().isEmpty() ? value
            : new IngredientDefinition.Sized(value, slot.amount(), slot.toString());
      }
      default -> new IngredientDefinition.Unknown(slot.toString());
    };
  }

  private Optional<JsonObject> object(final JsonElement value) {
    return value != null && value.isJsonObject() ? Optional.of(value.getAsJsonObject()) : Optional.empty();
  }

  private record SlotChance(String description, String badge) {
  }

  private SlotChance chance(final JsonObject content, final boolean input, final int defaultScale) {
    final var empty = new SlotChance("", "");
    if (input && number(content, "chance").filter(value -> value.signum() == 0).isPresent()) {
      if (defaultScale > 0) return new SlotChance("Non-consumable · Required for the recipe; not consumed", "NC");
      return new SlotChance("Non-consumable candidate · observed input chance 0; codec unverified", "");
    }
    final var maximum = number(content, "maxChance").orElse(content.has("maxChance") ? java.math.BigDecimal.ZERO : java.math.BigDecimal.valueOf(defaultScale));
    if (maximum.signum() <= 0) return empty;
    final var value = number(content, "chance").orElse(content.has("chance") ? java.math.BigDecimal.ONE.negate() : maximum);
    if (value.signum() < 0 || value.compareTo(maximum) > 0) return empty;
    final var boostValue = number(content, "tierChanceBoost").orElse(java.math.BigDecimal.ZERO);
    final String boost = boostValue.signum() > 0 ? " · Tier-dependent boost: " + boostValue.stripTrailingZeros().toString()
        + " / " + maximum.stripTrailingZeros().toString() + " (effective chance depends on machine tier)" : "";
    final String base = new ChanceFormat().percent(value.divide(maximum, java.math.MathContext.DECIMAL128));
    return new SlotChance((input ? "Consumption chance: " : "Output chance: ") + base + boost,
        input && value.compareTo(maximum) == 0 ? "" : base);
  }

  private Optional<java.math.BigDecimal> number(final JsonObject content, final String key) {
    final var value = content.get(key);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return Optional.empty();
    try {
      return Optional.of(value.getAsBigDecimal());
    } catch (NumberFormatException invalid) {
      return Optional.empty();
    }
  }
}
