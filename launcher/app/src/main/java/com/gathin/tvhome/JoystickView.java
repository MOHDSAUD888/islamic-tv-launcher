package com.gathin.tvhome;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.View;

/**
 * The Live Satellite map's joystick, for the remote: OK takes hold of it, then the arrows move the map (the knob
 * leans the way it goes) until OK or Back lets go. Not held, the arrows move focus as usual.
 */
public class JoystickView extends View {

    interface Listener {
        /** One step: dx right, dy up. */
        void onMove(int dx, int dy);
    }

    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path chevron = new Path();
    private final float density;
    private Listener listener;
    private boolean engaged;
    private float leanX, leanY;
    private ValueAnimator settle;

    public JoystickView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        setFocusable(true);
        setClickable(true);
        ring.setStyle(Paint.Style.STROKE);
        knob.setShadowLayer(4 * density, 0, density, 0x80000000);
        setLayerType(LAYER_TYPE_SOFTWARE, null);   // the knob's shadow
    }

    void setListener(Listener l) {
        listener = l;
    }

    boolean isEngaged() {
        return engaged;
    }

    void release() {
        if (!engaged) return;
        engaged = false;
        invalidate();
    }

    @Override
    public boolean performClick() {
        engaged = !engaged;
        invalidate();
        return super.performClick();
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        if (!gainFocus) engaged = false;
        invalidate();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (engaged) {
            int dx = 0, dy = 0;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) dx = -1;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) dx = 1;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) dy = 1;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) dy = -1;
            if (dx != 0 || dy != 0) {
                if (listener != null) listener.onMove(dx, dy);
                lean(dx, -dy);
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    /** The knob leans towards the move and springs back. */
    private void lean(int dx, int dy) {
        if (settle != null) settle.cancel();
        float r = Math.min(getWidth(), getHeight()) / 2f * 0.38f;
        float fromX = dx * r, fromY = dy * r;
        settle = ValueAnimator.ofFloat(1f, 0f);
        settle.setDuration(260);
        settle.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            leanX = fromX * t;
            leanY = fromY * t;
            invalidate();
        });
        settle.start();
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) - 3 * density;
        base.setColor(engaged ? 0x4DFFFFFF : 0x33101418);
        c.drawCircle(cx, cy, r, base);
        ring.setStrokeWidth((isFocused() ? 2f : 1f) * density);
        ring.setColor(isFocused() ? 0xFFFFFFFF : 0x8CFFFFFF);
        c.drawCircle(cx, cy, r, ring);
        arrow.setColor(engaged ? 0xFFFFFFFF : 0x99FFFFFF);
        float a = r * 0.78f, s = r * 0.13f;
        for (int k = 0; k < 4; k++) {
            c.save();
            c.rotate(90 * k, cx, cy);
            chevron.rewind();
            chevron.moveTo(cx, cy - a - s);
            chevron.lineTo(cx + s * 1.3f, cy - a + s * 0.6f);
            chevron.lineTo(cx - s * 1.3f, cy - a + s * 0.6f);
            chevron.close();
            c.drawPath(chevron, arrow);
            c.restore();
        }
        knob.setColor(engaged ? 0xFFFFFFFF : 0xB3FFFFFF);
        c.drawCircle(cx + leanX, cy + leanY, r * 0.34f, knob);
    }
}
