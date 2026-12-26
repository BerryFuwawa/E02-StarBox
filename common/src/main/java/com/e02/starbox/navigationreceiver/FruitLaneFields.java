package com.e02.starbox.navigationreceiver;

import java.util.Arrays;
import java.util.List;

/** Lane portion of a navigation submission, in the sender's left-to-right order. */
final class FruitLaneFields {
    final int[] actions;
    final int[] recommendations;

    private FruitLaneFields(int count) {
        actions = new int[count];
        recommendations = new int[count];
        Arrays.fill(recommendations, 255);
    }

    static FruitLaneFields from(List<String> row) {
        if (row == null || row.isEmpty() || row.size() > 8 || row.equals(FruitLaneRow.DEFAULT)) return null;
        FruitLaneFields result = new FruitLaneFields(row.size());
        for (int i = 0; i < row.size(); i++) {
            String tile = row.get(i);
            int action = action(tile.replace("h", ""));
            if (action < 0) return null;
            result.actions[i] = action;
            for (String branch : tile.split("_")) {
                if (!branch.endsWith("h")) continue;
                if (result.recommendations[i] != 255) return null;
                result.recommendations[i] = action(branch.substring(0, branch.length() - 1));
            }
        }
        return result;
    }

    private static int action(String shape) {
        switch (shape) {
            case "p0": return 0;
            case "m90": return 1;
            case "m90_p0": return 2;
            case "p90": return 3;
            case "p0_p90": return 4;
            case "m180": return 5;
            case "m90_p90": return 6;
            case "m90_p0_p90": return 7;
            case "p180": return 8;
            case "m180_p0": return 9;
            case "p0_p180": return 10;
            case "m180_m90": return 11;
            case "p90_p180": return 12;
            default: return -1;
        }
    }

    String json() {
        return "{\"laneCount\":" + actions.length + ",\"laneActions\":" + Arrays.toString(actions)
                + ",\"recommendedLaneActions\":" + Arrays.toString(recommendations) + "}";
    }

    boolean sameRow(FruitLaneFields other) {
        return other != null && Arrays.equals(actions, other.actions)
                && Arrays.equals(recommendations, other.recommendations);
    }
}
