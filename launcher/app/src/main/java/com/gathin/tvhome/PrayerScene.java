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
import android.os.SystemClock;

import java.util.Random;

/**
 * A prayer card's moving background on the masjid board, drawn in code rather than a video, since seven videos at
 * once is more than a TV's decoders take: each card its own sky and motion over a small masjid, under a dim layer
 * so the card's text stays readable. Redraws itself 15 times a second while on screen.
 */
final class PrayerScene extends Drawable implements Runnable {

    /** The board's row, in the order of the day. */
    static final int TAHAJJUD = 0, FAJR = 1, SUNRISE = 2, DHUHR = 3, ASR = 4, MAGHRIB = 5, ISHA = 6;
    private static final int[][] SKY = {
            {0xFF020816, 0xFF0A1838, 0xFF132A52},   // Tahajjud: the deep of the night
            {0xFF0B1640, 0xFF4A3470, 0xFFE8906A},   // Fajr: first light on the horizon
            {0xFF6FA8D8, 0xFFF6C27A, 0xFFF59A4A},   // sunrise
            {0xFF1769B8, 0xFF4FA3E0, 0xFFA8DCF5},   // Dhuhr: high noon
            {0xFF3C77A8, 0xFFD9A458, 0xFFF0C46A},   // Asr: golden afternoon
            {0xFF2A1A4C, 0xFFB23A48, 0xFFF08A3C},   // Maghrib: sunset
            {0xFF040A1C, 0xFF0D1C3C, 0xFF1B2F55}};  // Isha: night

    private final int kind;
    private final float d;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path round = new Path(), masjid = new Path(), moon = new Path(), bird = new Path();
    private float[] star;   // x, y, phase
    private LinearGradient sky;
    private float w, h, u;   // u: the size things are drawn at, the shorter side
    private boolean next;
    /** The scenes' frame, in ms: ~8 a second. MasjidBoard times its other changes to these frames. */
    static final long STEP = 120;

    PrayerScene(int kind, float density) {
        this.kind = kind;
        d = density;
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    /** The coming prayer's card gets a gold frame and a little gold light. */
    void setNext(boolean next) {
        if (this.next == next) return;
        this.next = next;
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(Rect b) {
        w = b.width();
        h = b.height();
        u = Math.min(w, h);
        sky = new LinearGradient(0, 0, 0, h, SKY[kind], null, Shader.TileMode.CLAMP);
        round.reset();
        round.addRoundRect(0, 0, w, h, 14 * d, 14 * d, Path.Direction.CW);

        // A small masjid along the bottom: a dome on its hall between two minarets.
        masjid.reset();
        IslamicArt.dome(masjid, w * 0.5f, w * 0.34f, h * 0.9f, h * 0.75f);
        masjid.addRect(w * 0.31f, h * 0.9f, w * 0.69f, h, Path.Direction.CW);
        masjid.addRect(0, h * 0.965f, w, h, Path.Direction.CW);
        for (float x : new float[]{w * 0.19f, w * 0.81f}) {
            Path m = new Path();
            m.addRect(x - w * 0.025f, h * 0.72f, x + w * 0.025f, h, Path.Direction.CW);
            m.addRect(x - w * 0.04f, h * 0.76f, x + w * 0.04f, h * 0.775f, Path.Direction.CW);
            m.moveTo(x - w * 0.03f, h * 0.72f);
            m.lineTo(x, h * 0.64f);
            m.lineTo(x + w * 0.03f, h * 0.72f);
            m.close();
            masjid.op(m, Path.Op.UNION);
        }

        float r = u * 0.075f, mx = w * 0.8f, my = h * 0.17f;
        moon.reset();
        moon.addCircle(mx, my, r, Path.Direction.CW);
        Path bite = new Path();
        bite.addCircle(mx + r * 0.45f, my - r * 0.25f, r * 0.88f, Path.Direction.CW);
        moon.op(bite, Path.Op.DIFFERENCE);

        Random rnd = new Random(kind * 31 + 7);
        star = new float[16 * 3];
        for (int k = 0; k < star.length / 3; k++) {
            star[k * 3] = rnd.nextFloat() * w;
            star[k * 3 + 1] = rnd.nextFloat() * h * 0.6f;
            star[k * 3 + 2] = rnd.nextFloat() * 6.28f;
        }
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float t = (SystemClock.uptimeMillis() % 3_600_000L) / 1000f;
        c.save();
        c.translate(b.left, b.top);
        c.clipPath(round);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);   // a shader is drawn at the paint's alpha
        p.setShader(sky);
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        switch (kind) {
            case TAHAJJUD:
                stars(c, t, 1f);
                crescent(c, t);
                float q = (t % 7f) / 7f / 0.18f;   // a shooting star every seven seconds
                if (q < 1) {
                    float x = w * (0.08f + 0.55f * q), y = h * (0.08f + 0.22f * q);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(1.4f * d);
                    p.setColor(0xFFFFFFFF);
                    p.setAlpha((int) (220 * (1 - q)));
                    c.drawLine(x, y, x - w * 0.16f, y - h * 0.065f, p);
                }
                break;
            case FAJR:
                stars(c, t, 0.6f);
                glow(c, w * 0.5f, h * 0.97f, w * 0.95f, 0xFFFFB27A, 0.5f + 0.5f * (float) Math.sin(t * 0.6));
                break;
            case SUNRISE:
                sun(c, w * 0.5f, h * (0.86f - 0.22f * (0.5f - 0.5f * (float) Math.cos(t * 0.3))), u * 0.1f,
                        0xFFFFD66B, t, true);
                break;
            case DHUHR:
                sun(c, w * 0.5f, h * 0.17f, u * 0.08f, 0xFFFFF3B0, t, true);
                cloud(c, ((t * w * 0.05f) % (w * 1.6f)) - w * 0.3f, h * 0.16f, u * 0.07f);
                cloud(c, ((t * w * 0.035f + w * 0.8f) % (w * 1.6f)) - w * 0.3f, h * 0.3f, u * 0.055f);
                break;
            case ASR:
                sun(c, w * 0.2f, h * 0.3f, u * 0.085f, 0xFFFFC04D, t * 0.6f, true);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.3f * d);
                p.setColor(0xCC2A1A10);
                for (int k = 0; k < 3; k++) {
                    float x = ((t * w * 0.08f + k * w * 0.45f) % (w * 1.4f)) - w * 0.2f;
                    float y = h * (0.2f + 0.09f * k) + (float) Math.sin(t + k) * 2 * d;
                    float s = u * 0.045f, f = s * 0.5f * (float) Math.sin(t * 7 + k * 2);
                    bird.reset();
                    bird.moveTo(x - s, y - f);
                    bird.quadTo(x - s * 0.4f, y - s * 0.5f, x, y);
                    bird.quadTo(x + s * 0.4f, y - s * 0.5f, x + s, y - f);
                    c.drawPath(bird, p);
                }
                break;
            case MAGHRIB:
                crescent(c, t);
                sun(c, w * 0.5f, h * (0.82f + 0.05f * (float) Math.sin(t * 0.35)), u * 0.15f, 0xFFFF7A3C, t, false);
                break;
            case ISHA:
                stars(c, t, 1f);
                lantern(c, t);
                break;
        }

        p.setStyle(Paint.Style.FILL);
        p.setColor(0xF2021410);
        c.drawPath(masjid, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(d);
        p.setColor(0x80E8C36A);
        c.drawPath(masjid, p);

        p.setStyle(Paint.Style.FILL);
        p.setColor(next ? 0x262A1E00 : 0x2E000000);   // the dim layer under the text
        c.drawRect(0, 0, w, h, p);
        c.restore();
        // 15 frames a second on the board, which runs for hours; the motion is slow enough for it. All cards ask for
        // the same instant, so the seven make one frame rather than seven.
        // Choreographer runs a scheduled drawable up to 10 ms early (its frame delay), so this frame can be drawn just
        // before its own grid instant; counted from there, "the next instant" was this one again, and every frame
        // brought a second one a vsync later: 23 frames a second instead of 15. Count from past it.
        long now = SystemClock.uptimeMillis() + 20;
        scheduleSelf(this, now - now % STEP + STEP);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth((next ? 2.5f : 1.5f) * d);
        p.setColor(next ? IslamicArt.GOLD : 0x40E8C36A);
        float i = p.getStrokeWidth() / 2;
        c.drawRoundRect(b.left + i, b.top + i, b.right - i, b.bottom - i, 14 * d, 14 * d, p);
    }

    /** The next frame. */
    @Override
    public void run() {
        invalidateSelf();
    }

    private void stars(Canvas c, float t, float bright) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        for (int k = 0; k < star.length / 3; k++) {
            float a = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(t * 1.7f + star[k * 3 + 2]));
            p.setAlpha((int) (255 * a * bright));
            c.drawCircle(star[k * 3], star[k * 3 + 1], (0.6f + (k % 3) * 0.4f) * d, p);
        }
    }

    private void crescent(Canvas c, float t) {
        glow(c, w * 0.8f, h * 0.17f, u * 0.17f, 0xFFE8C36A, 0.5f + 0.5f * (float) Math.sin(t * 0.9));
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xF2F0D890);
        c.drawPath(moon, p);
    }

    /** Soft light round (x, y): three faint discs, brighter as strength goes to 1. */
    private void glow(Canvas c, float x, float y, float r, int color, float strength) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        p.setAlpha((int) (18 + 30 * strength));
        for (float k = 1f; k > 0.3f; k -= 0.3f) c.drawCircle(x, y, r * k, p);
    }

    private void sun(Canvas c, float x, float y, float r, int color, float t, boolean rays) {
        glow(c, x, y, r * 2.4f, color, 0.6f);
        if (rays) {
            c.save();
            c.rotate(t * 8, x, y);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.14f);
            p.setColor(color);
            p.setAlpha(110);
            for (int k = 0; k < 12; k++) {
                c.drawLine(x, y - r * 1.35f, x, y - r * 1.85f, p);
                c.rotate(30, x, y);
            }
            c.restore();
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawCircle(x, y, r, p);
    }

    private void cloud(Canvas c, float x, float y, float r) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xD9FFFFFF);
        c.drawCircle(x, y, r, p);
        c.drawCircle(x - r * 0.95f, y + r * 0.35f, r * 0.7f, p);
        c.drawCircle(x + r * 0.95f, y + r * 0.3f, r * 0.75f, p);
    }

    /** A lantern hanging from the top right, swinging a little, its light breathing. */
    private void lantern(Canvas c, float t) {
        float x = w * 0.84f, y = h * 0.22f, s = u * 0.05f, light = 0.6f + 0.4f * (float) Math.sin(t * 2.1);
        c.save();
        c.rotate((float) Math.sin(t * 1.3) * 9, x, 0);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(d);
        p.setColor(0xB3E8C36A);
        c.drawLine(x, 0, x, y - s * 1.25f, p);
        glow(c, x, y, s * 2.8f, 0xFFFFC85A, light);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFD27A);
        p.setAlpha((int) (170 + 85 * light));
        c.drawRoundRect(x - s * 0.6f, y - s, x + s * 0.6f, y + s, s * 0.4f, s * 0.4f, p);
        p.setColor(IslamicArt.GOLD);
        c.drawRect(x - s * 0.8f, y - s * 1.25f, x + s * 0.8f, y - s, p);
        c.drawRect(x - s * 0.8f, y + s, x + s * 0.8f, y + s * 1.2f, p);
        c.restore();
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
