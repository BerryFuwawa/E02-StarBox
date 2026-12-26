package com.e02.rootconsole;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Validated immutable raw OEM cache value. Original values are never replaced in the backup. */
final class NavigationLaneState {
    private NavigationLaneState() {}
    static List<Integer> copy(Object value) {
        if (!(value instanceof List)) throw new IllegalArgumentException("LANE_VECTOR_TYPE");
        List<?> raw = (List<?>) value;
        if (raw.size() > 9) throw new IllegalArgumentException("LANE_VECTOR_SIZE");
        List<Integer> result = new ArrayList<>();
        for (Object item : raw) {
            if (!(item instanceof Integer)) throw new IllegalArgumentException("LANE_VECTOR_ITEM");
            result.add((Integer) item);
        }
        if (!result.isEmpty()) {
            int count = result.get(0);
            if (count < 0 || count > 8 || result.size() != count + 1)
                throw new IllegalArgumentException("LANE_VECTOR_COUNT");
            for (int i = 1; i < result.size(); i++)
                if (result.get(i) < 0 || result.get(i) > 255) throw new IllegalArgumentException("LANE_VECTOR_ICON");
        }
        return Collections.unmodifiableList(result);
    }
    static List<Integer> fromOem(Object value) {
        if (!(value instanceof Integer[])) throw new IllegalArgumentException("LANE_PROPERTY_TYPE");
        return copy(Arrays.asList(((Integer[]) value).clone()));
    }
    static Integer[] toOem(Object value) { return copy(value).toArray(new Integer[0]); }
    static List<Integer> clear() { return Collections.singletonList(0); }
    static boolean isEmptyCache(Object value) { return copy(value).isEmpty(); }
}
