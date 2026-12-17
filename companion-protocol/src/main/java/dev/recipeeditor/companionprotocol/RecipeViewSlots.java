package dev.recipeeditor.companionprotocol;

import java.util.List;
import java.util.Objects;

/** Observations from a client recipe viewer. Missing backing IDs are reported separately. */
public record RecipeViewSlots(Source source, String categoryId, String recipeId, List<Slot> slots) {
  public static final String CAPABILITY = "recipe-view-slots-v1";
  public static final String STAGED_CAPABILITY = "recipe-view-slots-stage-v1";
  public static final String AVAILABILITY_CAPABILITY = "recipe-view-slots-readiness-v1";
  public static final String RETRY_CAPABILITY = "recipe-view-slots-retry-v1";
  public static final String OMISSION_PREFIX = "Omitted recipe viewer observation: ";
  public static final int MAX_VARIANTS = 256;
  public static final int MAX_SLOTS = 128;

  public enum Source { emi, jei, rei }
  public enum Role { INPUT, OUTPUT, CATALYST, RENDER_ONLY }
  public enum Kind { ITEM, FLUID }

  public record Variant(String id, long amount, boolean components) {
    public Variant {
      RuntimeData.location(id);
      if (amount < 1) throw new IllegalArgumentException("Invalid recipe view amount");
    }
  }

  /** Amount is zero when alternatives have different quantities. Fluids use millibuckets. */
  public record Slot(Role role, Kind kind, long amount, List<Variant> variants, Boolean variantsTruncated) {
    public Slot(final Role role, final Kind kind, final long amount, final List<Variant> variants) {
      this(role, kind, amount, variants, false);
    }
    public Slot {
      Objects.requireNonNull(role);
      Objects.requireNonNull(kind);
      variants = List.copyOf(variants);
      if (!Boolean.TRUE.equals(variantsTruncated)) variantsTruncated = null;
      if (variants.isEmpty() || variants.size() > MAX_VARIANTS || amount < 0
          || amount > 0 && variants.stream().anyMatch(v -> v.amount() != amount))
        throw new IllegalArgumentException("Invalid recipe view variants");
    }

    public boolean hasTruncatedVariants() {
      return Boolean.TRUE.equals(variantsTruncated);
    }

    public static Slot of(final Role role, final Kind kind, final List<Variant> variants) {
      return of(role, kind, variants, false);
    }

    public static Slot of(final Role role, final Kind kind, final List<Variant> variants, final boolean variantsTruncated) {
      final long amount = variants.get(0).amount();
      return new Slot(role, kind, !variantsTruncated && variants.stream().allMatch(v -> v.amount() == amount) ? amount : 0,
          variants, variantsTruncated);
    }
  }

  public RecipeViewSlots {
    Objects.requireNonNull(source);
    RuntimeData.location(categoryId);
    RuntimeData.location(recipeId);
    slots = List.copyOf(slots);
    if (slots.size() > MAX_SLOTS) throw new IllegalArgumentException("Recipe view slot limit");
  }
}
