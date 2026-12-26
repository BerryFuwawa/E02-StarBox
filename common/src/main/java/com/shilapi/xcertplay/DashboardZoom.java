package com.shilapi.xcertplay;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import com.e02.starbox.navigationreceiver.DiPlayProjectionLanes;

/** Fit Amap's map and upper instruction panel independently when CarPlay resizes its UI.
 * All coordinates are in the unletterboxed 1280 x 720 sample, never in touch space. */
public final class DashboardZoom {
    private final int[] line = new int[256];
    private final int[] votes = new int[256];
    private final int[] shaded = new int[256];
    private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap fitted;
    private Canvas canvas;
    private int width;
    final DiPlayProjectionLanes.DashboardReader panels = new DiPlayProjectionLanes.DashboardReader();

    public int panelWidth() { return width; }

    // Adjacent renders may place the thin progress bar on neighbouring columns.
    public static boolean sameLanePanel(int a, int b) {
        return a==b || (a>0 && b>0 && Math.abs(a-b)==1);
    }

    public Bitmap restore(Bitmap frame) {
        width = 0;
        if (frame.getWidth() != 1280 || frame.getHeight() != 720) return frame;
        // Look for a single, continuous progress bar with light borders, not a solid strip
        // sampled from the route or a single coloured icon. No iOS settings are assumed.
        java.util.Arrays.fill(votes, 0);
        java.util.Arrays.fill(shaded, 0);
        for (int y=96; y<=608; y+=32) {
            frame.getPixels(line,0,256,748,y,256,1);
            for (int i=15; i<241; i++) {
                int r=red(line[i]);
                if (r>195 || !colour(line[i])) continue;
                float scale=(532-i)/422f;
                int margin=Math.round(10*scale);
                int inner=Math.round(5*scale);
                // On dark roads the white rim blends into the background. Require both
                // edges, with full contrast on at least one side, and the same inner stripe.
                int left=Math.max(red(line[i-margin]),red(line[i-margin-1]));
                if (left<r+26) left=Math.max(left,red(line[i-margin+1]));
                int right=Math.max(red(line[i+margin]),red(line[i+margin+1]));
                if (right<r+26) right=Math.max(right,red(line[i+margin-1]));
                if (Math.max(left,right)<Math.max(176,r+26)) continue;
                boolean dim=Math.min(left,right)<Math.max(170,r+11);
                if (dim) {
                    // A near-black map edge can blur into the thinner white rim.
                    // Require the rim itself and a sharp fall just outside that side.
                    int side=left<right ? -1 : 1;
                    if (red(line[i+side*(margin+3)])>r-70) continue;
                    int rim=Math.max(Math.min(left,right),red(line[i+side*(margin-2)]));
                    if (rim<Math.max(166,r+4)) {
                        // A white rim scaled against black may lose its brightness peak.
                        // It still desaturates the stripe just before the dark boundary.
                        int edge=line[i+side*(margin-1)];
                        if (red(edge)<Math.max(160,r-5) || red(line[i+side*(margin+1)])>r-90
                                || (edge&255)-red(edge)>(line[i]&255)-r-8) continue;
                    }
                }
                if (!colour(line[i-inner]) || !colour(line[i+inner])) continue;
                if (Math.max(red(line[i-inner]),red(line[i+inner]))>r+38) continue;
                if (dim) shaded[i]++; else votes[i]++;
            }
        }
        int bar=-1, best=0;
        for (int i=15; i<241; i++) {
            if (votes[i]<9) continue;
            if (bar>=0 && i-bar>7) return frame;
            int strength=votes[i]*2+votes[i-1]+votes[i+1];
            if (strength>best) { best=strength; bar=i; }
        }
        if (bar<0) {
            // Use shadowed edges only when a single ribbon spans most of the display
            // and at least five scan lines have both of the original white borders.
            for (int i=15; i<241; i++) {
                int support=votes[i]+shaded[i];
                if (votes[i]<5 || support<12) continue;
                if (bar>=0 && i-bar>7) return frame;
                int strength=support+votes[i];
                if (strength>best) { best=strength; bar=i; }
            }
            if (bar<0) return frame;
        }
        bar+=748;
        int panel=1280-bar;
        if (panel<304 || panel>502 || Math.abs(panel-422)<12) return frame;
        float scale=panel/422f;
        int cx=Math.round(640-157*scale);
        // Without a matching blue vehicle marker, never extrapolate a route from a new layout.
        frame.getPixels(line,0,17,cx-8,539,17,12);
        int blue=0;
        for (int i=0;i<204;i++) if ((line[i]&255)>185 && red(line[i])<65) blue++;
        if (blue<12) return frame;
        width=panel;
        if (fitted==null) {
            fitted=Bitmap.createBitmap(1280,720,Bitmap.Config.ARGB_8888);
            canvas=new Canvas(fitted);
        }
        canvas.drawColor(0xff333333);
        // Reconstruct only the visible pixels. The route is centred around the car.
        int left=Math.round(cx - 483*scale);
        int top=Math.round(545 - 545*scale);
        int right=Math.min(bar-Math.round(14*scale), Math.round(cx+361*scale));
        int bottom=Math.min(720,Math.round(545+175*scale));
        Rect src=new Rect(Math.max(0,left),Math.max(0,top),right,bottom);
        Rect dst=new Rect(Math.round((src.left-left)/scale),Math.round((src.top-top)/scale),
            Math.round((right-left)/scale),Math.round((bottom-top)/scale));
        canvas.drawBitmap(frame,src,dst,filter);
        // The progress ribbon stays full height. The side card scales about its own centre.
        canvas.drawBitmap(frame,new Rect(bar-Math.round(14*scale),0,1280,720),
            new Rect(844,0,1280,720),filter);
        drawCard(frame,scale);
        return fitted;
    }

    // Bilinear sampling can move a thin arrow by a pixel. Two distinct crops
    // must agree. Conflicting directions are never resolved by a majority.
    public DiPlayProjectionLanes lanes(Bitmap frame) {
        if (width==0) return null;
        DiPlayProjectionLanes first=null;
        int last=-1;
        for (float offset : CARD_OFFSETS) {
            float scale=(width-offset)/422f;
            int crop=Math.round(396*scale)*512+Math.round(180*scale);
            if (crop==last) continue;
            last=crop;
            if (offset!=0) drawCard(frame,scale);
            // drawCard only changes x >= 884. Recheck the left side if the bounds moved.
            Rect bounds=DiPlayProjectionLanes.dashboardContent(fitted);
            DiPlayProjectionLanes row=offset==0 ? panels.find(fitted,bounds)
                    : panels.afterRightCrop(fitted,bounds);
            if (row==null) continue;
            if (first!=null) return first.sameDashboardRow(row) ? first : null;
            first=row;
        }
        return null;
    }

    // Two outward offsets cover rounding of both axes for a faint outer stem.
    private static final float[] CARD_OFFSETS={0,1.5f,3,4,-1.5f,-2};

    private void drawCard(Bitmap frame,float scale) {
        int half=Math.round(180*scale);
        int y=Math.max(0,180-half);
        canvas.drawBitmap(frame,new Rect(1280-Math.round(396*scale),y,1280,180+half),
            new Rect(884,Math.round((y-180)/scale)+180,1280,360),filter);
    }

    private static int red(int pixel) { return pixel>>16 & 255; }
    private static boolean colour(int pixel) {
        int r=red(pixel);
        return (pixel&255)>r+16 || (pixel>>8&255)>r+50;
    }
}
