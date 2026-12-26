package com.shilapi.xcertplay;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import java.util.Random;

/** The lake is drawn once per header size. All coordinates are local to the artwork. */
public final class Starlake extends Drawable {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path path = new Path();
    private Bitmap scene;

    private void fill(int color) {
        pen.setShader(null);
        pen.setColor(color);
    }

    private void ridge(Canvas c, int color, float... xy) {
        fill(color);
        path.rewind();
        path.moveTo(xy[0],xy[1]);
        for (int i=2;i<xy.length;i+=2) path.lineTo(xy[i],xy[i+1]);
        path.close();
        c.drawPath(path,pen);
    }

    private void forest(Canvas c, Random r, int color, int start, int end, int level, int slope, int height) {
        fill(color);
        for (float x=start;x<end;x+=2+r.nextFloat()*6) {
            float y=level+slope*(x-start)/(end-start);
            float h=height*(.26f+.74f*r.nextFloat());
            path.rewind();
            path.moveTo(x,y-h);
            for (int i=1;i<=4;i++) {
                path.lineTo(x-h*i*.038f,y-h+h*i*.25f);
                path.lineTo(x-h*i*.019f,y-h+h*i*.23f);
            }
            path.lineTo(x,y+2);
            for (int i=4;i>=1;i--) {
                path.lineTo(x+h*i*.038f,y-h+h*i*.25f);
                path.lineTo(x+h*i*.019f,y-h+h*i*.23f);
            }
            path.close();
            c.drawPath(path,pen);
        }
    }

    private void paintScene(Canvas c, int width,int height) {
        float scale=width/1600f;
        c.scale(scale,scale);
        c.translate(0,(height/scale-160)*.5f);
        Random r=new Random(371);
        pen.setShader(new LinearGradient(0,-10,0,111,
            new int[]{0xff152941,0xff255472,0xff4797a5,0xffb4ead2},null,Shader.TileMode.CLAMP));
        c.drawRect(0,-180,1600,330,pen);
        for(int i=0;i<3;i++) {
            int x=800+i*120;
            pen.setShader(new LinearGradient(x-42,0,x+55,70,0x004affcd,0x424affcd,Shader.TileMode.MIRROR));
            path.rewind();
            path.moveTo(x-490,-45);
            path.cubicTo(x-280,105,x-155,-20,x+110,-36);
            path.cubicTo(x-34,-40,x-260,85,x-490,-45);
            c.drawPath(path,pen);
            c.translate(0,7);
        }
        c.translate(0,-21);
        for(int i=0;i<135;i++) {
            fill(Color.argb(60+r.nextInt(185),219,252,255));
            c.drawCircle(240+r.nextFloat()*1100,r.nextFloat()*88,.32f+r.nextFloat()*.75f,pen);
        }
        pen.setShader(new RadialGradient(846,57,128,new int[]{0x96fffbbc,0x41abffda,0x007edacc},null,Shader.TileMode.CLAMP));
        c.drawCircle(846,57,128,pen);
        fill(0xfffff5d5); c.drawCircle(846,57,22,pen);
        ridge(c,0xff6297a4,380,115,540,80,720,88,773,67,806,79,830,72,867,90,905,66,943,87,1050,57,1320,115);
        ridge(c,0xff345b78,280,117,470,76,553,81,652,33,680,54,701,48,751,83,775,81,841,111,862,122);
        ridge(c,0xff9ed6d8,550,83,652,33,681,55,651,46,659,62,631,49,616,65,614,59);
        ridge(c,0xff75b9c8,672,66,701,48,740,77,702,56,706,66,696,60);
        ridge(c,0xff23415c,260,118,402,57,512,95,584,70,627,83,653,67,695,94,723,90,813,118);
        ridge(c,0xff3c6983,846,116,907,94,940,60,964,68,1029,27,1091,68,1123,51,1250,117);
        ridge(c,0xffacdeda,942,83,1029,27,1093,70,1036,41,1052,64,1027,47,1004,65,1013,48);
        ridge(c,0xff27506a,891,111,963,91,978,80,1010,85,1065,57,1098,76,1157,48,1310,108,1320,120);
        ridge(c,0xff193a51,891,115,976,102,1010,90,1060,97,1178,61,1291,68,1468,120);
        pen.setShader(new LinearGradient(0,108,0,169,0xff73b3b9,0xff193d58,Shader.TileMode.CLAMP));
        c.drawRect(0,109,1600,330,pen);
        for(int i=0;i<140;i++) {
            fill(i%3==0?0x66123254:0x446cd4da);
            float x=560+r.nextFloat()*605,y=110+r.nextFloat()*61;
            c.drawRect(x,y,x+r.nextFloat()*63,y+.85f,pen);
        }
        for(int i=0;i<28;i++) {
            fill(Color.argb(180-i*5,255,251,191));
            float x=846+(r.nextFloat()-.5f)*(21+i*2);
            c.drawRect(x-5,109+i*1.8f,x+4+r.nextFloat()*19,110+i*1.8f,pen);
        }
        ridge(c,0xff153449,160,52,520,79,698,104,809,114,160,118);
        forest(c,r,0xff153449,380,732,74,35,19);
        ridge(c,0xff102b3e,916,119,1120,92,1350,35,1630,62,1630,129);
        forest(c,r,0xff102b3e,974,1350,114,-62,29);
        ridge(c,0xff0f2438,0,10,516,100,645,128,753,149,0,165);
        forest(c,r,0xff0f2438,322,644,80,50,58);
        ridge(c,0xff0d2031,957,160,1105,121,1290,85,1630,101,1630,330,866,330);
        forest(c,r,0xff0d2031,1030,1240,145,-42,66);
        fill(0xffffffff);
        pen.setShader(new LinearGradient(0,0,1600,0,new int[]{0xff1b3042,0xff1b3042,0x951b3042,0x001b3042,0x001b3042,0xe0192b3b,0xff192b3b},
            new float[]{0,.14f,.30f,.43f,.59f,.77f,1},Shader.TileMode.CLAMP));
        c.drawRect(0,-180,1600,330,pen);
    }

    @Override public void draw(Canvas c) {
        Rect b=getBounds();
        if(b.isEmpty()) return;
        if(scene==null || scene.getWidth()!=b.width() || scene.getHeight()!=b.height()) {
            scene=Bitmap.createBitmap(b.width(),b.height(),Bitmap.Config.ARGB_8888);
            paintScene(new Canvas(scene),b.width(),b.height());
            fill(Color.WHITE);
        }
        c.drawBitmap(scene,b.left,b.top,pen);
    }
    @Override public void setAlpha(int alpha) {pen.setAlpha(alpha);}
    @Override public void setColorFilter(ColorFilter filter) {pen.setColorFilter(filter);}
    @Override public int getOpacity() {return PixelFormat.OPAQUE;}
}
