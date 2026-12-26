package com.e02.starbox.navigationreceiver;

import android.graphics.Rect;
import java.util.ArrayList;
import java.util.List;

/** Locates the bright instruction, road and lane rows inside a user-framed dashboard card. */
final class DiPlayCardRegions {
    final Rect turn, distance, road, lanes;

    private DiPlayCardRegions(Rect turn, Rect distance, Rect road, Rect lanes) {
        this.turn = turn;
        this.distance = distance;
        this.road = road;
        this.lanes = lanes;
    }

    static DiPlayCardRegions find(int[] pixels, int width, int height) {
        return find(pixels, width, height, height / 4);
    }

    static DiPlayCardRegions find(int[] pixels, int width, int height, int instructionTop) {
        if (width < 56 || height < 48) return null;
        int margin = Math.max(2, height / 55);
        List<Rect> upper = rows(pixels, width, instructionTop, height * 3 / 4, margin);
        if (upper.isEmpty() || upper.size() > 2) return null;
        Rect instruction = upper.get(0);
        int split = firstGap(pixels, width, instruction, margin);
        if (split < 0) return null;

        Rect arrow = padded(new Rect(instruction.left, instruction.top, split, instruction.bottom),
                margin, width, height);
        Rect distance = padded(new Rect(split, instruction.top, instruction.right, instruction.bottom),
                margin, width, height);
        // Keep the two bounds disjoint in the gap between the icon and number.
        arrow.right = split;
        distance.left = split;
        Rect road = upper.size() == 2 ? padded(upper.get(1), margin, width, height) : null;
        List<Rect> lower = rows(pixels, width, height * 3 / 4, height - margin, margin);
        Rect lanes = null;
        if (lower.size() == 1) {
            // Use bright strokes to find the row vertically. Keep the full inner width
            // so dim outer lanes still reach the existing background-aware reader.
            Rect row = lower.get(0);
            lanes = new Rect(margin, row.top - margin, width - margin, row.bottom + margin);
        }
        return new DiPlayCardRegions(arrow, distance, road, lanes);
    }

    private static boolean bright(int pixel) {
        return ((pixel >>> 16) & 255) >= 170 && ((pixel >>> 8) & 255) >= 170 && (pixel & 255) >= 170;
    }

    private static List<Rect> rows(int[] pixels, int width, int top, int bottom, int margin) {
        List<Rect> rows = new ArrayList<>();
        Rect band = null;
        for (int y = top; y < bottom; y++) {
            int first = width, last = 0, count = 0;
            for (int x = margin; x < width - margin; x++) {
                if (!bright(pixels[y * width + x])) continue;
                first = Math.min(first, x);
                last = x + 1;
                count++;
            }
            if (count < margin) continue;
            if (band == null || y - band.bottom >= margin) {
                band = new Rect(first, y, last, y + 1);
                rows.add(band);
            } else {
                band.union(first, y, last, y + 1);
            }
        }
        rows.removeIf(row -> row.height() < margin * 2 || row.width() < margin * 4);
        return rows;
    }

    private static int firstGap(int[] pixels, int width, Rect row, int margin) {
        int gap = -1;
        for (int x = row.left; x < row.right; x++) {
            boolean ink = false;
            for (int y = row.top; y < row.bottom && !ink; y++) ink = bright(pixels[y * width + x]);
            if (!ink && gap < 0) gap = x;
            if (!ink) continue;
            if (gap - row.left >= 2 * margin && x - gap >= margin && row.right - x >= 3 * margin) {
                return (gap + x) / 2;
            }
            gap = -1;
        }
        return -1;
    }

    private static Rect padded(Rect area, int margin, int width, int height) {
        return new Rect(Math.max(0, area.left - margin), Math.max(0, area.top - margin),
                Math.min(width, area.right + margin), Math.min(height, area.bottom + margin));
    }
}
