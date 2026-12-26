package com.e02.rootconsole;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Fixed P145 lane encoding derived from captured OEM code; contains no vehicle I/O. */
public final class NavigationLaneCodec {
    public static final int PROPERTY_ID = 557937928;
    public static final int MAX_LANES = 8;
    public static final int NO_RECOMMENDATION = 255;

    private static final Map<String, Integer> ICONS = new HashMap<>();
    static {
        int[] backgrounds = {0,1,2,3,4,5,6,7,8,9,10,11,12,16,17,18,19,20,21,23,25};
        int[] plainIcons = {0,1,2,3,4,5,6,7,8,9,10,11,12,49,50,51,52,53,54,55,95};
        for (int i = 0; i < backgrounds.length; i++)
            ICONS.put(Integer.toString(backgrounds[i]), plainIcons[i]);
        int[][] highlighted = {{0,0,15},{1,1,16},{2,0,30},{2,1,31},{3,3,18},{4,0,32},
                {4,3,33},{5,5,20},{6,1,34},{6,3,35},{7,0,36},{7,1,37},{7,3,38},{8,8,23},
                {9,0,39},{9,5,40},{10,0,41},{10,8,42},{11,1,43},{11,5,44},{12,3,45},
                {12,8,46},{16,0,71},{16,1,72},{16,5,73},{17,3,74},{17,5,75},{18,1,76},
                {18,3,77},{18,5,78},{19,0,79},{19,3,80},{19,5,81},{20,1,82},{20,8,83},
                {21,21,61},{23,23,62}};
        // Pair separators avoid the OEM string key ambiguity (1,23 versus 12,3).
        for (int[] lane : highlighted) ICONS.put(lane[0] + ":" + lane[1], lane[2]);
    }

    private NavigationLaneCodec() {}

    /**
     * Each position represents one lane, in the supplied order. Background and recommended
     * directions use the captured OEM LaneAction values, not navigation turn IDs or bit masks.
     * 255 marks a lane with no recommendation. Unknown highlights are rejected, never degraded
     * silently to an unhighlighted lane. Left/right screen ordering still needs a physical test.
     */
    public static int[] encode(int[] backgroundActions, int[] recommendedActions) {
        if (backgroundActions == null || recommendedActions == null)
            throw new IllegalArgumentException("MISSING_LANES");
        if (backgroundActions.length < 1 || backgroundActions.length > MAX_LANES
                || recommendedActions.length != backgroundActions.length)
            throw new IllegalArgumentException("INVALID_LANE_COUNT");
        int[] result = new int[backgroundActions.length + 1];
        result[0] = backgroundActions.length;
        for (int i = 0; i < backgroundActions.length; i++) {
            int back = backgroundActions[i], front = recommendedActions[i];
            if (!ICONS.containsKey(Integer.toString(back)))
                throw new IllegalArgumentException("UNSUPPORTED_LANE_SHAPE");
            Integer icon;
            if (front == NO_RECOMMENDATION) icon = ICONS.get(Integer.toString(back));
            else {
                if (front < 0 || front > 25)
                    throw new IllegalArgumentException("UNSUPPORTED_RECOMMENDATION");
                icon = ICONS.get(back + ":" + front);
                if (icon == null) throw new IllegalArgumentException("UNSUPPORTED_RECOMMENDATION");
            }
            result[i + 1] = icon;
        }
        return result;
    }

    /** Empty vectors are ignored by the captured HAL. A zero-count vector clears eight slots. */
    public static int[] clearVector() { return new int[] {0}; }

    /** Models the captured sender's fixed eight-byte payload; does not send it. */
    public static byte[] modelMcuBytes(int[] vector) {
        if (vector == null || vector.length == 0)
            throw new IllegalArgumentException("MISSING_VECTOR");
        int n = vector[0];
        if (n < 0 || n > MAX_LANES || vector.length != n + 1)
            throw new IllegalArgumentException("INVALID_LANE_COUNT");
        byte[] result = new byte[MAX_LANES];
        Arrays.fill(result, (byte) 0xff);
        for (int i = 0; i < n; i++) {
            int icon = vector[i + 1];
            if (!ICONS.containsValue(icon)) throw new IllegalArgumentException("UNKNOWN_ICON");
            result[i] = (byte) icon;
        }
        return result;
    }
}
