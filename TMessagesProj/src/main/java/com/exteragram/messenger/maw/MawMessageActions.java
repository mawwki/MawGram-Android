package com.exteragram.messenger.maw;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Keep the order independent of localized menu labels and runtime drawable IDs. */
public final class MawMessageActions {
    private MawMessageActions() {}

    public static ArrayList<String> parse(String order, Set<String> known) {
        ArrayList<String> result = new ArrayList<>();
        for (String raw : order.split(",")) {
            String id = raw.trim();
            if (known.contains(id) && !result.contains(id)) {
                result.add(id);
            }
        }
        return result;
    }

    public static List<Integer> orderedOptions(String order, Map<String, Integer> available) {
        List<Integer> result = new ArrayList<>();
        for (String id : parse(order, available.keySet())) {
            Integer option = available.get(id);
            if (option != null && !result.contains(option)) {
                result.add(option);
            }
        }
        return result;
    }

    public static List<Integer> select(List<Integer> ordered, int availableWidth, int targetWidth) {
        int limit = availableWidth >= 5 * targetWidth ? 5 : 4;
        return ordered.subList(0, Math.min(limit, ordered.size()));
    }
}
