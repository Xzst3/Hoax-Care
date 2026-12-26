package cn.hoax.care;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/** Draws two scales of the same tile, without bitmaps or frame callbacks. */
final class Overview extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final boolean ram;
    private final float density;
    private final int ink, soft, track, fill;
    private final String label;
    private String available = "—", unit = "", caption = "正在读取";
    private float remaining;
    private LinearGradient background;

    Overview(Context context, boolean memory) {
        super(context);
        ram = memory;
        density = MainActivity.density(context);
        ink = ram ? Color.WHITE : 0xff064F45;
        soft = ram ? 0xffDBE5FF : 0xff28685D;
        track = ram ? 0x46FFFFFF : 0x28065948;
        fill = ram ? 0xffC5FFEE : 0xff117460;
        label = ram ? "可用内存" : "可用存储";
        setClickable(true);
        setFocusable(true);
        setContentDescription(label);
    }

    void update(long free, long total) {
        if (total <= 0) {
            available="—";
            unit="";
            caption="暂不可用";
            remaining=0;
        } else {
            String text = Device.bytes(free);
            int space = text.indexOf(' ');
            available=text.substring(0,space);
            unit=text.substring(space+1);
            caption="共 "+Device.bytes(total);
            remaining=Math.max(0,Math.min(1,free/(float)total));
        }
        setContentDescription(label+" "+available+" "+unit+"，"+caption+"，"+
                (ram ? "打开后台任务" : "打开垃圾扫描"));
        invalidate();
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        background = new LinearGradient(0,0,w,h, ram ? 0xff496DF4 : 0xffC7F7E8,
            ram ? 0xff3045C4 : 0xff91E6D1,Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas c) {
        float w=getWidth(), h=getHeight();
        float padding=Math.min(20*density,Math.min(w*.093f,h*.13f));
        float r=Math.min(22*density,h*.18f);
        bounds.set(0,0,w,h);
        paint.setShader(background);
        paint.setStyle(Paint.Style.FILL);
        c.drawRoundRect(bounds,r,r,paint);
        paint.setShader(null);

        boolean wide = w>225*density && h>115*density;
        boolean compact = h<94*density;
        float labelSize = Math.min(16*density,h*.132f);
        text(c,label,padding,padding+labelSize*.9f,labelSize,ink,true);
        float cx=w-padding-6*density,cy=padding+labelSize*.5f;
        float radius = 3.4f*density;
        paint.setColor(soft);
        paint.setStrokeWidth(1.9f*density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(cx-radius*.5f,cy-radius,cx+radius*.5f,cy,paint);
        c.drawLine(cx-radius*.5f,cy+radius,cx+radius*.5f,cy,paint);

        float numberSize=Math.min((wide?40:33)*density,h*(compact?.29f:.252f));
        float unitSize=Math.min(16*density,numberSize*.5f);
        paint.setTextSize(numberSize);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        float limit=w-padding*2-unitSize*1.95f;
        if (wide) limit -= Math.min(h*.40f,w*.28f);
        float measure=paint.measureText(available);
        if (measure>limit && limit>0) numberSize*=limit/measure;
        float baseline=h*(compact?.63f:.54f);
        text(c,available,padding,baseline,numberSize,ink,true);
        float end=padding+paint.measureText(available)+4*density;
        text(c,unit,end,baseline,unitSize,ink,true);

        if (wide) {
            float diameter=Math.min(h*.40f,w*.28f);
            float x=w-padding-diameter*.5f,y=h*.575f;
            float a=diameter*.5f;
            bounds.set(x-a,y-a,x+a,y+a);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(5*density,diameter*.115f));
            paint.setColor(track);
            c.drawOval(bounds,paint);
            paint.setColor(fill);
            if (remaining>0) c.drawArc(bounds,-90,remaining*360,false,paint);
            paint.setStyle(Paint.Style.FILL);
            text(c,caption,padding,h-padding,Math.min(15*density,h*.117f),soft,false);
        } else {
            if (!compact) text(c,caption,padding,h*.733f,Math.min(14*density,h*.113f),soft,false);
            float y=h-padding-2*density;
            paint.setStrokeWidth(4.4f*density);
            paint.setColor(track);
            c.drawLine(padding,y,w-padding,y,paint);
            paint.setColor(fill);
            if (remaining>0) c.drawLine(padding,y,padding+remaining*(w-2*padding),y,paint);
        }
        if (isPressed() || isFocused()) {
            paint.setColor(0x2003246D);
            bounds.set(0,0,w,h);
            c.drawRoundRect(bounds,r,r,paint);
            if(isFocused()){
                bounds.inset(2*density,2*density);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3*density);
                paint.setColor(ram?0xFFFFC145:0xFF2156ED);
                c.drawRoundRect(bounds,r,r,paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }
    }

    private void text(Canvas c,String s,float x,float y,float size,int color,boolean bold) {
        paint.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
        paint.setTextSize(size);
        paint.setColor(color);
        c.drawText(s,x,y,paint);
    }
}
