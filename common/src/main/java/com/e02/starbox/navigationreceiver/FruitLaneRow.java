package com.e02.starbox.navigationreceiver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Read a row of phoneScreen arrows on a flat background, in display order. */
final class FruitLaneRow {
    static final String DESTINATION_MARKER = "12";
    static final String COMPACT_DESTINATION = "destination";
    static final String COMPACT_COMBINED_PREFIX = "combined/";
    static final String CHECKERED_FLAG = "27";
    static final String[] MANEUVERS = "0 1 2 3 4 6 7 8 11 12 13 14 19 27 28 47 48 49 50 52 53".split(" ");
    static String describeManeuver(String tile) {
        if (tile == null) return "未识别路口图标";
        switch (tile) {
            case "": return "未见路口图标";
            case "0": return "向上箭头";
            case "1": return "左转（与默认图标相同）";
            case "2": return "右转";
            case "4": return "左掉头";
            case DESTINATION_MARKER: return "终点标记";
            case CHECKERED_FLAG: return "方格旗";
            default: return "路口图标 " + tile;
        }
    }
    static final String[] NAMES = ("m180 m180_m90 m180_m90h m180_p0h m180h m180h_m90 m180h_p0 "
            + "m90 m90_p0 m90_p0_p90h m90_p0h m90_p0h_p90 m90_p90h m90h m90h_p0 m90h_p0_p90 "
            + "m90h_p90 p0 p0_p180 p0_p45h p0_p90 p0_p90h p0h p0h_p45h p0h_p90 p0h_p90h "
            + "p180h p90 p90_p180 p90_p180h p90h p90h_p180").split(" ");
    static final List<String> DEFAULT = Arrays.asList("m90_p0h","p0h","p0h","p0h","p0h","p0h","p0h","p0h_p90h");
    static final class Tile {
        final int w, h;
        final int[] argb;
        Tile(int w, int h, int[] pixels) { this.w = w; this.h = h; argb = pixels; }
    }
    private final Tile[] tiles;
    private final String[] names;
    private final Shape[] library;
    private int previousBackground = -1;

    FruitLaneRow(Tile[] tiles) { this(NAMES, tiles); }

    FruitLaneRow(String[] names, Tile[] tiles) {
        this.names = names;
        this.tiles = tiles;
        this.library = new Shape[tiles.length];
    }

    private static int gray(int c) {
        return (77 * (c >> 16 & 255) + 150 * (c >> 8 & 255) + 29 * (c & 255)) >> 8;
    }

    private static final class Shape {
        final double aspect;
        final int height;
        final int[] samples = new int[20 * 28];
        int brightest;
        Shape(int[] luma, int stride, int left, int top, int right, int bottom) {
            int w = right - left, h = bottom - top;
            aspect = w / (double) h;
            height = h;
            for (int y = 0; y < 28; y++) {
                double fy = Math.max(top,Math.min(bottom-1,top+(y+0.5)*h/28-0.5));
                int y0 = (int)fy, y1 = Math.min(bottom-1,y0+1);
                for (int x = 0; x < 20; x++) {
                    double fx = Math.max(left,Math.min(right-1,left+(x+0.5)*w/20-0.5));
                    int x0 = (int)fx, x1 = Math.min(right-1,x0+1);
                    double a = fx-x0, b = fy-y0;
                    int value = (int)Math.round((1-b)*((1-a)*luma[y0*stride+x0]+a*luma[y0*stride+x1])
                            + b*((1-a)*luma[y1*stride+x0]+a*luma[y1*stride+x1]));
                    samples[y*20+x] = value;
                    brightest = Math.max(brightest, value);
                }
            }
            int[] raw = samples.clone();
            for (int y = 1; y < 27; y++) for (int x = 1; x < 19; x++) {
                int i = y*20+x;
                samples[i] = (4*raw[i] + 2*(raw[i-1]+raw[i+1]+raw[i-20]+raw[i+20])
                        + raw[i-21]+raw[i-19]+raw[i+19]+raw[i+21])/16;
            }
        }
    }

    private static final class CompactLane {
        final String direction;
        final int main, side;

        CompactLane(String direction, int main, int side) {
            this.direction = direction;
            this.main = main;
            this.side = side;
        }
    }

    private static Shape shape(int[] luma, int w, int h, int start, int end) {
        int l = end, r = start, t = h, b = 0;
        for (int y = 0; y < h; y++) for (int x = start; x < end; x++) {
            if (Math.abs(luma[y*w+x]) < 22) continue;
            l = Math.min(l,x); r = Math.max(r,x+1);
            t = Math.min(t,y); b = Math.max(b,y+1);
        }
        return r-l >= 4 && b-t >= 10 ? new Shape(luma,w,l,t,r,b) : null;
    }

    private void prepare(int bg) {
        if (bg == previousBackground) return;
        for (int i = 0; i < tiles.length; i++) {
            Tile tile = tiles[i];
            if (tile == null) continue;
            int[] luma = new int[tile.argb.length];
            for (int n = 0; n < luma.length; n++)
                luma[n] = ((gray(tile.argb[n])-bg) * (tile.argb[n]>>>24))/255;
            library[i] = shape(luma,tile.w,tile.h,0,tile.w);
        }
        previousBackground = bg;
    }

    private String match(Shape observed, boolean lane) {
        if (observed == null) return null;
        double best = Double.POSITIVE_INFINITY, second = best;
        int candidate = -1;
        long energy = 0;
        for (int v : observed.samples) energy += v*v;
        for (int i = 0; i < library.length; i++) {
            Shape ref = library[i];
            if (ref == null) continue;
            if (Math.abs(ref.brightest - observed.brightest) > 36) continue;
            double ratio = ref.aspect / observed.aspect;
            if (ratio < 0.75 || ratio > 1.33) continue;
            long error = 0;
            for (int j = 0; j < ref.samples.length; j++) {
                int d = observed.samples[j] - ref.samples[j];
                error += d*d;
            }
            double score = error/(double)Math.max(1,energy) + Math.pow(Math.log(ratio),2);
            if (score < best) { second = best; best = score; candidate = i; }
            else if (score < second) second = score;
        }
        if (best <= 0.16 && second - best >= 0.035) return names[candidate];
        // Resampling small arrows can raise the error of an otherwise distinct lane symbol.
        if (lane && observed.height <= 40 && best <= 0.18 && Double.isFinite(second)
                && second - best >= 0.22) return names[candidate];
        // A small left or right arrow can lose edge detail when the sender scales its card.
        if (!lane && observed.height <= 36 && best <= 0.20 && Double.isFinite(second)
                && second - best >= 0.30 && ("1".equals(names[candidate]) || "2".equals(names[candidate])))
            return names[candidate];
        return null;
    }

    // A maneuver can contain disconnected parts, such as a dashed arrow or checkered flag.
    String readManeuver(int[] argb, int w, int h) {
        if (w < 6 || h < 12 || argb.length != w*h) return null;
        int bg = gray(argb[0]);
        int[] luma = new int[argb.length];
        boolean visible = false;
        for (int i = 0; i < luma.length; i++) {
            luma[i] = gray(argb[i]) - bg;
            if (Math.abs(luma[i]) < 22) continue;
            if (i < w || i >= w*(h-1) || i%w == 0 || i%w == w-1) return null;
            visible = true;
        }
        if (!visible) return "";
        prepare(bg);
        return match(shape(luma,w,h,0,w), false);
    }

    // Null means unreadable; an empty list means the selected rectangle was uniform.
    List<String> read(int[] argb, int w, int h) {
        if (w < 6 || h < 12 || argb.length != w*h) return null;
        List<String> row = readFlat(argb, w, h);
        return row == null ? readCompactCard(argb, w, h, 0.38, 0.045, false, false) : row;
    }

    private List<String> readFlat(int[] argb, int w, int h) {
        int bg = gray(argb[0]);
        for (int at : new int[]{w-1,(h-1)*w,w*h-1})
            if (Math.abs(gray(argb[at])-bg) > 12) return null;
        prepare(bg);
        int[] luma = new int[argb.length];
        boolean[] occupied = new boolean[w+1];
        for (int i = 0; i < luma.length; i++) {
            luma[i] = gray(argb[i])-bg;
            if (Math.abs(luma[i]) >= 22) {
                if (i < w || i >= w*(h-1)) return null;
                occupied[i%w] = true;
            }
        }
        List<String> row = new ArrayList<>();
        for (int x = 0; x < w;) {
            if (!occupied[x]) { x++; continue; }
            int start = x;
            while (occupied[x]) x++;
            if (start == 0 || x == w || row.size() == 8) return null;
            String tile = match(shape(luma,w,h,start,x), true);
            if (tile == null) return null;
            row.add(tile);
        }
        return row;
    }

    /**
     * Compact cards use white and muted versions of the same arrow on a colored strip.
     * Fit the background between the two edges before comparing their shapes.
     */
    private static int[] removeCardBackground(int[] argb, int w, int h, int verticalSpread) {
        int[] luma = new int[argb.length];
        for (int x = 0; x < w; x++) {
            int top = gray(argb[x]);
            int bottom = gray(argb[(h - 1) * w + x]);
            // A clipped arrow creates an abrupt change in a background edge.
            if (Math.abs(top - bottom) > verticalSpread || (x > 0 &&
                    (Math.abs(top - gray(argb[x - 1])) > 16 ||
                     Math.abs(bottom - gray(argb[(h - 1) * w + x - 1])) > 16))) return null;
            for (int y = 1; y < h - 1; y++) {
                int pos = y * w + x;
                int background = top + (bottom - top) * y / (h - 1);
                luma[pos] = Math.max(0, gray(argb[pos]) - background);
                if (luma[pos] < 26) luma[pos] = 0;
            }
        }
        return luma;
    }

    String readCompactTurn(int[] argb, int w, int h, double maxLoss, double minGap) {
        if (w < 6 || h < 12 || argb.length != w*h) return null;
        int[] pixels = removeCardBackground(argb, w, h, 34);
        if (pixels == null) return null;
        for (int y = 0; y < h; y++) {
            if (pixels[y*w] != 0 || pixels[y*w + w-1] != 0) return null;
        }
        Shape arrow = shape(pixels, w, h, 0, w);
        if (arrow == null || arrow.brightest < 95) return null;
        prepare(0);
        return compactDirection(arrow, maxLoss, minGap, true, true, false);
    }

    List<String> readCompactCard(int[] argb, int w, int h, double maxLoss, double minGap,
                                 boolean allowUTurns, boolean allowCombined) {
        if (w < 6 || h < 12 || h > 42 || argb.length != w*h) return null;
        // A recommended Amap lane can cast a gradual blue glow below the row.
        int[] luma = removeCardBackground(argb, w, h, allowCombined ? 72 : 34);
        if (luma == null) return null;
        boolean[] occupied = new boolean[w];
        for (int i = 0; i < luma.length; i++) {
            if (luma[i] != 0) occupied[i%w] = true;
        }
        prepare(0);
        List<CompactLane> lanes = new ArrayList<>();
        int muted = 255, bright = 0;
        for (int x = 0; x < w;) {
            if (!occupied[x]) { x++; continue; }
            int start = x;
            while (x < w && occupied[x]) x++;
            if (start == 0 || x == w) return null;
            if (allowCombined && x - start <= 2 && divider(luma, w, h, start, x)) continue;
            if (lanes.size() == 8) return null;
            Shape observed = shape(luma, w, h, start, x);
            if (observed == null) return null;
            String direction = compactDirection(observed, maxLoss, minGap, allowUTurns, false, allowCombined);
            if (direction == null) return null;
            boolean left = "m90_p0".equals(direction);
            boolean right = "p0_p90".equals(direction);
            int main = observed.brightest, side = main;
            if (left || right) {
                main = peak(observed, 0, 20, 0, 9);
                side = peak(observed, left ? 0 : 15, left ? 5 : 20, 8, 24);
            }
            lanes.add(new CompactLane(direction, main, side));
            muted = Math.min(muted, Math.min(main, side));
            bright = Math.max(bright, Math.max(main, side));
        }
        // Require two distinct levels so a lone bright or ambiguous group cannot mark recommendations.
        if (muted < 32 || bright < 95 || bright - muted < 40) return null;
        List<String> row = new ArrayList<>();
        for (CompactLane lane : lanes) {
            String direction = lane.direction;
            int main = lane.main, side = lane.side;
            if (Math.min(main - muted, bright - main) > 18
                    || Math.min(side - muted, bright - side) > 18) return null;
            boolean mainSelected = bright - main < main - muted;
            boolean sideSelected = bright - side < side - muted;
            if ("m90_p0".equals(direction) || "p0_p90".equals(direction)) {
                if (mainSelected && sideSelected) return null;
                if ("m90_p0".equals(direction)) row.add(sideSelected ? "m90h_p0" : mainSelected ? "m90_p0h" : direction);
                else row.add(sideSelected ? "p0_p90h" : mainSelected ? "p0h_p90" : direction);
            } else row.add(mainSelected ? direction + "h" : direction);
        }
        return row;
    }

    private static boolean divider(int[] pixels, int width, int height, int left, int right) {
        int tall = 0;
        for (int y = 1; y < height - 1; y++) {
            int value = 0;
            for (int x = left; x < right; x++) value = Math.max(value, pixels[y * width + x]);
            if (value > 72) return false;
            if (value >= 26) tall++;
        }
        return tall >= height / 2;
    }

    private static int peak(Shape arrow, int left, int right, int top, int bottom) {
        int value = 0;
        for (int y = top; y < bottom; y++) for (int x = left; x < right; x++)
            value = Math.max(value, arrow.samples[y * 20 + x]);
        return value;
    }

    private String compactDirection(Shape arrow, double maxLoss, double minGap, boolean allowUTurns,
                                    boolean allowDestination, boolean allowCombined) {
        Map<String, Double> scores = new HashMap<>();
        for (int i = 0; i < names.length; i++) {
            Shape reference = library[i];
            if (reference == null) continue;
            double ratio = reference.aspect / arrow.aspect;
            double loss = Math.pow(Math.log(ratio), 2), error = 0, energy = 0;
            for (int j = 0; j < reference.samples.length; j++) {
                double observed = arrow.samples[j] / (double) arrow.brightest;
                double expected = reference.samples[j] / (double) reference.brightest;
                error += (observed - expected) * (observed - expected);
                energy += observed * observed;
            }
            String name = names[i].replace("h", "");
            double score = loss + error / energy;
            // A weak compound match must not reduce confidence in a familiar single arrow.
            if (name.startsWith(COMPACT_COMBINED_PREFIX)) {
                if (!allowCombined || score > 0.42) continue;
                name = name.substring(COMPACT_COMBINED_PREFIX.length());
            }
            scores.merge(name, score, Math::min);
        }
        Double destinationLoss = scores.remove(COMPACT_DESTINATION);
        double best = Double.POSITIVE_INFINITY, second = best;
        String direction = null;
        for (Map.Entry<String, Double> score : scores.entrySet()) {
            double loss = score.getValue();
            String name = score.getKey();
            if (loss < best) { second = best; best = loss; direction = name; }
            else if (loss < second) second = loss;
        }
        // The flag shares a vertical stem with ordinary arrows. Accept it only on a close match.
        if (destinationLoss != null && destinationLoss <= 0.12 && destinationLoss < best)
            return allowDestination ? COMPACT_DESTINATION : null;
        return best <= maxLoss && second - best >= minGap
                && ("m90".equals(direction) || "p0".equals(direction) || "p90".equals(direction)
                    || (allowUTurns && ("m180".equals(direction) || "p180".equals(direction)))
                    || (allowCombined && ("m90_p0".equals(direction) || "p0_p90".equals(direction))))
                ? direction : null;
    }

    static boolean confirmedBlank(List<String> row, int[] pixels) {
        if (row == null || !row.isEmpty() || pixels == null || pixels.length == 0) return false;
        int background = pixels[0];
        for (int pixel : pixels) {
            for (int shift = 0; shift <= 16; shift += 8) {
                if (Math.abs(((pixel >>> shift) & 255) - ((background >>> shift) & 255)) > 8) return false;
            }
        }
        return true;
    }

    static String describe(List<String> row) {
        if (row == null) return "车道未识别";
        if (row.isEmpty()) return "框选区域未见车道图标";
        if (row.equals(DEFAULT)) return "与水果助手的默认八车道图样一致";
        List<String> lanes = new ArrayList<>();
        for (String tile : row) {
            List<String> arrows = new ArrayList<>();
            for (String branch : tile.split("_")) {
                boolean active = branch.endsWith("h");
                String angle = active ? branch.substring(0,branch.length()-1) : branch;
                String direction;
                switch (angle) {
                    case "m180": direction="左掉头"; break;
                    case "m90": direction="左转"; break;
                    case "p0": direction="直行"; break;
                    case "p45": direction="斜右"; break;
                    case "p90": direction="右转"; break;
                    case "p180": direction="右掉头"; break;
                    default: return "车道未识别";
                }
                arrows.add((active ? "推荐" : "") + direction);
            }
            lanes.add(String.join("/", arrows));
        }
        return row.size()+" 车道　"+String.join(" ｜ ",lanes);
    }
}
