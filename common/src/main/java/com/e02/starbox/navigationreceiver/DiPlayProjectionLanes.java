package com.e02.starbox.navigationreceiver;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Opt-in reading of the dashboard card selected from Starbox's own video frame. */
public final class DiPlayProjectionLanes {
    // Relative bounds of the upper side panel, in thousandths of the projection.
    private static final int[][] DASHBOARD_PANELS = {
            {700, 12, 985, 493}, {643, 12, 980, 485}, {630, 10, 990, 490}, {620, 0, 990, 510}
    };
    private final String turn;
    private final List<String> row;
    private final FruitLaneFields fields;
    private final Rect card;
    private final int frameWidth, frameHeight;

    private DiPlayProjectionLanes(String turn, List<String> row, FruitLaneFields fields, Rect card, Bitmap frame) {
        this.turn = turn;
        this.row = row;
        this.fields = fields;
        this.card = new Rect(card);
        frameWidth = frame.getWidth();
        frameHeight = frame.getHeight();
    }

    public static DiPlayProjectionLanes read(Bitmap frame, Rect card) {
        return read(frame, card, null, 0);
    }

    private static DiPlayProjectionLanes read(Bitmap frame, Rect card, int[] scratch, int mapUnit) {
        if (card.width() < 56 || card.height() < 48 || card.left < 0 || card.top < 0
                || card.right > frame.getWidth() || card.bottom > frame.getHeight()) return null;
        int[] pixels = scratch != null ? scratch : new int[card.width() * card.height()];
        frame.getPixels(pixels, 0, card.width(), card.left, card.top, card.width(), card.height());
        // In day mode the card has black text and pale grey inactive lanes.
        boolean day = lightCard(pixels, card.width(), card.height());
        if (day) invert(pixels, card.width() * card.height());
        // A tighter selection can leave a whole turn icon above the first quarter of the card.
        DiPlayCardRegions regions = DiPlayCardRegions.find(pixels, card.width(), card.height(),
                card.height() / (mapUnit > 0 ? 14 : 8));
        int panelHeight = card.height();
        if (day && regions == null) {
            // During a call Amap shortens the instruction card but retains the icon scale.
            panelHeight = Math.round(card.height() * .65f);
            regions = DiPlayCardRegions.find(pixels, card.width(), panelHeight, panelHeight / 8);
            if (regions == null || regions.lanes == null || regions.turn.top > panelHeight / 3) return null;
        }
        if (regions == null || (!day && regions.lanes == null)) return null;

        DiPlayArrowReader reader = new DiPlayArrowReader(null, null, null);
        Rect turnArea = new Rect(regions.turn);
        turnArea.offset(card.left, card.top);
        int[] arrow = pixels(frame, turnArea);
        if (day || mapUnit > 0) {
            // Restore the silhouette after Android filters the compact arrow edges.
            // The arrow is dark on the day card and white on the full map.
            for (int i = 0; i < arrow.length; i++) {
                boolean dark = ((arrow[i] >> 8) & 255) < 128;
                arrow[i] = (dark == day) ? 0xffffffff : 0xff000000;
            }
        }
        int width = turnArea.width(), height = turnArea.height();
        String icon = reader.readTurn(arrow, width, height);
        int required;
        String direction;
        if ("1".equals(icon)) { required = 1; direction = "left"; }
        else if ("2".equals(icon)) { required = 3; direction = "right"; }
        else if ("0".equals(icon)) { required = 0; direction = "straight"; }
        else if (day && "4".equals(icon)) { required = 1; direction = "uturn"; }
        else if (!day || icon != null) return null;
        else if (roundabout(arrow, width, height)) { required = 0; direction = "roundabout"; }
        else if (slight(arrow, width, height, false)) { required = 3; direction = "slight_right"; }
        else if (slight(arrow, width, height, true)) { required = 1; direction = "slight_left"; }
        else if (keepLeft(arrow, width, height)) { required = 1; direction = "slight_left"; }
        else if (destination(arrow, width, height)) { required = 0; direction = "arrive"; }
        else return null;

        List<String> row = day ? daylightLanes(pixels, card.width(), card.height(), panelHeight, direction)
                               : nightLanes(frame, card, regions.lanes, reader);
        if (row == null && !day && mapUnit > 0) {
            // On a dark compact card a highlighted turn may be only the lower arm
            // of a through lane. Include the dim tip above the bright bounding box.
            int w = card.width();
            int bottom = regions.lanes.bottom - Math.max(2, card.height()/55);
            int top = bottom - mapUnit;
            if (top < card.height()/2) return null;
            int[] ink = new int[w*mapUnit];
            for (int x = 0; x < w; x++) {
                int base = pixels[(top-3)*w+x] >> 8 & 255;
                for (int y = 0; y < mapUnit; y++)
                    ink[y*w+x] = (pixels[(top+y)*w+x] >> 8 & 255) - base;
            }
            row = readStems(ink, w, mapUnit, 20, direction);
        }
        FruitLaneFields fields = FruitLaneFields.from(row);
        if (fields == null) return null;
        int recommended = -1;
        for (int action : fields.recommendations) {
            if (action == 255) continue;
            // The near intersection can be straight on while the upper card describes a later turn.
            if (action != required && !(day && action == 0)) return null;
            if (recommended != -1 && recommended != action) return null;
            recommended = action;
        }
        if (panelHeight != card.height()) {
            card = new Rect(card);
            card.bottom = card.top + panelHeight;
        }
        return recommended >= 0 ? new DiPlayProjectionLanes(direction, row, fields, card, frame) : null;
    }

    // Positions are relative to the padded turn box. A diagonal has a stem, a bend and an
    // off-centre arrowhead. Clear space on both sides distinguishes it from a regular turn.
    private static final int[][] DIAGONAL = {{18,78},{18,60},{32,41},{46,31},{56,15},{70,21},{66,33}};
    private static final int[][] DIAGONAL_GAPS = {{17,19},{42,68},{70,66},{37,18}};
    private static final int[][] FLAG = {{19,83},{41,25},{64,27},{31,46},{54,46},{77,46},{44,68},{67,70}};
    private static final int[][] FLAG_GAPS = {{30,25},{52,25},{42,46},{65,46},{54,70}};

    private static boolean matches(int[] arrow, int w, int h, boolean mirror, int[][] points, boolean ink) {
        for (int[] p : points) {
            int x = w * p[0] / 100, y = h * p[1] / 100;
            if ((arrow[y * w + (mirror ? w - 1 - x : x)] == -1) != ink) return false;
        }
        return true;
    }

    // The gap before the distance adds padding on the right of both arrow shapes.
    private static final int[][] DIAGONAL_LEFT = {{70,78},{70,60},{56,41},{42,31},{34,16},{24,21},{27,33}};
    private static final int[][] LEFT_GAPS = {{72,19},{45,68},{18,66},{55,18}};
    private static final int[][] FORK_LEFT = {{45,78},{45,60},{40,46},{34,25},{28,17},{52,29},{24,32}};
    private static final int[][] FORK_GAPS = {{14,14},{57,15},{22,52},{64,50},{25,78},{65,78}};

    private static boolean slight(int[] arrow, int w, int h, boolean left) {
        if (h < 30 || w < h * .81 || w > h * 1.06) return false;
        if (matches(arrow, w, h, left, DIAGONAL, true) && matches(arrow, w, h, left, DIAGONAL_GAPS, false))
            return true;
        return left && matches(arrow, w, h, false, DIAGONAL_LEFT, true)
                && matches(arrow, w, h, false, LEFT_GAPS, false);
    }

    private static boolean keepLeft(int[] arrow, int w, int h) {
        return h >= 30 && w >= h * .76 && w <= h * .9 &&
                matches(arrow, w, h, false, FORK_LEFT, true) && matches(arrow, w, h, false, FORK_GAPS, false);
    }

    // A chequered flag can precede a final straight lane strip. The flag alone gives no lanes.
    private static boolean destination(int[] arrow, int w, int h) {
        return h >= 25 && w >= h * 1.22 && w <= h * 1.56 &&
                matches(arrow, w, h, false, FLAG, true) && matches(arrow, w, h, false, FLAG_GAPS, false);
    }

    // Straight arrow above a hollow right arc with a short exit stem.
    private static boolean roundabout(int[] arrow, int width, int height) {
        if (height < 30 || width < height * .7 || width > height * .9) return false;
        for (int[] mark : new int[][]{{32,16},{32,33},{65,45},{67,60},{55,79},{32,89}}) {
            if (arrow[(height*mark[1]/100)*width + width*mark[0]/100] != -1) return false;
        }
        for (int y = height/2; y < height*2/3; y++)
            if (arrow[y*width + width/3] == -1) return false;
        return true;
    }

    private static List<String> nightLanes(Bitmap frame, Rect card, Rect area, DiPlayArrowReader reader) {
        Rect lanes = new Rect(area);
        lanes.offset(card.left, card.top);
        List<String> row;
        if (lanes.height() <= 36) {
            row = reader.readLanes(pixels(frame, lanes), lanes.width(), lanes.height());
        } else {
            Bitmap crop = Bitmap.createBitmap(frame, lanes.left, lanes.top, lanes.width(), lanes.height());
            Bitmap reduced = Bitmap.createScaledBitmap(crop, Math.max(1, Math.round(lanes.width() * 36f / lanes.height())), 36, true);
            try {
                row = reader.readLanes(pixels(reduced, new Rect(0, 0, reduced.getWidth(), 36)), reduced.getWidth(), 36);
            } finally {
                reduced.recycle();
                crop.recycle();
            }
        }
        return row;
    }

    private static boolean lightCard(int[] pixels, int w, int h) {
        // Sample the empty margins above the instruction and above the lane strip.
        for (int y : new int[]{h / 8, h * 3 / 4}) {
            for (int x = w / 8; x < w; x += w / 4) {
                int c = pixels[y * w + x];
                if (((c >> 16) & 255) < 150 || ((c >> 8) & 255) < 150 || (c & 255) < 150) return false;
            }
        }
        return true;
    }

    private static void invert(int[] pixels, int length) {
        for (int i = 0; i < length; i++) pixels[i] ^= 0x00ffffff;
    }

    // In the compact light card the stems are separate even when arrowheads almost touch.
    // Compare each stroke to the strip above it. The translucent background varies across the row.
    private static List<String> daylightLanes(int[] pixels, int w, int h, int panelHeight, String direction) {
        if (h < 150 || w < h * 9 / 10 || w > h * 11 / 10) return null;
        int unit = Math.round(h / 12f);
        int bottom = panelHeight - Math.round(unit * .22f);
        int[] ink = new int[w * unit];
        for (int x = 0; x < w; x++) {
            int base = (pixels[(bottom - unit - unit / 6) * w + x] >> 8) & 255;
            for (int y = 0; y < unit; y++) {
                ink[y*w+x] = ((pixels[(bottom-unit+y)*w+x] >> 8) & 255) - base;
            }
        }
        List<String> row = readStems(ink, w, unit, 20, direction);
        if ("uturn".equals(direction) && row == null) {
            // A later U-turn can coexist with a nearer through junction.
            row = readStems(ink, w, unit, 20, "straight");
            if (row == null || !row.contains("p0h")) return null;
            for (String tile : row)
                if (!tile.equals("p0h") && !tile.equals("p0") && !tile.equals("p90")) return null;
        }
        if ("uturn".equals(direction) || "roundabout".equals(direction)) return row;
        if (row != null) return row;
        // Compression can wash out an outer grey stem. Still require a centred strip
        // with a known combination of full arrows and highlighted branches.
        row = readStems(ink, w, unit, 16, direction);
        if (row == null && "right".equals(direction)) {
            // A fading outer right arrow can lose one of its two stem columns.
            // Lower contrast only for this centred row with two active through lanes.
            row = readStems(ink, w, unit, 13, direction);
            return Arrays.asList("m90_p0h", "p0h", "p90").equals(row) ? row : null;
        }
        if (row == null) return null;
        return row.equals(Arrays.asList("m90", "m90_p0h")) ||
                row.equals(Arrays.asList("m90_p0h", "p0h", "p90")) ? row : null;
    }

    private static List<String> readStems(int[] ink, int w, int unit, int threshold, String direction) {
        List<String> row = new ArrayList<>();
        int first = -1, previous = -1, rightEdge = -1, fringe = -1;
        int limit = w - unit;
        for (int x = unit; x < limit;) {
            if (!stem(ink, w, unit, x, threshold)) { x++; continue; }
            int start = x;
            while (x < limit && stem(ink, w, unit, x, threshold)) x++;
            int width = x - start, center = (x + start) / 2;
            // The returning arm of an inactive U-turn is too close to its stem to be
            // a separate lane. Require the grey arch, open middle and downward tip.
            if (row.isEmpty() && "slight_right".equals(direction) &&
                    greyUTurn(ink, w, unit, center)) {
                int next = center + unit * 2 / 5;
                if (!stem(ink, w, unit, next, threshold)) return null;
                while (next < limit && stem(ink, w, unit, next, threshold)) next++;
                x = next;
                previous = center + unit * 2 / 5;
                first = center - unit / 4;
                rightEdge = previous + unit / 10;
                row.add("m180");
                continue;
            }
            // Compression can leave a single column beside a solid stem, inside the lane spacing.
            if (width == 1 && previous >= 0 && center - previous <= unit / 3) continue;
            if (width == 1 && unit >= 20) {
                if (fringe >= 0) return null;
                fringe = center;
                continue;
            }
            if (fringe >= 0 && center - fringe > unit / 3) return null;
            fringe = -1;
            if (width < unit / 10 || width > unit / 3 || row.size() >= 8) return null;
            if (previous >= 0 && (center-previous < unit/2 || center-previous > unit*3/2)) return null;
            previous = center;
            int up = stroke(ink, w, unit, center, 0, 5);
            int left = stroke(ink, w, unit, center, -34, 25);
            int right = stroke(ink, w, unit, center, 34, 25);
            int forkLeft = stroke(ink, w, unit, center, -30, 52);
            int forkRight = stroke(ink, w, unit, center, 30, 52);
            // When resizing shifts the grey fork up a pixel, verify its arm next to the same stem.
            if (up > 125 && forkLeft >= 16 && forkLeft <= 20 && forkRight < 8) {
                int arm = stroke(ink, w, unit, center, -30, 48);
                if (arm > 20 && arm <= 95) forkLeft = arm;
            }
            // A solid right turn has a dark horizontal bar at the top, unlike a fork
            // halfway down a straight arrow. Its top edge can bleed into the tip sample.
            boolean rightTurn = up <= 95 && right > 145 && forkRight < 95
                    && stroke(ink, w, unit, center, 21, 25) > 145
                    && stroke(ink, w, unit, center, 0, 25) > 145;
            if ("roundabout".equals(direction)) {
                if (up < 145 || Math.max(forkLeft, forkRight) > 45) return null;
                row.add("p0h");
            } else if ("uturn".equals(direction)) {
                // The near junction can recommend left while the next manoeuvre is a U-turn.
                // Only the three-way symbol has two grey branches around this black left arrow.
                int branch = stroke(ink, w, unit, center, 30, 44);
                if (branch >= 14 && branch < 20) branch = stroke(ink, w, unit, center, 26, 44);
                if (Math.abs(center - w/2) > unit/6 || up < 20 || up > 95 || branch < 20 || branch > 95
                        || stroke(ink, w, unit, center, -30, 44) < 145) return null;
                row.add("m90h_p0_p90");
            } else if (up < 20 || rightTurn || (threshold < 20 && up <= 25 && right > 20 && left < threshold
                    && forkLeft < threshold && forkRight < threshold
                    && stroke(ink, w, unit, center, 21, 25) > 20)) {
                // A neighbouring arrow's head can reach the tip sample. Trace the arm
                // back to the stem before choosing between two apparent directions.
                if (Math.min(left, right) >= threshold) {
                    left = Math.min(left, stroke(ink, w, unit, center, -21, 25));
                    right = Math.min(right, stroke(ink, w, unit, center, 21, 25));
                }
                int peak = Math.max(left, right);
                if (peak <= threshold || peak < 1.4 * Math.min(left, right)) return null;
                row.add((left > right ? "m90" : "p90") + (peak > 125 ? "h" : ""));
            } else {
                String straight = up > 125 ? "p0h" : "p0";
                if (forkLeft > 20 && forkLeft > forkRight * 2) row.add((forkLeft > 125 ? "m90h_" : "m90_") + straight);
                else if (forkRight > 20 && forkRight > forkLeft * 2) row.add(straight + (forkRight > 125 ? "_p90h" : "_p90"));
                else row.add(straight);
            }
            String symbol = row.get(row.size()-1);
            if (first < 0) first = center - (symbol.startsWith("m90") ? unit/2 : unit/5);
            rightEdge = center + (symbol.contains("p90") ? unit/2 : unit/5);
        }
        if (fringe >= 0) return null;
        // A washed-out outer lane must not shift the remaining recommendations.
        if ("uturn".equals(direction)) return row.size() == 1 ? row : null;
        return row.size() >= 2 && Math.abs(first + rightEdge - w) <= unit / 2 ? row : null;
    }

    private static boolean greyUTurn(int[] ink, int w, int unit, int center) {
        if (stroke(ink, w, unit, center, 19, 49) >= 20) return false;
        for (int[] pt : U_TURN) {
            int v = stroke(ink, w, unit, center, pt[0], pt[1]);
            if (v < 20 || v > 95) return false;
        }
        return true;
    }

    private static final int[][] U_TURN = {{0,36},{19,5},{37,36},{37,80},{-14,68},{0,83}};

    private static boolean stem(int[] ink, int w, int unit, int x, int threshold) {
        int count = 0;
        for (int y = unit * 2 / 3; y < unit; y++) if (ink[y*w+x] > threshold) count++;
        return count >= unit / 5;
    }

    private static int stroke(int[] ink, int w, int unit, int center, int dx, int dy) {
        int cx = center + Math.round(unit*dx/100f), cy = Math.round(unit*dy/100f);
        int r = Math.max(1, unit / 16), peak = 0;
        for (int y = cy-r; y <= cy+r; y++)
            for (int x = cx-r; x <= cx+r; x++) peak = Math.max(peak, ink[y*w+x]);
        return peak;
    }

    /** Locate a navigation card in either side panel of a widescreen CarPlay dashboard. */
    public static Rect dashboardContent(Bitmap frame) {
        int horizontal = centeredBorder(frame, true);
        int vertical = centeredBorder(frame, false);
        return new Rect(horizontal, vertical, frame.getWidth() - horizontal, frame.getHeight() - vertical);
    }

    public static boolean canNormalize(Rect content) {
        // Only restore a complete 16:9 projection. A wider negotiated canvas has different card positions.
        return content.height() >= 540 && Math.abs(content.width() * 9 - content.height() * 16) <= 18;
    }

    public static DiPlayProjectionLanes findDashboard(Bitmap frame) {
        return findDashboard(frame, dashboardContent(frame));
    }

    public static DiPlayProjectionLanes findDashboard(Bitmap frame, Rect content) {
        return new DashboardReader().find(frame, content);
    }

    /** One reader per sampling worker. Results do not retain the card pixel buffer. */
    public static final class DashboardReader {
        private int[] pixels;
        private Rect leftBounds;
        private DiPlayProjectionLanes leftRow;

        // In map view the instruction can sit below the toolbar, clear of the
        // left dock. Locate its dark background before reading the original pixels.
        public DiPlayProjectionLanes fullMapPanel(Bitmap frame) {
            if (frame.getWidth() != 1280 || frame.getHeight() != 720) return null;
            if (pixels == null || pixels.length < 1120) pixels = new int[1120];
            int first = -1, last = -1;
            // Accumulate edge votes after the scan line in the existing scratch array.
            Arrays.fill(pixels, 560, 1120, 0);
            for (int y = 4; y <= 424; y += 6) {
                frame.getPixels(pixels, 0, 560, 48, y, 560, 1);
                int dark = 0;
                for (int i = 128; i < 288; i += 4)
                    if ((pixels[i] >> 8 & 255) < 156) dark++;
                if (dark < 28) {
                    if (last >= 0 && y - last > 18) {
                        if (last - first >= 120) break;
                        first = last = -1;
                        Arrays.fill(pixels, 560, 1120, 0);
                    }
                    continue;
                }
                if (first == -1) first = y;
                last = y;
                // Measure only continuous background rows, ignoring labels.
                int l = 160, r = 160;
                while (l > 0 && (pixels[l-1] >> 8 & 255) < 156) l--;
                while (r < 560 && (pixels[r] >> 8 & 255) < 156) r++;
                if (l < 18 || l > 108 || r >= 560 || r-l < 260 || r-l > 480) continue;
                pixels[560+l]++;
                pixels[560+r]++;
            }
            if (first < 10 || first > 160 || last-first < 120 || last-first > 310) return null;
            int l = 18, r = 278;
            for (int i = 19; i <= 108; i++) if (pixels[560+i] > pixels[560+l]) l = i;
            for (int i = 279; i < 560; i++) if (pixels[560+i] > pixels[560+r]) r = i;
            if (pixels[560+l] < 5 || pixels[560+r] < 5) return null;
            // Stay inside rounded corners. A tall dashboard panel has its own reader.
            int unit = Math.round((r-l)/12f);
            Rect card = new Rect(48+l+unit/2, first, 48+r-unit/2, last+1);
            if (card.width() < card.height()*6/5 || card.width() > card.height()*5/2) return null;
            int size = card.width()*card.height();
            if (pixels.length < size) pixels = new int[size];
            return read(frame, card, pixels, unit);
        }

        public DiPlayProjectionLanes find(Bitmap frame, Rect content) {
            leftBounds = null;
            return afterRightCrop(frame, content);
        }

        // Only the right card was redrawn since find() on this same frame.
        public DiPlayProjectionLanes afterRightCrop(Bitmap frame, Rect content) {
            if (content.width() < content.height() * 3 / 2) return null;
            if (!content.equals(leftBounds)) {
                leftRow = findPanel(frame, content, false);
                leftBounds = content;
            }
            DiPlayProjectionLanes right = findPanel(frame, content, true);
            if (right != null && leftRow != null) return null;
            return right != null ? right : leftRow;
        }

        private DiPlayProjectionLanes findPanel(Bitmap frame, Rect content, boolean rightSide) {
            int width = content.width();
            int height = content.height();
            DiPlayProjectionLanes found = null;
            for (int[] panel : DASHBOARD_PANELS) {
                int left = rightSide ? panel[0] : 1000 - panel[2];
                int right = rightSide ? panel[2] : 1000 - panel[0];
                Rect card = new Rect(content.left + width * left / 1000,
                        content.top + height * panel[1] / 1000, content.left + width * right / 1000,
                        content.top + height * panel[3] / 1000);
                int size = card.width() * card.height();
                if (pixels == null || pixels.length < size) pixels = new int[size];
                DiPlayProjectionLanes row = read(frame, card, pixels, 0);
                if (row == null) continue;
                if (found != null && (!found.turn.equals(row.turn) || !found.row.equals(row.row))) return null;
                if (found == null) found = row;
            }
            return found;
        }
    }

    private static int centeredBorder(Bitmap frame, boolean columns) {
        int size = columns ? frame.getWidth() : frame.getHeight();
        int[] line = new int[columns ? frame.getHeight() : frame.getWidth()];
        int limit = size / 5;
        int leading = 0, trailing = 0;
        while (leading < limit && blackEdge(frame, columns, leading, line)) leading++;
        if (leading < Math.max(2, size / 50) || leading == limit) return 0;
        while (trailing < limit && blackEdge(frame, columns, size - trailing - 1, line)) trailing++;
        // Ignore uneven margins and dark picture content. Keep coordinates in the original frame.
        return trailing < limit && Math.abs(leading - trailing) <= Math.max(2, size / 100)
                ? Math.min(leading, trailing) : 0;
    }

    private static boolean blackEdge(Bitmap frame, boolean column, int offset, int[] line) {
        if (column) frame.getPixels(line, 0, 1, offset, 0, 1, line.length);
        else frame.getPixels(line, 0, line.length, 0, offset, line.length, 1);
        for (int pixel : line) {
            if (((pixel >>> 16) & 255) > 12 || ((pixel >>> 8) & 255) > 12 || (pixel & 255) > 12) return false;
        }
        return true;
    }

    public String turn() { return turn; }
    public String description() { return FruitLaneRow.describe(row); }
    public int[] actions() { return fields.actions.clone(); }
    public int[] recommendations() { return fields.recommendations.clone(); }
    public Rect card() { return new Rect(card); }
    public boolean sameDashboardRow(DiPlayProjectionLanes other) {
        return frameWidth == other.frameWidth && frameHeight == other.frameHeight &&
                card.equals(other.card) && turn.equals(other.turn) && row.equals(other.row);
    }
    public boolean sameFrameSize(Bitmap frame) {
        return frame.getWidth() == frameWidth && frame.getHeight() == frameHeight;
    }

    private static int[] pixels(Bitmap frame, Rect area) {
        int[] result = new int[area.width() * area.height()];
        frame.getPixels(result, 0, area.width(), area.left, area.top, area.width(), area.height());
        return result;
    }
}
