package com.craftora.order.service;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Matches Indian state names however they were typed: "Tamil Nadu", "tamilnadu", "TN", "T.N."
 * all become the same key. Used for the Cash on Delivery state check (store setting COD_STATES).
 */
public final class StateNames {

    /** Short names and old spellings → the key of the official name (lower case, letters only). */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("tn", "tamilnadu"),
            Map.entry("tamizhnadu", "tamilnadu"),
            Map.entry("tamilnad", "tamilnadu"),
            Map.entry("py", "puducherry"),
            Map.entry("pondicherry", "puducherry"),
            Map.entry("pondy", "puducherry"),
            Map.entry("puduchery", "puducherry"),
            Map.entry("puducheri", "puducherry"),
            Map.entry("ka", "karnataka"),
            Map.entry("kl", "kerala"),
            Map.entry("ap", "andhrapradesh"),
            Map.entry("ts", "telangana"),
            Map.entry("tg", "telangana"),
            Map.entry("mh", "maharashtra"),
            Map.entry("dl", "delhi"),
            Map.entry("newdelhi", "delhi"),
            Map.entry("nctofdelhi", "delhi"),
            Map.entry("orissa", "odisha")
    );

    private StateNames() {}

    /** Comparison key: lower case, letters only, aliases resolved. Null/blank → "". */
    public static String key(String name) {
        if (name == null) return "";
        String k = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return ALIASES.getOrDefault(k, k);
    }

    /** Keys for a comma / semicolon / new-line separated list such as "Tamil Nadu, Puducherry". */
    public static Set<String> keys(String list) {
        if (list == null) return Set.of();
        return Arrays.stream(list.split("[,;\\n]"))
                .map(StateNames::key)
                .filter(k -> !k.isEmpty())
                .collect(Collectors.toSet());
    }

    /** True when the state is in the list (by key). Empty or unknown state → false. */
    public static boolean inList(String state, String list) {
        String k = key(state);
        return !k.isEmpty() && keys(list).contains(k);
    }

    /** Readable list for messages: "Tamil Nadu and Puducherry". */
    public static String readable(String list) {
        String[] parts = Arrays.stream(list == null ? new String[0] : list.split("[,;\\n]"))
                .map(String::trim).filter(s -> !s.isEmpty()).filter(Objects::nonNull).toArray(String[]::new);
        if (parts.length == 0) return "selected states";
        if (parts.length == 1) return parts[0];
        return String.join(", ", Arrays.copyOf(parts, parts.length - 1)) + " and " + parts[parts.length - 1];
    }
}
