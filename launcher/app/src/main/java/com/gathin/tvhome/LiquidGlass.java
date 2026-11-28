package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Liquid glass without RenderEffect (Android 12+; this TV is on 11): the backdrop behind Home is static between
 * renders, so a small blurred, slightly saturated copy of it is made once and every glass surface draws its own
 * window onto that copy, lined up with the screen. On top of the blur go a faint white body, a top sheen and a
 * lens rim that catches light on the upper-left and lower-right edges, which is what reads as liquid.
 * Main thread only.
 */
final class LiquidGlass {

    /** The blur is this many times smaller than the screen; bilinear filtering smooths it back up. */
    static final int SCALE = 8;

    private static Bitmap backdrop;
    private static int screenW, screenH;
    /** Weak, so a Home that was recreated (settings changed) is not kept alive by its old views. */
    private static final List<WeakReference<View>> surfaces = new ArrayList<>();
    private static final int[] loc = new int[2];

    private LiquidGlass() {
    }

    /** A new backdrop (the full-screen picture behind Home); every surface redraws over it. */
    static void setBackdrop(Bitmap screen) {
        Bitmap old = backdrop;
        screenW = screen.getWidth();
        screenH = screen.getHeight();
        backdrop = blur(screen);
        if (old != null && old != backdrop) old.recycle();
        for (Iterator<WeakReference<View>> it = surfaces.iterator(); it.hasNext(); ) {
            View v = it.next().get();
            if (v == null) it.remove();
            else v.invalidate();
        }
    }

    static boolean ready() {
        return backdrop != null;
    }

    /** A view whose drawing uses the backdrop, so it is redrawn when the backdrop changes. */
    static void register(View v) {
        for (Iterator<WeakReference<View>> it = surfaces.iterator(); it.hasNext(); ) {
            View known = it.next().get();
            if (known == v) return;
            if (known == null) it.remove();
        }
        surfaces.add(new WeakReference<>(v));
    }

    static void unregister(View v) {
        for (Iterator<WeakReference<View>> it = surfaces.iterator(); it.hasNext(); ) {
            View known = it.next().get();
            if (known == null || known == v) it.remove();
        }
    }

    /** Downscale, three box-blur passes, then a saturation and brightness lift so colour glows through. */
    static Bitmap blur(Bitmap src) {
        int w = Math.max(1, src.getWidth() / SCALE), h = Math.max(1, src.getHeight() / SCALE);
        Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        if (small != src) small.recycle();
        int[] tmp = new int[w * h];
        for (int pass = 0; pass < 3; pass++) {
            box(px, tmp, w, h, 3, true);
            box(tmp, px, w, h, 3, false);
        }
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            float r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
            float l = 0.299f * r + 0.587f * g + 0.114f * b;
            r = (l + (r - l) * 1.45f) * 1.08f + 6;
            g = (l + (g - l) * 1.45f) * 1.08f + 6;
            b = (l + (b - l) * 1.45f) * 1.08f + 8;
            px[i] = 0xFF000000 | clamp(r) << 16 | clamp(g) << 8 | clamp(b);
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    private static void box(int[] in, int[] out, int w, int h, int r, boolean horizontal) {
        int len = horizontal ? w : h, lines = horizontal ? h : w;
        int div = 2 * r + 1;
        for (int line = 0; line < lines; line++) {
            int sr = 0, sg = 0, sb = 0;
            for (int k = -r; k <= r; k++) {
                int c = in[index(line, Math.min(len - 1, Math.max(0, k)), w, horizontal)];
                sr += (c >> 16) & 0xFF;
                sg += (c >> 8) & 0xFF;
                sb += c & 0xFF;
            }
            for (int k = 0; k < len; k++) {
                out[index(line, k, w, horizontal)] = 0xFF000000 | (sr / div) << 16 | (sg / div) << 8 | (sb / div);
                int add = in[index(line, Math.min(len - 1, k + r + 1), w, horizontal)];
                int sub = in[index(line, Math.max(0, k - r), w, horizontal)];
                sr += ((add >> 16) & 0xFF) - ((sub >> 16) & 0xFF);
                sg += ((add >> 8) & 0xFF) - ((sub >> 8) & 0xFF);
                sb += (add & 0xFF) - (sub & 0xFF);
            }
        }
    }

    private static int index(int line, int k, int w, boolean horizontal) {
        return horizontal ? line * w + k : k * w + line;
    }

    private static int clamp(float v) {
        return v <= 0 ? 0 : v >= 255 ? 255 : (int) v;
    }

    /** Draws one glass shape: the view's window onto the blur, body, sheen and lens rim. */
    static final class Painter {
        private final float density;
        private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hairline = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix matrix = new Matrix();
        private final RectF inner = new RectF();
        private Bitmap shaderFor;
        private BitmapShader shader;
        private float madeTop = Float.NaN, madeBottom, madeLeft, madeRight;
        /** 0..1: how strongly the white body tints the blur (pills a little more than the large dock band). */
        private final float tint;
        /** A backdrop of this painter's own (the screensaver's scene) instead of Home's shared one. */
        private Bitmap own;
        private int ownW, ownH;

        /** Use this already blurred backdrop, made from a screenW x screenH picture, instead of Home's. */
        void useBackdrop(Bitmap blurred, int screenW, int screenH) {
            own = blurred;
            ownW = screenW;
            ownH = screenH;
        }

        Painter(float density, float tint) {
            this.density = density;
            this.tint = tint;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(1.6f * density);
            hairline.setStyle(Paint.Style.STROKE);
            hairline.setStrokeWidth(Math.max(1f, 0.8f * density));
            hairline.setColor(0x33000000);
        }

        /**
         * @param host the view whose canvas this is (its screen position lines the blur up with the backdrop).
         * @param rect the shape in the host's coordinates.
         */
        void draw(Canvas c, View host, RectF rect, float radius) {
            if (rect.top != madeTop || rect.bottom != madeBottom || rect.left != madeLeft || rect.right != madeRight) {
                body.setShader(new LinearGradient(0, rect.top, 0, rect.bottom,
                        alpha(0x30, tint), alpha(0x0E, tint), Shader.TileMode.CLAMP));
                sheen.setShader(new LinearGradient(0, rect.top, 0, rect.top + rect.height() * 0.55f,
                        0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                // Light enters at the upper left and leaves at the lower right; the sides in between stay dim.
                rim.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                        new int[]{0xD9FFFFFF, 0x26FFFFFF, 0x14FFFFFF, 0x80FFFFFF},
                        new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
                madeTop = rect.top;
                madeBottom = rect.bottom;
                madeLeft = rect.left;
                madeRight = rect.right;
            }
            Bitmap src = own != null ? own : backdrop;
            if (src != null && !src.isRecycled()) {
                if (shaderFor != src) {
                    shader = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    shaderFor = src;
                }
                host.getLocationOnScreen(loc);
                int fullW = own != null ? ownW : screenW, fullH = own != null ? ownH : screenH;
                float sx = fullW / (float) src.getWidth(), sy = fullH / (float) src.getHeight();
                matrix.setScale(sx, sy);
                matrix.postTranslate(-loc[0], -loc[1]);
                shader.setLocalMatrix(matrix);
                back.setShader(shader);
                c.drawRoundRect(rect, radius, radius, back);
            }
            c.drawRoundRect(rect, radius, radius, body);
            c.save();
            c.clipRect(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.55f);
            c.drawRoundRect(rect, radius, radius, sheen);
            c.restore();
            float in = rim.getStrokeWidth() / 2;
            inner.set(rect.left + in, rect.top + in, rect.right - in, rect.bottom - in);
            c.drawRoundRect(inner, radius - in, radius - in, rim);
            c.drawRoundRect(rect, radius, radius, hairline);
        }

        private static int alpha(int base, float tint) {
            return Math.min(255, Math.round(base * (0.5f + tint))) << 24 | 0xFFFFFF;
        }
    }

    /** A pill's unfocused background: liquid glass with fully rounded ends. */
    static final class PillDrawable extends Drawable {
        private final View host;
        private final Painter painter;
        private final RectF rect = new RectF();

        PillDrawable(View host, float density) {
            this.host = host;
            this.painter = new Painter(density, 0.8f);
            register(host);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            rect.set(b);
            painter.draw(canvas, host, rect, b.height() / 2f);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
