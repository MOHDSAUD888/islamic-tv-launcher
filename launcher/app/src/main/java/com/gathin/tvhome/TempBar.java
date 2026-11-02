package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** One day's low-to-high range as a rounded bar, placed within the whole forecast's range (Zoom Earth style). */
final class TempBar extends View {

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private double min, max, lo, hi;

    TempBar(Context context) {
        super(context);
        track.setColor(0x1FFFFFFF);
    }

    /** This day's lo..hi inside the forecast's min..max. */
    void set(double lo, double hi, double min, double max) {
        this.lo = lo;
        this.hi = hi;
        this.min = min;
        this.max = Math.max(max, min + 1);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float h = getHeight(), w = getWidth(), r = h / 2f;
        rect.set(0, 0, w, h);
        c.drawRoundRect(rect, r, r, track);
        float a = (float) ((lo - min) / (max - min)) * w, b = (float) ((hi - min) / (max - min)) * w;
        rect.set(Math.max(0, a), 0, Math.max(a + h, Math.min(w, b)), h);
        bar.setShader(new LinearGradient(rect.left, 0, rect.right, 0, 0xFFFFE08A, 0xFFFFA43A, Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, r, r, bar);
    }
}
