package com.e02.starbox.navigationreceiver;

import java.util.List;

/** Arrow shapes for DiPlay's compact navigation card. */
final class DiPlayArrowReader {
    private static final int TILE_SIZE = 32;
    private static final String LEFT_AND_STRAIGHT = FruitLaneRow.COMPACT_COMBINED_PREFIX + "m90_p0";
    private static final String STRAIGHT_AND_RIGHT = FruitLaneRow.COMPACT_COMBINED_PREFIX + "p0_p90";
    private final FruitLaneRow arrows;

    DiPlayArrowReader(FruitLaneRow.Tile officialLeft, FruitLaneRow.Tile officialRight, FruitLaneRow.Tile destination) {
        arrows = new FruitLaneRow(new String[]{"m90", "p0", "p90", "m180", "p180", "m180", "p180",
                        FruitLaneRow.COMPACT_DESTINATION, LEFT_AND_STRAIGHT, LEFT_AND_STRAIGHT, LEFT_AND_STRAIGHT,
                        STRAIGHT_AND_RIGHT, STRAIGHT_AND_RIGHT, STRAIGHT_AND_RIGHT},
                new FruitLaneRow.Tile[]{left(false), straight(), left(true), uTurn(false), uTurn(true),
                        officialLeft, officialRight, destination,
                        combined(false, 250, 250), combined(false, 250, 92), combined(false, 92, 250),
                        combined(true, 250, 250), combined(true, 250, 92), combined(true, 92, 250)});
    }

    String readTurn(int[] pixels, int width, int height) {
        String shape = arrows.readCompactTurn(pixels, width, height, 0.6, 0.22);
        if ("m90".equals(shape)) return "1";
        if ("p0".equals(shape)) return "0";
        if ("p90".equals(shape)) return "2";
        if ("m180".equals(shape) || "p180".equals(shape)) return "4";
        if (FruitLaneRow.COMPACT_DESTINATION.equals(shape)) return FruitLaneRow.DESTINATION_MARKER;
        return null;
    }

    List<String> readLanes(int[] pixels, int width, int height) {
        return arrows.readCompactCard(pixels, width, height, 0.6, 0.22, true, true);
    }

    private static FruitLaneRow.Tile straight() {
        int[] pixels = new int[TILE_SIZE * TILE_SIZE];
        for (int y = 3; y < 29; y++) {
            for (int x = 0; x < TILE_SIZE; x++) {
                boolean stem = x >= 13 && x <= 18 && y >= 12;
                boolean head = y < 16 && Math.abs(x - 15.5) <= (y - 2) * .72;
                if (stem || head) pixels[y * TILE_SIZE + x] = 0xfffafafa;
            }
        }
        return new FruitLaneRow.Tile(TILE_SIZE, TILE_SIZE, pixels);
    }

    private static FruitLaneRow.Tile left(boolean mirror) {
        int[] pixels = new int[TILE_SIZE * TILE_SIZE];
        for (int y = 2; y < 30; y++) {
            for (int x = 0; x < TILE_SIZE; x++) {
                boolean stem = x >= 21 && x <= 27 && y >= 10;
                boolean elbow = x >= 10 && x <= 27 && y >= 8 && y <= 14;
                boolean head = x >= 4 && x <= 15 && Math.abs(y - 11) <= (x - 4) * .82;
                int column = mirror ? TILE_SIZE - 1 - x : x;
                if (stem || elbow || head) pixels[y * TILE_SIZE + column] = 0xfffafafa;
            }
        }
        return new FruitLaneRow.Tile(TILE_SIZE, TILE_SIZE, pixels);
    }

    private static FruitLaneRow.Tile uTurn(boolean mirror) {
        int[] pixels = new int[TILE_SIZE * TILE_SIZE];
        for (int y = 2; y < 30; y++) {
            for (int x = 2; x < 30; x++) {
                double radius = Math.hypot(x - 16, y - 12);
                boolean curve = y <= 12 && radius >= 6.5 && radius <= 10.5;
                boolean legs = y >= 12 && ((x >= 6 && x <= 10 && y <= 24) || (x >= 22 && x <= 26));
                int fromTip = Math.abs(x - 8);
                boolean tip = y >= 17 && y <= 26 && fromTip <= 6 && Math.abs((24 - y) - fromTip) <= 2;
                int column = mirror ? TILE_SIZE - 1 - x : x;
                if (curve || legs || tip) pixels[y * TILE_SIZE + column] = 0xfffafafa;
            }
        }
        return new FruitLaneRow.Tile(TILE_SIZE, TILE_SIZE, pixels);
    }

    private static FruitLaneRow.Tile combined(boolean mirror, int sideLevel, int straightLevel) {
        int[] pixels = new int[TILE_SIZE * TILE_SIZE];
        for (int y = 2; y <= 29; y++) {
            for (int x = 2; x < TILE_SIZE; x++) {
                boolean straight = (y >= 10 && x >= 22 && x <= 26)
                        || (y <= 13 && Math.abs(x - 24) <= (y - 2) * 0.66);
                boolean side = (x >= 8 && x <= 24 && y >= 16 && y <= 20)
                        || (x <= 13 && Math.abs(y - 18) <= (x - 2) * 0.64);
                int level = straight ? straightLevel : side ? sideLevel : 0;
                if (level == 0) continue;
                int column = mirror ? TILE_SIZE - 1 - x : x;
                pixels[y * TILE_SIZE + column] = 0xff000000 | level * 0x010101;
            }
        }
        return new FruitLaneRow.Tile(TILE_SIZE, TILE_SIZE, pixels);
    }
}
