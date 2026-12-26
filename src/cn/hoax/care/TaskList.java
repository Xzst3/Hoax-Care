package cn.hoax.care;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ListView;

/** Horizontal gestures only on task rows. Tap, long press and vertical scroll stay with ListView. */
final class TaskList extends ListView {
    interface Listener {
        boolean enabled();
        void release(Device.Entry entry);
    }

    private final Listener listener;
    private final TaskSwipe swipe=new TaskSwipe();
    private final int slop;
    private final float density;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF area=new RectF();
    private Device.Entry task;
    private View row;
    private int position;

    TaskList(Context context,Listener listener) {
        super(context);
        this.listener=listener;
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
        density=MainActivity.density(context);
        paint.setTextSize(density*14);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextAlign(Paint.Align.CENTER);
    }

    private void track(MotionEvent event) {
        if (!listener.enabled() || event.getPointerCount()!=1) return;
        position=pointToPosition((int)event.getX(),(int)event.getY());
        if (position<0 || position>=getCount()) return;
        View child=getChildAt(position-getFirstVisiblePosition());
        if (child==null) return;
        row=child;
        row.animate().cancel();
        row.setTranslationX(0);
        task=(Device.Entry)getItemAtPosition(position);
        swipe.start(event.getX(),event.getY(),child.getWidth(),slop,density);
    }

    void cancelSwipe() {
        if (row!=null) {
            row.animate().cancel();
            row.setTranslationX(0);
        }
        reset();
    }

    private void reset() {
        row=null;
        task=null;
        swipe.reset();
        invalidate();
    }

    private boolean sameRow() {
        return row!=null && task!=null && listener.enabled() && position<getCount() &&
                row==getChildAt(position-getFirstVisiblePosition()) && task==getItemAtPosition(position);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action=event.getActionMasked();
        if (action==MotionEvent.ACTION_DOWN) {
            cancelSwipe();
            track(event);
            return super.dispatchTouchEvent(event);
        }
        if (!swipe.active) return super.dispatchTouchEvent(event);
        boolean owned=swipe.dragging();
        if (action==MotionEvent.ACTION_CANCEL || event.getPointerCount()!=1 || !sameRow()) {
            cancelSwipe();
            return owned || super.dispatchTouchEvent(event);
        }
        if (action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_UP) {
            if (!swipe.move(event.getX(),event.getY())) {
                if (action==MotionEvent.ACTION_UP || !swipe.active) reset();
                return super.dispatchTouchEvent(event);
            }
            if (!owned) {
                MotionEvent cancel=MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                try { super.dispatchTouchEvent(cancel); } finally { cancel.recycle(); }
                if (!sameRow()) { cancelSwipe(); return true; }
                row.setPressed(false);
            }
            float limit=Math.min(row.getWidth()*.72f,210*density);
            row.setTranslationX(Math.max(-limit,Math.min(limit,swipe.distance)));
            invalidate();
            if (action==MotionEvent.ACTION_UP) {
                boolean commit=swipe.ready();
                Device.Entry selected=task;
                row.animate().translationX(0).setDuration(155).start();
                reset();
                if (commit) listener.release(selected);
            }
            return true;
        }
        return owned || super.dispatchTouchEvent(event);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (swipe.dragging() && row!=null) {
            float width=Math.abs(row.getTranslationX());
            float left=swipe.distance>0 ? row.getLeft() : row.getRight()-width;
            boolean manage=!task.canReviewTask();
            paint.setColor(swipe.ready() ? (manage?0xff3659df:0xff08745d) : 0xffe6edf9);
            area.set(left,row.getTop()+2*density,left+width,row.getBottom()-2*density);
            canvas.drawRoundRect(area,12*density,12*density,paint);
            if (width>=36*density) {
                String label=manage?"管理":"清理";
                if (swipe.ready() && width>=62*density) label="松开"+label;
                paint.setColor(swipe.ready()?0xffffffff:0xff3f557b);
                canvas.drawText(label,area.centerX(),area.centerY()-(paint.ascent()+paint.descent())*.5f,paint);
            }
        }
        super.dispatchDraw(canvas);
        // Draw above the row fill so focus and the selection checkmark remain distinct.
        View focused=getSelectedView();
        if(isFocused() && !isInTouchMode() && focused!=null && !swipe.dragging()){
            float inset=2*density;
            area.set(focused.getLeft()+inset,focused.getTop()+inset,
                    focused.getRight()-inset,focused.getBottom()-inset);
            paint.setColor(0xff2156ed);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(3*density);
            canvas.drawRoundRect(area,12*density,12*density,paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    @Override protected void onDetachedFromWindow() {
        cancelSwipe();
        super.onDetachedFromWindow();
    }
}
