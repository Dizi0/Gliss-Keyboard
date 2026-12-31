package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class UnitConverterTest {

    private static String fr(String s) {
        UnitConverter.Conversion c = UnitConverter.before(s, false);
        return c == null ? null : c.source + " > " + c.result;
    }

    private static String en(String s) {
        UnitConverter.Conversion c = UnitConverter.before(s, true);
        return c == null ? null : c.source + " > " + c.result;
    }

    @Test
    public void imperialUnitsAreConverted() {
        assertEquals("5 miles > 8,05 km", fr("à 5 miles"));
        assertEquals("5 miles > 8.05 km", en("about 5 miles"));
        assertEquals("70 °F > 21 °C", fr("il fait 70 °F"));
        assertEquals("-4°F > -20 °C", fr("-4°F"));
        assertEquals("6 pieds > 1,83 m", fr("6 pieds"));
        assertEquals("2,5 lbs > 1,13 kg", fr("2,5 lbs"));
        assertEquals("65 mph > 105 km/h", en("65 mph"));
        assertEquals("100 miles > 161 km", en("100 miles"));
    }

    @Test
    public void metricUnitsOnlyWhenWritingInEnglish() {
        assertNull(fr("10 km"));
        assertNull(fr("20 °C"));
        assertEquals("10 km > 6.21 mi", en("10 km"));
        assertEquals("20 °C > 68 °F", en("20 °C"));
        assertEquals("90 km/h > 55.9 mph", en("90 km/h"));
    }

    @Test
    public void everythingElseIsLeftAlone() {
        for (String s : new String[] {"", "5", "miles", "5 pommes", "v5 miles", "1/5 miles", "5 miles ", "5 pounds",
                "0 miles", "en 2024 mi", "1.2.3 miles", "2 once"}) {
            assertNull(s, fr(s));
        }
        assertNull(en("5 in"));
        assertNull(en("5 m"));
    }
}
