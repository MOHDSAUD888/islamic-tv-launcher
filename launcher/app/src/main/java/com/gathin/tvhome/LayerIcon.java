package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** The Map Layers menu's line icons, one per SatLayers key, in the given colour. */
final class LayerIcon extends Drawable {

    private final String key;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();

    LayerIcon(String key) {
        this.key = key;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(0xFFFFFFFF);
    }

    void setColor(int color) {
        p.setColor(color);
        invalidateSelf();
    }

    @Override
    public void draw(@NonNull Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height()) / 24f;
        c.save();
        c.translate(b.left + (b.width() - 24 * s) / 2, b.top + (b.height() - 24 * s) / 2);
        c.scale(s, s);
        p.setStrokeWidth(1.8f);
        p.setStyle(Paint.Style.STROKE);
        switch (key) {
            case SatLayers.RADAR:
                // A dish with signal arcs.
                c.drawCircle(8, 16, 2, p);
                r.set(4, 4, 20, 20);
                c.drawArc(r, -80, 70, false, p);
                r.set(0, 0, 24, 24);
                c.drawArc(r, -80, 70, false, p);
                c.drawLine(8, 16, 15, 9, p);
                break;
            case SatLayers.WIND:
                path.reset();
                path.moveTo(3, 8);
                path.lineTo(15, 8);
                path.cubicTo(19, 8, 19, 3, 15, 3);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(3, 13);
                path.lineTo(19, 13);
                path.cubicTo(23, 13, 23, 19, 19, 19);
                c.drawPath(path, p);
                c.drawLine(3, 18, 12, 18, p);
                break;
            case SatLayers.FIRES:
                path.reset();
                path.moveTo(12, 3);
                path.cubicTo(16, 8, 19, 11, 19, 15);
                path.cubicTo(19, 19, 16, 21, 12, 21);
                path.cubicTo(8, 21, 5, 19, 5, 15);
                path.cubicTo(5, 12, 8, 11, 9, 8);
                path.cubicTo(11, 10, 11, 12, 12, 13);
                path.cubicTo(13, 10, 13, 6, 12, 3);
                c.drawPath(path, p);
                break;
            case SatLayers.HEAT:
                c.drawCircle(12, 12, 4, p);
                for (int k = 0; k < 8; k++) {
                    double a = Math.PI * k / 4;
                    c.drawLine((float) (12 + 7 * Math.cos(a)), (float) (12 + 7 * Math.sin(a)),
                            (float) (12 + 10 * Math.cos(a)), (float) (12 + 10 * Math.sin(a)), p);
                }
                break;
            case SatLayers.STORMS:
                c.drawCircle(12, 12, 3, p);
                path.reset();
                path.moveTo(12, 6);
                path.cubicTo(17, 5, 21, 8, 21, 13);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(12, 18);
                path.cubicTo(7, 19, 3, 16, 3, 11);
                c.drawPath(path, p);
                break;
            case SatLayers.TEMPS:
                r.set(2, 6, 22, 18);
                c.drawRoundRect(r, 6, 6, p);
                p.setStyle(Paint.Style.FILL);
                p.setTextSize(8);
                p.setFakeBoldText(true);
                c.drawText("10°", 6, 15, p);
                p.setFakeBoldText(false);
                break;
            default:
                // Grid.
                for (int k = 0; k < 3; k++) {
                    float v = 5 + k * 7;
                    c.drawLine(v, 3, v, 21, p);
                    c.drawLine(3, v, 21, v, p);
                }
                break;
        }
        c.restore();
    }

    @Override
    public void setAlpha(int alpha) {
        p.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        p.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
