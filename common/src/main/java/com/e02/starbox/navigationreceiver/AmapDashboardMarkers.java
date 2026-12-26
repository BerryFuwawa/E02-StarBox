package com.e02.starbox.navigationreceiver;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import java.util.ArrayList;
import java.util.List;

/** Amap route markers. Only the unambiguous main arrow can supply a countdown. */
public final class AmapDashboardMarkers {
    public static final class Reader {
        private final int[] pixels = new int[W * 720];

        // Read and consume on the projection worker before reusing the pixel buffer.
        public AmapDashboardMarkers read(Bitmap frame) {
            return read(frame, false);
        }

        public AmapDashboardMarkers read(Bitmap frame, boolean anchored) {
            return read(frame, anchored, false);
        }

        public AmapDashboardMarkers read(Bitmap frame, boolean anchored, boolean fitted) {
            if (frame.getWidth() != W || frame.getHeight() != 720) return null;
            // Test the narrow progress strip before copying the map on unrelated screens.
            int edge = anchored ? 845 : 847;
            frame.getPixels(pixels, edge, W, edge, 0, 871-edge, 628);
            if (!splitScreen(anchored)) return null;
            frame.getPixels(pixels, 0, W, 0, 0, 880, 650);
            return new AmapDashboardMarkers(pixels, anchored, fitted);
        }

        // Amap puts its blue arrow over a white oval. Look for both shoulders and
        // the widening tip before copying the route. Blank and unrelated screens
        // only need the sparse scan. Reuse this reader's buffer on the frame worker.
        public AmapDashboardMarkers readFullMap(Bitmap frame, boolean fitted) {
            if (frame.getWidth() != W || frame.getHeight() != 720) return null;
            int cx = 0, cy = 0, hits = 0;
            for (int y = 448; y <= 616; y += 5) {
                frame.getPixels(pixels, 0, 360, 550, y, 360, 1);
                for (int i = 42; i < 318; i++) {
                    if (!blue(pixels[i])) continue;
                    int start = i;
                    while (i < 359 && blue(pixels[i])) i++;
                    int width = i - start;
                    if (width < 18 || width > 56) continue;
                    int mid = (start + i) / 2;
                    if (mid > 317 || !white(pixels[mid-34]) || !white(pixels[mid+34])) continue;
                    int x = mid + 550;
                    if (hits > 0 && (Math.abs(cx/hits-x) > 20 || y-cy/hits > 20)) return null;
                    cx += x;
                    cy += y;
                    hits++;
                }
            }
            if (hits == 0) return null;
            cx /= hits;
            cy /= hits;
            frame.getPixels(pixels, 0, 81, cx-40, cy-16, 81, 46);
            int shoulder = 0, base = 0, tip = 0;
            for (int y = 0; y < 46; y++) {
                int p = 81*y + 40;
                if (y < 15 && blue(pixels[p]) && white(pixels[p-19]) && white(pixels[p+19])) tip++;
                if (y >= 12 && y <= 23 && blue(pixels[p-10]) && blue(pixels[p+10])
                        && white(pixels[p-34]) && white(pixels[p+34])) shoulder++;
                if (y >= 29 && white(pixels[p-12]) && white(pixels[p]) && white(pixels[p+12])) base++;
            }
            if (shoulder < (hits == 1 ? 5 : 3) || base < 3) return null;
            if (tip < 2) {
                // A rotated arrow exposes only one side of the upper oval.
                int left = 0, right = 0;
                for (int y = 6; y < 15; y++) {
                    int p = 81*y + 40;
                    if (blue(pixels[p+9]) && white(pixels[p-20]) && white(pixels[p+26])) left++;
                    if (blue(pixels[p-9]) && white(pixels[p+20]) && white(pixels[p-26])) right++;
                }
                if (Math.max(left,right) < 3) return null;
            }

            // Align the current route with the existing marker reader without
            // resizing the symbols. Clear exposed rows so no preceding frame leaks in.
            int dy = cy - 545;
            int pad = Math.max(0, -dy);
            int rows = Math.min(650, 720-dy);
            java.util.Arrays.fill(pixels, 0, pad*W, 0);
            frame.getPixels(pixels, pad*W, W, cx-483, dy+pad, 880, rows-pad);
            java.util.Arrays.fill(pixels, rows*W, 650*W, 0);
            return new AmapDashboardMarkers(pixels, false, fitted);
        }

        private static boolean blue(int c) {
            int b = c & 255;
            return b > 185 && (c >> 16 & 255) < 65 && b > (c >> 8 & 255) + 35;
        }

        private static boolean white(int c) {
            return (c >> 16 & 255) > 200 && (c >> 8 & 255) > 200 && (c & 255) > 200;
        }

        // Amap's split layout has a narrow route progress bar immediately left of the cards.
        // Never apply fixed coordinates to a different screen, including the full map.
        private boolean splitScreen(boolean anchored) {
            // Fractional scaling may move the narrow coloured stripe by a pixel.
            // In a restored frame the source stripe and blue car have already been verified.
            int count = anchored ? 7 : 11;
            return stripe(858,count) || stripe(857,count) || stripe(859,count)
                    || anchored && (stripe(856,count) || stripe(860,count) || stripe(855,count) || stripe(861,count));
        }

        private boolean stripe(int x, int count) {
            int matches = 0;
            for (int y = 64; y < 628; y += 32) {
                int p = y * W + x;
                int mid = pixels[p], r = mid >> 16 & 255, g = mid >> 8 & 255, b = mid & 255;
                int left = pixels[p-10] >> 16 & 255, right = pixels[p+9] >> 16 & 255;
                if (left > 175 && right > 175 && Math.min(left,right) > r + 26
                        && (b > r + 16 || g > r + 50)) matches++;
            }
            return matches >= count;
        }
    }

    public int status, seconds, lightDirection;
    private int greenCenter = -1, rollingSeconds;
    private boolean timerOnRight;
    public boolean routeCamera;
    public String cameraKind;
    final List<String> lights = new ArrayList<>();
    boolean camera;
    int cameraCenter = -1;
    final List<Integer> lightCenters = new ArrayList<>();
    String primary;

    private static final int W = 1280;
    private static final int[] LIGHT = perimeter(29);
    private static final int[] CAMERA = perimeter(19);
    private static final int BADGE = 1, LARGE_LABEL = 3, SPEED_PANEL = 4, SMALL_LABEL = 5;
    private static final int[] COMPACT = perimeter(15);
    final int[] pixels;

    AmapDashboardMarkers(int[] pixels) { this(pixels, false, false); }

    private final boolean restored;
    private AmapDashboardMarkers(int[] pixels, boolean restored, boolean fitted) {
        this.restored = restored;
        if (pixels.length != W * 720) throw new IllegalArgumentException("Expected 1280 x 720");
        this.pixels = pixels;
        List<int[]> centres = new ArrayList<>();
        List<int[]> signs = new ArrayList<>();
        // The map is left of the instruction and media cards. Check opposite edges before
        // measuring a circle, so red destination pins and the route itself do not count.
        // Both tests start at a circle's top edge. Classify that pixel once, then
        // offset by the matching radius while keeping the same allowed centres.
        for (int y = 56 - 29; y < 614 - 19; y++) {
            for (int x = 126; x < 829; x++) {
                int top = y * W + x;
                int colour = rim(top);
                if (colour == 0 && !darkRed(top)) continue;
                if (y < 614 - 29) {
                    int p = top + 29 * W;
                    if ((restored || fitted) && colour != 2 && redEdge(p+29*W) &&
                            (redEdge(p-29) || redEdge(p+29)) && flashing(p)) {
                        addCentre(centres, x, y+29, 1);
                    } else if (colour == 0) {
                        if (darkRed(p+29*W) && (darkRed(p-29) || darkRed(p+29)) && dimArrow(p)) {
                            addCentre(centres, x, y+29, 1);
                        }
                    } else if (rim(p+29*W) == colour && rim(p-29) == colour && rim(p+29) == colour) {
                        if (round(p, LIGHT, colour)) {
                            if (filled(p,colour)) addCentre(centres,x,y+29,colour);
                            else if (colour==1 && lit(p-19*W) && lit(p+19*W)) {
                                if (lit(p-40-22*W) && lit(p-40+22*W)) addCentre(signs,x,y+29,LARGE_LABEL);
                                else if (rim(p+46-27*W)==1 && rim(p+46+27*W)==1) addCentre(signs,x,y+29,SPEED_PANEL);
                            }
                        }
                    } else if (colour == 2 && greenDisk(p)) {
                        addCentre(centres, x, y+29, 2);
                    }
                }
                if (colour == 1 && y >= 56 - 19) {
                    int small = top + 15*W;
                    if (rim(small+15*W)==1 && rim(small-15)==1 && rim(small+15)==1
                            && round(small,COMPACT,1) && rim(small-8*W-8)==1 && rim(small+8*W+8)==1)
                        addCentre(signs,x,y+15,SMALL_LABEL);
                    int p = top + 19 * W;
                    if (rim(p+19*W)==1) {
                        if (round(p,CAMERA,1) && lit(p-12*W) && lit(p+12*W))
                            addCentre(signs, x, y+19, BADGE);
                    } else if (restored && rim(p+18*W)==1 && rim(p-19)==1 && rim(p+19)==1
                            && lit(p-12*W) && lit(p+12*W) && round(p,CAMERA,1,18) && cameraBody(p)) {
                        // A rescaled disk may end one row early. Require both sides and the camera silhouette.
                        addCentre(signs, x, y+19, BADGE);
                    }
                }
            }
        }
        for (int[] sign : signs) {
            int p = centre(sign);
            String kind;
            switch (sign[3]) {
                case SMALL_LABEL: kind = scaledLabel(p, .8f); break;
                case LARGE_LABEL: kind = scaledLabel(p, 1.6f); break;
                case SPEED_PANEL: kind = speedPanel(p); break;
                default:
                    if (horizontalSignal(p)) continue;
                    kind = cameraBody(pixels,p,W,fitted && !restored) ? "camera" : PhotoLabel.read(pixels, p, W);
                    if (restored && kind == null && (cameraBody(p-W) || cameraBody(p+W) ||
                            cameraBody(p-1) || cameraBody(p+1))) kind = "camera";
                    if (restored && kind == null) kind = recoverBadge(p);
            }
            if (kind == null) continue;
            boolean onRoute = besideRoute(p%W, p/W);
            if (camera && (routeCamera && !onRoute || routeCamera == onRoute && cameraCenter > p)) continue;
            camera = true;
            cameraCenter = p;
            cameraKind = kind;
            routeCamera = onRoute;
        }

        // Rank the disks before reading digits. A remote light must not replace
        // a lower unreadable one. In a near tie require a single direction capsule.
        int lowest = -1;
        for (int[] c : centres) lowest = Math.max(lowest, centre(c)/W);
        int selected = -1;
        for (int[] c : centres) {
            int p = centre(c);
            String name = c[3] == 1 ? "red" : "green";
            boolean right = capsule(p,1), left = capsule(p,-1);
            if (left && right) {
                // On dark asphalt the road can match the pill's top and bottom edges.
                // The line to the intersection runs along the side opposite the timer.
                boolean leftLine = connector(p, -1), rightLine = connector(p, 1);
                if (leftLine != rightLine) {
                    left = !leftLine;
                    right = !rightLine;
                }
            }
            if (left && right) {
                int a=timer(p,-1,c[3]==1), b=timer(p,1,c[3]==1);
                if (a>=10 && b<0) right=false;
                if (b>=10 && a<0) left=false;
            }
            boolean arrow = right != left;
            if (p/W >= lowest - 10 && arrow) selected = selected == -1 ? p : -2;
            lightCenters.add(p);
            int seconds = right && left ? -1 : arrow ? timer(p,right?1:-1,c[3]==1) : digits(p,-19,20,16);
            if (seconds >= 0 && seconds <= 199) {
                String label = (arrow ? "main/" : "small/") + name + "/" + seconds;
                lights.add(label);
                if (selected == p) {
                    primary = label;
                    if (seconds > 0 && c[3] == 2) {
                        greenCenter = p;
                        timerOnRight = right;
                    }
                    int direction = straightArrow(p) ? 8 : horizontalArrow(p, c[3] == 2);
                    // On a scrolling green arrow, scaling can shift the lower tip by one
                    // column relative to the circle. Keep both wings and the stem mandatory.
                    if (direction == 0 && restored && greenCenter == p &&
                            (straightArrow(p - 1, 0) || straightArrow(p + 1, 0))) direction = 8;
                    if (seconds > 0 && direction != 0) {
                        lightDirection = direction;
                        this.status = c[3] == 1 ? 2 : 5;
                        this.seconds = seconds;
                    } else if (greenCenter == p && rollingArrow(p)) {
                        rollingSeconds = seconds;
                    }
                }
            }
        }
        if (selected < 0) {
            primary = null;
            lightDirection = status = seconds = rollingSeconds = 0;
        }
    }

    private static void addCentre(List<int[]> centres, int x, int y, int colour) {
        for (int[] c : centres) {
            if (Math.abs(x-c[0]/c[2])<10 && Math.abs(y-c[1]/c[2])<10 && colour==c[3]) {
                c[0]+=x; c[1]+=y; c[2]++;
                return;
            }
        }
        centres.add(new int[]{x,y,1,colour});
    }

    private static int centre(int[] c) {
        return Math.round((float)c[1]/c[2])*W + Math.round((float)c[0]/c[2]);
    }

    // A scrolling up arrow briefly shows the old shaft above a gap and a new tip below.
    // A split glyph cannot establish a direction alone or authorize another split glyph.
    private boolean rollingArrow(int p) {
        int shaft = 0, tip = 0;
        for (int y = -21; y <= -9; y++)
            if (lit(p + y*W - 2) && lit(p + y*W + 2)) shaft++;
        if (shaft < 10) return false;
        for (int y = -1; y <= 9; y++) if (lit(p + y*W)) return false;
        for (int y = 18; y <= 22; y++)
            if (lit(p + y*W - 2) && lit(p + y*W + 2)) tip++;
        return tip >= 3;
    }

    // Only use digits from this frame. The previous frame shares the Reader's pixel buffer.
    public int continuedGreen(AmapDashboardMarkers previous) {
        if (rollingSeconds == 0 || previous == null || previous.status != 5 || previous.lightDirection != 8
                || previous.timerOnRight != timerOnRight || previous.seconds < rollingSeconds
                || previous.seconds - rollingSeconds > 2
                || Math.abs(previous.greenCenter % W - greenCenter % W) > 30
                || Math.abs(previous.greenCenter / W - greenCenter / W) > 30) return 0;
        return rollingSeconds;
    }

    // The lamp direction comes from the disk, independently of the next manoeuvre.
    // LightsInfo.DIR_TURN_LEFT = 1, DIR_TURN_RIGHT = 2, DIR_TURN_FRONT = 8.
    private int horizontalArrow(int p, boolean scrolling) {
        boolean left = arrowHead(p, 1, scrolling);
        boolean right = arrowHead(p, -1, scrolling);
        return left == right ? 0 : left ? 1 : 2;
    }

    private boolean arrowHead(int p, int step, boolean scrolling) {
        // The head and the stem move together on green. A clipped tail
        // on the opposite edge alone cannot establish a direction.
        for (int tip = -20; tip <= (scrolling ? 9 : -14); tip++) {
            if (!lit(p + tip*step) || lit(p + (tip-3)*step)) continue;
            int wings = 0;
            for (int y = 6; y <= 13; y++) {
                int x = p + (tip+y+2)*step;
                if (lit(x-y*W) && lit(x+y*W)) wings++;
            }
            if (wings < 6) continue;
            int end = Math.min(22, tip + 31), shaft = 0;
            for (int x = tip; x <= end; x++) if (lit(p + x*step)) shaft++;
            if (shaft >= end-tip && !lit(p + (tip+4)*step + 14*W)
                    && !lit(p + (tip+4)*step - 14*W)) return true;
        }
        return false;
    }

    private boolean straightArrow(int p) {
        return straightArrow(p, -26);
    }

    private boolean straightArrow(int p, int firstTop) {
        // Green arrows scroll vertically through the disk. Match both diagonals
        // and the visible stem at the same offset, including a clipped arrowhead.
        for (int top = firstTop; top <= 12; top++) {
            int wings = 0;
            for (int x = 5; x <= 14; x++) {
                int axis = p + (top+x)*W;
                if (lit(axis-x) && lit(axis+x)) wings++;
            }
            if (wings < 7) continue;
            int stem = 0;
            int end = Math.min(22, top + 29);
            for (int y = top+2; y <= end; y++) if (lit(p + y*W)) stem++;
            if (stem >= end - top - 4) return true;
        }
        return false;
    }

    // In the perspective view the green route runs up from the blue car. A camera
    // on another street in the overview must never become a route reminder.
    private boolean besideRoute(int x, int y) {
        // A crosswalk may mask one scan grid. Keep the road width and gap limits,
        // and require both shifted grids to trace a continuous route to the same badge.
        return besideRoute(x, y, 524) || (restored && besideRoute(x, y, 526) && besideRoute(x, y, 522));
    }

    private boolean besideRoute(int x, int y, int start) {
        if (y < 160 || y > (restored ? 502 : 500) || Math.abs(x - 483) > 135) return false;
        int car = pixels[545*W + 480];
        if ((car & 255) < 190 || (car >> 16 & 255) > 55) return false;
        int route = 483, missing = 0;
        int tolerance = y > 470 ? 90 : 82;
        for (int line = start; line >= y + 10; line -= 6) {
            int first = -1, last = -1;
            for (int i = route - 26; i <= route + 26; i++) {
                int c = pixels[line*W + i], g = c >> 8 & 255, b = c & 255;
                if ((c >> 16 & 255) < 65 && g > 190 && b > 90 && g > b + 24) {
                    if (first < 0) first = i;
                    last = i;
                }
            }
            // Lane arrows and crosswalks cover short parts of the route. Resume only
            // in the same narrow window and never finish on a missing sample.
            if (first < 0 || last - first < 3) {
                if (++missing > 2) return false;
                continue;
            }
            int previous = route;
            route = (first + last) / 2;
            if (Math.abs(route - 483) > 210) return false;
            // Follow a bend up to the edge of the badge if the line is still
            // approaching it. A parallel road outside the original radius stays out.
            int distance = Math.abs(route - x);
            if (line < y + 30 && distance < tolerance &&
                    (line >= y + 24 || missing == 0 && distance < Math.abs(previous - x))) return true;
            missing = 0;
        }
        return false;
    }

    private boolean darkRed(int p) {
        int c = pixels[p], r = (c >> 16) & 255;
        return r >= 62 && r < 153 && r - ((c >> 8) & 255) > 54 && r - (c & 255) > 40;
    }

    private boolean redEdge(int p) {
        return darkRed(p) || rim(p) == 1;
    }

    // Both system-bar fitting and smart zoom blend the red rim during the final flashes.
    // A mixed rim needs a straight arrow and a readable timer on exactly one side.
    private boolean flashing(int p) {
        int ring = 0;
        for (int offset : LIGHT) if (redEdge(p + offset)) ring++;
        if (ring < 15 || !straightArrow(p)) return false;
        boolean left = capsule(p, -1);
        if (left == capsule(p, 1)) return false;
        int secs = timer(p, left ? -1 : 1, true);
        return secs >= 1 && secs <= 9;
    }

    private boolean dimArrow(int p) {
        if (capsule(p, 1) == capsule(p, -1)) return false;
        int ring = 0;
        for (int offset : LIGHT) if (darkRed(p + offset)) ring++;
        if (ring < 12) return false;
        int ink = 0;
        for (int y = -12; y <= 12; y++) if (lit(p + y*W)) ink++;
        return ink >= 18;
    }

    private int rim(int p) {
        int rgb = pixels[p], r = (rgb>>16)&255, g=(rgb>>8)&255, b=rgb&255;
        if (r > 152 && r-g > 82 && r-b > 62) return 1;
        return g > 162 && g-r > 85 && g-b > 42 ? 2 : 0;
    }

    private static int[] perimeter(int radius) {
        int[] result = new int[20];
        for (int i=0; i<20; i++) {
            double angle = Math.PI*i/10;
            int x=(int)Math.round(radius*Math.cos(angle)), y=(int)Math.round(radius*Math.sin(angle));
            result[i] = y*W+x;
        }
        return result;
    }

    private boolean round(int p, int[] offsets, int colour) {
        return round(p, offsets, colour, 14);
    }

    private boolean round(int p, int[] offsets, int colour, int minimum) {
        int count = 0;
        for (int offset : offsets) if (rim(p+offset)==colour) count++;
        return count >= minimum;
    }

    // A scrolling green arrow can obscure one rim sample on a compressed split view.
    private boolean greenDisk(int p) {
        int sides = (rim(p+29*W) == 2 ? 1 : 0) + (rim(p-29) == 2 ? 1 : 0) + (rim(p+29) == 2 ? 1 : 0);
        if (sides != 2) return false;
        int count = 0;
        for (int offset : LIGHT) if (rim(p+offset) == 2) count++;
        if (count < 18 || !filled(p, 2)) return false;
        boolean right = capsule(p, 1);
        return right != capsule(p, -1) && straightArrow(p) && timer(p, right ? 1 : -1, false) > 0;
    }

    private boolean filled(int p, int colour) {
        int count = 0;
        for (int y=-16; y<=16; y+=4) for (int x=-16;x<=16;x+=4) {
            int c = pixels[p+y*W+x];
            int delta=((c>>16)&255)-((c>>8)&255);
            if (colour==1 ? delta>80 : delta < -65) count++;
        }
        return count>=48;
    }

    // Match only the words used for photo alerts inside a small white, red-rimmed
    // map disk. A plain numeric speed sign, the speedometer and lane arrows are not alerts.
    private static final class PhotoLabel {
        static final String[] LABELS = {"车道", "压线", "实线", "测速", "限速"};
        static final String[] KIND = {"lane", "line", "line", "speed", "speed"};
        static final int WIDTH = 30, HEIGHT = 16;
        static final int[][] GLYPHS = render();

        private static int[][] render() {
            int[][] masks = new int[LABELS.length * 2][WIDTH * HEIGHT];
            Bitmap tile = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(tile);
            Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
            pen.setColor(0xff000000);
            pen.setFakeBoldText(true);
            for (int i = 0; i < masks.length; i++) {
                int size = 15 - i / LABELS.length;
                pen.setTextSize(size);
                canvas.drawColor(0xffffffff);
                canvas.drawText(LABELS[i % LABELS.length], 15-size, 13, pen);
                tile.getPixels(masks[i], 0, WIDTH, 0, 0, WIDTH, HEIGHT);
                for (int j = 0; j < masks[i].length; j++)
                    masks[i][j] = 255 - (masks[i][j] & 255);
            }
            tile.recycle();
            return masks;
        }

        static String read(int[] pixels, int p, int stride) {
            int white = 0, ink = 0;
            for (int y = -11; y <= 11; y++) for (int x = -12; x <= 12; x++) {
                int c = pixels[p + y*stride + x];
                if ((c >> 8 & 255) > 195) white++;
                if ((c >> 16 & 255) < 125 && (c >> 8 & 255) < 125) ink++;
            }
            if (white < 285 || ink < 60 || ink > 250) return null;
            double best = 0.46;
            String kind = null;
            for (int i = 0; i < GLYPHS.length; i++) {
                for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) {
                    int at = p + (y - HEIGHT/2)*stride + x - WIDTH/2;
                    double left = similarity(pixels, at, stride, GLYPHS[i], 0);
                    if (left < 0.36) continue;
                    double right = similarity(pixels, at, stride, GLYPHS[i], WIDTH/2);
                    if (right >= 0.36 && (left + right)/2 > best) {
                        best = (left + right)/2;
                        kind = KIND[i % LABELS.length];
                    }
                }
            }
            return kind;
        }

        // Normalized correlation per character keeps one shared character from
        // deciding a whole word. Use the red channel to suppress the rim.
        private static double similarity(int[] pixels, int start, int stride, int[] mask, int offset) {
            int a=0, b=0, aa=0, bb=0, ab=0;
            for (int y=0; y<HEIGHT; y++) for (int x=offset; x<offset+WIDTH/2; x++) {
                int u=255-(pixels[start+y*stride+x] >> 16 & 255);
                int v=mask[y*WIDTH+x];
                a+=u; b+=v; aa+=u*u; bb+=v*v; ab+=u*v;
            }
            long n=HEIGHT*WIDTH/2;
            double scale=Math.sqrt((double)(n*aa-a*a)*(n*bb-b*b));
            return scale>0 ? (n*ab-a*b)/scale : 0;
        }
    }

    private String scaledLabel(int p, float scale) {
        // Keep the same two-character classifier for both map zoom levels.
        int[] tile = new int[36 * 24];
        for (int y = -12; y < 12; y++) for (int x = -18; x < 18; x++)
            tile[(y + 12) * 36 + x + 18] = pixels[p + Math.round(y * scale) * W + Math.round(x * scale)];
        return PhotoLabel.read(tile, 12 * 36 + 18, 36);
    }

    // Require both the speed disk and the attached red warning panel with white text.
    private String speedPanel(int p) {
        int top=0,bottom=0,black=0,white=0;
        for (int x=36; x<=112; x++) {
            if(rim(p+x-27*W)==1) top++;
            if(rim(p+x+27*W)==1) bottom++;
            for(int y=-22;y<=22;y+=2) if(lit(p+x+y*W)) white++;
        }
        if(top<60 || bottom<60 || white<140) return null;
        for(int x=-17;x<=17;x++) for(int y=-12;y<=12;y++) if(dark(p+y*W+x)) black++;
        return black>=120 && black<=550 ? "speed" : null;
    }

    private boolean horizontalSignal(int p) {
        int red=0,amber=0,green=0;
        for(int y=-4;y<=4;y++) for(int x=-12;x<=12;x++){
            int c=pixels[p+y*W+x],r=(c>>16)&255,g=(c>>8)&255,b=c&255;
            if(x<=-4 && r>160 && g<90 && b<120)red++;
            if(Math.abs(x)<=3 && r>170 && g>145 && b<120)amber++;
            if(x>=4 && g>160 && r<125 && b<140)green++;
        }
        return red>=8 && amber>=8 && green>=8;
    }

    // Resampling an already shrunken icon can blend thin strokes into the white disk.
    // Retry the original shape and two-glyph checks on the disk only.
    private String recoverBadge(int p) {
        int[] tile=new int[36*28];
        for(int y=-14;y<14;y++) for(int x=-18;x<18;x++) {
            int i=p+y*W+x;
            tile[(y+14)*36+x+18]=0xff000000 | (sharpen(i,16)<<16) | (sharpen(i,8)<<8);
        }
        int center=14*36+18;
        return cameraBody(tile,center,36,false)? "camera" : PhotoLabel.read(tile,center,36);
    }

    private int sharpen(int i,int shift) {
        int c=(pixels[i]>>shift)&255;
        int sides=((pixels[i-1]>>shift)&255)+((pixels[i+1]>>shift)&255)
            +((pixels[i-W]>>shift)&255)+((pixels[i+W]>>shift)&255);
        return Math.max(0,Math.min(255,c+(4*c-sides)/2));
    }

    private boolean cameraBody(int p) { return cameraBody(pixels, p, W, false); }

    private boolean cameraBody(int[] pixels,int p,int stride,boolean fitted) {
        // White disk, dark oblique camera housing and isolated mounting arm below it.
        int white=0, housing=0, arm=0, softArm=0, blank=0;
        for (int y=-13; y<=13; y++) for (int x=-13; x<=13; x++) {
            if (x*x+y*y>169) continue;
            int g=(pixels[p+y*stride+x]>>8)&255;
            if (g>190) white++;
            if (g<=155 && y>=3 && y<=9 && x>=-11 && x<=-3) softArm++;
            if (g>105) continue;
            if (y>=-8 && y<=0 && x>=-6 && x<=9) housing++;
            if (y>=3 && y<=9 && x>=-11 && x<=-3) arm++;
            if (y>=4 && x>=1) blank++;
        }
        if (white<290 || housing<66 || blank>=7) return false;
        // Double interpolation blurs the thin bracket. Require a well isolated, dense body.
        if (arm>=7) return true;
        if (white<315 || housing<90 || softArm<7 || blank!=0) return false;
        if (restored) return arm>=3;
        if (!fitted || arm<2) return false;
        // System bars can soften the bracket. Sharpen only its green channel, without a tile.
        int sharpArm=0;
        for (int y=3;y<=9;y++) for (int x=-11;x<=-3;x++) {
            if (x*x+y*y<=169 && sharpen(p+y*W+x,8)<=105) sharpArm++;
        }
        return sharpArm>=7;
    }

    private boolean capsule(int p, int side) {
        int count = 0;
        for (int x=36; x<=65; x++) {
            int i=p+side*x;
            if (dark(i-25*W) && dark(i+25*W)) count++;
        }
        return count>=24;
    }

    private boolean connector(int p, int side) {
        int columns = 0;
        for (int x = 36; x <= 65; x++) {
            for (int y = -6; y <= 6; y++) {
                if (lit(p + side*x + W*y)) {
                    columns++;
                    break;
                }
            }
        }
        return columns >= 24;
    }

    private int timer(int p, int side, boolean red) {
        int edge=p+side*89;
        boolean wide = dark(edge-25*W) && dark(edge+25*W);
        int end = wide ? 104 : 78;
        if (wide && red && side < 0 && digits(p,-102,-88,20) == 1) {
            int tens=digits(p,-87,-61,20), units=digits(p,-60,-35,20);
            if (tens>=0 && tens<=9 && units>=0 && units<=9)
                return 100+10*tens+units;
        }
        int value = digits(p, side==1 ? 36 : -end, side==1 ? end+1 : -35, 20);
        // Both phases of the red flash centre a lone digit between the two normal slots.
        if (wide && red && value >= 0 && value < 10) {
            int first = 105, last = 0;
            for (int x = 36; x <= 104; x++) {
                for (int y = -20; y <= 20; y++) if (lit(p + side*x + W*y)) {
                    first = Math.min(first, x);
                    last = x;
                    break;
                }
            }
            if (Math.abs(first + last - 144) <= 10) return value;
        }
        return (value>=10)==wide ? value : -1;
    }

    private boolean dark(int p) {
        int c=pixels[p];
        return ((c>>16)&255)<116 && ((c>>8)&255)<116 && (c&255)<146;
    }
    private boolean lit(int p) {
        int c=pixels[p];
        return ((c>>16)&255)>134 && ((c>>8)&255)>134 && (c&255)>134;
    }

    private int digits(int p, int start, int end, int half) {
        int result=-1;
        int first=0, last=0;
        boolean open=false;
        for (int x=start; x<=end+2; x++) {
            int count=0;
            if (x<end) for (int y=-half-1; y<=half+1; y++) if (lit(p+x+y*W)) count++;
            if (count>=2) {
                if (!open) first=x;
                open=true;
                last=x;
            } else if (open && x-last>=3) {
                int width=last-first+1;
                int digit=decode(p+first,width,half);
                if (digit<0 || result>=10) return -1;
                result=Math.max(result,0)*10+digit;
                open=false;
            }
        }
        return result;
    }

    private boolean segment(int p, int x, int y) {
        int count=0;
        for (int v=-2;v<=2;v++) for (int u=-2;u<=2;u++) if (lit(p+(v+y)*W+x+u)) count++;
        return count>=7;
    }

    private int decode(int p, int width, int h) {
        if (width<2 || width>h+5) return -1;
        if (width<=7) return segment(p,width/2,-h/2) && segment(p,width/2,h/2) ? 1 : -1;
        if (width < h-4) return -1;
        int bits=(segment(p,width/2,-h)?64:0) | (segment(p,1,-h/2)?32:0)
                | (segment(p,width-2,-h/2)?16:0) | (segment(p,width/2,0)?8:0)
                | (segment(p,1,h/2)?4:0) | (segment(p,width-2,h/2)?2:0)
                | (segment(p,width/2,h)?1:0);
        switch(bits) {
            case 119: return 0;
            case 93: return 2;
            case 91: return 3;
            case 58: return 4;
            case 107: return 5;
            case 111: return 6;
            case 82: return 7;
            case 127: return 8;
            case 123: return 9;
            default: return -1;
        }
    }
}
