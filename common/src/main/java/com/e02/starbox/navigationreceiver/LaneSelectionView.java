package com.e02.starbox.navigationreceiver;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.widget.ImageView;

public final class LaneSelectionView extends ImageView {
    public interface Listener { void selected(Rect rect); }
    private final Listener listener;
    private final Paint pen = new Paint();
    private Rect chosen;
    private boolean selecting;
    private int firstX = -1, firstY;

    public LaneSelectionView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setScaleType(ScaleType.FIT_CENTER);
        pen.setStyle(Paint.Style.STROKE);
        pen.setColor(0xffa4e7ef);
        pen.setStrokeWidth(2.5f);
    }

    public void selectRow() { selecting = true; firstX = -1; invalidate(); }
    public void markSelection(Rect rect) {
        chosen = rect == null ? null : new Rect(rect);
        invalidate();
    }
    void reset() { selecting = false; firstX = -1; chosen = null; invalidate(); }
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!selecting) return super.onTouchEvent(event);
        if (event.getAction() != MotionEvent.ACTION_UP) return true;
        Drawable image = getDrawable();
        Matrix inverse = new Matrix();
        if (image == null || !getImageMatrix().invert(inverse)) return true;
        float[] pt = {event.getX(),event.getY()};
        inverse.mapPoints(pt);
        int x = (int)Math.floor(pt[0]), y = (int)Math.floor(pt[1]);
        if (!image.getBounds().contains(x,y)) return true;
        if (firstX < 0) { firstX = x; firstY = y; }
        else {
            Rect r = new Rect(Math.min(x,firstX),Math.min(y,firstY),Math.max(x,firstX)+1,Math.max(y,firstY)+1);
            if (r.width() >= 12 && r.height() >= 12) {
                chosen = r; selecting = false; listener.selected(new Rect(r));
            }
            firstX = -1;
        }
        invalidate();
        return true;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (selecting && firstX >= 0) {
            float[] pt = {firstX,firstY};
            getImageMatrix().mapPoints(pt);
            canvas.drawCircle(pt[0],pt[1],5,pen);
        } else if (chosen != null) {
            RectF box = new RectF(chosen);
            getImageMatrix().mapRect(box);
            canvas.drawRect(box,pen);
        }
    }
}
