package dev.recipeeditor.recipeengine;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Formats probabilities after a recipe adapter has established their scale.
 */
public final class ChanceFormat {
  public String percent(final BigDecimal probability) {
    if (probability.signum() < 0 || probability.compareTo(BigDecimal.ONE) > 0) return "";
    if (probability.signum() > 0 && probability.compareTo(new BigDecimal("0.00000001")) < 0) return "<0.000001%";
    final var rounded = probability.movePointRight(2).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
    if (probability.compareTo(BigDecimal.ONE) < 0 && rounded.compareTo(BigDecimal.valueOf(100)) == 0) return "<100%";
    return rounded.toPlainString() + "%";
  }
}
