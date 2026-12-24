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

/**
 * Tiny crisp vector Android / Apple badge drawn with Canvas paths so TV fonts never
 * show missing-glyph boxes and transparency works cleanly on both dark and yellow pills.
 */
final class PlatformBadgeDrawable extends Drawable {

    static final int ANDROID_GREEN = 0xFF3DDC84;
    static final int IOS_LIGHT = 0xFFF2F6FF;
    static final int DARK_INK = 0xFF0A1020;

    private final String platform;
    private final int color;
    private final int sizePx;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();

    PlatformBadgeDrawable(String platform, int color, int sizePx) {
        this.platform = platform != null ? platform : "";
        this.color = color;
        this.sizePx = Math.max(1, sizePx);
        setBounds(0, 0, this.sizePx, this.sizePx);
    }

    static int defaultColor(String platform, boolean onLightBackground) {
        if ("android".equals(platform)) {
            return onLightBackground ? 0xFF147A3F : ANDROID_GREEN;
        }
        if ("ios".equals(platform)) {
            return onLightBackground ? DARK_INK : IOS_LIGHT;
        }
        return onLightBackground ? DARK_INK : IOS_LIGHT;
    }

    @Override
    public int getIntrinsicWidth() {
        return sizePx;
    }

    @Override
    public int getIntrinsicHeight() {
        return sizePx;
    }

    @Override
    public void draw(@NonNull Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height());
        float left = b.left + (b.width() - s) * 0.5f;
        float top = b.top + (b.height() - s) * 0.5f;
        drawBadge(c, platform, left, top, s, color, paint.getAlpha(), paint, path, rf);
    }

    static void drawBadge(Canvas c, String platform, float left, float top, float size, int color, int alpha255) {
        if (size <= 0f || platform == null || platform.isEmpty()) return;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Path path = new Path();
        RectF rf = new RectF();
        drawBadge(c, platform, left, top, size, color, alpha255, p, path, rf);
    }

    private static void drawBadge(Canvas c, String platform, float left, float top, float s,
                                  int color, int alpha255, Paint p, Path path, RectF rf) {
        if (s <= 0f || platform.isEmpty()) return;
        int combinedAlpha = ((color >>> 24) * Math.max(0, Math.min(255, alpha255))) / 255;
        int drawColor = (combinedAlpha << 24) | (color & 0x00FFFFFF);

        c.save();
        c.translate(left, top);
        if ("android".equals(platform)) {
            drawAndroid(c, s, drawColor, p, path, rf);
        } else if ("ios".equals(platform)) {
            drawApple(c, s, drawColor, p, path);
        }
        c.restore();
    }

    /** Android bugdroid head with tilted antennae and even-odd transparent eye cutouts. */
    private static void drawAndroid(Canvas c, float s, int color, Paint p, Path path, RectF rf) {
        p.reset();
        p.setAntiAlias(true);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(Math.max(1.1f, s * 0.085f));
        c.drawLine(s * 0.31f, s * 0.36f, s * 0.19f, s * 0.15f, p);
        c.drawLine(s * 0.69f, s * 0.36f, s * 0.81f, s * 0.15f, p);

        p.setStyle(Paint.Style.FILL);
        path.reset();
        path.setFillType(Path.FillType.EVEN_ODD);
        rf.set(s * 0.12f, s * 0.30f, s * 0.88f, s * 1.12f);
        path.arcTo(rf, 180f, 180f, true);
        path.lineTo(s * 0.88f, s * 0.78f);
        path.lineTo(s * 0.12f, s * 0.78f);
        path.close();

        // Punch transparent eye holes via EVEN_ODD fill.
        float eyeR = s * 0.058f;
        path.addCircle(s * 0.34f, s * 0.56f, eyeR, Path.Direction.CW);
        path.addCircle(s * 0.66f, s * 0.56f, eyeR, Path.Direction.CW);
        c.drawPath(path, p);
    }

    /** Compact bitten-apple silhouette + leaf built purely from cubic Beziers (no fake cutout). */
    private static void drawApple(Canvas c, float s, int color, Paint p, Path path) {
        p.reset();
        p.setAntiAlias(true);
        p.setColor(color);
        p.setStyle(Paint.Style.FILL);

        // Leaf angled above the top dimple.
        path.reset();
        path.setFillType(Path.FillType.WINDING);
        path.moveTo(s * 0.50f, s * 0.27f);
        path.cubicTo(s * 0.50f, s * 0.14f, s * 0.60f, s * 0.06f, s * 0.72f, s * 0.06f);
        path.cubicTo(s * 0.72f, s * 0.18f, s * 0.62f, s * 0.27f, s * 0.50f, s * 0.27f);
        path.close();
        c.drawPath(path, p);

        // Apple body with concave bite on the right side.
        path.reset();
        path.moveTo(s * 0.50f, s * 0.34f);
        // Right upper lobe to bite top
        path.cubicTo(s * 0.60f, s * 0.28f, s * 0.79f, s * 0.29f, s * 0.84f, s * 0.42f);
        // Bite cutout (curves inward to the left)
        path.cubicTo(s * 0.71f, s * 0.48f, s * 0.71f, s * 0.64f, s * 0.85f, s * 0.69f);
        // Lower right down to bottom right foot
        path.cubicTo(s * 0.81f, s * 0.82f, s * 0.72f, s * 0.94f, s * 0.63f, s * 0.94f);
        // Bottom dimple
        path.cubicTo(s * 0.57f, s * 0.94f, s * 0.54f, s * 0.90f, s * 0.50f, s * 0.90f);
        path.cubicTo(s * 0.46f, s * 0.90f, s * 0.43f, s * 0.94f, s * 0.37f, s * 0.94f);
        // Lower left foot up left side
        path.cubicTo(s * 0.26f, s * 0.94f, s * 0.15f, s * 0.75f, s * 0.15f, s * 0.55f);
        // Left upper lobe back to top dimple
        path.cubicTo(s * 0.15f, s * 0.35f, s * 0.30f, s * 0.27f, s * 0.41f, s * 0.31f);
        path.cubicTo(s * 0.45f, s * 0.32f, s * 0.48f, s * 0.34f, s * 0.50f, s * 0.34f);
        path.close();
        c.drawPath(path, p);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
