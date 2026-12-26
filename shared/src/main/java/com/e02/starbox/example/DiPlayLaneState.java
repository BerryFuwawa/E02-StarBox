package com.e02.starbox.example;

import android.os.Bundle;
import android.os.RemoteException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Read already-received DiPlay navigation messages on the same worker as the turn snapshot. */
public final class DiPlayLaneState {
    enum RouteChange { UNCHANGED, REPLACED, UNAVAILABLE, LANES_WITHDRAWN }
    enum DisplayAddress { THIS_DISPLAY, OTHER_DISPLAY, UNTAGGED, MALFORMED }

    private final int component;
    // A null row records a received group that the available lane glyphs cannot represent.
    private final Map<Integer, Row> rows = new LinkedHashMap<>();
    private int selected = -1;
    private int selectedManeuver = -1;
    private int previousJunctionGroup = -1;
    private Row previousJunctionRow;
    private boolean showing;
    private boolean heldLaneSelection;
    private boolean awaitNewRoute;
    private String source;

    public DiPlayLaneState(int displayComponent) {
        component = displayComponent;
    }

    DisplayAddress displayAddress(byte[] payload) {
        Fields fields = new Fields(payload);
        try {
            boolean addressed = false;
            boolean otherDisplay = false;
            while (fields.next()) {
                if (fields.id != 0) continue;
                if (fields.number(2) == component) addressed = true;
                else otherDisplay = true;
            }
            if (addressed && otherDisplay) return DisplayAddress.MALFORMED;
            if (otherDisplay) return DisplayAddress.OTHER_DISPLAY;
            return addressed ? DisplayAddress.THIS_DISPLAY : DisplayAddress.UNTAGGED;
        } catch (IllegalArgumentException invalidFrame) {
            return DisplayAddress.MALFORMED;
        }
    }

    public void reset() {
        awaitNewRoute = true;
        source = null;
        selectedManeuver = -1;
        clearRows();
    }

    void clearRows() {
        rows.clear();
        selected = -1;
        previousJunctionGroup = -1;
        previousJunctionRow = null;
        showing = false;
        heldLaneSelection = false;
    }

    void invalidateSelectedRow() {
        // A new junction reused the maneuver number. Other descriptions still need explicit selection.
        rows.remove(selected);
        selected = -1;
        previousJunctionGroup = -1;
        previousJunctionRow = null;
        heldLaneSelection = false;
    }

    public RouteChange accept(int message, byte[] payload) {
        return accept(message, payload, -1);
    }

    RouteChange accept(int message, byte[] payload, int heldGroup) {
        if (message != 0x5201 && message != 0x5204) return RouteChange.UNCHANGED;
        int event = -1, owner = -1;
        try {
            Fields fields = new Fields(payload);
            int count = -1, show = -1, route = -1, maneuver = -1;
            boolean includesSelection = false, includesDistance = false;
            String nextSource = null;
            ByteBuffer[] lanes = new ByteBuffer[8];
            int laneCount = 0;
            while (fields.next()) {
                if (fields.id == 0) owner = fields.number(2);
                else if (message == 0x5201) {
                    switch (fields.id) {
                        case 1: route = fields.number(1); break;
                        case 0x0a: includesDistance = fields.value.remaining() == Integer.BYTES; break;
                        case 0x0d:
                            includesSelection = true;
                            if (fields.value.remaining() >= Short.BYTES) maneuver = fields.value.getShort(0) & 0xffff;
                            break;
                        case 16: event = fields.number(2); break;
                        case 17: count = fields.number(2); break;
                        case 18: show = fields.number(1); break;
                        case 19:
                            nextSource = StandardCharsets.UTF_8.decode(fields.value).toString();
                            int terminator = nextSource.indexOf('\0');
                            if (terminator >= 0) nextSource = nextSource.substring(0, terminator);
                            nextSource = nextSource.trim();
                            break;
                        default: break;
                    }
                } else if (fields.id == 1) event = fields.number(2);
                else if (fields.id == 2) {
                    if (laneCount < lanes.length) lanes[laneCount] = fields.value;
                    ++laneCount;
                }
            }
            boolean addressed = owner == component;
            if (owner != -1 && !addressed) return RouteChange.UNCHANGED;
            if (message == 0x5201) {
                // Route lifecycle deltas can omit the display. Lane selection still requires it.
                if (route == 0 || route == 2 || route == 5 || "".equals(nextSource)) {
                    reset();
                    return RouteChange.UNAVAILABLE;
                }
                // iOS can send the localized app name before the English one, with just one maneuver frame.
                boolean replaced = nextSource != null && source != null && !sameSource(source, nextSource);
                if (replaced) reset();
                if (nextSource != null) source = nextSource;
                if (maneuver >= 0) {
                    if (selectedManeuver >= 0 && maneuver != selectedManeuver) rememberPreviousJunction();
                    // A selection belongs to its junction. Keep described rows for an explicit reselection.
                    if (heldLaneSelection || (selectedManeuver >= 0 && maneuver != selectedManeuver)) {
                        selected = -1;
                    }
                    heldLaneSelection = false;
                    selectedManeuver = maneuver;
                } else if (includesSelection) {
                    // Keep a visible row with the held turn, but require a fresh selection for the next turn.
                    if (selectedManeuver >= 0) {
                        rememberPreviousJunction();
                        heldLaneSelection = true;
                    }
                    selectedManeuver = -1;
                }
                // The next route may resume with a maneuver and distance in separate updates.
                if (route >= 0 || (selectedManeuver >= 0 && includesDistance)) awaitNewRoute = false;
                // A selected new maneuver can receive the lane selection before its distance.
                if (addressed && (!awaitNewRoute || selectedManeuver >= 0)) {
                    if (count == 0) clearRows();
                    else {
                        if (event >= 0) {
                            selected = event;
                            heldLaneSelection = false;
                        }
                        if (show >= 0) showing = show == 1;
                        if (selectedManeuver >= 0 && selected >= 0 && selected == previousJunctionGroup) {
                            // The previous selection may have been empty before returning to this slot.
                            if (rows.get(selected) == previousJunctionRow) rows.remove(selected);
                            previousJunctionGroup = -1;
                            previousJunctionRow = null;
                        }
                        Row row = rows.get(selected);
                        if (row != null && row.previousManeuver >= 0 && selectedManeuver >= 0
                                && row.previousManeuver != selectedManeuver) {
                            rows.remove(selected);
                        }
                    }
                }
                if (replaced) return RouteChange.REPLACED;
                return addressed && (count == 0 || show == 0) ? RouteChange.LANES_WITHDRAWN : RouteChange.UNCHANGED;
            }
            // An empty lane update withdraws the strip without ending the active route.
            if (payload.length == 0 || (addressed && event < 0 && laneCount == 0)) {
                clearRows();
                return RouteChange.LANES_WITHDRAWN;
            }
            if (addressed && event >= 0 && laneCount == 0) {
                rows.remove(event);
                return event == (heldGroup >= 0 ? heldGroup : selected)
                        ? RouteChange.LANES_WITHDRAWN : RouteChange.UNCHANGED;
            }
            // After a route boundary, only retain the row explicitly selected for the new maneuver.
            // Its description can arrive before the new distance, which still gates publication.
            if (!addressed || (awaitNewRoute && (selectedManeuver < 0 || selected < 0 || event != selected)))
                return RouteChange.UNCHANGED;
            if (event < 0) {
                // This display's lane geometry cannot be associated with a group.
                clearRows();
                return RouteChange.UNCHANGED;
            }
            storeRow(event, laneCount <= lanes.length ? new Row(lanes, laneCount) : null);
        } catch (IllegalArgumentException invalid) {
            if (owner == -1 || owner == component) {
                if (message == 0x5204 && event >= 0) storeRow(event, null);
                else clearRows();
            }
        }
        return RouteChange.UNCHANGED;
    }

    private void rememberPreviousJunction() {
        if (selected < 0) return;
        previousJunctionGroup = selected;
        previousJunctionRow = rows.get(selected);
        if (previousJunctionRow != null) previousJunctionRow.previousManeuver = selectedManeuver;
    }

    private void storeRow(int event, Row row) {
        rows.remove(event);
        if (rows.size() == 8) {
            Iterator<Integer> oldest = rows.keySet().iterator();
            while (oldest.hasNext()) {
                if (oldest.next() != selected) { oldest.remove(); break; }
            }
        }
        rows.put(event, row);
    }

    boolean awaitingRoute() { return awaitNewRoute; }

    String sourceDiagnostic() {
        if (source == null) return null;
        String known = knownMap(source);
        return known == null ? "ROUTE_MAP_OTHER" : known;
    }

    private static boolean sameSource(String before, String after) {
        if (before.equals(after)) return true;
        String map = knownMap(before);
        return map != null && map.equals(knownMap(after));
    }

    private static String knownMap(String name) {
        switch (name.toLowerCase(java.util.Locale.ROOT).replace('\u00a0', ' ').replace('\u202f', ' ')) {
            case "apple maps": case "com.apple.maps": case "苹果地图": case "蘋果地圖":
            case "apple 地图": case "apple地图": case "apple 地圖": case "apple地圖":
            case "apple 지도": return "ROUTE_MAP_APPLE";
            case "amap": case "gaode": case "gaode maps": case "com.autonavi.amap":
            case "高德": case "高德地图": case "高德地圖": return "ROUTE_MAP_AMAP";
            default: return null;
        }
    }

    boolean currentRowSelected() { return !awaitNewRoute && showing && selected >= 0; }

    int currentGroup() { return currentRowSelected() ? selected : -1; }

    Row current() { return !awaitNewRoute && showing ? rows.get(selected) : null; }

    public boolean hasCurrentRow() { return current() != null; }

    boolean hasUnsupportedCurrentRow() {
        return !awaitNewRoute && showing && rows.containsKey(selected) && rows.get(selected) == null;
    }

    static final class Row {
        private static final int LEFT = 1, STRAIGHT = 2, RIGHT = 4;
        private static final int U_LEFT = 8, U_RIGHT = 16;
        private final int[] background;
        private final int[] recommended;
        private int previousManeuver = -1;

        Row(ByteBuffer[] lanes, int count) {
            this(count);
            for (int i = 0; i < count; i++) readLane(new Fields(lanes[i]));
        }

        Row(int count) {
            background = new int[count];
            recommended = new int[count];
            Arrays.fill(background, -1);
        }

        Row(int[] actions, int[] recommendations) {
            background = actions.clone();
            recommended = recommendations.clone();
        }

        private void readLane(Fields fields) {
            int position = -1, status = -1, branches = 0, primary = 0;
            while (fields.next()) {
                switch (fields.id) {
                    case 0: position = fields.number(2); break;
                    case 1: status = fields.number(1); break;
                    case 2: branches |= branch((short)fields.number(2)); break;
                    case 3: primary |= branch((short)fields.number(2)); break;
                    default: break;
                }
            }
            readLane(position, status, branches, primary);
        }

        void readLane(int position, int status, int branches, int primary) {
            // The highlighted direction may be the lane's only direction.
            branches |= primary;
            if (position < 0 || position >= background.length || background[position] != -1
                    || status < 0 || status > 2 || branches == 0)
                throw new IllegalArgumentException("Incomplete lane row");
            background[position] = action(branches);
            if (status != 2) recommended[position] = 255;
            else {
                if (Integer.bitCount(primary) > 1)
                    throw new IllegalArgumentException("Multiple preferred directions in one lane");
                if (primary == 0 && Integer.bitCount(branches) != 1)
                    throw new IllegalArgumentException("Preferred branch missing");
                recommended[position] = action(primary == 0 ? branches : primary);
            }
        }

        int[] backgrounds() { return background.clone(); }
        int[] recommendations() { return recommended.clone(); }

        Bundle submit(NavigationClient client, String road, int metres, String turn) throws RemoteException {
            return client.updateWithLanes(road, metres, turn, background, recommended);
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Row)) return false;
            Row row = (Row) other;
            return Arrays.equals(background, row.background) && Arrays.equals(recommended, row.recommended);
        }

        @Override public int hashCode() {
            return 31 * Arrays.hashCode(background) + Arrays.hashCode(recommended);
        }

        static int branch(int degrees) {
            switch (degrees) {
                case -180: return U_LEFT;
                case -90: return LEFT;
                case 0: return STRAIGHT;
                case 90: return RIGHT;
                case 180: return U_RIGHT;
                default: throw new IllegalArgumentException("Unmapped lane angle");
            }
        }

        private static int action(int branches) {
            switch (branches) {
                case STRAIGHT: return 0;
                case LEFT: return 1;
                case STRAIGHT | LEFT: return 2;
                case RIGHT: return 3;
                case STRAIGHT | RIGHT: return 4;
                case U_LEFT: return 5;
                case LEFT | RIGHT: return 6;
                case STRAIGHT | LEFT | RIGHT: return 7;
                case U_RIGHT: return 8;
                case STRAIGHT | U_LEFT: return 9;
                case STRAIGHT | U_RIGHT: return 10;
                case LEFT | U_LEFT: return 11;
                case RIGHT | U_RIGHT: return 12;
                case STRAIGHT | LEFT | U_LEFT: return 16;
                case RIGHT | U_LEFT: return 17;
                case LEFT | RIGHT | U_LEFT: return 18;
                case STRAIGHT | RIGHT | U_LEFT: return 19;
                case LEFT | U_RIGHT: return 20;
                default: throw new IllegalArgumentException("Unmapped lane shape");
            }
        }
    }

    private static final class Fields {
        private final ByteBuffer data;
        private int id;
        private ByteBuffer value;

        Fields(byte[] bytes) { this(ByteBuffer.wrap(bytes)); }
        Fields(ByteBuffer bytes) { data = bytes; }

        boolean next() {
            if (!data.hasRemaining()) return false;
            if (data.remaining() < 4) throw new IllegalArgumentException("Short field header");
            int length = (data.getShort() & 0xffff) - 4;
            id = data.getShort() & 0xffff;
            if (length < 0 || length > data.remaining()) throw new IllegalArgumentException("Short field");
            value = data.slice();
            value.limit(length);
            data.position(data.position() + length);
            return true;
        }

        int number(int width) {
            if (value.remaining() != width) throw new IllegalArgumentException("Invalid field size");
            return width == 1 ? value.get(0) & 0xff : value.getShort(0) & 0xffff;
        }
    }
}
