package com.e02.rootconsole;
import android.app.*;import android.graphics.*;import android.graphics.drawable.*;import android.content.res.ColorStateList;import android.text.*;import android.text.style.*;import android.view.*;import android.widget.*;
/** Two stacked choices floating over the parent's text area, with its icon left visible. */
public final class FeatureMenu {
 public interface Pick {void select(int page,String child);}
 private final Activity host;private final Pick pick;private PopupWindow popup;
 public FeatureMenu(Activity host,Pick pick){this.host=host;this.pick=pick;}
 public void dismiss(){if(popup!=null){popup.dismiss();popup=null;}}
 public void show(Button anchor,int page){
  dismiss();String[] labels=page==4?new String[]{"视频投送","喊麦"}:new String[]{"USB Hub支持","性能与频率"};
  String[] children=page==4?new String[]{"cast","audio"}:new String[]{"usb","performance"};String[] icons=page==4?new String[]{"ic_cast","ic_mic"}:new String[]{"ic_usb","ic_chip"};
  LinearLayout row=new LinearLayout(host);row.setOrientation(LinearLayout.VERTICAL);row.setPadding(Design.dp(host,8),Design.dp(host,8),Design.dp(host,8),Design.dp(host,10));
  for(int i=0;i<labels.length;i++){
   final String child=children[i];Button b=Design.button(host,labels[i],()->{dismiss();pick.select(page,child);});b.setTextSize(18);b.setSingleLine(true);b.setMinWidth(0);b.setMinimumWidth(0);
   b.setBackground(new RippleDrawable(ColorStateList.valueOf(0xff607f94),new Bubble(true),null));int id=host.getResources().getIdentifier(icons[i],"drawable",host.getPackageName());
   if(id!=0){Drawable d=host.getDrawable(id);d.setBounds(0,0,Design.dp(host,22),Design.dp(host,22));b.setCompoundDrawables(d,null,null,null);b.setCompoundDrawablePadding(Design.dp(host,8));}
   b.setPadding(Design.dp(host,23),0,Design.dp(host,18),0);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,Design.dp(host,60));if(i>0)lp.topMargin=Design.dp(host,10);row.addView(b,lp);
  }
  int width=host.getResources().getDisplayMetrics().widthPixels;row.measure(View.MeasureSpec.makeMeasureSpec(width-Design.dp(host,24),View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(Design.dp(host,180),View.MeasureSpec.AT_MOST));
  popup=new PopupWindow(row,row.getMeasuredWidth(),row.getMeasuredHeight(),true);popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));popup.setOutsideTouchable(true);popup.setElevation(Design.dp(host,12));int[] xy=new int[2];anchor.getLocationOnScreen(xy);
  // Keep the category icon visible; the floating column overlaps the parent text area.
  int x=Math.max(Design.dp(host,12),Math.min(width-row.getMeasuredWidth()-Design.dp(host,12),xy[0]+Math.round(anchor.getWidth()*.16f)-Design.dp(host,8)));
  int y=Math.max(Design.dp(host,12),xy[1]-Design.dp(host,6));popup.showAtLocation(host.getWindow().getDecorView(),Gravity.TOP|Gravity.LEFT,x,y);
 }
 public static void label(Button button,String title,String child){if(child==null||child.isEmpty()){button.setText(title);return;}SpannableString text=new SpannableString(title+"\n"+child);text.setSpan(new RelativeSizeSpan(.68f),title.length()+1,text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);text.setSpan(new ForegroundColorSpan(0xffa6bfce),title.length()+1,text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);button.setText(text);}
 private final class Bubble extends Drawable {
  private final Paint paint=new Paint(3);private final boolean pointer;Bubble(boolean pointer){this.pointer=pointer;}
  public void draw(Canvas c){Rect b=getBounds();float tail=pointer?Design.dp(host,10):0,r=Design.dp(host,15);Path body=new Path();body.addRoundRect(new RectF(b.left+tail+1,b.top+1,b.right-1,b.bottom-1),r,r,Path.Direction.CW);paint.setColor(0xff304857);paint.setStyle(Paint.Style.FILL);c.drawPath(body,paint);if(pointer){float half=Design.dp(host,8);Path triangle=new Path();triangle.moveTo(b.left+tail,b.exactCenterY());triangle.lineTo(b.left+1,b.exactCenterY()-half);triangle.lineTo(b.left+1,b.exactCenterY()+half);triangle.close();paint.setColor(Color.WHITE);c.drawPath(triangle,paint);}}
  public void setAlpha(int a){paint.setAlpha(a);}public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}public int getOpacity(){return PixelFormat.TRANSLUCENT;}
 }
}
