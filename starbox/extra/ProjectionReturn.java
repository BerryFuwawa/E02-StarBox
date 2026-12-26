package com.e02.starbox.preview;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.Toast;
import com.e02.rootconsole.Design;
import com.e02.rootconsole.OperationLog;
import java.lang.ref.WeakReference;

/** The foreground services own playback. This main-thread UI only returns to their activities. */
enum ProjectionReturn {
    VIDEO(PlayerActivity.class, "返回投屏", 76),
    MIRROR(AirPlayActivity.class, "返回镜像", 136);

    static final String RETURN = "com.e02.rootconsole.RETURN_TO_PROJECTION";
    private final Class<? extends Activity> screen;
    private final String label;
    private final int top;
    private WeakReference<Activity> owner = new WeakReference<>(null);
    private WindowManager windows;
    private Button bubble;
    private boolean minimized;

    ProjectionReturn(Class<? extends Activity> screen, String label, int top) {
        this.screen = screen;
        this.label = label;
        this.top = top;
    }

    Intent intent(Context context) {
        return new Intent(context, screen).setAction(RETURN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    boolean minimized() { return minimized; }

    void visible(Activity activity) {
        owner = new WeakReference<>(activity);
        if (minimized) OperationLog.status(activity.getFilesDir(), "播放器", this == VIDEO ? "已返回投屏" : "已返回镜像");
        ended();
    }

    void background(Activity activity, boolean playing) {
        if (owner.get() != activity || !playing || activity.isChangingConfigurations() || minimized) return;
        minimized = true;
        Context context = activity.getApplicationContext();
        OperationLog.status(context.getFilesDir(), "播放器", this == VIDEO ? "投屏已收起" : "镜像已收起");
        if (Settings.canDrawOverlays(context)) {
            windows = (WindowManager)context.getSystemService(Context.WINDOW_SERVICE);
            Button button = Design.button(context, label, () -> context.startActivity(intent(context)));
            int icon = context.getResources().getIdentifier("ic_cast", "drawable", context.getPackageName());
            if (icon != 0) {
                Drawable glyph = context.getDrawable(icon).mutate();
                int size = Design.dp(context, 22);
                glyph.setBounds(0, 0, size, size);
                glyph.setTint(button.getCurrentTextColor());
                button.setCompoundDrawables(glyph, null, null, null);
                button.setCompoundDrawablePadding(Design.dp(context, 6));
            }
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, Design.dp(context, 48),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.END;
            params.x = Design.dp(context, 12);
            params.y = Design.dp(context, top);
            try {
                windows.addView(button, params);
                bubble = button;
                return;
            } catch (WindowManager.BadTokenException | SecurityException unavailable) {
                windows = null;
            }
        }
        Toast.makeText(context, "可从星匣通知" + label, Toast.LENGTH_SHORT).show();
    }

    void ended() {
        minimized = false;
        if (bubble != null) {
            windows.removeViewImmediate(bubble);
            bubble = null;
            windows = null;
        }
    }
}
