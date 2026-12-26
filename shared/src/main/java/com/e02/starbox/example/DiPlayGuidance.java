package com.e02.starbox.example;

import android.os.Bundle;
import android.os.RemoteException;

/** For a DiPlay source integration. Call on the bridge's serial worker with a current snapshot. */
public final class DiPlayGuidance {
    private static final int STARBOX_ROAD_LIMIT = 16;
    private final NavigationClient client;

    /** This client belongs exclusively to the turn-guidance session. */
    public DiPlayGuidance(NavigationClient client) {
        this.client = client;
    }

    public Bundle update(boolean connected, Integer maneuverType, int drivingSide,
                         String road, int distanceMeters) throws RemoteException {
        return update(connected, maneuverType, drivingSide, road, distanceMeters, null);
    }

    public Bundle update(boolean connected, Integer maneuverType, int drivingSide, String road,
                         int distanceMeters, DiPlayLaneState lanes) throws RemoteException {
        return update(connected, maneuverType, drivingSide, road, distanceMeters, lanes, false);
    }

    Bundle update(boolean connected, Integer maneuverType, int drivingSide, String road,
                  int distanceMeters, DiPlayLaneState lanes, boolean keepTurnWithoutLaneRow) throws RemoteException {
        if (!connected && lanes != null) lanes.reset();
        boolean mayClearLanes = keepTurnWithoutLaneRow && lanes != null && !lanes.awaitingRoute();
        if (!mayClearLanes && connected && maneuverType != null && client.hasLaneSession()
                && lanes != null && lanes.hasUnsupportedCurrentRow()) {
            return endWithReason("UNSUPPORTED_LANES");
        }
        return updateRow(connected, maneuverType, drivingSide, road, distanceMeters,
                lanes == null ? null : lanes.current(), mayClearLanes);
    }

    Bundle updateRow(boolean connected, Integer maneuverType, int drivingSide, String road,
                     int distanceMeters, DiPlayLaneState.Row row) throws RemoteException {
        return updateRow(connected, maneuverType, drivingSide, road, distanceMeters, row, false);
    }

    Bundle updateRow(boolean connected, Integer maneuverType, int drivingSide, String road,
                             int distanceMeters, DiPlayLaneState.Row row, boolean keepTurnWithoutLaneRow)
            throws RemoteException {
        if (!connected || maneuverType == null) {
            return client.end();
        }
        String turn = turn(maneuverType, drivingSide);
        if (turn == null) return endWithReason("UNSUPPORTED_MANEUVER");
        String label = roadLabel(road, "CarPlay");
        Bundle receipt;
        if (client.hasLaneSession()) {
            if (row == null) {
                if (!keepTurnWithoutLaneRow) return endWithReason("NO_CURRENT_LANES");
                receipt = client.updateWithoutLanes(label, distanceMeters, turn);
                if ("LANE_CLEAR_UNAVAILABLE".equals(receipt.getString("code"))) {
                    return endWithReason("NO_CURRENT_LANES");
                }
            } else {
                receipt = row.submit(client, label, distanceMeters, turn);
            }
        } else {
            receipt = client.update(label, distanceMeters, turn);
        }
        String code = receipt.getString("code");
        if ("INVALID_DATA".equals(code) || "INVALID_ROAD".equals(code)
                || "TURN_REQUIRES_NEW_DISTANCE".equals(code) || "INVALID_LANES".equals(code)
                || "INVALID_DISTANCE".equals(code)) return endWithReason(code);
        // An early refusal has no output session, but the API reservation still belongs to us.
        if (receipt.getString("sessionId", "").isEmpty() && ("BUSY".equals(code)
                || "ROOT_OUTPUT_UNAVAILABLE".equals(code) || "RECOVERY_REQUIRED".equals(code))) {
            return endWithReason(code);
        }
        return receipt;
    }

    static String roadLabel(String road, String fallback) {
        String name = road == null ? "" : road.trim();
        // The Starbox field only accepts BMP letters and symbols. Use the source label
        // when the phone's text cannot be represented without changing the road name.
        for (int i = 0; i < name.length(); i++) {
            char character = name.charAt(i);
            if (Character.isSurrogate(character) || Character.isISOControl(character)
                    || Character.getType(character) == Character.FORMAT) return fallback;
        }
        if (name.isEmpty()) return fallback;
        if (name.length() <= STARBOX_ROAD_LIMIT) return name;
        return name.substring(0, STARBOX_ROAD_LIMIT - 1) + "…";
    }

    private Bundle endWithReason(String reason) throws RemoteException {
        Bundle receipt = new Bundle(client.end());
        receipt.putString("sourceReason", reason);
        return receipt;
    }

    static String turn(int type, int drivingSide) {
        switch (type) {
            // DiPlay maps 20 and 21 to the same regular turn icons as 1 and 2.
            case 1:
            case 20: return "left";
            case 2:
            case 21: return "right";
            case 3: return "straight";
            case 4:
            case 18:
            case 26: return drivingSide == 0 ? "uturn" : null;
            case 10:
            case 24:
            case 25:
            case 27: return "arrive";
            default: return null;
        }
    }
}
