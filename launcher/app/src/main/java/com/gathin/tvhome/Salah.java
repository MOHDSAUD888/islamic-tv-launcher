package com.gathin.tvhome;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The prayer day for islamic_theme, shared by the Islamic Home, the Dashboard, the masjid screensaver and the azan:
 * PrayerTimes for config.xml's place, moved by the minutes set for the local masjid, Tahajjud, and the azan alarm.
 */
final class Salah {

    static final String[] NAMES = {"Fajr", "Dhuhr", "Asr", "Maghrib", "Isha"};
    static final String[] ARABIC = {"الفجر", "الظهر", "العصر", "المغرب", "العشاء"};
    /** Where each of NAMES is in PrayerTimes.compute's answer, which has sunrise second. */
    static final int[] INDEX = {0, 2, 3, 4, 5};
    private static final String PREFS = "salah";
    /** Settings.Secure.SLEEP_TIMEOUT, hidden in the SDK; and where sleepSoon() keeps the TV's own value. */
    private static final String SLEEP_TIMEOUT = "sleep_timeout", SLEEP_BEFORE = "sleepBefore";
    private static final String KEY_LAT = "lat", KEY_LON = "lon", KEY_CITY = "city",
            KEY_ASR = "asrFactor", KEY_METHOD = "method", KEY_HIJRI = "hijriOffset",
            KEY_AZAN_VOL = "azanVolume", KEY_FAJR_FADE = "fajrFadeIn",
            KEY_AZAN_DUA = "afterAzanDua", KEY_NIGHT_DIM = "nightDim";
    /** The family's own azans: audio files copied to the TV's Azan folder, chosen per prayer. */
    static final File AZAN_DIR = new File(Environment.getExternalStorageDirectory(), "Azan");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static BroadcastReceiver sleepReceiver;
    private static final Runnable SLEEP_FALLBACK = new Runnable() {
        @Override
        public void run() {
            if (sleepApp != null) restoreSleep(sleepApp);
        }
    };
    private static Context sleepApp;

    private Salah() {
    }

    /** adjust() and setAdjust() take this for Tahajjud, after the five of NAMES. */
    static final int TAHAJJUD = 5;

    /** The one switch for every azan and the Tahajjud dua (Home's "Azan" button); on unless turned off. */
    static boolean azanOn(Context ctx) {
        return prefs(ctx).getBoolean("azanOn", true);
    }

    static void setAzanOn(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("azanOn", on).apply();
        schedule(ctx);
    }

    /** Minutes the masjid's time for prayer i (in NAMES, or TAHAJJUD) is after the calculated one; negative is before. */
    static int adjust(Context ctx, int i) {
        return prefs(ctx).getInt("adjust" + i, 0);
    }

    static void setAdjust(Context ctx, int i, int minutes) {
        prefs(ctx).edit().putInt("adjust" + i, minutes).apply();
    }

    /** The azan chosen for prayer i: a file's path, or "" for the built-in one. */
    static String azan(Context ctx, int i) {
        return prefs(ctx).getString("azan" + i, "");
    }

    static void setAzan(Context ctx, int i, String path) {
        prefs(ctx).edit().putString("azan" + i, path).apply();
    }

    /** Runtime Islamic settings (SharedPreferences), falling back to home.xml / config.xml defaults. */
    static boolean hasCustomLocation(Context ctx) {
        return prefs(ctx).contains(KEY_LAT) && prefs(ctx).contains(KEY_LON);
    }

    static String cityName(Context ctx) {
        String custom = prefs(ctx).getString(KEY_CITY, "");
        if (!custom.isEmpty()) return custom;
        String cfg = ctx.getString(R.string.weather_city).trim();
        return cfg.isEmpty() ? "TV Default" : cfg;
    }

    static double lat(Context ctx) {
        if (hasCustomLocation(ctx)) return Double.longBitsToDouble(prefs(ctx).getLong(KEY_LAT, 0L));
        double[] home = resCoords(ctx, "home_latitude", "home_longitude");
        return home != null ? home[0] : Double.parseDouble(ctx.getString(R.string.latitude));
    }

    static double lon(Context ctx) {
        if (hasCustomLocation(ctx)) return Double.longBitsToDouble(prefs(ctx).getLong(KEY_LON, 0L));
        double[] home = resCoords(ctx, "home_latitude", "home_longitude");
        return home != null ? home[1] : Double.parseDouble(ctx.getString(R.string.longitude));
    }

    static void setLocation(Context ctx, String city, double lat, double lon) {
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (city == null || city.isEmpty()) {
            ed.remove(KEY_CITY).remove(KEY_LAT).remove(KEY_LON).apply();
        } else {
            ed.putString(KEY_CITY, city)
                    .putLong(KEY_LAT, Double.doubleToRawLongBits(lat))
                    .putLong(KEY_LON, Double.doubleToRawLongBits(lon))
                    .apply();
        }
    }

    private static double[] resCoords(Context ctx, String latName, String lonName) {
        int a = ctx.getResources().getIdentifier(latName, "string", ctx.getPackageName());
        int b = ctx.getResources().getIdentifier(lonName, "string", ctx.getPackageName());
        if (a == 0 || b == 0) return null;
        try {
            return new double[]{Double.parseDouble(ctx.getString(a)), Double.parseDouble(ctx.getString(b))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static int asrFactor(Context ctx) {
        return prefs(ctx).getInt(KEY_ASR, ctx.getResources().getInteger(R.integer.asr_shadow_factor));
    }

    static void setAsrFactor(Context ctx, int factor) {
        prefs(ctx).edit().putInt(KEY_ASR, factor == PrayerTimes.ASR_STANDARD
                ? PrayerTimes.ASR_STANDARD : PrayerTimes.ASR_HANAFI).apply();
    }

    static int method(Context ctx) {
        return prefs(ctx).getInt(KEY_METHOD, PrayerTimes.METHOD_KARACHI);
    }

    static void setMethod(Context ctx, int method) {
        prefs(ctx).edit().putInt(KEY_METHOD, Math.max(0, Math.min(PrayerTimes.methodCount() - 1, method))).apply();
    }

    static int hijriOffset(Context ctx) {
        return prefs(ctx).getInt(KEY_HIJRI, ctx.getResources().getInteger(R.integer.hijri_offset_days));
    }

    static void setHijriOffset(Context ctx, int days) {
        prefs(ctx).edit().putInt(KEY_HIJRI, Math.max(-2, Math.min(2, days))).apply();
    }

    /** Target media volume % (0..100) for azan, or -1 to leave the TV's current volume unchanged. */
    static int azanVolume(Context ctx) {
        return prefs(ctx).getInt(KEY_AZAN_VOL, -1);
    }

    static void setAzanVolume(Context ctx, int percent) {
        int clamped = percent < 0 ? -1 : Math.min(100, Math.max(10, percent));
        prefs(ctx).edit().putInt(KEY_AZAN_VOL, clamped).apply();
    }

    static boolean fajrFadeIn(Context ctx) {
        return prefs(ctx).getBoolean(KEY_FAJR_FADE, true);
    }

    static void setFajrFadeIn(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_FAJR_FADE, on).apply();
    }

    static boolean afterAzanDua(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AZAN_DUA, true);
    }

    static void setAfterAzanDua(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_AZAN_DUA, on).apply();
    }

    static boolean nightDim(Context ctx) {
        return prefs(ctx).getBoolean(KEY_NIGHT_DIM, true);
    }

    static void setNightDim(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_NIGHT_DIM, on).apply();
    }

    /** The audio files in AZAN_DIR, by name; none without the storage permission. */
    static List<File> azans() {
        return azans(null);
    }

    /** Audio files in AZAN_DIR and the app-private Azan folder (which works without storage permission on Android 11+). */
    static List<File> azans(Context ctx) {
        Map<String, File> byName = new LinkedHashMap<>();
        scanAzans(AZAN_DIR, byName);
        if (ctx != null) scanAzans(ctx.getExternalFilesDir("Azan"), byName);
        return new ArrayList<>(byName.values());
    }

    private static void scanAzans(File dir, Map<String, File> out) {
        File[] all = dir == null ? null : dir.listFiles();
        if (all == null) return;
        Arrays.sort(all);
        for (File f : all) {
            if (f.isFile() && f.getName().toLowerCase(Locale.US).matches(".*\\.(mp3|ogg|oga|opus|m4a|aac|wav|flac)")
                    && !out.containsKey(f.getName())) {
                out.put(f.getName(), f);
            }
        }
    }

    /** "Classic (built-in)", or the file's name without its extension. */
    static String azanName(String path) {
        if (path.isEmpty()) return "Classic (built-in)";
        String name = new File(path).getName();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** Fajr, sunrise, Dhuhr, Asr, Maghrib and Isha of now's day in local clock hours, with the masjid's minutes. */
    static double[] day(Context ctx, Calendar now) {
        double[] ang = PrayerTimes.angles(method(ctx));
        double[] t = PrayerTimes.compute(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1,
                now.get(Calendar.DAY_OF_MONTH), lat(ctx), lon(ctx),
                now.getTimeZone().getOffset(now.getTimeInMillis()) / 3_600_000.0,
                asrFactor(ctx), ang[0], ang[1]);
        for (int i = 0; i < 5; i++) t[INDEX[i]] += adjust(ctx, i) / 60.0;
        // Whole minutes, as the clock shows them: the countdown ends and the azan starts on the minute shown.
        for (int i = 0; i < t.length; i++) t[i] = Math.round(t[i] * 60) / 60.0;
        return t;
    }

    /** The five prayers of a day(). */
    static double[] five(double[] day) {
        double[] p = new double[5];
        for (int i = 0; i < 5; i++) p[i] = day[INDEX[i]];
        return p;
    }

    /**
     * The start of the night's last third, from Maghrib to the next Fajr (a day on from today's near enough), moved by
     * its own minutes, on a whole minute.
     */
    static double tahajjud(Context ctx, double[] day) {
        double t = day[4] + (day[0] + 24 - day[4]) * 2 / 3 + adjust(ctx, TAHAJJUD) / 60.0;
        return (Math.round(t * 60) / 60.0 + 24) % 24;
    }

    /**
     * The coming Tahajjud, as the alarm sets it: in the small hours it is the one dated today, else tomorrow's, so
     * the evening's screens show the minute the alarm will ring.
     */
    static double nextTahajjud(Context ctx, Calendar now) {
        double t = tahajjud(ctx, day(ctx, now));
        if (now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0 < t) return t;
        Calendar tomorrow = (Calendar) now.clone();
        tomorrow.add(Calendar.DAY_OF_MONTH, 1);
        return tahajjud(ctx, day(ctx, tomorrow));
    }

    /**
     * Which masjid photo (AdhanActivity.PHOTO) suits the hour: the last prayer begun, Dhuhr's from sunrise, Tahajjud's
     * from its time to Fajr, Isha's after midnight until Tahajjud.
     */
    static int photo(Context ctx, double[] day, double hour) {
        double[] p = five(day);
        int k = 4;
        for (int i = 0; i < 5; i++) if (hour >= p[i]) k = i;
        if (k == 0 && hour >= day[1]) k = 1;
        if (hour < p[0] && hour >= tahajjud(ctx, day)) k = 5;
        return k;
    }

    /** The first of the five still to come at hour; after Isha, 0 for tomorrow's Fajr. */
    static int upcoming(double[] five, double hour) {
        for (int i = 0; i < 5; i++) if (five[i] > hour) return i;
        return 0;
    }

    /**
     * The rakat of prayer i (in NAMES, or TAHAJJUD) in the Hanafi way, in their order: S Sunnat, F Farz, N Nafl,
     * W Witr. MasjidBoard spells the letters out under the cards.
     */
    static String rakat(int i, Calendar now) {
        if (i == 1 && now.get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY) return "4S  2F  4S  2S  2N";
        switch (i) {
            case 0: return "2S  2F";
            case 1: return "4S  4F  2S  2N";
            case 2: return "4S  4F";
            case 3: return "3F  2S  2N";
            case 4: return "4S  4F  2S  2N  3W  2N";
            default: return "2 – 12 N";
        }
    }

    /** Dhuhr is Jumu'ah on a Friday. */
    static String name(int i, Calendar now) {
        return i == 1 && now.get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY ? "Jumu'ah" : NAMES[i];
    }

    static String arabic(int i, Calendar now) {
        return i == 1 && now.get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY ? "الجمعة" : ARABIC[i];
    }

    /** "3 h 20 min" or "45 min". */
    static String span(double hours) {
        int minutes = (int) Math.round(hours * 60);
        return minutes >= 60 ? minutes / 60 + " h " + minutes % 60 + " min" : minutes + " min";
    }

    /** Sets the one alarm for the next azan or Tahajjud, replacing any set before. Cheap: call it whenever things may change. */
    static void schedule(Context ctx) {
        if (!azanOn(ctx)) {   // the switch is off: no alarm at all, so nothing plays and the TV is never woken
            ((AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE)).cancel(PendingIntent.getBroadcast(ctx, 0,
                    new Intent(ctx, AdhanReceiver.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            return;
        }
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        PendingIntent retry = PendingIntent.getBroadcast(ctx, 1,
                new Intent(ctx, AdhanReceiver.class).setAction(AdhanReceiver.CHECK_TIME),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (!Waqt.known(ctx)) {   // a clock reset by a power cut: no azan at a wrong hour, ask the internet each minute
            am.cancel(PendingIntent.getBroadcast(ctx, 0, new Intent(ctx, AdhanReceiver.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    android.os.SystemClock.elapsedRealtime() + 60_000, retry);
            return;
        }
        am.cancel(retry);
        long now = Waqt.now(ctx);
        Calendar c = Waqt.calendar(ctx);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long next = Long.MAX_VALUE;
        int which = 0;
        for (int d = 0; d < 2; d++, c.add(Calendar.DAY_OF_MONTH, 1)) {
            double[] day = day(ctx, c), p = five(day);
            for (int i = 0; i <= TAHAJJUD; i++) {
                double hour = i == TAHAJJUD ? tahajjud(ctx, day) : p[i];
                long at = c.getTimeInMillis() + Math.round(hour * 60) * 60_000L;
                if (at > now + 30_000 && at < next) {   // not the one ringing now
                    next = at;
                    which = i;
                }
            }
        }
        Intent fire = new Intent(ctx, AdhanReceiver.class).putExtra("prayer", which).putExtra("at", next);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 0, fire,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        // "at" stays in Waqt's time; the alarm is on Android's clock, moved by however far that one is off.
        long when = next + Waqt.behind(ctx);
        // Android 12 and later allow exact alarms only with the permission (USE_EXACT_ALARM in the manifest); should a
        // TV still refuse it, a plain alarm, a few minutes late at worst, beats a crash and no azan at all.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        }
    }

    /**
     * After an azan that turned the TV on from standby: a sleep timeout of a few seconds sends it back, and the first
     * screen-off puts the TV's own timeout back. Needs WRITE_SECURE_SETTINGS, granted over ADB with
     * {@code pm grant com.gathin.tvhome android.permission.WRITE_SECURE_SETTINGS}; without it the TV stays on.
     */
    static void sleepSoon(Context ctx) {
        Context app = ctx.getApplicationContext();
        ContentResolver cr = app.getContentResolver();
        if (!prefs(app).contains(SLEEP_BEFORE)) {
            prefs(app).edit().putInt(SLEEP_BEFORE, Settings.Secure.getInt(cr, SLEEP_TIMEOUT, -1)).commit();
        }
        try {
            Settings.Secure.putInt(cr, SLEEP_TIMEOUT, 5000);
        } catch (SecurityException e) {
            restoreSleep(app);
            return;
        }
        if (sleepReceiver == null) {
            sleepReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    restoreSleep(app);
                }
            };
            app.registerReceiver(sleepReceiver, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        }
        sleepApp = app;
        MAIN.removeCallbacks(SLEEP_FALLBACK);
        MAIN.postDelayed(SLEEP_FALLBACK, 15_000);   // guarantee timeout restores even if user wakes or keeps TV on
    }

    /**
     * Puts back the sleep timeout sleepSoon() shortened, if it is still short: at screen-off, after 15 s, or when
     * Home starts in case the process died first, so the TV never keeps turning itself off after five idle seconds.
     */
    static void restoreSleep(Context ctx) {
        Context app = ctx.getApplicationContext();
        MAIN.removeCallbacks(SLEEP_FALLBACK);
        if (sleepReceiver != null) {
            try {
                app.unregisterReceiver(sleepReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            sleepReceiver = null;
        }
        sleepApp = null;
        SharedPreferences p = prefs(app);
        if (!p.contains(SLEEP_BEFORE)) return;
        try {
            Settings.Secure.putInt(app.getContentResolver(), SLEEP_TIMEOUT, p.getInt(SLEEP_BEFORE, -1));
        } catch (SecurityException ignored) {   // never shortened without the permission
        }
        p.edit().remove(SLEEP_BEFORE).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
