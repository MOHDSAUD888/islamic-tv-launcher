package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;

import java.io.InputStream;
import java.util.Random;

/**
 * The Earth as seen from space: NASA's Blue Marble by day and Black Marble city lights by night (assets/earth),
 * on an orthographic globe lit by the real sun. The subsolar point comes from the date and time, so the
 * day/night line moves across the globe as it does outside, with a warm twilight band along it.
 *
 * The texture lookups depend only on the globe's size and centre, so they are worked out once per view; a
 * re-render for a new time only redoes one dot product per pixel. Everything here runs off the main thread.
 */
final class Earth {

    private static int[] day, night;
    private static int texW, texH;

    /** One globe's fixed geometry: which texel each pixel shows and its surface normal, for one size and centre. */
    static final class View {
        final int size;
        final double centerLat, centerLon;
        final int[] texel;      // -1 outside the disc
        final float[] normal;   // x, y, z per pixel, in Earth-fixed coordinates
        final float[] limb;     // 0 at the disc's centre, 1 at its edge

        View(int size, double centerLat, double centerLon) {
            this.size = size;
            this.centerLat = centerLat;
            this.centerLon = centerLon;
            int n = size * size;
            texel = new int[n];
            normal = new float[n * 3];
            limb = new float[n];
            double phi = Math.toRadians(centerLat), lam = Math.toRadians(centerLon);
            // Camera basis: C looks at the centre point, E points east and N north on the screen.
            double cx = Math.cos(phi) * Math.cos(lam), cy = Math.cos(phi) * Math.sin(lam), cz = Math.sin(phi);
            double ex = -Math.sin(lam), ey = Math.cos(lam);
            double nx = -Math.sin(phi) * Math.cos(lam), ny = -Math.sin(phi) * Math.sin(lam), nz = Math.cos(phi);
            float r = size / 2f;
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    int i = y * size + x;
                    double u = (x + 0.5 - r) / r, v = (r - y - 0.5) / r;
                    double rho2 = u * u + v * v;
                    if (rho2 >= 1) {
                        texel[i] = -1;
                        continue;
                    }
                    double w = Math.sqrt(1 - rho2);
                    double px = u * ex + v * nx + w * cx;
                    double py = u * ey + v * ny + w * cy;
                    double pz = v * nz + w * cz;
                    normal[i * 3] = (float) px;
                    normal[i * 3 + 1] = (float) py;
                    normal[i * 3 + 2] = (float) pz;
                    limb[i] = (float) Math.sqrt(rho2);
                    double lat = Math.asin(pz), lon = Math.atan2(py, px);
                    int tx = (int) ((lon + Math.PI) / (2 * Math.PI) * texW);
                    int ty = (int) ((Math.PI / 2 - lat) / Math.PI * texH);
                    tx = Math.min(texW - 1, Math.max(0, tx));
                    ty = Math.min(texH - 1, Math.max(0, ty));
                    texel[i] = ty * texW + tx;
                }
            }
        }

        /** Screen position of a place on this globe as {x, y} in pixels, or null when it is on the far side. */
        float[] project(double lat, double lon) {
            double phi = Math.toRadians(centerLat), lam = Math.toRadians(centerLon);
            double la = Math.toRadians(lat), lo = Math.toRadians(lon);
            double cosc = Math.sin(phi) * Math.sin(la) + Math.cos(phi) * Math.cos(la) * Math.cos(lo - lam);
            if (cosc < 0) return null;
            double u = Math.cos(la) * Math.sin(lo - lam);
            double v = Math.cos(phi) * Math.sin(la) - Math.sin(phi) * Math.cos(la) * Math.cos(lo - lam);
            float r = size / 2f;
            return new float[]{(float) (r + u * r), (float) (r - v * r)};
        }
    }

    private Earth() {
    }

    /** Decodes the two textures once per process. Returns false when the assets cannot be read. */
    static synchronized boolean load(Context context) {
        if (day != null) return true;
        try {
            Bitmap d = decode(context, "earth/day.jpg");
            Bitmap n = decode(context, "earth/night.jpg");
            if (d == null || n == null || d.getWidth() != n.getWidth() || d.getHeight() != n.getHeight()) return false;
            texW = d.getWidth();
            texH = d.getHeight();
            int[] dp = new int[texW * texH], np = new int[texW * texH];
            d.getPixels(dp, 0, texW, 0, 0, texW, texH);
            n.getPixels(np, 0, texW, 0, 0, texW, texH);
            d.recycle();
            n.recycle();
            day = dp;
            night = np;
            return true;
        } catch (Exception | OutOfMemoryError e) {
            return false;
        }
    }

    /** Lets go of the textures (about 9 MB); load() reads them again when next needed. */
    static synchronized void release() {
        day = null;
        night = null;
    }

    private static Bitmap decode(Context context, String asset) throws java.io.IOException {
        try (InputStream in = context.getAssets().open(asset)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeStream(in, null, o);
        }
    }

    /** The sun's direction as an Earth-fixed unit vector {x, y, z} at this instant (low-precision almanac, ~0.01°). */
    static double[] sunVector(long utcMillis) {
        double n = utcMillis / 86_400_000.0 + 2440587.5 - 2451545.0;   // days since J2000.0
        double meanLon = Math.toRadians((280.460 + 0.9856474 * n) % 360);
        double anomaly = Math.toRadians((357.528 + 0.9856003 * n) % 360);
        double eclLon = meanLon + Math.toRadians(1.915) * Math.sin(anomaly) + Math.toRadians(0.020) * Math.sin(2 * anomaly);
        double obliquity = Math.toRadians(23.439 - 0.0000004 * n);
        double ra = Math.atan2(Math.cos(obliquity) * Math.sin(eclLon), Math.cos(eclLon));
        double dec = Math.asin(Math.sin(obliquity) * Math.sin(eclLon));
        double gmstHours = (18.697374558 + 24.06570982441908 * n) % 24;
        double subLon = ra - Math.toRadians(gmstHours * 15);
        return new double[]{Math.cos(dec) * Math.cos(subLon), Math.cos(dec) * Math.sin(subLon), Math.sin(dec)};
    }

    /** The sun's height above the horizon at a place, in degrees (negative at night). */
    static double sunAltitude(long utcMillis, double lat, double lon) {
        double[] s = sunVector(utcMillis);
        double la = Math.toRadians(lat), lo = Math.toRadians(lon);
        double dot = Math.cos(la) * Math.cos(lo) * s[0] + Math.cos(la) * Math.sin(lo) * s[1] + Math.sin(la) * s[2];
        return Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, dot))));
    }

    /**
     * Renders the globe for this instant into an ARGB bitmap the size of the view, transparent outside the disc.
     * Throws IllegalStateException when the textures were released meanwhile; the caller skips that frame.
     */
    static Bitmap render(View view, long utcMillis) {
        // Local copies: Home's release() may run on another thread while a screensaver renders.
        int[] day = Earth.day, night = Earth.night;
        if (day == null || night == null) throw new IllegalStateException("Earth textures not loaded");
        double[] s = sunVector(utcMillis);
        float sx = (float) s[0], sy = (float) s[1], sz = (float) s[2];
        int n = view.size * view.size;
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            int t = view.texel[i];
            if (t < 0) continue;
            float cos = view.normal[i * 3] * sx + view.normal[i * 3 + 1] * sy + view.normal[i * 3 + 2] * sz;
            // Day weight: a soft terminator about 6° wide, as the real one is blurred by the atmosphere.
            out[i] = shade(day[t], night[t], cos, smooth(-0.06f, 0.10f, cos), view.limb[i]);
        }
        Bitmap bmp = Bitmap.createBitmap(view.size, view.size, Bitmap.Config.ARGB_8888);
        bmp.setPixels(out, 0, view.size, 0, 0, view.size, view.size);
        return bmp;
    }

    /** One surface pixel: day texel lit by the sun, night texel as city lights, twilight and limb haze. */
    private static int shade(int dc, int nc, float cos, float d, float limb) {
        float light = 0.45f + 0.75f * Math.max(0f, cos);
        float dr = ((dc >> 16) & 0xFF) * light, dg = ((dc >> 8) & 0xFF) * light, db = (dc & 0xFF) * light;
        float lum = (((nc >> 16) & 0xFF) * 0.3f + ((nc >> 8) & 0xFF) * 0.59f + (nc & 0xFF) * 0.11f) / 255f;
        float glow = Math.min(1f, lum * 1.6f);
        float nr = 6 + glow * 255, ng = 10 + glow * 196, nb = 26 + glow * 120;
        float r = dr * d + nr * (1 - d), g = dg * d + ng * (1 - d), b = db * d + nb * (1 - d);
        float tw = (float) Math.exp(-(cos - 0.01f) * (cos - 0.01f) / 0.0016f) * 0.28f;
        r = r + (255 - r) * tw * 0.9f;
        g = g + (140 - g) * tw * 0.6f;
        b = b * (1 - tw * 0.6f);
        float haze = limb * limb * limb * limb * (0.2f + 0.4f * d);
        r = r + (110 - r) * haze;
        g = g + (170 - g) * haze;
        b = b + (255 - b) * haze;
        return 0xFF000000 | clamp(r) << 16 | clamp(g) << 8 | clamp(b);
    }

    /**
     * A full scene: deep space with stars, the globe at (cx, cy) as fractions of the frame, and its atmosphere
     * glow. The stars are seeded, so they stay put between renders.
     */
    static Bitmap scene(int w, int h, View view, float cx, float cy, long utcMillis, int skyTop, int skyBottom) {
        Bitmap frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(frame);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, h, skyTop, skyBottom, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        Random stars = new Random(7);
        for (int i = 0; i < w * h / 2600; i++) {
            float a = stars.nextFloat();
            p.setColor(Color.argb((int) (40 + 170 * a * a), 255, 255, 255));
            c.drawCircle(stars.nextFloat() * w, stars.nextFloat() * h, 0.4f + a * 1.1f, p);
        }
        float gx = cx * w, gy = cy * h, r = view.size / 2f;
        // Atmosphere glow around the disc, tinted by the sun: blue on the lit side.
        p.setShader(new RadialGradient(gx, gy, r * 1.16f,
                new int[]{0x00000000, 0x00000000, 0x664F9BFF, 0x00102040},
                new float[]{0f, 0.84f, 0.87f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(gx, gy, r * 1.16f, p);
        p.setShader(null);
        Bitmap globe = render(view, utcMillis);
        p.setFilterBitmap(true);
        c.drawBitmap(globe, gx - r, gy - r, p);
        globe.recycle();
        return frame;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.min(1f, Math.max(0f, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    private static int clamp(float v) {
        return v <= 0 ? 0 : v >= 255 ? 255 : (int) v;
    }
}
