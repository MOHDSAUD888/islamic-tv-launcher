package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** The tropical cyclone symbol (two curved arms round an eye) in the storm's alert colour; turned by its view. */
final class CycloneIcon extends Drawable {

    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arm = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eye = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int color;

    CycloneIcon(int color) {
        this.color = color;
        arm.setColor(color);
        arm.setShadowLayer(4, 0, 0, 0xCC000000);
        eye.setColor(0xFFFFFFFF);
    }

    @Override
    public void draw(@NonNull Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height()) / 100f;
        c.save();
        c.translate(b.exactCenterX(), b.exactCenterY());
        c.scale(s, s);
        glow.setShader(new RadialGradient(0, 0, 50, new int[]{(color & 0xFFFFFF) | 0x80000000, color & 0xFFFFFF},
                null, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, 50, glow);
        // Two comma-shaped arms, point-symmetric: northern hemisphere storms turn anticlockwise.
        for (int k = 0; k < 2; k++) {
            c.save();
            c.rotate(k * 180);
            path.reset();
            path.moveTo(0, -14);
            path.cubicTo(18, -16, 32, -6, 36, 14);
            path.cubicTo(26, 2, 14, -2, 4, 0);
            path.close();
            c.drawPath(path, arm);
            c.restore();
        }
        c.drawCircle(0, 0, 15, arm);
        c.drawCircle(0, 0, 6.5f, eye);
        c.restore();
    }

    @Override
    public void setAlpha(int alpha) {
        arm.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        arm.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
