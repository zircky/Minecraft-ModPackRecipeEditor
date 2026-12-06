package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.RecipeViewSlots.*;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.material.Fluid;

import java.lang.reflect.Method;
import java.util.*;
import java.util.stream.Stream;

/** Accesses only public EMI API classes so the client module can load without EMI. */
final class EmiRecipeViews {
  private final Method manager, recipes, backing, category, categoryId, inputs, catalysts, outputs;
  private final Method stacks, amount, stackKey, stackId, components;
  private int ticksUntilCheck;
  private boolean registered;

  private EmiRecipeViews() throws ReflectiveOperationException {
    final var api = Class.forName("dev.emi.emi.api.EmiApi");
    final var recipe = Class.forName("dev.emi.emi.api.recipe.EmiRecipe");
    final var ingredient = Class.forName("dev.emi.emi.api.stack.EmiIngredient");
    final var stack = Class.forName("dev.emi.emi.api.stack.EmiStack");
    manager = api.getMethod("getRecipeManager");
    recipes = manager.getReturnType().getMethod("getRecipes");
    backing = recipe.getMethod("getBackingRecipe");
    category = recipe.getMethod("getCategory");
    categoryId = category.getReturnType().getMethod("getId");
    inputs = recipe.getMethod("getInputs");
    catalysts = recipe.getMethod("getCatalysts");
    outputs = recipe.getMethod("getOutputs");
    stacks = ingredient.getMethod("getEmiStacks");
    amount = ingredient.getMethod("getAmount");
    stackKey = stack.getMethod("getKey");
    stackId = stack.getMethod("getId");
    components = stack.getMethod("getComponentChanges");
  }

  static void install() {
    try {
      final var emi = new EmiRecipeViews();
      net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(emi::refreshAvailability);
    } catch (ReflectiveOperationException | LinkageError incompatible) {
      com.mojang.logging.LogUtils.getLogger().debug("EMI recipe viewer API unavailable", incompatible);
    }
  }

  private void refreshAvailability(final net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
    if (--ticksUntilCheck > 0) return;
    ticksUntilCheck = 20;
    boolean ready = false;
    if (net.minecraft.client.Minecraft.getInstance().level != null) {
      try {
        ready = call(recipes, call(manager, null)) instanceof List<?> list && !list.isEmpty();
      } catch (RuntimeException | LinkageError unavailable) {
        com.mojang.logging.LogUtils.getLogger().debug("EMI recipes not ready", unavailable);
      }
    }
    if (ready == registered) return;
    registered = ready;
    if (ready) RecipeViewerCapture.register(Source.emi, this::entries);
    else RecipeViewerCapture.unregister(Source.emi);
  }

  private Stream<RecipeViewerCapture.Candidate> entries() {
    return List.copyOf((List<?>) call(recipes, call(manager, null))).stream().map(recipe -> {
      final String categoryName = call(categoryId, call(category, recipe)).toString();
      final String id = call(backing, recipe) instanceof RecipeHolder<?> holder ? holder.id().toString() : null;
      return new RecipeViewerCapture.Candidate(categoryName, id, () -> {
        final var slots = new ArrayList<Slot>();
        add(slots, Role.INPUT, (List<?>) call(inputs, recipe));
        add(slots, Role.CATALYST, (List<?>) call(catalysts, recipe));
        add(slots, Role.OUTPUT, (List<?>) call(outputs, recipe));
        return slots;
      });
    });
  }

  private void add(final List<Slot> result, final Role role, final List<?> ingredients) {
    for (final var ingredient : ingredients) {
      final var alternatives = (List<?>) call(stacks, ingredient);
      if (alternatives.isEmpty()) continue;
      if (alternatives.size() > RecipeViewSlots.MAX_VARIANTS) throw new IllegalArgumentException("EMI variant limit");
      final long count = ((Number) call(amount, ingredient)).longValue();
      final var values = new LinkedHashSet<Variant>();
      Kind kind = null;
      for (final var stack : alternatives) {
        final long stackAmount = ((Number) call(amount, stack)).longValue();
        if (stackAmount < 1) continue;
        final var key = call(stackKey, stack);
        final Kind next = key instanceof Item ? Kind.ITEM : key instanceof Fluid ? Kind.FLUID : null;
        if (next == null || kind != null && next != kind) throw new IllegalArgumentException("Unsupported EMI resource kind");
        kind = next;
        values.add(new Variant(call(stackId, stack).toString(), count > 0 ? count : stackAmount,
            call(components, stack) instanceof DataComponentPatch patch && !patch.isEmpty()));
      }
      if (!values.isEmpty()) result.add(Slot.of(role, kind, List.copyOf(values)));
    }
  }

  private static Object call(final Method method, final Object target) {
    try {
      return method.invoke(target);
    } catch (ReflectiveOperationException failure) {
      throw new IllegalStateException("EMI API call failed: " + method.getName(), failure);
    }
  }
}
