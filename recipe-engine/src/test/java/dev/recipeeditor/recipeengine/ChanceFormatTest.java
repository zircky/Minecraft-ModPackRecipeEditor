package dev.recipeeditor.recipeengine;

import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class ChanceFormatTest {
    @ParameterizedTest
    @CsvSource({"0.25,25%", "0.85,85%", "0.005,0.5%", "0.0001,0.01%",
            "0.000000001,<0.000001%", "0.999999999,<100%", "0,0%", "1,100%", "1.1,''", "-0.1,''"})
    void formatsWithoutRoundingRareOutputsToZero(final String fraction, final String expected) {
        assertEquals(expected, new ChanceFormat().percent(new BigDecimal(fraction)));
    }
}
