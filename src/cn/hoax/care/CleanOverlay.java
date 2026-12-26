package cn.hoax.care;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Main-thread, in-activity modal. The worker supplies all displayed counts and outcomes. */
final class CleanOverlay extends FrameLayout {
    private final Orbit orbit;
    private final TextView title, detail, done, details;
    private final ScrollView description;
    private final Paint surface = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final RectF card = new RectF();
    private final float density;
    private float radius;
    private Shader paper;
    private boolean result;
    private TextView armed;
    private int armedKey, armedDevice;
    private long resultSince;
    Runnable onDismiss, onDetails;

    CleanOverlay(Context context) {
        super(context);
        density = MainActivity.density(context);
        setVisibility(GONE);
        setClickable(true);
        setSoundEffectsEnabled(false);
        setFocusableInTouchMode(true);
        setMotionEventSplittingEnabled(false);
        setBackgroundColor(0x990c1933);
        setWillNotDraw(false);

        orbit = new Orbit(context);
        title = label(context, 0xff16243d, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        detail = label(context, 0xff50617d, false);
        detail.setLineSpacing(0, 1.14f);
        description = new ScrollView(context);
        description.setFocusable(false);
        description.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        description.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        description.addView(detail, new LayoutParams(-1, -2));
        done = label(context, 0xffffffff, true);
        done.setText("完成");
        done.setGravity(Gravity.CENTER);
        done.setFocusable(true);
        done.setSoundEffectsEnabled(false);
        done.setBackground(buttonStates(0xff496cf1,0xff3150d1,0xff2144b5,0xff2f55c9));
        done.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View view) {
                if (result) dismiss();
            }
        });
        details=label(context,0xff2a4fc5,true);
        details.setText("系统详情");
        details.setGravity(Gravity.CENTER);
        details.setFocusable(true);
        details.setSoundEffectsEnabled(false);
        details.setBackground(buttonStates(0xffe5ecff,0xffdbe6ff,0xffc0d1ff,0xffbacdff));
        details.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View view) {
                if (result && onDetails!=null) onDetails.run();
            }
        });
        addView(orbit, new LayoutParams(1, 1));
        addView(title, new LayoutParams(1, 1));
        addView(description, new LayoutParams(1, 1));
        addView(details,new LayoutParams(1,1));
        addView(done, new LayoutParams(1, 1));
    }

    private static TextView label(Context c, int color, boolean bold) {
        TextView text = new TextView(c);
        text.setTextColor(color);
        text.setIncludeFontPadding(false);
        text.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return text;
    }

    private GradientDrawable button(int start, int end) {
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{start, end});
        bg.setCornerRadius(density * 17);
        return bg;
    }

    /** A dark outline plus light inset stays visible on both action colors, even while pressed. */
    private Drawable focusedButton(int start,int end) {
        int edge=Math.max(2,Math.round(2.5f*density)), gap=Math.max(1,Math.round(1.5f*density));
        GradientDrawable border=button(0xff122d65,0xff122d65);
        GradientDrawable inset=button(0xffffffff,0xffffffff);
        GradientDrawable face=button(start,end);
        inset.setCornerRadius(Math.max(0,17*density-edge));
        face.setCornerRadius(Math.max(0,17*density-edge-gap));
        LayerDrawable layers=new LayerDrawable(new Drawable[]{border,inset,face});
        layers.setLayerInset(1,edge,edge,edge,edge);
        layers.setLayerInset(2,edge+gap,edge+gap,edge+gap,edge+gap);
        return layers;
    }

    private StateListDrawable buttonStates(int start,int end,int pressStart,int pressEnd) {
        StateListDrawable states=new StateListDrawable();
        int focused=android.R.attr.state_focused, pressed=android.R.attr.state_pressed;
        states.addState(new int[]{focused,pressed},focusedButton(pressStart,pressEnd));
        states.addState(new int[]{focused},focusedButton(start,end));
        states.addState(new int[]{pressed},button(pressStart,pressEnd));
        states.addState(new int[0],button(start,end));
        return states;
    }

    private void releaseRemote() {
        if (armed!=null) armed.setPressed(false);
        armed=null;
    }

    /** Called before the activity's regular shortcuts. BACK and system keys remain with Android. */
    boolean handleRemote(KeyEvent event) {
        if (getVisibility()!=VISIBLE) return false;
        int key=event.getKeyCode(), action=event.getAction();
        boolean confirm=RemoteDialog.ok(key);
        if (!confirm && key!=KeyEvent.KEYCODE_DPAD_LEFT && key!=KeyEvent.KEYCODE_DPAD_RIGHT &&
                key!=KeyEvent.KEYCODE_DPAD_UP && key!=KeyEvent.KEYCODE_DPAD_DOWN &&
                key!=KeyEvent.KEYCODE_PAGE_UP && key!=KeyEvent.KEYCODE_PAGE_DOWN &&
                key!=KeyEvent.KEYCODE_TAB) return false;
        // A key held through the scan/result transition cannot dismiss the result.
        if (!result || event.getDownTime()<resultSince) return true;
        if (confirm) {
            if (action==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0 && armed==null) {
                TextView target=details.isFocused() && details.getVisibility()==VISIBLE ? details : done;
                if (!target.isFocused() && !target.requestFocusFromTouch()) return true;
                armed=target;
                armedKey=key;
                armedDevice=event.getDeviceId();
                armed.setPressed(true);
            } else if (action==KeyEvent.ACTION_UP && armed!=null &&
                    key==armedKey && event.getDeviceId()==armedDevice) {
                TextView target=armed;
                releaseRemote();
                if (!event.isCanceled() && target.isFocused() && target.isShown()) target.performClick();
            }
            return true;
        }
        if (action!=KeyEvent.ACTION_DOWN) return true;
        releaseRemote();
        if (key==KeyEvent.KEYCODE_DPAD_LEFT || key==KeyEvent.KEYCODE_DPAD_RIGHT ||
                key==KeyEvent.KEYCODE_TAB) {
            boolean left=key==KeyEvent.KEYCODE_DPAD_LEFT ||
                    (key==KeyEvent.KEYCODE_TAB && !details.isFocused());
            TextView target=left && details.getVisibility()==VISIBLE ? details : done;
            target.requestFocusFromTouch();
        } else {
            if (!details.isFocused() && !done.isFocused()) done.requestFocusFromTouch();
            boolean up=key==KeyEvent.KEYCODE_DPAD_UP || key==KeyEvent.KEYCODE_PAGE_UP;
            boolean page=key==KeyEvent.KEYCODE_PAGE_UP || key==KeyEvent.KEYCODE_PAGE_DOWN;
            int line=Math.max(1,detail.getLineHeight());
            int amount=page ? Math.max(line,description.getHeight()-line) : line;
            description.scrollBy(0,up ? -amount : amount);
        }
        return true;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked()==MotionEvent.ACTION_DOWN) releaseRemote();
        return super.dispatchTouchEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        if (!hasFocus) releaseRemote();
        super.onWindowFocusChanged(hasFocus);
    }

    void start(boolean scan, String heading, String message) {
        releaseRemote();
        result = false;
        done.animate().cancel();
        done.setVisibility(GONE);
        details.setVisibility(GONE);
        title.setText(heading);
        detail.setText(message);
        description.scrollTo(0, 0);
        orbit.start(scan);
        setVisibility(VISIBLE);
        requestFocus();
        requestLayout();
    }

    void update(String message, int completed, int total) {
        if (result || getVisibility() != VISIBLE) return;
        if (message != null && !TextUtils.equals(message, detail.getText())) {
            detail.setText(message);
            description.scrollTo(0, 0);
            requestLayout();
        }
        orbit.progress(completed, total);
    }

    void finish(boolean ok, String heading, String message, boolean showDetails) {
        if (getVisibility() != VISIBLE || result) return;
        releaseRemote();
        resultSince=SystemClock.uptimeMillis();
        result = true;
        title.setText(heading);
        detail.setText(message);
        description.scrollTo(0, 0);
        orbit.resolve(ok);
        details.setVisibility(showDetails?VISIBLE:GONE);
        done.setVisibility(VISIBLE);
        done.setAlpha(0f);
        done.setTranslationY(6 * density);
        done.animate().translationY(0).alpha(1f).setDuration(210).start();
        done.requestFocusFromTouch();
        requestLayout();
    }

    boolean isResult() { return result; }

    void dismiss() {
        if (getVisibility() != VISIBLE) return;
        releaseRemote();
        result = false;
        done.animate().cancel();
        orbit.stop();
        setVisibility(GONE);
        if (onDismiss != null) onDismiss.run();
    }

    @Override protected void onDetachedFromWindow() {
        releaseRemote();
        done.animate().cancel();
        orbit.stop();
        super.onDetachedFromWindow();
    }

    private static void place(View view, float x, float y, float w, float h) {
        LayoutParams lp = (LayoutParams) view.getLayoutParams();
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.leftMargin = Math.round(x);
        lp.topMargin = Math.round(y);
        lp.width = Math.max(1, Math.round(w));
        lp.height = Math.max(1, Math.round(h));
    }

    private static void size(TextView label, float pixels) {
        if (Math.abs(label.getTextSize() - pixels) > .1f)
            label.setTextSize(TypedValue.COMPLEX_UNIT_PX, pixels);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec), h = MeasureSpec.getSize(heightSpec);
        boolean wide = w > h * 1.13f;
        float edge = Math.min(24 * density, Math.min(w, h) * .048f);
        float cw = Math.min(w - 2 * edge, density * (wide ? 626 : 386));
        float ch = Math.min(h - 2 * edge, density * (wide ? 294 : 454));
        float left = (w - cw) * .5f, top = (h - ch) * .5f;
        if (card.left != left || card.top != top || card.right != left + cw || card.bottom != top + ch) {
            card.set(left, top, left + cw, top + ch);
            radius = Math.min(32 * density, Math.min(cw, ch) * .11f);
            paper = new LinearGradient(left, top, card.right, card.bottom,
                    new int[]{0xffedf4ff, 0xffffffff, 0xfff7fffc}, null, Shader.TileMode.CLAMP);
        }
        float unit = Math.min(1.12f * density, Math.min(cw / (wide ? 454 : 286), ch / (wide ? 220 : 350)));
        float pad = Math.min(26 * density, Math.min(cw * .078f, ch * .093f));
        float orb = Math.min(cw * (wide ? .435f : .76f), ch * (wide ? .945f : .48f));
        float tx = wide ? left + cw * .454f : left + pad;
        float tw = card.right - pad - tx;
        float buttonH = Math.min(54 * density, Math.max(46 * unit, Math.min(48 * density, ch * .204f)));
        int gravity = wide ? Gravity.LEFT : Gravity.CENTER_HORIZONTAL;
        title.setGravity(gravity | Gravity.CENTER_VERTICAL);
        detail.setGravity(gravity | Gravity.TOP);
        size(title, 23.5f * unit);
        size(detail, 15.5f * unit);
        size(done, 17 * unit);

        // Measure real wrapped text. Long result details scroll without displacing the button.
        float end = card.bottom - pad;
        int exact = MeasureSpec.makeMeasureSpec(Math.max(1, Math.round(tw)), MeasureSpec.EXACTLY);
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        title.measure(exact, free);
        detail.measure(exact, free);
        float th = title.getMeasuredHeight(), gap = detail.length() == 0 ? 0 : 9 * unit;
        float action = result ? buttonH + 20 * unit : 0;
        if (!wide) {
            float reserve = Math.min(detail.getMeasuredHeight(), 50 * unit);
            float room = ch - 1.45f * pad - 3 * unit - th - gap - reserve - action;
            orb = Math.max(ch * .24f, Math.min(orb, room));
        }
        float ox = wide ? left + cw * .234f : card.centerX();
        float oy = wide ? card.centerY() : top + pad * .45f + orb * .5f;
        place(orbit, ox - orb * .5f, oy - orb * .5f, orb, orb);
        float start = wide ? top + pad : oy + orb * .5f + 3 * unit;
        float dh = Math.max(0, Math.min(detail.getMeasuredHeight(), end - start - th - gap - action));
        float ty = start + Math.max(0, (end - start - th - gap - dh - action) * .5f);
        place(title, tx, ty, tw, th);
        place(description, tx, ty + th + gap, tw, dh);
        float by=wide ? ty + th + gap + dh + 20 * unit : end-buttonH;
        float extra=details.getVisibility()==VISIBLE ? tw*.58f : 0;
        if (extra>0) {
            size(details,Math.min(16*unit,(extra-9*unit)/4.6f));
            place(details,tx,by,extra-9*unit,buttonH);
        }
        place(done,tx+extra,by,tw-extra,buttonH);
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override protected void onDraw(Canvas canvas) {
        surface.setShader(paper);
        canvas.drawRoundRect(card, radius, radius, surface);
    }

    /** One small animated view, rendered in a 240-unit square, with no bitmap layers. */
    private static final class Orbit extends View {
        private static final int COUNT = 34;
        private static final long SETTLE = 860L;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final RectF rim = new RectF(-76, -76, 76, 76);
        private final Path star = new Path();
        private final Shader haze = new RadialGradient(0, 0, 118,
                new int[]{0x613e77ff, 0x2b5b97ff, 0x154eeac7, 0x0076b9ff},
                new float[]{0, .41f, .7f, 1}, Shader.TileMode.CLAMP);
        private final Shader ring = new LinearGradient(-65, -56, 55, 76,
                new int[]{0xff3458ec, 0xff398dff, 0xff32cfbc}, null, Shader.TileMode.CLAMP);
        private final Shader blue = new LinearGradient(-32, -40, 25, 48,
                0xff6195ff, 0xff334edc, Shader.TileMode.CLAMP);
        private final Shader mint = new LinearGradient(-30, -32, 26, 45,
                0xff2ddbb3, 0xff00967f, Shader.TileMode.CLAMP);
        private final Shader amber = new LinearGradient(-30, -32, 26, 45,
                0xfff5a247, 0xffdd6644, Shader.TileMode.CLAMP);
        private long began, finished;
        private boolean scan, active, resolved, success, posted;
        private int lastDone = -1, lastTotal = -1;
        private String count;
        private float ratio, countSize;
        private final Runnable frame = new Runnable() {
            @Override public void run() {
                posted = false;
                if (active && isShown()) invalidate();
            }
        };

        Orbit(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.CENTER);
            star.moveTo(0, -20);
            star.quadTo(2, -2.2f, 18.2f, 0);
            star.quadTo(2, 2.2f, 0, 20);
            star.quadTo(-2, 2.2f, -18.2f, 0);
            star.quadTo(-2, -2.2f, 0, -20);
            star.close();
        }

        void start(boolean scanning) {
            stop();
            scan = scanning;
            active = true;
            resolved = false;
            count = null;
            lastDone = lastTotal = -1;
            began = SystemClock.uptimeMillis();
            invalidate();
        }

        void progress(int done, int total) {
            if (lastDone == done && lastTotal == total) return;
            lastDone = done;
            lastTotal = total;
            if (done >= 0 && total > 0 && done <= total) {
                ratio = done / (float) total;
                count = done + " / " + total;
                p.setTextSize(23);
                countSize = Math.min(23, 23 * 74 / Math.max(1, p.measureText(count)));
            } else count = null;
            invalidate();
        }

        void resolve(boolean ok) {
            success = ok;
            resolved = true;
            finished = SystemClock.uptimeMillis();
            invalidate();
        }

        void stop() {
            active = false;
            cancelFrame();
        }

        private void cancelFrame() {
            removeCallbacks(frame);
            posted = false;
        }

        @Override public void onWindowFocusChanged(boolean focused) {
            super.onWindowFocusChanged(focused);
            if (!focused) cancelFrame();
            else if (active) invalidate();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility != VISIBLE) cancelFrame();
            else if (active) invalidate();
        }

        private static float unit(float f) { return Math.max(0, Math.min(1, f)); }
        private static float ease(float t) { return 1 - (1 - t) * (1 - t); }

        private void circle(Canvas c, float r, Shader shader, int alpha) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(shader);
            p.setAlpha(alpha);
            c.drawCircle(0, 0, r, p);
            p.setShader(null);
        }

        private void dot(Canvas c, float x, float y, float r, int color, int alpha) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            if (r > 1.8f) {
                p.setAlpha(alpha / 6);
                c.drawCircle(x, y, 2.5f * r, p);
            }
            p.setAlpha(alpha);
            c.drawCircle(x, y, r, p);
        }

        private void glint(Canvas c, float x, float y, float size, int color, int alpha) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            p.setAlpha(alpha);
            c.save();
            c.translate(x, y);
            c.scale(size / 20, size / 20);
            c.drawPath(star, p);
            c.restore();
        }

        private void particles(Canvas c, float t, float fade) {
            for (int i = 0; i < COUNT; i++) {
                float u = (i * .618034f + t * (.28f + .052f * (i % 5))) % 1;
                float r = scan ? 55 + 49 * u : 106 - 62 * u * u;
                double angle = i * 2.39996 + t * .46 + (scan ? .4 : 1.5) * u * u;
                float x = r * (float) Math.cos(angle), y = r * (float) Math.sin(angle);
                int alpha = (int) (fade * 210 * unit(Math.min(u, 1 - u) * 5));
                int color = i % 3 == 0 ? 0xff00b797 : 0xff467aff;
                if (i % 9 == 0) glint(c, x, y, 5.8f, color, alpha);
                else dot(c, x, y, 1.05f + .47f * (i % 4), color, alpha);
            }
        }

        private void working(Canvas c, float t, float fade) {
            particles(c, t, fade);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.3f);
            p.setColor(0xff4a84f8);
            p.setAlpha((int) (fade * 60));
            c.drawCircle(0, 0, 94, p);
            float phase = t * .68f % 1;
            p.setAlpha((int) (fade * 115 * phase * (1 - phase) * 4));
            c.drawCircle(0, 0, scan ? 48 + 61 * phase : 109 - 61 * phase, p);
            p.setStrokeWidth(6.5f);
            p.setColor(0xff719afd);
            p.setAlpha((int) (fade * 45));
            c.drawOval(rim, p);
            p.setShader(ring);
            p.setAlpha((int) (fade * 255));
            if (count == null) {
                float angle = (t * 154) % 360;
                c.drawArc(rim, angle, 112, false, p);
                c.drawArc(rim, angle + 171, 65, false, p);
            } else if (ratio > 0) {
                c.drawArc(rim, -90, 360 * ratio, false, p);
            }
            p.setShader(null);
        }

        private void glyph(Canvas c, int alpha) {
            p.setColor(0xffffffff);
            p.setAlpha(alpha);
            if (count != null) {
                p.setStyle(Paint.Style.FILL);
                p.setTextSize(countSize);
                c.drawText(count, 0, -(p.ascent() + p.descent()) * .5f, p);
            } else if (scan) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(5.5f);
                c.drawCircle(-4, -4, 14.5f, p);
                c.drawLine(7, 7, 19, 19, p);
            } else {
                glint(c, -4, 2, 20, 0xffffffff, alpha);
                glint(c, 14, -14, 8, 0xffffffff, alpha);
            }
        }

        private void burst(Canvas c, float t) {
            float out = ease(t);
            int color = success ? 0xff19c4a1 : 0xffde8344;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4 - 2.5f * out);
            p.setColor(color);
            p.setAlpha((int) (145 * (1 - t)));
            c.drawCircle(0, 0, 50 + 58 * out, p);
            if (!success) return;
            for (int i = 0; i < 16; i++) {
                double a = i * 2.39996 + .28 * out;
                float r = 40 + out * (46 + 8 * (i % 4));
                float x = r * (float) Math.cos(a), y = r * (float) Math.sin(a);
                int ink = i % 2 == 0 ? color : 0xff5081f4;
                int alpha = (int) (252 * (1 - t * t));
                if (i % 3 == 0) glint(c, x, y, 8 - 4 * out, ink, alpha);
                else dot(c, x, y, 3.5f - 2 * out, ink, alpha);
            }
        }

        private void outcome(Canvas c, float t) {
            float stroke = ease(unit((t - .12f) * 2.6f));
            p.setColor(0xffffffff);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(6);
            if (success) {
                float first = unit(stroke * 2.7f), second = unit((stroke - .37f) / .63f);
                if (first > 0) c.drawLine(-17, 0, -17 + 12 * first, 12 * first, p);
                if (second > 0) c.drawLine(-5, 12, -5 + 24 * second, 12 - 26 * second, p);
            } else if (stroke > 0) {
                c.drawLine(0, -15, 0, -15 + stroke * 18, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(0, 15, 3.25f * stroke, p);
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            if (!active) return;
            long now = SystemClock.uptimeMillis();
            float t = ((now - began) % 600000L) * .001f;
            float f = resolved ? unit((now - finished) / (float) SETTLE) : 0;
            float opacity = resolved ? unit(1 - f * 4) : 1;
            canvas.save();
            canvas.scale(getWidth() / 240f, getHeight() / 240f);
            canvas.translate(120, 120);
            circle(canvas, 118, haze, 255);
            if (opacity > 0) working(canvas, t, opacity);
            if (resolved) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.2f);
                p.setColor(success ? 0xff1fc5a1 : 0xffed9866);
                p.setAlpha((int) (78 * (1 - opacity)));
                canvas.drawCircle(0, 0, 72, p);
                if (f < 1) burst(canvas, f);
            }
            float swell = resolved ? 1 + .11f * (float) Math.sin(Math.PI * unit(f * 2.8f))
                    : 1 + .025f * (float) Math.sin(t * 3.5f);
            canvas.scale(swell, swell);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xe8ffffff);
            canvas.drawCircle(0, 0, 50, p);
            if (opacity > 0) circle(canvas, 46, blue, 255);
            if (resolved) circle(canvas, 46, success ? mint : amber, (int) (255 * (1 - opacity)));
            if (opacity > 0) glyph(canvas, (int) (255 * opacity));
            if (resolved) outcome(canvas, f);
            canvas.restore();
            if ((!resolved || f < 1) && !posted && hasWindowFocus() && getWindowVisibility() == VISIBLE)
                posted = postDelayed(frame, 33);
        }
    }
}
