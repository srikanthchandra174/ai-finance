package com.example.aifinance.ai.guard;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Last line of defence against the LLM inventing or mis-copying numbers.
 *
 * <p>Every rupee amount in the model's reply must match (within 1%, to allow "₹2.76 crore" style
 * rounding) a number that came from a tool result or from the user's own message. Anything else is
 * returned as a warning and shown next to the reply. It does not block the answer: a legitimate
 * difference between two scenarios will also be flagged, and that is fine — it tells you the number
 * was derived by the model, not by the Java engine.
 */
public class NumberConsistencyChecker {

    private static final double RELATIVE_TOLERANCE = 0.01;

    // ₹ / Rs / INR followed by a number with optional Indian or western grouping and an optional unit.
    private static final Pattern AMOUNT = Pattern.compile(
            "(?:₹|\\bRs\\.?|\\bINR)\\s?(\\d[\\d,]*(?:\\.\\d+)?)\\s*(crores?|cr\\b|lakhs?|lacs?|L\\b|k\\b|K\\b)?",
            Pattern.CASE_INSENSITIVE);

    // Bare amounts with a unit in user text, e.g. "12 lakh" or "1.5 crore".
    private static final Pattern BARE_WITH_UNIT = Pattern.compile(
            "(\\d[\\d,]*(?:\\.\\d+)?)\\s*(crores?|cr\\b|lakhs?|lacs?|k\\b)", Pattern.CASE_INSENSITIVE);

    private static final Pattern BARE_NUMBER = Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?");

    // Grouped (1,50,000) or at least four digits, but not a year: how tables in documents write amounts.
    private static final Pattern LARGE_FIGURE = Pattern.compile(
            "\\b(?:\\d{1,3}(?:,\\d{2,3})+|(?!(?:19|20)\\d{2}\\b)\\d{4,})\\b");

    // A range whose unit is written once at the end: "₹2.20–3.72 crore", "₹2.20 to ₹3.72 crore".
    private static final Pattern RANGE_WITH_ONE_UNIT = Pattern.compile(
            "(₹|\\bRs\\.?|\\bINR)\\s?(\\d[\\d,]*(?:\\.\\d+)?)\\s*(?:–|—|-|\\bto\\b)\\s*(?:₹|\\bRs\\.?|\\bINR)?\\s?"
                    + "(\\d[\\d,]*(?:\\.\\d+)?)\\s*(crores?|cr\\b|lakhs?|lacs?|L\\b|k\\b|K\\b)",
            Pattern.CASE_INSENSITIVE);

    /** "₹2.20–3.72 crore" -> "₹2.20 crore – ₹3.72 crore", so both ends are read with the unit. */
    static String expandRanges(String text) {
        return RANGE_WITH_ONE_UNIT.matcher(text).replaceAll("$1$2 $4 – $1$3 $4");
    }

    /** Every number the checker treats as coming from these tool results. */
    public static Set<Double> numbersIn(Collection<?> toolResults) {
        Set<Double> known = new LinkedHashSet<>();
        for (Object result : toolResults) {
            collectNumbers(result, known, new IdentityHashMap<>());
        }
        return known;
    }

    public List<String> check(String reply, String userMessage, Collection<?> toolResults) {
        Set<Double> known = numbersIn(toolResults);
        if (userMessage != null) {
            String said = expandRanges(userMessage);
            known.addAll(amountsIn(said, BARE_WITH_UNIT));
            known.addAll(amountsIn(said, AMOUNT));
            Matcher m = BARE_NUMBER.matcher(said);
            while (m.find()) {
                known.add(Double.parseDouble(m.group().replace(",", "")));
            }
        }

        List<String> warnings = new ArrayList<>();
        Matcher m = AMOUNT.matcher(reply == null ? "" : expandRanges(reply));
        while (m.find()) {
            double value = toRupees(m.group(1), m.group(2));
            if (value < 1) {
                continue;
            }
            // Amounts in the reply carry no sign, so a negative result (a "plan B minus plan A" gap) is matched by
            // its size: "₹35.89 lakh less" quotes -35,88,662. Whether "less" or "more" is right is not checked.
            boolean matched = known.stream().anyMatch(k -> closeEnough(value, Math.abs(k)));
            if (!matched) {
                warnings.add(m.group().trim()
                        + " did not come from a calculation or from your message. Verify it before relying on it.");
            }
        }
        return warnings;
    }

    static List<Double> amountsIn(String text, Pattern pattern) {
        List<Double> out = new ArrayList<>();
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            out.add(toRupees(m.group(1), m.group(2)));
        }
        return out;
    }

    static double toRupees(String number, String unit) {
        double v = Double.parseDouble(number.replace(",", ""));
        if (unit == null) {
            return v;
        }
        String u = unit.toLowerCase();
        if (u.startsWith("cr")) {
            return v * 1_00_00_000;
        }
        if (u.startsWith("lakh") || u.startsWith("lac") || u.equals("l")) {
            return v * 1_00_000;
        }
        if (u.equals("k")) {
            return v * 1_000;
        }
        return v;
    }

    private static boolean closeEnough(double a, double b) {
        double diff = Math.abs(a - b);
        return diff <= 1.0 || diff <= RELATIVE_TOLERANCE * Math.max(Math.abs(a), Math.abs(b));
    }

    /** Numbers inside a @NumericEcho field: a String, or a Map/Collection of Strings. */
    private static void numbersInText(Object value, Set<Double> out) {
        switch (value) {
            case String s -> {
                Matcher m = BARE_NUMBER.matcher(s);
                while (m.find()) {
                    out.add(Double.parseDouble(m.group().replace(",", "")));
                }
            }
            case Map<?, ?> map -> map.values().forEach(x -> numbersInText(x, out));
            case Collection<?> c -> c.forEach(x -> numbersInText(x, out));
            case null, default -> {
            }
        }
    }

    /** Figures written as amounts in a quoted official document: see {@link QuotedSource}. */
    private static void amountsInQuote(Object value, Set<Double> out) {
        if (value instanceof String s) {
            String text = expandRanges(s);
            out.addAll(amountsIn(text, AMOUNT));
            out.addAll(amountsIn(text, BARE_WITH_UNIT));
            Matcher m = LARGE_FIGURE.matcher(text);
            while (m.find()) {
                out.add(Double.parseDouble(m.group().replace(",", "")));
            }
        }
    }

    private static void collectNumbers(Object o, Set<Double> out, Map<Object, Boolean> seen) {
        if (o == null || seen.put(o, Boolean.TRUE) != null) {
            return;
        }
        switch (o) {
            case BigDecimal b -> out.add(b.doubleValue());
            case Number n -> out.add(n.doubleValue());
            case Collection<?> c -> c.forEach(x -> collectNumbers(x, out, seen));
            case Map<?, ?> map -> map.values().forEach(x -> collectNumbers(x, out, seen));
            case Record r -> {
                for (RecordComponent rc : r.getClass().getRecordComponents()) {
                    try {
                        var accessor = rc.getAccessor();
                        accessor.trySetAccessible();
                        Object value = accessor.invoke(r);
                        if (rc.isAnnotationPresent(QuotedSource.class)) {
                            amountsInQuote(value, out);
                        } else if (rc.isAnnotationPresent(NumericEcho.class)) {
                            numbersInText(value, out);
                        } else {
                            collectNumbers(value, out, seen);
                        }
                    } catch (ReflectiveOperationException ignored) {
                        // skip components we cannot read
                    }
                }
            }
            default -> {
                // Our own entities (e.g. Asset, Liability inside the profile view): read their getters.
                // Strings, enums and dates are not numeric sources and are skipped.
                if (o.getClass().getName().startsWith("com.example.aifinance") && !o.getClass().isEnum()) {
                    for (Method m : o.getClass().getMethods()) {
                        if (m.getParameterCount() == 0 && m.getName().startsWith("get")
                                && m.getDeclaringClass() != Object.class) {
                            try {
                                collectNumbers(m.invoke(o), out, seen);
                            } catch (ReflectiveOperationException | RuntimeException ignored) {
                                // skip getters we cannot call
                            }
                        }
                    }
                }
            }
        }
    }
}
