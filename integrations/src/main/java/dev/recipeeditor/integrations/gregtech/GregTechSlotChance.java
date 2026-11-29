package dev.recipeeditor.integrations.gregtech;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/** Slot policy for the verified Forge 1.20.1 GTCEu 7.x content layouts. */
public record GregTechSlotChance(boolean input, int chance, int maximum, int boost) {
    public static final int DEFAULT_MAXIMUM = 10000;

    public enum Mode { ALWAYS, CHANCED, NON_CONSUMABLE }

    public GregTechSlotChance {
        if (maximum < 1 || maximum > DEFAULT_MAXIMUM || chance < 0 || chance > maximum || boost < 0 || !input && chance == 0)
            throw new IllegalArgumentException("Invalid recipe slot chance");
    }

    public static Optional<GregTechSlotChance> inspect(final String version, final boolean input, final JsonNode wrapper) {
        if (!"7.1.4".equals(version) && !"7.5.3".equals(version)) return Optional.empty();
        if (!wrapper.isMissingNode() && (!wrapper.isObject() || !wrapper.has("content"))) return Optional.empty();
        final int maximum = number(wrapper, "maxChance", DEFAULT_MAXIMUM);
        final int chance = number(wrapper, "chance", maximum);
        final int boost = number(wrapper, "tierChanceBoost", 0);
        if (maximum < 1 || maximum > DEFAULT_MAXIMUM || chance < 0 || chance > maximum || boost < 0) return Optional.empty();
        if (!input && chance == 0) return Optional.empty();
        return Optional.of(new GregTechSlotChance(input, chance, maximum, boost));
    }

    private static int number(final JsonNode node, final String key, final int fallback) {
        final var value = node.get(key);
        if (value == null) return fallback;
        return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : -1;
    }

    public Mode mode() {
        if (input && chance == 0) return Mode.NON_CONSUMABLE;
        return chance == maximum ? Mode.ALWAYS : Mode.CHANCED;
    }

    public String percent() {
        return BigDecimal.valueOf(chance).movePointRight(2)
                .divide(BigDecimal.valueOf(maximum), 12, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    public GregTechSlotChance change(final Mode mode, final String percent, final int boost) {
        if (mode == Mode.NON_CONSUMABLE && !input)
            throw new IllegalArgumentException("Only recipe inputs can be non-consumable");
        if (boost < 0) throw new IllegalArgumentException("Chance boost must be non-negative");
        if (mode != Mode.CHANCED) return new GregTechSlotChance(input, mode == Mode.ALWAYS ? maximum : 0, maximum, 0);
        final int units;
        try {
            final var value = new BigDecimal(percent.strip().replace(',', '.'));
            if (value.signum() <= 0 || value.compareTo(BigDecimal.valueOf(100)) >= 0)
                throw new IllegalArgumentException("A chanced slot requires a probability greater than 0% and less than 100%");
            if (mode() == Mode.CHANCED && value.compareTo(new BigDecimal(percent())) == 0) units = chance;
            else units = value.movePointLeft(2).multiply(BigDecimal.valueOf(maximum)).intValueExact();
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IllegalArgumentException("This percentage must correspond to an integral chance out of " + maximum, invalid);
        }
        return new GregTechSlotChance(input, units, maximum, boost);
    }

    void write(final ObjectNode wrapper) {
        wrapper.put("chance", chance);
        if (wrapper.has("maxChance") || maximum != DEFAULT_MAXIMUM) wrapper.put("maxChance", maximum);
        if (wrapper.has("tierChanceBoost") || boost != 0) wrapper.put("tierChanceBoost", boost);
    }
}
