package com.e02.rootconsole;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

/** Solid native surfaces: no blur, web rendering, or animation loops. */
public final class Design {
 public static final int BG=0xff14181e,CARD=0xff202630,LINE=0xff354050,TEXT=0xffe8edf4,MUTED=0xffa5b2c4,ACCENT=0xffa8d2e9,DANGER=0xffbb394d;
 public static final int YELLOW=0xffd3c18f;
 public static final int GREEN=0xff86b89b,RED=0xffd58b93,GREEN_BUTTON=0xff527966,RED_BUTTON=0xff985760;
 public static void actionColor(Button b,boolean start){StarboxStyle.action(b,start);}
 public static class StatusText extends TextView {
  private final Paint dot=new Paint(Paint.ANTI_ALIAS_FLAG);private int state;
  public StatusText(Context c,String label,int size){super(c);setText(label);setTextSize(size);setTextColor(TEXT);if(size>=25)setTypeface(Typeface.DEFAULT_BOLD);StarboxStyle.heading(this,label);setPadding(0,dp(c,3),dp(c,28),dp(c,13));}
  public void state(boolean enabled){state=enabled?1:0;setContentDescription(getText()+" · "+(enabled?"已启用":"已关闭"));invalidate();}
  protected void onDraw(Canvas c){super.onDraw(c);dot.setColor(state==1?GREEN:RED);float x=Math.min(getWidth()-dp(getContext(),11),getCompoundPaddingLeft()+getPaint().measureText(getText().toString())+dp(getContext(),18));c.drawCircle(x,(getHeight()+getPaddingTop()-getPaddingBottom())/2f,dp(getContext(),6),dot);}
 }
 public static int dp(Context c,int n){return Math.round(c.getResources().getDisplayMetrics().density*n);}
 public static GradientDrawable surface(Context c,int color,int radius){GradientDrawable b=new GradientDrawable();b.setColor(color);b.setCornerRadius(dp(c,radius));b.setStroke(dp(c,1),LINE);return b;}
 /** A bounded native ripple plus immediate pressed fill; no animation worker. */
 public static Drawable feedback(Context c,int color,int radius){return feedback(c,color,radius,LINE);}
 public static Drawable feedback(Context c,int color,int radius,int border){
  StateListDrawable states=new StateListDrawable();
  GradientDrawable disabled=surface(c,blend(color,BG,.40f),radius);disabled.setStroke(dp(c,1),LINE);
  GradientDrawable pressed=surface(c,blend(color,Color.WHITE,.16f),radius);pressed.setStroke(dp(c,1),ACCENT);
  GradientDrawable focused=surface(c,color,radius);focused.setStroke(dp(c,2),ACCENT);
  GradientDrawable normal=surface(c,color,radius);normal.setStroke(dp(c,1),border);
  states.addState(new int[]{-android.R.attr.state_enabled},disabled);
  states.addState(new int[]{android.R.attr.state_pressed},pressed);
  states.addState(new int[]{android.R.attr.state_focused},focused);states.addState(new int[]{},normal);
  GradientDrawable mask=new GradientDrawable();mask.setColor(Color.WHITE);mask.setCornerRadius(dp(c,radius));
  return new RippleDrawable(android.content.res.ColorStateList.valueOf(0x26ffffff),states,mask);
 }
 private static int blend(int from,int to,float amount){return Color.rgb(Math.round(Color.red(from)*(1-amount)+Color.red(to)*amount),Math.round(Color.green(from)*(1-amount)+Color.green(to)*amount),Math.round(Color.blue(from)*(1-amount)+Color.blue(to)*amount));}
 public static LinearLayout column(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(1);return l;}
 public static void card(LinearLayout l){StarboxStyle.card(l);}
 public static TextView text(Context c,String value,int size){TextView t=new TextView(c);t.setText(value);t.setTextSize(size);t.setTextColor(size>=25?TEXT:MUTED);if(size>=25)t.setTypeface(Typeface.DEFAULT_BOLD);t.setPadding(0,dp(c,5),0,dp(c,5));if(size==25||size==26||size==28) StarboxStyle.heading(t,value);return t;}
 static void setStatusDot(TextView text,int color,boolean trailing){
  Drawable[] current=text.getCompoundDrawablesRelative();
  Drawable existing=current[trailing?2:0];
  if(existing instanceof GradientDrawable){
   android.content.res.ColorStateList fill=((GradientDrawable)existing).getColor();
   if(fill!=null&&fill.getDefaultColor()==color)return;
  }
  GradientDrawable dot=new GradientDrawable();
  dot.setShape(GradientDrawable.OVAL);dot.setColor(color);
  Context c=text.getContext();int diameter=dp(c,12);
  dot.setBounds(0,0,diameter,diameter);
  text.setCompoundDrawablesRelative(trailing?null:dot,null,trailing?dot:null,null);
   text.setCompoundDrawablePadding(dp(c,trailing?8:12));
 }
 enum StatusEntryState {
  OFF("未开启", RED, ""),
  ACTIVE("已启用", GREEN, ""),
  BLOCKED("通知已关闭", YELLOW, "请在车机设置中允许星匣通知。"),
  WAITING("等待系统启用", YELLOW, "正在等待系统启用状态栏入口。"),
  ERROR("设置异常", YELLOW, "状态栏入口设置异常，请重试。"),
  UNKNOWN("暂无法读取", YELLOW, "暂无法读取状态栏入口。");

  final String label, hint;
  final int color;

  StatusEntryState(String label, int color, String hint) {
   this.label = label;
   this.color = color;
   this.hint = hint;
  }

  static StatusEntryState read(Context context, boolean healthy) {
   if (!healthy) return UNKNOWN;
   String status = ConsoleService.statusEntryReadback(context);
   if ("OFF".equals(status)) return OFF;
   if (!StatusBarEntry.error.isEmpty()) return ERROR;
   switch (status) {
    case "POSTED": return ACTIVE;
    case "BLOCKED": return BLOCKED;
    case "MISSING":
    case "COMPONENT_OFF": return WAITING;
    default: return UNKNOWN;
   }
  }
 }
 public static Button button(Context c,String value,Runnable action){Button b=new Button(c);b.setText(value);b.setAllCaps(false);b.setTextSize(20);b.setTypeface(Typeface.DEFAULT_BOLD);b.setTextColor(TEXT);b.setBackgroundTintList(null);b.setBackground(feedback(c,0xff2b3a49,13,0xff394b5c));b.setMinHeight(0);b.setMinimumHeight(0);b.setPadding(dp(c,12),0,dp(c,12),0);b.setOnClickListener(v->OperationLog.button(c.getFilesDir(),value,action));return b;}
 public static void addButton(LinearLayout l,Button b){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(l.getContext(),54));p.setMargins(0,dp(l.getContext(),6),0,dp(l.getContext(),6));l.addView(b,p);}
 public static void input(EditText e,String label,boolean secret){Context c=e.getContext();e.setTextSize(20);e.setTextColor(TEXT);e.setHintTextColor(MUTED);e.setPadding(dp(c,14),dp(c,10),dp(c,14),dp(c,10));e.setBackground(feedback(c,0xff131e29,12,0xff405367));e.setMinHeight(dp(c,52));if(secret)e.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);PhoneCompanion.field(e,label);}
 public static void toggle(CompoundButton c){c.setTextSize(20);c.setTextColor(TEXT);c.setMinHeight(dp(c.getContext(),46));c.setButtonTintList(new android.content.res.ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{StarboxStyle.MINT,MUTED}));}
 public static ScrollView scroll(Context c,LinearLayout body){ScrollView s=new ScrollView(c);s.setFillViewport(false);s.setClipToPadding(false);s.addView(body,new ScrollView.LayoutParams(-1,-2));return s;}
 public static android.app.AlertDialog show(android.app.AlertDialog.Builder builder){android.app.AlertDialog d=builder.create();dialog(d);d.show();return d;}
 /** Clip the whole dialog, rather than painting square backgrounds over its corners. */
 public static void dialog(android.app.AlertDialog d){
  // Inflate the controls and size the window before its first surface is allocated.
  d.create();
  Context c=d.getContext();Window w=d.getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));w.setLayout(Math.min(dp(c,1040),(int)(c.getResources().getDisplayMetrics().widthPixels*.88)),-2);styleDialogTree(w.getDecorView());
  View content=w.findViewById(android.R.id.content);if(content!=null){content.setBackground(surface(c,CARD,24));content.setClipToOutline(true);content.setElevation(dp(c,8));content.setPadding(dp(c,12),dp(c,8),dp(c,12),dp(c,12));}
  w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);WindowManager.LayoutParams a=w.getAttributes();a.dimAmount=.58f;w.setAttributes(a);
  for(int id:new int[]{android.app.AlertDialog.BUTTON_POSITIVE,android.app.AlertDialog.BUTTON_NEGATIVE,android.app.AlertDialog.BUTTON_NEUTRAL}){Button b=d.getButton(id);if(b==null||b.getVisibility()!=View.VISIBLE)continue;b.setAllCaps(false);b.setTextSize(20);b.setTypeface(Typeface.DEFAULT_BOLD);b.setGravity(Gravity.CENTER);b.setTextColor(id==android.app.AlertDialog.BUTTON_POSITIVE?BG:TEXT);b.setBackground(feedback(c,id==android.app.AlertDialog.BUTTON_POSITIVE?StarboxStyle.MINT:0xff2b3a49,14));if("停止服务".contentEquals(b.getText()))StarboxStyle.action(b,false);b.setBackgroundTintList(null);b.setMinHeight(dp(c,56));b.setMinimumHeight(dp(c,56));b.setMinWidth(dp(c,180));b.setPadding(dp(c,20),dp(c,8),dp(c,20),dp(c,8));ViewGroup.LayoutParams p=b.getLayoutParams();if(p instanceof ViewGroup.MarginLayoutParams){ViewGroup.MarginLayoutParams m=(ViewGroup.MarginLayoutParams)p;m.setMargins(dp(c,6),dp(c,8),dp(c,6),dp(c,8));b.setLayoutParams(m);}if(b.getParent() instanceof LinearLayout)((LinearLayout)b.getParent()).setGravity(Gravity.CENTER);}
 }
 private static boolean frameworkView(View v){try{return v.getId()!=View.NO_ID&&"android".equals(v.getResources().getResourcePackageName(v.getId()));}catch(android.content.res.Resources.NotFoundException e){return false;}}
 private static void styleDialogTree(View v){if(v instanceof ViewGroup){if(frameworkView(v)||!(v.getBackground() instanceof GradientDrawable))v.setBackgroundColor(Color.TRANSPARENT);ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)styleDialogTree(g.getChildAt(i));}else if(frameworkView(v)&&v instanceof TextView&&!(v instanceof EditText)&&!(v instanceof CompoundButton)){TextView t=(TextView)v;t.setTextColor(TEXT);t.setTextSize(v instanceof Button?20:22);}}
 public static class AdbAction extends CheckBox {
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);private int indicator=-1;public void state(int value){indicator=value;invalidate();}
  public AdbAction(Context c){super(c);setButtonDrawable(null);setTextColor(TEXT);setTextSize(18);setMinHeight(dp(c,62));setGravity(Gravity.CENTER_VERTICAL);setPadding(0,0,dp(c,122),0);}
  protected void onDraw(Canvas canvas){super.onDraw(canvas);paint.setColor(indicator<0?MUTED:indicator==1?GREEN:RED);canvas.drawCircle(getWidth()-dp(getContext(),108),getHeight()/2f,dp(getContext(),6),paint);float right=getWidth(),left=right-dp(getContext(),88),top=(getHeight()-dp(getContext(),44))/2f;int fill=isEnabled()?isChecked()?0xff354553:StarboxStyle.MINT:0xff2b3441;paint.setColor(isEnabled()&&isPressed()?blend(fill,Color.WHITE,.16f):fill);canvas.drawRoundRect(left,top,right,top+dp(getContext(),44),dp(getContext(),8),dp(getContext(),8),paint);paint.setColor(isEnabled()&&!isChecked()?BG:isEnabled()?TEXT:MUTED);paint.setTextSize(dp(getContext(),19));paint.setTypeface(Typeface.DEFAULT_BOLD);paint.setTextAlign(Paint.Align.CENTER);canvas.drawText(isEnabled()?isChecked()?"关闭":"开启":"待检测",(left+right)/2,top+dp(getContext(),28),paint);}
 }
}
