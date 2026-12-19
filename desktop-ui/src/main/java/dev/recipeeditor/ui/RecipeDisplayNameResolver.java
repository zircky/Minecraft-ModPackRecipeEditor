package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.RecipeSlotContent;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.IngredientDefinition;
import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeOutput;
import dev.recipeeditor.registry.LocalizationService;
import dev.recipeeditor.registry.RegistryIndex;
import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.registry.SourceType;

import java.util.Map;
import java.util.Optional;

/**
 * Presentation comes from declared domain outputs, never from spelling the Recipe ID.
 */
public final class RecipeDisplayNameResolver {
  public record Output(ResourceKind kind, ResourceLocation id, long amount, String nbt, String components) {
    public Output(final ResourceKind kind, final ResourceLocation id, final long amount) {
      this(kind, id, amount, "", "");
    }
  }

  public record Display(String name, String type, String machine, Optional<Output> previewOutput,
                        int additionalOutputs) {
  }

  private final RegistryIndex registry;
  private final RecipeTypeDisplayNameResolver types;
  private final ResourceBrowserViewModel resources;
  private final Map<String, String> machines;
  private final LocalizationService localization;
  private final dev.recipeeditor.recipeengine.RecipeGroupingService grouping = new dev.recipeeditor.recipeengine.RecipeGroupingService();

  public RecipeDisplayNameResolver(final RegistryIndex registry, final RecipeTypeDisplayNameResolver types) {
    this(registry, types, Map.of());
  }

  public RecipeDisplayNameResolver(final RegistryIndex registry, final RecipeTypeDisplayNameResolver types, final Map<String, String> machines) {
    this.registry = registry;
    this.types = types;
    this.machines = Map.copyOf(machines);
    resources = new ResourceBrowserViewModel(registry);
    localization = new LocalizationService(registry.assets().documents());
  }

  public Display resolve(final RecipeDefinition recipe, final String language) {
    if (recipe.outputs().size() == 1 && recipe.outputs().getFirst() instanceof RecipeOutput.Brew value)
      return new Display((language.equals("ru_ru") ? "Напиток: " : "Brew: ") + value.definition().displayName(language), types.name(recipe.type().displayId(), language), types.machine(recipe.type().displayId(), language), Optional.empty(), 0);
    final var output = grouping.primaryOutput(recipe).flatMap(this::reference);
    final String name = output.map(value -> registry.find(value.id()).stream().filter(entry -> entry.kind() == value.kind()).findFirst()
            .map(entry -> resources.displayName(entry, language)).orElse(value.id().toString()))
        .orElseGet(() -> fallback(recipe, language));
    final String type = recipe.type().displayId();
    final String machine = typeName(type, language);
    return new Display(name, categoryName(type, language), machine, output, Math.max(0, recipe.outputs().size() - 1));
  }

  Display dynamic(final RecipeDefinition recipe, final String language, final dev.recipeeditor.recipeengine.DiscoveryResult discovery,
                  final java.util.List<InferredRecipeSlots.Slot> slots) {
    final var type = recipe.type().displayId();
    if (AstralRecipeView.supports(type)) {
      final var root = com.google.gson.JsonParser.parseString(recipe.rawJson()).getAsJsonObject();
      if (root.get("produced_lumen") instanceof com.google.gson.JsonPrimitive lumen)
        return new Display(lumen.getAsString() + (root.has("produced_lumen_amount") ? " ×" + root.get("produced_lumen_amount") : ""),
            categoryName(type, language), typeName(type, language), Optional.empty(), 0);
      final boolean fluid = root.has("generated_fluid");
      var reference = root.get("generated_fluid");
      if (root.get("output_states") instanceof com.google.gson.JsonArray states && !states.isEmpty()
          && states.get(0) instanceof com.google.gson.JsonObject first && first.get("data") instanceof com.google.gson.JsonObject state)
        reference = state.get("Name");
      if (reference instanceof com.google.gson.JsonPrimitive ref && ref.isString()) {
        final var kind = fluid ? ResourceKind.FLUID : ResourceKind.ITEM;
        try {
          final var id = ResourceLocation.parse(ref.getAsString());
          final var name = registry.find(id).stream().filter(entry -> entry.kind() == kind).findFirst()
              .map(entry -> resources.displayName(entry, language)).orElse(id.toString());
          return new Display(name, categoryName(type, language), typeName(type, language),
              Optional.of(new Output(kind, id, fluid ? 0 : 1)), 0);
        } catch (IllegalArgumentException invalid) {
          // A malformed draft can still be inspected using the regular fallback.
        }
      }
    }
    final var outputs = slots.stream().filter(s -> !s.roleConflict() && s.role() ==
        dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction.OUTPUT).toList();
    final var candidates = outputs.isEmpty() ? slots : outputs;
    for (final var slot : candidates) {
      if (slot.roleConflict()) continue;
      final var kind = ResourceKind.valueOf(slot.kind().name());
      final var stack = RecipeSlotContent.parse(slot.display().toString());
      final ResourceLocation id;
      if (!slot.referenceKey().isEmpty() && !slot.isTag()) id = slot.reference();
      else {
        final var choices = new RecipeIngredientPreviewResolver().resolve(stack, discovery, kind).candidates();
        if (choices.isEmpty()) {
          if (slot.isTag()) return new Display("#" + slot.reference(), categoryName(type, language),
              typeName(type, language), Optional.empty(), 0);
          continue;
        }
        id = choices.getFirst().entry().id();
      }
      final var name = registry.find(id).stream().filter(entry -> entry.kind() == kind).findFirst()
          .map(entry -> resources.displayName(entry, language)).orElse(id.toString());
      final var localized = kind == ResourceKind.CHEMICAL
          ? localization.translations("chemical." + id.namespace() + "." + id.path().replace('/', '.')).getOrDefault(language, name)
          : name;
      return new Display(localized, categoryName(type, language), typeName(type, language),
          Optional.of(new Output(kind, id, Math.max(1, stack.amount()), stack.nbt(), stack.components())), Math.max(0, outputs.size() - 1));
    }
    return new Display(recipe.id().toString(), categoryName(type, language), typeName(type, language), Optional.empty(), 0);
  }

  static String quantity(final Display display) {
    return display.previewOutput().map(value -> switch (value.kind()) {
      case FLUID -> value.amount() == 0 ? "" : " · " + value.amount() + " mB";
      default -> " · ×" + value.amount();
    }).orElse("");
  }

  String typeName(final String type, final String language) {
    final String value = knownMachineName(type, language);
    return value.equals(type) ? RecipeTypeDisplayNameResolver.readablePath(type) : value;
  }

  String categoryName(final String type, final String language) {
    final String category = types.name(type, language);
    if (type.startsWith("minecraft:") && !category.equals(type)) return category;
    final String machine = knownMachineName(type, language);
    if (!machine.equals(type)) return machine;
    return category.equals(type) ? RecipeTypeDisplayNameResolver.readablePath(type) : category;
  }

  boolean derivedName(final String type, final String language) {
    return types.name(type, language).equals(type) && knownMachineName(type, language).equals(type);
  }

  private String knownMachineName(final String type, final String language) {
    if (type.startsWith("gtceu:") || machines.containsKey(type)) {
      final var id = ResourceLocation.parse(type);
      final var names = localization.translations(id.namespace() + "." + id.path().replace('/', '.'));
      final String observed = machines.getOrDefault(type, type);
      return names.getOrDefault(language, observed.equals(type) ? names.getOrDefault("en_us", type) : observed);
    }
    final String machine = types.machine(type, language, registry);
    if (!machine.equals(type)) return machine;
    try {
      final var id = ResourceLocation.parse(type);
      final var translations = localization.translations(id.namespace() + "." + id.path().replace('/', '.'));
      return translations.getOrDefault(language, translations.getOrDefault("en_us", type));
    } catch (IllegalArgumentException invalid) {
      return type;
    }
  }

  private String fallback(final RecipeDefinition recipe, final String language) {
    final String type = recipe.type().displayId();
    if (type.startsWith("gtceu:") || machines.containsKey(type))
      return language.equals("ru_ru") ? "Неизвестный результат" : "Unknown result";
    if (type.startsWith("minecraft:crafting_special_") || type.equals("minecraft:crafting_decorated_pot"))
      return language.equals("ru_ru") ? "Особый крафт" : "Special Crafting";
    if (recipe.source().type() == SourceType.RUNTIME || recipe.type().displayId().equals("bloodmagic:array")
        || recipe.layout().machine().isPresent()) return types.name(recipe.type().displayId(), language);
    final boolean ru = language.equals("ru_ru");
    return recipe.outputs().stream().anyMatch(RecipeOutput.Dynamic.class::isInstance)
        ? ru ? "Динамический результат" : "Dynamic result" : ru ? "Неизвестный результат" : "Unknown result";
  }

  private Optional<Output> reference(final RecipeOutput value) {
    if (value instanceof RecipeOutput.Fixed fixed) {
      final var stack = RecipeSlotContent.parseResult(fixed.rawDetails());
      return Optional.of(new Output(ResourceKind.ITEM, fixed.id(), fixed.count(), stack.nbt(), stack.components()));
    }
    if (value instanceof RecipeOutput.Capability capability) {
      final var kind = capability.capability().equals("item") ? ResourceKind.ITEM : capability.capability().equals("fluid") ? ResourceKind.FLUID : null;
      if (kind == null && capability.capability().equals("block")) {
        final var slot = RecipeSlotContent.parse(capability.rawDetails());
        return slot.kind() == RecipeSlotContent.Kind.BLOCK ? Optional.of(new Output(ResourceKind.BLOCK, slot.id(), slot.amount())) : Optional.empty();
      }
      if (kind == null) return Optional.empty();
      var ingredient = capability.ingredient();
      long amount = 1;
      if (ingredient instanceof IngredientDefinition.Sized sized) {
        ingredient = sized.ingredient();
        amount = sized.amount();
      }
      if (ingredient instanceof IngredientDefinition.Item item) return Optional.of(new Output(kind, item.id(), amount));
      if (ingredient instanceof IngredientDefinition.Fluid fluid && !fluid.tag())
        return Optional.of(new Output(kind, fluid.id(), fluid.amount()));
    }
    return Optional.empty();
  }
}
