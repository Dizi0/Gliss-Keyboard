package io.github.dizi0.gliss.ime;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "5 miles" right before the cursor, in the units of the other side of the ocean. Imperial units are
 * always converted; metric ones only when writing in English, elsewhere "10 km" needs no help.
 * Words with an everyday meaning of their own (pound, livre, once, "in", "m") are left alone.
 */
final class UnitConverter {

    private UnitConverter() {}

    /** What stands before the cursor, and what may replace it. */
    static final class Conversion {
        final String source;
        final String result;

        Conversion(String source, String result) {
            this.source = source;
            this.result = result;
        }
    }

    private static final Pattern QUANTITY = Pattern.compile(
            "(?<![\\p{L}\\p{N}.,/])([-\u2212]?)(\\d{1,7}(?:[.,]\\d{1,3})?)([ \u00A0\u202F]?)"
                    + "(\u00B0 ?[fFcC]|[\\p{L}]+(?:/h)?)$");

    static Conversion before(CharSequence text, boolean english) {
        if (text == null || text.length() < 2) return null;
        String t = text.length() > 32 ? text.subSequence(text.length() - 32, text.length()).toString() : text.toString();
        Matcher m = QUANTITY.matcher(t);
        if (!m.find()) return null;
        String unit = m.group(4).toLowerCase(Locale.ROOT).replace(" ", "");
        boolean minus = !m.group(1).isEmpty();
        double v = Double.parseDouble(m.group(2).replace(',', '.'));
        if (minus) v = -v;

        double out;
        String to;
        switch (unit) {
            case "°f", "fahrenheit" -> {
                return new Conversion(m.group(), number((v - 32) / 1.8, 0, english) + " °C");
            }
            case "°c", "celsius" -> {
                return english ? new Conversion(m.group(), number(v * 1.8 + 32, 0, true) + " °F") : null;
            }
            case "mile", "miles" -> { out = v * 1.609344; to = "km"; }
            case "mph" -> { out = v * 1.609344; to = "km/h"; }
            case "ft", "foot", "feet", "pied", "pieds" -> { out = v * 0.3048; to = "m"; }
            case "yd", "yard", "yards" -> { out = v * 0.9144; to = "m"; }
            case "inch", "inches", "pouce", "pouces" -> { out = v * 2.54; to = "cm"; }
            case "lb", "lbs" -> { out = v * 0.45359237; to = "kg"; }
            case "oz", "ounce", "ounces" -> { out = v * 28.349523; to = "g"; }
            case "gallon", "gallons" -> { out = v * 3.785412; to = "l"; }
            default -> {
                if (!english) return null;
                switch (unit) {
                    case "mi" -> { out = v * 1.609344; to = "km"; }  // "my" in Spanish
                    case "km" -> { out = v / 1.609344; to = "mi"; }
                    case "km/h", "kmh", "kph" -> { out = v / 1.609344; to = "mph"; }
                    case "cm" -> { out = v / 2.54; to = "inches"; }
                    case "kg" -> { out = v / 0.45359237; to = "lb"; }
                    default -> { return null; }
                }
            }
        }
        if (minus || v == 0) return null;  // only temperatures go below zero
        return new Conversion(m.group(), number(out, out >= 100 ? 0 : out >= 10 ? 1 : 2, english) + " " + to);
    }

    private static String number(double v, int decimals, boolean english) {
        BigDecimal d = BigDecimal.valueOf(v).setScale(decimals, RoundingMode.HALF_UP);
        if (d.signum() == 0) return "0";
        String s = d.stripTrailingZeros().toPlainString();
        return english ? s : s.replace('.', ',');
    }
}
