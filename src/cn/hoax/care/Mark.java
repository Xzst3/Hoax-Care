package cn.hoax.care;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Width-independent symbols for pre-VectorDrawable Android. */
final class Mark extends View {
    static final int CHECK=1, BLANK=2, LOCK=3, OPEN=4, REFRESH=5, STACK=6, EXIT=7, INFO=8;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path path = new Path();
    private int mode;

    Mark(Context context, int mode) {
        super(context);
        this.mode=mode;
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void mode(int mode) { this.mode=mode; invalidate(); }

    @Override protected void onDraw(Canvas c) {
        c.save();
        float s=Math.min(getWidth(),getHeight())/24f;
        c.translate((getWidth()-24*s)/2,(getHeight()-24*s)/2);
        c.scale(s,s);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.9f);
        p.setColor(0xFFA3B0C7);
        if (mode==BLANK) {
            c.drawCircle(12,12,9.7f,p);
        } else if (mode==CHECK) {
            p.setColor(MainActivity.PRIMARY);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(12,12,10.7f,p);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(0xFFFFFFFF);
            path.rewind();
            path.moveTo(7,12);
            path.lineTo(10.6f,15.5f);
            path.lineTo(17,8.6f);
            c.drawPath(path,p);
        } else if (mode==LOCK) {
            r.set(5.2f,10,18.8f,20.6f);
            c.drawRoundRect(r,2.8f,2.8f,p);
            r.set(7.7f,3.4f,16.3f,14.8f);
            c.drawArc(r,180,180,false,p);
            c.drawLine(12,14.4f,12,16,p);
        } else if (mode==OPEN) {
            c.drawLine(10,6.5f,15.5f,12,p);
            c.drawLine(15.5f,12,10,17.5f,p);
        } else if (mode==REFRESH) {
            p.setColor(MainActivity.PRIMARY);
            r.set(3.5f,3.5f,20.5f,20.5f);
            c.drawArc(r,-31,305,false,p);
            c.drawLine(19.4f,2.8f,19.4f,8.3f,p);
            c.drawLine(13.8f,8.3f,19.4f,8.3f,p);
        } else if (mode==INFO) {
            p.setColor(0xFF637797);
            c.drawCircle(12,12,9.6f,p);
            p.setStrokeWidth(2.2f);
            c.drawLine(12,11.2f,12,16.5f,p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(12,7.7f,1.3f,p);
        } else if (mode==EXIT) {
            p.setColor(0xFF405375);
            path.rewind();
            path.moveTo(11,3);path.lineTo(5,3);path.quadTo(3,3,3,5);
            path.lineTo(3,19);path.quadTo(3,21,5,21);path.lineTo(11,21);
            path.moveTo(9,12);path.lineTo(21,12);
            path.moveTo(16,7);path.lineTo(21,12);path.lineTo(16,17);
            c.drawPath(path,p);
        } else if (mode==STACK) {
            p.setColor(MainActivity.PRIMARY);
            path.rewind();
            path.moveTo(3,8);
            path.lineTo(12,3.4f);
            path.lineTo(21,8);
            path.lineTo(12,12.6f);
            path.close();
            c.drawPath(path,p);
            for(int i=0;i<2;i++) {
                float y=12+i*4.1f;
                c.drawLine(3,y,12,y+4.6f,p);
                c.drawLine(21,y,12,y+4.6f,p);
            }
        }
        c.restore();
    }
}
