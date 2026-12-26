package com.e02.rootconsole;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import static com.e02.rootconsole.Design.dp;

public final class StarboxStyle {
    public static final int MINT=0xff73e2cb, INK=0xff102c32, PANEL=0xff1e2935, EDGE=0xff344455;
    private static final int[] ON={android.R.attr.state_checked};
    private static final int[] OFF={-android.R.attr.state_enabled};
    private static final String[] DESCRIPTIONS={
        "管理授权、无线调试和局域网连接","从外部网络访问车机服务","管理后台服务和唤醒恢复",
        "手机助手、版本更新与应用偏好","视频投送、屏幕镜像与麦克风","管理应用的仪表与 HUD 投送权限",
        "查看外设连接与处理器状态","连接 iPhone，使用音乐、电话与导航"
    };

    public static void header(LinearLayout top, TextView title, TextView subtitle, Button phone, Button exit) {
        Context c=top.getContext();
        int inset=dp(c,28);
        top.setPadding(inset,0,inset,0);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackground(new com.shilapi.xcertplay.Starlake());
        top.setOutlineProvider(new ViewOutlineProvider(){
            public void getOutline(View v,Outline outline){
                outline.setRoundRect(0,0,v.getWidth(),v.getHeight(),dp(c,20));
            }
        });
        top.setClipToOutline(true);
        LinearLayout labels=Design.column(c);
        title.setTextSize(32);
        title.setTextColor(Color.WHITE);
        title.setPadding(0,0,0,0);
        subtitle.setTextColor(0xffbfdae4);
        subtitle.setPadding(0,dp(c,6),0,0);
        labels.addView(title);
        labels.addView(subtitle);
        top.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        tool(phone,"phone",false);
        top.addView(phone,new LinearLayout.LayoutParams(dp(c,248),dp(c,56)));
        LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(dp(c,223),dp(c,56));
        q.leftMargin=dp(c,16);
        top.addView(exit,q);
    }

    public static String description(int page){return DESCRIPTIONS[page];}

    public static void tool(Button b,String name,boolean danger) {
        Context c=b.getContext();
        b.setTextSize(18);
        b.setTextColor(danger?0xffffbdba:Design.TEXT);
        b.setPadding(dp(c,17),0,dp(c,17),0);
        b.setBackground(Design.feedback(c,danger?0xff452e39:0xe6203446,14,danger?0xff77505b:0xff456073));
        glyph(b,name,23,danger?0xffffbdba:0xffacd7e5);
    }

    private static Drawable icon(Context c,String name,int size,int color) {
        int id=c.getResources().getIdentifier("ic_starlake_"+name,"drawable",c.getPackageName());
        Drawable d=c.getDrawable(id).mutate();
        d.setTint(color);
        d.setBounds(0,0,dp(c,size),dp(c,size));
        return d;
    }

    public static void glyph(TextView t,String name,int size,int color){
        t.setCompoundDrawablesRelative(icon(t.getContext(),name,size,color),null,null,null);
        t.setCompoundDrawablePadding(dp(t.getContext(),12));
    }

    public static void heading(TextView t,String label) {
        String glyph;
        switch(label){
            case "快速设置": case "使用提示": glyph="tune";break;
            case "手机助手": glyph="phone";break;
            case "版本更新": case "恢复与连接": glyph="refresh";break;
            case "GitHub 加速线路": case "内网穿透": case "应用接入": glyph="globe";break;
            case "运行与恢复": case "Root 提权": glyph="shield";break;
            case "最近问题": case "观察与恢复": glyph="list";break;
            case "ADB 连接": case "USB Hub支持": glyph="plug";break;
            case "局域网命令回传": case "服务端口与访问入口": glyph="terminal";break;
            case "手机视频投送": glyph="phone";break;
            case "连接与播放": glyph="play";break;
            case "仪表与HUD实机测试": glyph="route"; break;
            case "初始化": glyph="power";break;
            default: glyph="stack";
        }
        glyph(t,glyph,27,MINT);
        t.setTextSize(24);
        t.setPadding(0,dp(t.getContext(),3),0,dp(t.getContext(),13));
        t.setGravity(Gravity.CENTER_VERTICAL);
    }

    public static void card(LinearLayout body) {
        Context c=body.getContext();
        body.setPadding(dp(c,26),dp(c,23),dp(c,26),dp(c,23));
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{PANEL,0xff1b2530});
        g.setCornerRadius(dp(c,20));
        g.setStroke(dp(c,1),EDGE);
        body.setBackground(g);
    }

    public static void action(Button b,boolean positive) {
        Context c=b.getContext();
        b.setTextColor(new ColorStateList(new int[][]{OFF,new int[0]},
            new int[]{positive?0xffe1f3f0:0xffa58a90,positive?INK:0xffffafb2}));
        int accent=positive?MINT:0xff492e39;
        b.setBackground(Design.feedback(c,accent,14,positive?accent:0xff744350));
        for(Drawable image:b.getCompoundDrawables())
            if(image!=null) image.mutate().setTint(positive?INK:0xffffafb2);
    }

    public static void segment(Button b,boolean selected){
        b.setTextSize(18);
        b.setTextColor(selected?MINT:0xffc0cdda);
        b.setBackground(Design.feedback(b.getContext(),selected?0xff1b393c:0xff1d2631,14,
            selected?0xff4b928a:0xff303e4b));
    }


    public static void steps(LinearLayout card,String[] icons,String[] labels){
        Context c=card.getContext();
        LinearLayout row=new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c,12),dp(c,18),dp(c,12),dp(c,18));
        row.setBackground(Design.surface(c,0xff15232e,16));
        for(int i=0;i<icons.length;i++){
            if(i>0){
                ImageView arrow=new ImageView(c);
                arrow.setImageDrawable(icon(c,"next",26,0xff7292a8));
                row.addView(arrow,new LinearLayout.LayoutParams(dp(c,26),dp(c,26)));
            }
            TextView item=Design.text(c,labels[i],18);
            item.setGravity(Gravity.CENTER);
            item.setTextColor(Design.TEXT);
            item.setCompoundDrawables(null,icon(c,icons[i],38,MINT),null,null);
            item.setCompoundDrawablePadding(dp(c,14));
            row.addView(item,new LinearLayout.LayoutParams(0,-2,1));
        }
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.setMargins(0,dp(c,8),0,dp(c,18));
        card.addView(row,params);
    }

    public static void link(LinearLayout l,Button button,String name) {
        Context c=button.getContext();
        button.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        button.setTextSize(18);
        button.setPadding(dp(c,17),0,dp(c,17),0);
        button.setCompoundDrawablesRelative(icon(c,name,24,0xffafd4e4),null,icon(c,"next",20,0xffa3b6c9),null);
        button.setCompoundDrawablePadding(dp(c,14));
        button.setBackground(Design.feedback(c,0xff273746,13,0xff34495b));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(c,59));
        lp.topMargin=dp(c,12);
        l.addView(button,lp);
    }

    public static void option(CheckBox toggle,String name) {
        Context c=toggle.getContext();
        toggle.setButtonDrawable(null);
        toggle.setTextSize(18);
        toggle.setPadding(0,0,0,0);
        toggle.setBackground(Design.feedback(c,Color.TRANSPARENT,10,Color.TRANSPARENT));
        toggle.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        toggle.setCompoundDrawablesRelative(icon(c,name,24,0xffb0c7d8),null,new Slider(c),null);
        toggle.setCompoundDrawablePadding(dp(c,14));
    }

    private static class Slider extends Drawable {
        private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean on,enabled;
        Slider(Context c){setBounds(0,0,dp(c,54),dp(c,31));}
        @Override public boolean isStateful(){return true;}
        @Override protected boolean onStateChange(int[] state){
            boolean previous=on,active=enabled;
            on=android.util.StateSet.stateSetMatches(ON,state);
            enabled=!android.util.StateSet.stateSetMatches(OFF,state);
            invalidateSelf();
            return previous!=on||active!=enabled;
        }
        @Override public void draw(Canvas canvas) {
            Rect b=getBounds();
            float r=b.height()*.5f;
            pen.setColor(!enabled?0xff303b47:on?MINT:0xff526273);
            canvas.drawRoundRect(b.left,b.top,b.right,b.bottom,r,r,pen);
            pen.setColor(!enabled?0xff81909d:on?INK:0xffeff5ff);
            canvas.drawCircle(on?b.right-r:b.left+r,b.centerY(),r*.75f,pen);
        }
        public void setAlpha(int alpha){pen.setAlpha(alpha);}
        public void setColorFilter(ColorFilter filter){pen.setColorFilter(filter);}
        public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
}
