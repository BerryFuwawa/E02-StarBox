package com.e02.rootconsole;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

/** Explicit notification destination: works without MainActivity or a cached host plugin view. */
public final class StatusPanelActivity extends Activity {
 static PendingIntent pendingIntent(Context context){
  Intent intent=new Intent(context,StatusPanelActivity.class).setAction("com.e02.rootconsole.STATUS_PANEL");
  intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
  return PendingIntent.getActivity(context,0x453032,intent,PendingIntent.FLAG_UPDATE_CURRENT);
 }
 private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
 public void onCreate(Bundle state){super.onCreate(state);if(!StatusBarEntry.wanted(this)){finish();return;}requestWindowFeature(Window.FEATURE_NO_TITLE);setFinishOnTouchOutside(true);
  Window window=getWindow();window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);window.setGravity(Gravity.TOP|Gravity.LEFT);
  LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(24),dp(22),dp(24),dp(24));GradientDrawable shape=new GradientDrawable();shape.setColor(0xff202630);shape.setCornerRadius(dp(20));shape.setStroke(dp(1),0xff435062);panel.setBackground(shape);panel.setElevation(dp(10));
  TextView title=new TextView(this);title.setText("星匣快捷入口");title.setTextSize(23);title.setTextColor(0xffe8edf4);title.setTypeface(Typeface.DEFAULT_BOLD);panel.addView(title);
  TextView hint=new TextView(this);hint.setText("打开星匣，查看授权、ADB和远程连接。");hint.setTextSize(18);hint.setTextColor(0xffa5b2c4);hint.setPadding(0,dp(14),0,dp(22));panel.addView(hint);
  Button open=new Button(this);open.setText("打开 E02星匣");open.setAllCaps(false);open.setTextSize(20);open.setSingleLine(true);open.setGravity(Gravity.CENTER);open.setPadding(0,0,0,0);open.setIncludeFontPadding(false);open.setTypeface(Typeface.DEFAULT_BOLD);open.setTextColor(0xff14181e);open.setBackgroundTintList(null);open.setMinimumHeight(0);open.setMinHeight(0);GradientDrawable button=new GradientDrawable();button.setColor(0xffa8d2e9);button.setCornerRadius(dp(13));open.setBackground(new RippleDrawable(ColorStateList.valueOf(0xffd5edf9),button,null));LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(290),dp(58));params.gravity=Gravity.CENTER_HORIZONTAL;panel.addView(open,params);
  open.setOnClickListener(v->{try{startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP));finish();}catch(RuntimeException unavailable){Toast.makeText(this,"暂时无法打开星匣，请从应用列表打开",Toast.LENGTH_LONG).show();}});
  int icon=getResources().getIdentifier("ic_open_starbox","drawable",getPackageName());if(icon!=0){open.setCompoundDrawablesWithIntrinsicBounds(icon,0,0,0);open.setCompoundDrawablePadding(dp(10));open.setPadding(dp(18),0,dp(18),0);}panel.setClipToOutline(true);
  setContentView(panel);WindowManager.LayoutParams layout=window.getAttributes();int screen=getResources().getDisplayMetrics().widthPixels;layout.width=Math.min(dp(560),screen-dp(48));layout.height=WindowManager.LayoutParams.WRAP_CONTENT;android.graphics.Rect source=getIntent().getSourceBounds();int anchor=source==null?screen/6:source.left;layout.x=Math.max(dp(12),Math.min(screen-layout.width-dp(12),anchor-dp(6)));layout.y=dp(12);window.setAttributes(layout);AppLog.record(getFilesDir(),"状态栏","快捷面板已打开");
 }
 @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);if(!StatusBarEntry.wanted(this))finish();}
}
