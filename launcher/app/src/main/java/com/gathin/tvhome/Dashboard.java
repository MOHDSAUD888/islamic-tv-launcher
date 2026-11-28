package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.icu.util.IslamicCalendar;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Home's glass dashboard, in the free space between the clock and the dock's title: the verse of the day and today's
 * prayer times with the Hijri date, the next prayer in gold. All of it is worked out on the TV (PrayerTimes,
 * IslamicArt), nothing is fetched. Display only; it shows with the dock's title and hides when focus leaves the dock.
 * Main thread.
 */
final class Dashboard {

    /** The satellite picture the screensaver keeps (SatelliteScene), and when it was taken. */
    static final String THUMB = "satellite_thumb.jpg";
    private static final String THUMB_PREFS = "satellite_view", THUMB_AT = "thumb_at";
    /** Shown only when at least this tall; on a short screen the dock's title needs the room. */
    private static final int MIN_HEIGHT_DP = 110, MAX_HEIGHT_DP = 160;
    private static final String[] PRAYERS = {"Fajr", "Dhuhr", "Asr", "Maghrib", "Isha"};
    /** Where each of PRAYERS is in PrayerTimes.compute's answer, which has sunrise second. */
    private static final int[] PRAYER_INDEX = {0, 2, 3, 4, 5};
    private static final String[] HIJRI_MONTHS = {"Muharram", "Safar", "Rabi al-Awwal", "Rabi al-Thani",
            "Jumada al-Ula", "Jumada al-Akhira", "Rajab", "Shaban", "Ramadan", "Shawwal", "Dhul Qadah", "Dhul Hijjah"};

    private final Context ctx;
    private final View root;
    private final float density;
    private final TextView verse, verseRef, hijri, next;
    private final LinearLayout prayerRow;
    private final int hijriOffset;
    /** The verse and prayer cards belong to islamic_theme (config.xml); without it Home shows neither. */
    private final boolean enabled;
    private boolean fits, shown;

    Dashboard(Context ctx, ViewGroup parent, int index) {
        this.ctx = ctx;
        density = ctx.getResources().getDisplayMetrics().density;
        root = LayoutInflater.from(ctx).inflate(R.layout.home_dashboard, parent, false);
        parent.addView(root, index);
        verse = root.findViewById(R.id.dashVerseText);
        verseRef = root.findViewById(R.id.dashVerseRef);
        hijri = root.findViewById(R.id.dashHijri);
        next = root.findViewById(R.id.dashNext);
        prayerRow = root.findViewById(R.id.dashPrayerRow);
        for (int id : new int[]{R.id.dashVerse, R.id.dashPrayer}) LiquidGlass.register(root.findViewById(id));
        hijriOffset = ctx.getResources().getInteger(R.integer.hijri_offset_days);
        enabled = ctx.getResources().getBoolean(R.bool.islamic_theme);
        if (!enabled) root.setVisibility(View.GONE);
    }

    /** Fills the cards for now: today's verse, date and times, and which prayer comes next. */
    void refresh() {
        if (!enabled) return;
        Calendar now = Calendar.getInstance();
        TimeZone zone = now.getTimeZone();
        long localDay = Math.floorDiv(now.getTimeInMillis() + zone.getOffset(now.getTimeInMillis()), 86_400_000L);
        String[] v = IslamicArt.verseOn(localDay);
        verse.setText("“" + v[0] + "”");
        verseRef.setText(v[1]);
        hijri.setText(hijriDate(now.getTimeInMillis(), hijriOffset).toUpperCase(Locale.US));

        double[] t = Salah.day(ctx, now);
        double hour = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0;
        // The first prayer still to come today; after Isha it is tomorrow's Fajr, a day on from today's near enough.
        int upcoming = 0;
        double wait = t[0] + 24 - hour;
        for (int i = 0; i < PRAYERS.length; i++) {
            if (t[PRAYER_INDEX[i]] > hour) {
                upcoming = i;
                wait = t[PRAYER_INDEX[i]] - hour;
                break;
            }
        }
        int minutes = (int) Math.round(wait * 60);
        next.setText(String.format(Locale.US, "NEXT  ·  %s IN %s", PRAYERS[upcoming].toUpperCase(Locale.US),
                minutes >= 60 ? minutes / 60 + " H " + minutes % 60 + " MIN" : minutes + " MIN"));
        prayerRow.removeAllViews();
        for (int i = 0; i < PRAYERS.length; i++) {
            boolean gold = i == upcoming;
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            prayerRow.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            col.addView(label(PRAYERS[i], 13, gold ? IslamicArt.GOLD : 0xCCFFFFFF, R.string.font_regular));
            TextView time = label(clock(t[PRAYER_INDEX[i]]), 18, gold ? IslamicArt.GOLD : 0xFFFFFFFF,
                    gold ? R.string.font_medium : R.string.font_regular);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(4 * density);
            col.addView(time, lp);
        }
    }

    /** "6 Jumada al-Akhira 1448", by the Umm al-Qura calendar moved by hijri_offset_days for local moon sighting. */
    static String hijriDate(long now, int hijriOffset) {
        IslamicCalendar cal = hijri(now, hijriOffset);
        return cal.get(Calendar.DAY_OF_MONTH) + " " + HIJRI_MONTHS[cal.get(Calendar.MONTH) % 12] + " " + cal.get(Calendar.YEAR);
    }

    /** The Hijri month, 0 for Muharram; IslamicCalendar.RAMADAN is 8. */
    static int hijriMonth(long now, int hijriOffset) {
        return hijri(now, hijriOffset).get(Calendar.MONTH);
    }

    static IslamicCalendar hijri(long now, int hijriOffset) {
        IslamicCalendar cal = new IslamicCalendar();
        cal.setCalculationType(IslamicCalendar.CalculationType.ISLAMIC_UMALQURA);
        cal.setTimeInMillis(now + hijriOffset * 86_400_000L);
        return cal;
    }

    /** Clock hours as "5:06 AM", to the nearest minute. */
    static String clock(double hours) {
        // floorMod: a time moved past midnight either way still reads as a clock time.
        int minutes = Math.floorMod((int) Math.round(hours * 60), 24 * 60);
        int h = minutes / 60, m = minutes % 60;
        return String.format(Locale.US, "%d:%02d %s", h % 12 == 0 ? 12 : h % 12, m, h < 12 ? "AM" : "PM");
    }

    /**
     * Fits the dashboard between the header's bottom and the dock title's top (both in the parent's coordinates);
     * where the room is too small it stays hidden.
     */
    void place(float top, float bottom) {
        float gap = 14 * density;
        int h = Math.round(Math.min(MAX_HEIGHT_DP * density, bottom - top - 2 * gap));
        fits = h >= MIN_HEIGHT_DP * density;
        if (!fits) {
            show(false);
            return;
        }
        ViewGroup.LayoutParams lp = root.getLayoutParams();
        if (lp.height != h) {
            lp.height = h;
            root.setLayoutParams(lp);
        }
        // Centred in the room, a little nearer the header.
        root.setY(top + Math.max(gap, (bottom - top - h) * 0.4f));
    }

    void show(boolean on) {
        on &= fits;
        if (on == shown) return;
        shown = on;
        root.animate().cancel();
        root.animate().alpha(on ? 1f : 0f).setDuration(on ? 260 : 160).start();
    }

    void hideNow() {
        shown = false;
        root.animate().cancel();
        root.setAlpha(0f);
    }

    private TextView label(String s, int sp, int color, int font) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setTypeface(UiFont.get(ctx, font));
        return t;
    }

    /** Saves the screensaver's newest picture, small (worker thread). */
    static void saveThumb(Context ctx, Bitmap full, long slot) {
        int w = 480, h = Math.round(480f * full.getHeight() / full.getWidth());
        Bitmap small = Bitmap.createScaledBitmap(full, w, h, true);
        File part = new File(ctx.getFilesDir(), THUMB + ".part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            small.compress(Bitmap.CompressFormat.JPEG, 85, out);
        } catch (Exception e) {
            return;
        } finally {
            if (small != full) small.recycle();
        }
        if (part.renameTo(new File(ctx.getFilesDir(), THUMB))) {
            ctx.getSharedPreferences(THUMB_PREFS, Context.MODE_PRIVATE).edit().putLong(THUMB_AT, slot).apply();
        }
    }
}
