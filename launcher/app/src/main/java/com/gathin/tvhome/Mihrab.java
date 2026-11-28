package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * A mihrab: a pointed arch of night-blue glass with a gold edge, a fainter gold line inside it and a crescent on its
 * point. The masjid board's next prayer stands in it. The top 22dp of the bounds hold the crescent.
 */
final class Mihrab extends Drawable {

    private final float d;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            gold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outer = new Path(), inner = new Path(), crescent = new Path();
    private float apexX, apexY;

    Mihrab(float density) {
        d = density;
        line.setStyle(Paint.Style.STROKE);
        gold.setColor(IslamicArt.GOLD);
    }

    @Override
    protected void onBoundsChange(Rect b) {
        apexX = b.exactCenterX();
        apexY = b.top + 22 * d;
        float in = 7 * d;
        arch(outer, b.left + d, apexY, b.right - d, b.bottom - d);
        arch(inner, b.left + in, apexY + in, b.right - in, b.bottom - in);
        fill.setShader(new LinearGradient(0, b.top, 0, b.bottom, 0xE6122247, 0xE6070F26, Shader.TileMode.CLAMP));
        Path cut = new Path();
        cut.addCircle(apexX + 3.5f * d, apexY - 15.5f * d, 6 * d, Path.Direction.CW);
        crescent.rewind();
        crescent.addCircle(apexX, apexY - 14 * d, 7 * d, Path.Direction.CW);
        crescent.op(cut, Path.Op.DIFFERENCE);
    }

    /** Straight sides up to the shoulders, then two curves that meet in a point at apex. */
    private static void arch(Path p, float left, float apex, float right, float bottom) {
        float w = right - left, cx = (left + right) / 2, shoulder = apex + w * 0.5f;
        p.rewind();
        p.moveTo(left, bottom);
        p.lineTo(left, shoulder);
        p.cubicTo(left, shoulder - w * 0.3f, cx - w * 0.1f, apex + w * 0.12f, cx, apex);
        p.cubicTo(cx + w * 0.1f, apex + w * 0.12f, right, shoulder - w * 0.3f, right, shoulder);
        p.lineTo(right, bottom);
        p.close();
    }

    @Override
    public void draw(Canvas c) {
        c.drawPath(outer, fill);
        line.setColor(IslamicArt.GOLD);
        line.setStrokeWidth(2 * d);
        c.drawPath(outer, line);
        c.drawLine(apexX, apexY, apexX, apexY - 7 * d, line);
        c.drawPath(crescent, gold);
        line.setColor(0x80E8C36A);
        line.setStrokeWidth(d);
        c.drawPath(inner, line);
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
