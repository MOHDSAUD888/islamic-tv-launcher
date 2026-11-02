package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** A weather symbol drawn with shapes (Weather.kind), sun or moon by day or night. Scales to its bounds. */
final class WeatherIcon extends Drawable {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private int kind;
    private boolean day = true;

    void set(int kind, boolean day) {
        this.kind = kind;
        this.day = day;
        invalidateSelf();
    }

    @Override
    public void draw(@NonNull Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height());
        c.save();
        c.translate(b.left + (b.width() - s) / 2f, b.top + (b.height() - s) / 2f);
        c.scale(s / 100f, s / 100f);
        switch (kind) {
            case 0:
                if (day) sun(c, 50, 50, 22);
                else moon(c, 50, 50, 26);
                break;
            case 1:
                if (day) sun(c, 36, 36, 17);
                else moon(c, 36, 36, 19);
                cloud(c, 56, 60, 1f, 0xFFF2F6FF);
                break;
            case 3:
                cloud(c, 50, 44, 1f, 0xFFD5DCE8);
                fog(c);
                break;
            case 4:
                cloud(c, 50, 42, 1f, 0xFFDDE4F0);
                drops(c, 0xFF7CC4FF);
                break;
            case 5:
                cloud(c, 50, 40, 1f, 0xFFB8C2D4);
                bolt(c);
                break;
            case 6:
                cloud(c, 50, 42, 1f, 0xFFF2F6FF);
                flakes(c);
                break;
            default:
                cloud(c, 50, 52, 1.1f, 0xFFE6ECF6);
                break;
        }
        c.restore();
    }

    private void sun(Canvas c, float x, float y, float r) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(x, y, r * 2.1f, new int[]{0x66FFC940, 0x00FFC940}, null, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r * 2.1f, p);
        p.setShader(new LinearGradient(x - r, y - r, x + r, y + r, 0xFFFFE27A, 0xFFFF9F1C, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, p);
        p.setShader(null);
    }

    private void moon(Canvas c, float x, float y, float r) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(x, y, r * 1.9f, new int[]{0x40BFD4FF, 0x00BFD4FF}, null, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r * 1.9f, p);
        p.setShader(null);
        path.reset();
        path.addCircle(x, y, r, Path.Direction.CW);
        Path cut = new Path();
        cut.addCircle(x + r * 0.55f, y - r * 0.35f, r * 0.85f, Path.Direction.CW);
        path.op(cut, Path.Op.DIFFERENCE);
        p.setShader(new LinearGradient(x - r, y - r, x + r, y + r, 0xFFF5F2E8, 0xFFC9CFE0, Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        p.setShader(null);
    }

    private void cloud(Canvas c, float x, float y, float k, int color) {
        p.setStyle(Paint.Style.FILL);
        path.reset();
        path.addCircle(x - 16 * k, y + 4 * k, 13 * k, Path.Direction.CW);
        path.addCircle(x + 2 * k, y - 6 * k, 18 * k, Path.Direction.CW);
        path.addCircle(x + 20 * k, y + 4 * k, 13 * k, Path.Direction.CW);
        path.addRoundRect(x - 29 * k, y + 2 * k, x + 33 * k, y + 17 * k, 8 * k, 8 * k, Path.Direction.CW);
        p.setShader(new LinearGradient(0, y - 24 * k, 0, y + 17 * k, color, (color & 0x00FFFFFF) | 0xB0000000,
                Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        p.setShader(null);
    }

    private void drops(Canvas c, int color) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(4.5f);
        p.setColor(color);
        for (int i = 0; i < 4; i++) {
            float x = 30 + i * 13;
            c.drawLine(x, 66, x - 4, 80, p);
        }
    }

    private void bolt(Canvas c) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFD84A);
        path.reset();
        path.moveTo(54, 52);
        path.lineTo(40, 74);
        path.lineTo(50, 74);
        path.lineTo(44, 92);
        path.lineTo(62, 66);
        path.lineTo(52, 66);
        path.lineTo(58, 52);
        path.close();
        c.drawPath(path, p);
    }

    private void flakes(Canvas c) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        for (int i = 0; i < 4; i++) c.drawCircle(30 + i * 13, 72 + (i % 2) * 8, 3.5f, p);
    }

    private void fog(Canvas c) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(4.5f);
        p.setColor(0xCCDDE4F0);
        c.drawLine(24, 70, 76, 70, p);
        c.drawLine(32, 80, 70, 80, p);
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
