package com.e02.rootconsole;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class SidebarHeader {
    private SidebarHeader() {}

    static void add(LinearLayout menu, String version) {
        Context context = menu.getContext();
        int logoSize = Design.dp(context, 64);
        ImageView logo = new ImageView(context);
        logo.setImageResource(context.getResources().getIdentifier("starbox_brand_logo", "drawable", context.getPackageName()));
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        menu.addView(logo, new LinearLayout.LayoutParams(logoSize, logoSize));
        menu.addView(Design.text(context, "E02星匣", 27));
        menu.addView(Design.text(context, "E02-Starbox\n" + version, 16));

        TextView notice = Design.text(context, "请挂P档后停稳操作", 18);
        int horizontal = Design.dp(context, 8);
        int vertical = Design.dp(context, 8);
        notice.setPadding(horizontal, vertical, horizontal, vertical);
        notice.setGravity(Gravity.CENTER);
        notice.setTypeface(Typeface.DEFAULT_BOLD);
        notice.setTextColor(Design.MUTED);
        notice.setBackground(Design.surface(context, Design.BG, 10));
        LinearLayout.LayoutParams noticeLayout = new LinearLayout.LayoutParams(-1, -2);
        noticeLayout.topMargin = vertical;
        noticeLayout.bottomMargin = Design.dp(context, 12);
        menu.addView(notice, noticeLayout);
    }
}
