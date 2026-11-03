package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/** A vertical container drawn as a liquid glass card (LiquidGlass.Painter) behind its children. */
public class GlassPanel extends LinearLayout {

    private final LiquidGlass.Painter painter;
    private final RectF rect = new RectF();
    private final float radius;
    /** A dark tint over the glass, or null: keeps white text readable over a bright backdrop. */
    private Paint shade;

    public GlassPanel(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        painter = new LiquidGlass.Painter(density, 0.55f);
        radius = 18 * density;
        setWillNotDraw(false);
    }

    /** Tints the glass with this colour (its alpha is how dark), over the glass and under the content. */
    void setShade(int color) {
        shade = new Paint(Paint.ANTI_ALIAS_FLAG);
        shade.setColor(color);
        invalidate();
    }

    /** The blurred scene behind this card, made from a picture the size of the screen. */
    void setBackdrop(Bitmap blurred, int screenW, int screenH) {
        painter.useBackdrop(blurred, screenW, screenH);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        rect.set(0, 0, getWidth(), getHeight());
        painter.draw(canvas, this, rect, radius);
        if (shade != null) canvas.drawRoundRect(rect, radius, radius, shade);
        super.onDraw(canvas);
    }
}
