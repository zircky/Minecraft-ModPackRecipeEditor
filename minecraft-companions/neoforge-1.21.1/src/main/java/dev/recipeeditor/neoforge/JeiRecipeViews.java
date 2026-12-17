package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.RecipeViewSlots;
import dev.recipeeditor.companionprotocol.RecipeViewSlots.*;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.*;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/** JEI discovers this class only when its own client plugin loader runs. */
@JeiPlugin
public final class JeiRecipeViews implements IModPlugin {
  private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(JeiRecipeViews.class);
  private static final java.util.concurrent.atomic.AtomicBoolean EMPTY_INGREDIENT_REPORTED = new java.util.concurrent.atomic.AtomicBoolean();
  @Override
  public ResourceLocation getPluginUid() {
    return ResourceLocation.fromNamespaceAndPath("mre_companion", "recipe_views");
  }

  @Override
  public void onRuntimeAvailable(final IJeiRuntime runtime) {
    EMPTY_INGREDIENT_REPORTED.set(false);
    RecipeViewerCapture.register(Source.jei, () -> {
      final var focus = runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup();
      // Count borrowed recipe references once. Layout creation remains lazy and frame-budgeted.
      final var batches = runtime.getRecipeManager().createRecipeCategoryLookup().get()
          .map(category -> entries(runtime, category, focus).spliterator()).toList();
      final long size = batches.stream().mapToLong(Spliterator::estimateSize).sum();
      final var categories = batches.iterator();
      // A flatMap iterator can buffer a whole category in hasNext(). Pull a single candidate per step.
      final var candidates = new Iterator<RecipeViewerCapture.Candidate>() {
        private Iterator<RecipeViewerCapture.Candidate> current = Collections.emptyIterator();

        @Override
        public boolean hasNext() {
          while (!current.hasNext() && categories.hasNext()) {
            current = Spliterators.iterator(categories.next());
          }
          return current.hasNext();
        }

        @Override
        public RecipeViewerCapture.Candidate next() {
          if (!hasNext()) throw new NoSuchElementException();
          return current.next();
        }
      };
      return StreamSupport.stream(Spliterators.spliterator(candidates, size, Spliterator.ORDERED), false);
    });
  }

  @Override
  public void onRuntimeUnavailable() {
    RecipeViewerCapture.unregister(Source.jei);
  }

  private static <T> Stream<RecipeViewerCapture.Candidate> entries(final IJeiRuntime runtime,
      final IRecipeCategory<T> category, final IFocusGroup focus) {
    final var manager = runtime.getRecipeManager();
    final String categoryId = category.getRecipeType().getUid().toString();
    return manager.createRecipeLookup(category.getRecipeType()).get().toList().stream().map(recipe -> {
      final long idStarted = System.nanoTime();
      final var registryName = category.getRegistryName(recipe);
      final long nameElapsed = System.nanoTime() - idStarted;
      final long holderStarted = System.nanoTime();
      final var holderId = recipe instanceof RecipeHolder<?> holder ? holder.id() : null;
      final long holderElapsed = System.nanoTime() - holderStarted;
      // Category names can be null for dynamic display recipes or synthetic even with a backing holder.
      final var id = registryName == null ? holderId : holderId == null || holderId.equals(registryName) ? registryName : null;
      return new RecipeViewerCapture.Candidate(categoryId, id == null ? null : id.toString(), layoutTiming -> {
        final long layoutStarted = System.nanoTime();
        final var layout = manager.createRecipeLayoutDrawable(category, recipe, focus);
        layoutTiming.accept(System.nanoTime() - layoutStarted);
        return layout.map(drawable -> drawable.getRecipeSlotsView().getSlotViews().stream()
            .map(JeiRecipeViews::captureSlot).filter(Objects::nonNull).toList())
            .orElseThrow(() -> new IllegalStateException("JEI could not construct the recipe layout"));
      }, nameElapsed, holderElapsed);
    });
  }

  private static Slot captureSlot(final IRecipeSlotView slot) {
    final var role = Role.valueOf(slot.getRole().name());
    try {
      return normalizeSlot(slot, role);
    } catch (RuntimeException unsupported) {
      // Display-only slots supply no role evidence. JEI can put every furnace fuel in one of them.
      if (role == Role.RENDER_ONLY) return null;
      throw unsupported;
    }
  }

  private static Slot normalizeSlot(final IRecipeSlotView slot, final Role role) {
    final var variants = new LinkedHashSet<Variant>();
    Kind kind = null;
    boolean truncated = false;
    for (final var ingredient : slot.getAllIngredientsList()) {
      if (ingredient == null) {
        if (EMPTY_INGREDIENT_REPORTED.compareAndSet(false, true))
          LOG.debug("JEI supplied an empty ingredient placeholder", new Throwable("First empty JEI ingredient"));
        continue;
      }
      final var value = ingredient.getIngredient();
      if (value == null) continue;
      final Kind next;
      final Variant variant;
      if (value instanceof ItemStack item && !item.isEmpty()) {
        next = Kind.ITEM;
        variant = new Variant(BuiltInRegistries.ITEM.getKey(item.getItem()).toString(), item.getCount(),
            !item.getComponentsPatch().isEmpty());
      } else if (value instanceof FluidStack fluid && !fluid.isEmpty()) {
        next = Kind.FLUID;
        variant = new Variant(BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString(), fluid.getAmount(),
            !fluid.getComponentsPatch().isEmpty());
      } else if (value instanceof ItemStack || value instanceof FluidStack) {
        continue;
      } else throw new IllegalArgumentException("Unsupported JEI ingredient");
      if (kind != null && next != kind) throw new IllegalArgumentException("Mixed JEI resource kinds");
      kind = next;
      if (variants.size() < RecipeViewSlots.MAX_VARIANTS) variants.add(variant);
      else if (!variants.contains(variant)) truncated = true;
    }
    return variants.isEmpty() ? null : Slot.of(role, kind, List.copyOf(variants), truncated);
  }
}
