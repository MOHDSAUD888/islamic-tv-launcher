package com.gathin.tvhome;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;

/**
 * The Islamic look of Home (config.xml, islamic_theme): a deep emerald backdrop with a gold lattice of eight-point
 * stars and one large rosette, drawn once in code, and the verses the dashboard shows one a day.
 */
final class IslamicArt {

    static final int GOLD = 0xFFE8C36A;

    /** Short, well-known verses (English after Sahih International), where each is from, and the Arabic. One a day. */
    static final String[][] VERSES = {
            {"Indeed, with hardship will be ease.", "Quran 94:6", "إِنَّ مَعَ الْعُسْرِ يُسْرًا"},
            {"Allah does not charge a soul except with that within its capacity.", "Quran 2:286",
                    "لَا يُكَلِّفُ اللَّهُ نَفْسًا إِلَّا وُسْعَهَا"},
            {"Unquestionably, by the remembrance of Allah hearts are assured.", "Quran 13:28",
                    "أَلَا بِذِكْرِ اللَّهِ تَطْمَئِنُّ الْقُلُوبُ"},
            {"So remember Me; I will remember you.", "Quran 2:152", "فَاذْكُرُونِي أَذْكُرْكُمْ"},
            {"And whoever relies upon Allah, then He is sufficient for him.", "Quran 65:3",
                    "وَمَن يَتَوَكَّلْ عَلَى اللَّهِ فَهُوَ حَسْبُهُ"},
            {"Indeed, Allah is with the patient.", "Quran 2:153", "إِنَّ اللَّهَ مَعَ الصَّابِرِينَ"},
            {"Call upon Me; I will respond to you.", "Quran 40:60", "ادْعُونِي أَسْتَجِبْ لَكُمْ"},
            {"Do not despair of the mercy of Allah.", "Quran 39:53", "لَا تَقْنَطُوا مِن رَّحْمَةِ اللَّهِ"},
            {"If you are grateful, I will surely increase you in favor.", "Quran 14:7",
                    "لَئِن شَكَرْتُمْ لَأَزِيدَنَّكُمْ"},
            {"And your Lord is going to give you, and you will be satisfied.", "Quran 93:5",
                    "وَلَسَوْفَ يُعْطِيكَ رَبُّكَ فَتَرْضَىٰ"},
            {"So which of the favors of your Lord would you deny?", "Quran 55:13",
                    "فَبِأَيِّ آلَاءِ رَبِّكُمَا تُكَذِّبَانِ"},
            {"My Lord, increase me in knowledge.", "Quran 20:114", "رَّبِّ زِدْنِي عِلْمًا"},
            {"And indeed, Allah is with the doers of good.", "Quran 29:69", "وَإِنَّ اللَّهَ لَمَعَ الْمُحْسِنِينَ"},
    };

    private IslamicArt() {
    }

    /** The verse for a day, counted in days since 1970 in local time. */
    static String[] verseOn(long localDay) {
        return VERSES[(int) Math.floorMod(localDay, (long) VERSES.length)];
    }

    /** Decodes a resource downsampled to fit reqW x reqH so a 192 MB TV heap does not hold full-res camera photos. */
    static Bitmap decodeSampled(Resources res, int resId, int reqW, int reqH, boolean mutable) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeResource(res, resId, bounds);
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= reqW && bounds.outHeight / (sample * 2) >= reqH) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inMutable = mutable;
        return BitmapFactory.decodeResource(res, resId, opts);
    }

    /** The backdrop, the size of the screen. A few milliseconds; the caller keeps the picture. */
    static Bitmap wallpaper(int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(w * 0.72f, h * 0.18f, Math.max(w, h) * 0.9f,
                new int[]{0xFF0F4D3A, 0xFF072A20, 0xFF03140F}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, h / 540f));
        // The lattice: a star on every node and a small one between, brighter towards the upper right.
        float tile = h / 5f;
        for (float y = 0; y < h + tile; y += tile) {
            for (float x = 0; x < w + tile; x += tile) {
                float t = Math.max(0f, Math.min(1f, 0.2f + 0.8f * x / w - 0.3f * y / h));
                p.setColor(GOLD & 0x00FFFFFF | Math.round(14 + 40 * t) << 24);
                star(c, p, x, y, tile * 0.5f, 8, 2);
                star(c, p, x + tile / 2, y + tile / 2, tile * 0.2f, 8, 3);
            }
        }
        // The rosette, half off the top edge to the right of the clock.
        float cx = w * 0.74f, cy = h * 0.02f, r = h * 0.52f;
        p.setStrokeWidth(Math.max(1.5f, h / 400f));
        p.setColor(GOLD & 0x00FFFFFF | 0x52000000);
        star(c, p, cx, cy, r, 16, 5);
        c.drawCircle(cx, cy, r, p);
        p.setColor(GOLD & 0x00FFFFFF | 0x3D000000);
        star(c, p, cx, cy, r * 0.7f, 16, 7);
        c.drawCircle(cx, cy, r * 0.7f, p);
        star(c, p, cx, cy, r * 0.42f, 8, 3);
        c.drawCircle(cx, cy, r * 0.42f, p);
        return b;
    }

    /** An onion dome over [cx - w/2, cx + w/2] at base, its tip at top, with a short finial. */
    static void dome(Path path, float cx, float w, float base, float top) {
        float h = base - top, l = cx - w / 2, r = cx + w / 2;
        Path d = new Path();
        d.moveTo(l, base);
        d.cubicTo(l - w * 0.1f, base - h * 0.75f, cx - w * 0.08f, base - h * 0.7f, cx, top);
        d.cubicTo(cx + w * 0.08f, base - h * 0.7f, r + w * 0.1f, base - h * 0.75f, r, base);
        d.close();
        d.addRect(cx - 1.2f, top - h * 0.18f, cx + 1.2f, top, Path.Direction.CW);
        path.op(d, Path.Op.UNION);
    }

    /** A star polygon: points on a circle, each joined to the one {@code step} places on. */
    private static void star(Canvas c, Paint p, float cx, float cy, float r, int points, int step) {
        Path path = new Path();
        boolean[] seen = new boolean[points];
        for (int start = 0; start < points; start++) {
            if (seen[start]) continue;
            int i = start;
            do {
                seen[i] = true;
                double a = Math.PI * 2 * i / points - Math.PI / 2;
                float x = cx + (float) (r * Math.cos(a)), y = cy + (float) (r * Math.sin(a));
                if (i == start) path.moveTo(x, y);
                else path.lineTo(x, y);
                i = (i + step) % points;
            } while (i != start);
            path.close();
        }
        c.drawPath(path, p);
    }
}
