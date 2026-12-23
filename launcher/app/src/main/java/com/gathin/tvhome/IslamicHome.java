package com.gathin.tvhome;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The Islamic Home (config.xml, islamic_theme): a screen over the launcher with a side menu, the clock with the Hijri
 * date, the prayer times with the Qibla, the verse of the day and tiles that open YouTube searches. The apps are
 * the launcher underneath, reached from "Apps" and left with Back. Focus never leaves this view while it is open.
 */
final class IslamicHome extends FrameLayout {

    private static final String YOUTUBE = "com.google.android.youtube.tv";
    private static final int GOLD = IslamicArt.GOLD, GOLD_DIM = 0x73E8C36A, GLASS = 0xA60C201C;

    private final float d;
    private final TextView clock, date, hijri, notice, qiblaTitle, next, arabic, verse, verseRef, credit;
    private final LinearLayout[] prayerCol = new LinearLayout[5];
    private final TextView[] prayerName = new TextView[5], prayerTime = new TextView[5];
    private final View homeItem;
    private final TextView azanItem;
    private final Runnable tick = this::refresh;
    /** How many verses "Explore More" has moved on from today's. */
    private int verseShift;
    /** Which masjid photo (AdhanActivity.PHOTO) is behind the home, -1 before the first. */
    private int shown = -1;
    private Bitmap currentBackdrop;

    IslamicHome(Context ctx, Runnable onApps) {
        super(ctx);
        d = getResources().getDisplayMetrics().density;
        Salah.schedule(ctx);
        Salah.restoreSleep(ctx);   // left short if the process died before an azan's standby finished
        setClickable(true);   // touches and clicks stop here, not on the launcher underneath
        // Opaque from the start: the launcher's own home lies underneath, and must never show through it.
        setBackgroundColor(0xFF0A221C);

        // The side menu.
        LinearLayout side = column();
        side.setGravity(Gravity.CENTER);
        side.setBackgroundColor(0x80051510);
        addView(side, new LayoutParams(dp(96), LayoutParams.MATCH_PARENT));
        homeItem = menu(side, "Home", () -> { });
        ((TextView) homeItem).setTextColor(GOLD);
        menu(side, "Prayers", this::adjustTimes);
        menu(side, "Apps", () -> {
            setVisibility(GONE);
            onApps.run();
        });
        menu(side, "Friend Globe", () -> open(new Intent(getContext(), EarthActivity.class)));
        menu(side, "Quran", () -> youtube("Quran recitation"));
        menu(side, "Lectures", () -> youtube("Islamic lectures"));
        menu(side, "Kids", () -> youtube("Islamic stories for kids"));
        azanItem = (TextView) menu(side, "", () -> {   // every azan off or on at once; refresh() names the state
            Salah.setAzanOn(getContext(), !Salah.azanOn(getContext()));
            refresh();
            Toast.makeText(getContext(), Salah.azanOn(getContext()) ? "Azan on for every prayer"
                    : "Azan off for every prayer, until you turn it on", Toast.LENGTH_SHORT).show();
        });
        menu(side, "Screen Saver", this::screenSaverMenu);
        menu(side, "Settings", () -> open(new Intent(Settings.ACTION_SETTINGS)));

        // Right-side layout column so 720p screens never overlap verse and tiles.
        LinearLayout main = column();
        main.setClipChildren(false);
        LayoutParams mainAt = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        mainAt.leftMargin = dp(96);
        addView(main, mainAt);

        LinearLayout topRow = new LinearLayout(ctx);
        main.addView(topRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // The clock and the dates.
        LinearLayout time = column();
        time.setPadding(dp(28), dp(20), dp(16), 0);
        topRow.addView(time, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        clock = text(time, 38, 0xFFFFFFFF, R.string.font_medium);
        date = text(time, 15, 0xE6FFFFFF, R.string.font_regular);
        hijri = text(time, 15, GOLD, R.string.font_regular);
        // Prayer time now, Ramadan's Sehri and Iftar, or Friday: one gold line under the dates, gone otherwise.
        notice = text(time, 13, 0xFF0A1F1A, R.string.font_medium);
        notice.setBackground(box(GOLD, 12, 0, 0));
        notice.setPadding(dp(12), dp(5), dp(12), dp(5));
        ((LinearLayout.LayoutParams) notice.getLayoutParams()).topMargin = dp(8);

        // The prayer times.
        LinearLayout prayer = column();
        prayer.setBackground(box(GLASS, 14, 1.5f, GOLD_DIM));
        prayer.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams prayerAt = new LinearLayout.LayoutParams(dp(440), LayoutParams.WRAP_CONTENT);
        prayerAt.setMargins(0, dp(20), dp(32), 0);
        topRow.addView(prayer, prayerAt);
        qiblaTitle = text(prayer, 12, GOLD, R.string.font_medium);
        LinearLayout row = new LinearLayout(ctx);
        LinearLayout.LayoutParams rowAt = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT);
        rowAt.topMargin = dp(8);
        prayer.addView(row, rowAt);
        for (int i = 0; i < 5; i++) {
            prayerCol[i] = column();
            prayerCol[i].setGravity(Gravity.CENTER);
            prayerCol[i].setPadding(0, dp(5), 0, dp(5));
            row.addView(prayerCol[i], new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            prayerName[i] = text(prayerCol[i], 12, 0xCCFFFFFF, R.string.font_regular);
            prayerTime[i] = text(prayerCol[i], 14, 0xFFFFFFFF, R.string.font_medium);
        }
        next = text(prayer, 13, GOLD, R.string.font_regular);
        next.setPadding(0, dp(8), 0, 0);
        ((LinearLayout.LayoutParams) next.getLayoutParams()).gravity = Gravity.CENTER_HORIZONTAL;

        // The verse of the day, vertically centered in the space above the tiles.
        LinearLayout card = column();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(28), dp(6), dp(24), dp(6));
        main.addView(card, new LinearLayout.LayoutParams(dp(540), 0, 1f));
        TextView title = text(card, 13, GOLD, R.string.font_medium);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setText("VERSE OF THE DAY");
        arabic = text(card, 21, GOLD, R.string.font_regular);
        arabic.setTypeface(Typeface.SERIF);   // the system's Arabic font fills in for the glyphs
        arabic.setPadding(0, dp(6), 0, 0);
        arabic.setMaxLines(2);
        verse = text(card, 16, 0xFFFFFFFF, R.string.font_regular);
        verse.setPadding(0, dp(5), 0, 0);
        verse.setMaxLines(2);
        LinearLayout refRow = new LinearLayout(ctx);
        refRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams refAt = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT);
        refAt.topMargin = dp(8);
        card.addView(refRow, refAt);
        verseRef = text(refRow, 13, 0xCCFFFFFF, R.string.font_regular);
        TextView more = text(refRow, 13, 0xFFFFFFFF, R.string.font_medium);
        more.setText("Explore More");
        more.setPadding(dp(18), dp(7), dp(18), dp(7));
        ((LinearLayout.LayoutParams) more.getLayoutParams()).leftMargin = dp(16);
        focusable(more, box(0x66143D33, 22, 1.5f, GOLD_DIM), GOLD_DIM, () -> {
            verseShift++;
            refresh();
        });
        TextView azkarBtn = text(refRow, 13, 0xFFFFFFFF, R.string.font_medium);
        azkarBtn.setText("Daily Azkar");
        azkarBtn.setPadding(dp(18), dp(7), dp(18), dp(7));
        ((LinearLayout.LayoutParams) azkarBtn.getLayoutParams()).leftMargin = dp(10);
        focusable(azkarBtn, box(0x66143D33, 22, 1.5f, GOLD_DIM), GOLD_DIM,
                () -> open(new Intent(ctx, DuaActivity.class).putExtra("mode", "azkar")));

        // The tiles: one row on the plain ground under the photo.
        LinearLayout tiles = column();
        tiles.setClipChildren(false);   // a focused tile grows over its row's edge
        LinearLayout.LayoutParams tilesAt = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(156));
        tilesAt.setMargins(dp(21), dp(4), dp(25), 0);
        main.addView(tiles, tilesAt);
        LinearLayout shelf = tileRow(tiles);
        tile(shelf, "Quran Recitation", R.drawable.tile_quran, "Quran recitation");
        tile(shelf, "Live Makkah", R.drawable.tile_makkah, "Makkah live");
        tile(shelf, "Islamic Kids Stories", R.drawable.tile_kids, "Islamic stories for kids");
        tile(shelf, "Documentaries", R.drawable.tile_docs, "Islamic documentaries");
        tile(shelf, "Duas & Supplications", R.drawable.tile_duas, "Duas and supplications");

        // The photo's credit, as its licence asks, under the tiles.
        credit = text(main, 10, 0xB3FFFFFF, R.string.font_regular);
        LinearLayout.LayoutParams creditAt = (LinearLayout.LayoutParams) credit.getLayoutParams();
        creditAt.gravity = Gravity.END;
        creditAt.setMargins(0, dp(4), dp(34), dp(8));
        // Words straight on the photo.
        for (TextView t : new TextView[]{clock, date, hijri, credit, title, arabic, verse, verseRef})
            t.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
    }

    boolean isOpen() {
        return getVisibility() == VISIBLE;
    }

    void show() {
        setVisibility(VISIBLE);
        homeItem.requestFocus();
        refresh();
    }

    /** The launcher underneath asks for focus as it resumes; a key press takes it back. */
    void holdFocus() {
        if (!hasFocus()) homeItem.requestFocus();
    }

    @Override
    public View focusSearch(View focused, int direction) {
        View to = FocusFinder.getInstance().findNextFocus(this, focused, direction);
        return to != null ? to : focused;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refresh();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        setBackgroundColor(0xFF0A221C);
        if (currentBackdrop != null) {
            currentBackdrop.recycle();
            currentBackdrop = null;
        }
        shown = -1;
        super.onDetachedFromWindow();
    }

    /** Fills in everything that follows the clock, and asks to be run again at the next minute. */
    private void refresh() {
        removeCallbacks(tick);
        if (!isAttachedToWindow() || !isOpen()) return;
        Context app = getContext().getApplicationContext();
        double q = qibla(app);
        qiblaTitle.setText(String.format(Locale.US, "PRAYER TIMES   ·   QIBLA %d° %s", Math.round(q), q > 180 ? "W" : "E"));
        Calendar now = Waqt.calendar(app);
        long ms = now.getTimeInMillis();
        boolean azan = Salah.azanOn(getContext());
        azanItem.setText(azan ? "Azan On" : "Azan Off");
        azanItem.setTextColor(azan ? 0xE6FFFFFF : MonthView.CORAL);
        if (!Waqt.known(app)) {   // a clock reset by a power cut: no wrong times while Waqt asks the internet
            // The whole home still shows, with its photo and a verse; only what needs the time waits for it.
            if (shown < 0) {
                shown = 0;
                applyBackdrop(AdhanActivity.PHOTO[0]);
                credit.setText(AdhanActivity.CREDIT[0]);
            }
            clock.setText("--:--");
            date.setText("Time not set");
            hijri.setText("Checking the internet for the time");
            String[] v = IslamicArt.verseOn(verseShift);
            arabic.setText(v[2]);
            verse.setText("“" + v[0] + "”");
            verseRef.setText("(" + v[1] + ")");
            for (int i = 0; i < 5; i++) {
                prayerName[i].setText(Salah.NAMES[i]);
                prayerTime[i].setText("--:--");
                prayerTime[i].setTextColor(0xFFFFFFFF);
                prayerCol[i].setBackground(null);
            }
            next.setText("Prayer times show once the time is known");
            notice.setVisibility(GONE);
            Waqt.checkIfDue(app, () -> Salah.schedule(app));   // the azans are set the moment the time is in
            postDelayed(tick, 5000);
            return;
        }
        Waqt.checkIfDue(app, () -> Salah.schedule(app));   // the internet's check every few hours
        int offset = now.getTimeZone().getOffset(ms);
        int hijriOff = Salah.hijriOffset(app);
        clock.setText(new SimpleDateFormat("h:mm a", Locale.US).format(new Date(ms)));
        date.setText(new SimpleDateFormat("EEE, MMM d", Locale.US).format(new Date(ms)));
        hijri.setText(Dashboard.hijriDate(ms, hijriOff));
        String[] v = IslamicArt.verseOn(Math.floorDiv(ms + offset, 86_400_000L) + verseShift);
        arabic.setText(v[2]);
        verse.setText("“" + v[0] + "”");
        verseRef.setText("(" + v[1] + ")");

        double[] day = Salah.day(getContext(), now), p = Salah.five(day);
        double hour = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0;
        int k = Salah.photo(getContext(), day, hour);
        if (k != shown) {
            shown = k;
            applyBackdrop(AdhanActivity.PHOTO[k]);
            credit.setText(AdhanActivity.CREDIT[k]);
        }
        // After Isha the next is tomorrow's Fajr, a day on from today's near enough.
        int upcoming = Salah.upcoming(p, hour);
        double wait = (p[upcoming] - hour + 24) % 24;
        int current = -1;   // a prayer whose time began less than 15 minutes ago
        for (int i = 0; i < 5; i++) {
            prayerName[i].setText(Salah.name(i, now));
            prayerTime[i].setText(Dashboard.clock(p[i]));
            prayerTime[i].setTextColor(i == upcoming ? GOLD : 0xFFFFFFFF);
            prayerCol[i].setBackground(i == upcoming ? box(0x33E8C36A, 10, 1.5f, GOLD) : null);
            if (hour >= p[i] && hour - p[i] < 0.25) current = i;
        }
        next.setText("Next: " + Salah.name(upcoming, now) + " in " + Salah.span(wait) + (azan ? "" : "   ·   Azan off"));

        String note = null;
        boolean fridayKahf = false;
        if (current >= 0) {
            note = "It is time for " + Salah.name(current, now);
        } else if (Dashboard.hijriMonth(ms, hijriOff) == 8) {   // Ramadan
            note = hour < p[0] ? "Sehri ends in " + Salah.span(p[0] - hour)
                    : hour < p[3] ? "Iftar in " + Salah.span(p[3] - hour) : "Ramadan Mubarak";
        } else if (now.get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY) {
            note = "Jumu'ah Mubarak  ·  Surah Al-Kahf  ›";
            fridayKahf = true;
        }
        notice.setText(note);
        notice.setVisibility(note == null ? GONE : VISIBLE);
        notice.setFocusable(fridayKahf);
        notice.setOnClickListener(fridayKahf ? x -> youtube("Surah Al-Kahf recitation") : null);
        notice.setOnFocusChangeListener(fridayKahf ? (x, has) ->
                x.animate().scaleX(has ? 1.05f : 1f).scaleY(has ? 1.05f : 1f).setDuration(140).start() : null);
        postDelayed(tick, 60_000 - ms % 60_000 + 50);
    }

    private void applyBackdrop(int res) {
        Bitmap prev = currentBackdrop;
        setBackground(backdrop(res));
        if (prev != null && prev != currentBackdrop) prev.recycle();
    }

    /**
     * A masjid photo over the top of the home, shaded darker on the left, where the clock and the menu sit on it,
     * and fading into a plain ground under the tiles.
     */
    private Drawable backdrop(int res) {
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        Bitmap b = IslamicArt.decodeSampled(getResources(), res, m.widthPixels, m.heightPixels, true);
        Paint shade = new Paint();
        shade.setShader(new LinearGradient(0, 0, b.getWidth() * 0.5f, 0, 0xD90A221C, 0x400A221C,
                Shader.TileMode.CLAMP));
        Canvas c = new Canvas(b);
        c.drawPaint(shade);
        shade.setShader(new LinearGradient(0, b.getHeight() * 0.42f, 0, b.getHeight() * 0.64f, 0x000A221C, 0xFF0A221C,
                Shader.TileMode.CLAMP));
        c.drawPaint(shade);
        currentBackdrop = b;
        return new BitmapDrawable(getResources(), b);
    }

    /** Degrees clockwise from north towards the Kaaba, along the great circle. */
    private double qibla(Context ctx) {
        double la = Math.toRadians(Salah.lat(ctx)), kaaba = Math.toRadians(21.4225),
                dl = Math.toRadians(39.8262 - Salah.lon(ctx));
        double bearing = Math.toDegrees(Math.atan2(Math.sin(dl),
                Math.cos(la) * Math.tan(kaaba) - Math.sin(la) * Math.cos(dl)));
        return (bearing + 360) % 360;
    }

    /** Launches Masjid Board / Live Satellite now, or changes the TV's default DreamService. */
    private void screenSaverMenu() {
        Context ctx = getContext();
        LinearLayout list = column();
        list.setPadding(dp(24), dp(18), dp(24), dp(20));
        list.setClipToPadding(false);
        list.setBackground(box(0xF20C201C, 16, 1.5f, GOLD));
        text(list, 16, GOLD, R.string.font_medium).setText("SCREEN SAVER");
        text(list, 13, 0xB3FFFFFF, R.string.font_regular).setText("Open a view now, or set the TV's idle screensaver");
        Dialog[] d = new Dialog[1];
        String active = Settings.Secure.getString(ctx.getContentResolver(), "screensaver_components");
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{"Open Masjid Board now", (Runnable) () -> open(new Intent(ctx, ClockActivity.class)), false});
        rows.add(new Object[]{"Open Live Satellite now", (Runnable) () -> open(new Intent(ctx, SatelliteActivity.class)), false});
        rows.add(new Object[]{"Open Live Friends Globe now", (Runnable) () -> open(new Intent(ctx, EarthActivity.class)), false});
        Intent camLaunch = ctx.getPackageManager().getLeanbackLaunchIntentForPackage("local.camview");
        if (camLaunch == null) camLaunch = ctx.getPackageManager().getLaunchIntentForPackage("local.camview");
        if (camLaunch != null) {
            Intent finalCam = camLaunch;
            rows.add(new Object[]{"Open Camera now", (Runnable) () -> open(finalCam), false});
        }
        rows.add(new Object[]{"TV Default: Masjid Board",
                (Runnable) () -> setDream(ctx, new ComponentName(ctx, ClockDream.class), "Masjid Board"),
                active != null && active.contains("ClockDream")});
        rows.add(new Object[]{"TV Default: Live Satellite",
                (Runnable) () -> setDream(ctx, new ComponentName(ctx, SatelliteDream.class), "Live Satellite"),
                active != null && active.contains("SatelliteDream")});
        rows.add(new Object[]{"TV Default: Live Friends Globe",
                (Runnable) () -> setDream(ctx, new ComponentName(ctx, EarthDream.class), "Live Friends Globe"),
                active != null && active.contains("EarthDream")});
        ComponentName camDream = new ComponentName("local.camview", "local.camview.CamDream");
        if (ctx.getPackageManager().resolveService(new Intent("android.service.dreams.DreamService").setComponent(camDream), 0) != null) {
            rows.add(new Object[]{"TV Default: Camera",
                    (Runnable) () -> setDream(ctx, camDream, "Camera"),
                    active != null && active.contains("CamDream")});
        }
        list.setMinimumWidth(dp(420));
        for (int i = 0; i < rows.size(); i++) {
            String title = (String) rows.get(i)[0];
            Runnable act = (Runnable) rows.get(i)[1];
            boolean on = (Boolean) rows.get(i)[2];
            TextView row = text(list, 17, on ? GOLD : 0xFFFFFFFF, R.string.font_regular);
            row.setText(title + (on ? "   ✓" : ""));
            row.setPadding(dp(16), dp(9), dp(16), dp(9));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) row.getLayoutParams();
            lp.width = LayoutParams.MATCH_PARENT;
            lp.topMargin = dp(i == 0 ? 14 : 4);
            focusable(row, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
                d[0].dismiss();
                act.run();
            });
        }
        d[0] = dialog(list);
    }

    private void setDream(Context ctx, ComponentName target, String name) {
        String comp = target.flattenToShortString();
        try {
            ContentResolver cr = ctx.getContentResolver();
            Settings.Secure.putString(cr, "screensaver_components", comp);
            Settings.Secure.putString(cr, "screensaver_default_component", comp);
            Settings.Secure.putInt(cr, "screensaver_enabled", 1);
            Toast.makeText(ctx, "TV screensaver: " + name, Toast.LENGTH_SHORT).show();
        } catch (SecurityException e) {
            Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS over ADB to change TV screensaver",
                    Toast.LENGTH_LONG).show();
        }
    }

    /** The masjid's times: Left and Right move a prayer by a minute, OK plays its azan, Back closes. */
    private void adjustTimes() {
        Context ctx = getContext();
        LinearLayout list = column();
        list.setPadding(dp(24), dp(18), dp(24), dp(20));
        list.setClipToPadding(false);   // a focused row grows into the padding
        list.setBackground(box(0xF20C201C, 16, 1.5f, GOLD));
        text(list, 16, GOLD, R.string.font_medium).setText("MASJID TIMES");
        text(list, 13, 0xB3FFFFFF, R.string.font_regular).setText("◀ ▶  one minute earlier or later   ·   OK  choose the azan (Tahajjud: its dua)   ·   Back  close");
        Calendar now = Waqt.calendar(ctx);
        List<Runnable> refreshRows = new ArrayList<>();
        TextView settingsRow = text(list, 15, GOLD, R.string.font_medium);
        settingsRow.setText("Islamic Settings  ·  Location, Method, Fiqh, Hijri   ›");
        settingsRow.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams sp = (LinearLayout.LayoutParams) settingsRow.getLayoutParams();
        sp.width = LayoutParams.MATCH_PARENT;
        sp.topMargin = dp(10);
        focusable(settingsRow, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A,
                () -> islamicSettings(() -> { for (Runnable r : refreshRows) r.run(); }));
        for (int i = 0; i <= Salah.TAHAJJUD; i++) {
            int k = i;
            TextView row = text(list, 18, 0xFFFFFFFF, R.string.font_regular);
            row.setPadding(dp(16), dp(8), dp(16), dp(8));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) row.getLayoutParams();
            lp.width = LayoutParams.MATCH_PARENT;
            lp.topMargin = dp(i == 0 ? 10 : 4);
            Runnable show = () -> {
                int a = Salah.adjust(ctx, k);
                double[] day = Salah.day(ctx, now);
                row.setText((k == Salah.TAHAJJUD ? "Tahajjud" : Salah.name(k, now)) + "   ·   "
                        + Dashboard.clock(k == Salah.TAHAJJUD ? Salah.nextTahajjud(ctx, now) : Salah.five(day)[k])
                        + "   ·   " + (a > 0 ? "+" : "") + a + " min"
                        + (k == Salah.TAHAJJUD ? "" : "   ·   " + Salah.azanName(Salah.azan(ctx, k))));
            };
            refreshRows.add(show);
            show.run();
            focusable(row, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
                if (k == Salah.TAHAJJUD) open(new Intent(ctx, DuaActivity.class));   // its dua, not an azan
                else chooseAzan(k, show);
            });
            row.setOnKeyListener((v, code, e) -> {
                if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
                if (e.getAction() == KeyEvent.ACTION_DOWN) {
                    Salah.setAdjust(ctx, k, Salah.adjust(ctx, k) + (code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1));
                    show.run();
                }
                return true;
            });
        }
        dialog(list).setOnDismissListener(x -> {
            Salah.schedule(ctx);
            refresh();
        });
    }

    private static final String[] CITIES = {"TV Default", "Lucknow", "Delhi", "Mumbai", "Hyderabad", "Kolkata", "Makkah", "Madinah"};
    private static final double[][] CITY_COORDS = {
            {0, 0}, {26.85, 80.95}, {28.6139, 77.2090}, {19.0760, 72.8777},
            {17.3850, 78.4867}, {22.5726, 88.3639}, {21.4225, 39.8262}, {24.4672, 39.6112}};

    /** City, calculation method, Asr school and Hijri offset, saved in Salah prefs. */
    private void islamicSettings(Runnable after) {
        Context ctx = getContext();
        LinearLayout list = column();
        list.setPadding(dp(24), dp(18), dp(24), dp(20));
        list.setClipToPadding(false);
        list.setBackground(box(0xF20C201C, 16, 1.5f, GOLD));
        list.setMinimumWidth(dp(460));
        text(list, 16, GOLD, R.string.font_medium).setText("ISLAMIC SETTINGS");
        text(list, 13, 0xB3FFFFFF, R.string.font_regular).setText("OK or ◀ ▶  change setting   ·   Back  apply");

        TextView cityRow = settingRow(list, 14);
        TextView methodRow = settingRow(list, 4);
        TextView asrRow = settingRow(list, 4);
        TextView hijriRow = settingRow(list, 4);
        TextView volRow = settingRow(list, 4);
        TextView fadeRow = settingRow(list, 4);
        TextView duaRow = settingRow(list, 4);
        TextView dimRow = settingRow(list, 4);
        Runnable draw = () -> {
            cityRow.setText("Location   ·   " + Salah.cityName(ctx) + String.format(Locale.US, " (%.2f, %.2f)", Salah.lat(ctx), Salah.lon(ctx)));
            methodRow.setText("Method   ·   " + PrayerTimes.methodName(Salah.method(ctx)));
            asrRow.setText("Asr Fiqh   ·   " + (Salah.asrFactor(ctx) == PrayerTimes.ASR_HANAFI ? "Hanafi (2x shadow)" : "Standard / Shafi (1x)"));
            int h = Salah.hijriOffset(ctx);
            hijriRow.setText("Hijri Offset   ·   " + (h > 0 ? "+" : "") + h + (Math.abs(h) == 1 ? " day" : " days"));
            int v = Salah.azanVolume(ctx);
            volRow.setText("Azan Volume   ·   " + (v < 0 ? "Keep TV volume" : v + "%"));
            fadeRow.setText("Fajr Fade-In   ·   " + (Salah.fajrFadeIn(ctx) ? "On (6 s gentle)" : "Off"));
            duaRow.setText("Dua After Azan   ·   " + (Salah.afterAzanDua(ctx) ? "On (15 s)" : "Off"));
            dimRow.setText("Night Board Dim   ·   " + (Salah.nightDim(ctx) ? "On (after Isha)" : "Off"));
        };
        draw.run();

        final int[] cityIdx = {0};
        String curCity = Salah.hasCustomLocation(ctx) ? Salah.cityName(ctx) : "TV Default";
        for (int i = 0; i < CITIES.length; i++) if (CITIES[i].equals(curCity)) cityIdx[0] = i;

        Runnable nextCity = () -> {
            cityIdx[0] = (cityIdx[0] + 1) % CITIES.length;
            if (cityIdx[0] == 0) Salah.setLocation(ctx, "", 0, 0);
            else Salah.setLocation(ctx, CITIES[cityIdx[0]], CITY_COORDS[cityIdx[0]][0], CITY_COORDS[cityIdx[0]][1]);
            NearbyMasjids.invalidate();
            draw.run();
            after.run();
        };
        focusable(cityRow, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, nextCity);
        focusable(methodRow, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
            Salah.setMethod(ctx, (Salah.method(ctx) + 1) % PrayerTimes.methodCount());
            draw.run();
            after.run();
        });
        focusable(asrRow, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
            Salah.setAsrFactor(ctx, Salah.asrFactor(ctx) == PrayerTimes.ASR_HANAFI
                    ? PrayerTimes.ASR_STANDARD : PrayerTimes.ASR_HANAFI);
            draw.run();
            after.run();
        });
        focusable(hijriRow, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
            int nextH = Salah.hijriOffset(ctx) + 1;
            Salah.setHijriOffset(ctx, nextH > 2 ? -2 : nextH);
            draw.run();
        });
        hijriRow.setOnKeyListener((v, code, e) -> {
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                Salah.setHijriOffset(ctx, Salah.hijriOffset(ctx) + (code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1));
                draw.run();
            }
            return true;
        });
        int[] volSteps = {-1, 30, 50, 70, 90, 100};
        focusable(volRow, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
            int cur = Salah.azanVolume(ctx), nextV = volSteps[0];
            for (int i = 0; i < volSteps.length; i++) if (volSteps[i] == cur) nextV = volSteps[(i + 1) % volSteps.length];
            Salah.setAzanVolume(ctx, nextV);
            draw.run();
        });
        focusable(fadeRow, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
            Salah.setFajrFadeIn(ctx, !Salah.fajrFadeIn(ctx));
            draw.run();
        });
        focusable(duaRow, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
            Salah.setAfterAzanDua(ctx, !Salah.afterAzanDua(ctx));
            draw.run();
        });
        focusable(dimRow, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
            Salah.setNightDim(ctx, !Salah.nightDim(ctx));
            draw.run();
        });
        android.widget.ScrollView scroll = new android.widget.ScrollView(ctx);
        scroll.addView(list);
        dialog(scroll).setOnDismissListener(x -> {
            Salah.schedule(ctx);
            refresh();
        });
    }

    private TextView settingRow(LinearLayout list, int topDp) {
        TextView row = text(list, 17, 0xFFFFFFFF, R.string.font_regular);
        row.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) row.getLayoutParams();
        lp.width = LayoutParams.MATCH_PARENT;
        lp.topMargin = dp(topDp);
        return row;
    }

    /** The azans to choose from for prayer k: the built-in one and the Azan folder's. OK chooses it and plays it. */
    private void chooseAzan(int k, Runnable after) {
        Context ctx = getContext();
        String read = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (ctx.checkSelfPermission(read) != PackageManager.PERMISSION_GRANTED && ctx instanceof Activity) {
            ((Activity) ctx).requestPermissions(new String[]{read}, 1);
        }
        LinearLayout list = column();
        list.setPadding(dp(24), dp(18), dp(24), dp(20));
        list.setClipToPadding(false);
        list.setBackground(box(0xF20C201C, 16, 1.5f, GOLD));
        text(list, 16, GOLD, R.string.font_medium).setText("AZAN FOR " + Salah.name(k, Waqt.calendar(ctx))
                .toUpperCase(Locale.US));
        text(list, 13, 0xB3FFFFFF, R.string.font_regular).setText("OK  choose and listen   ·   Back  close");
        List<String> paths = new ArrayList<>();
        paths.add("");
        for (File f : Salah.azans(ctx)) paths.add(f.getPath());
        String chosen = Salah.azan(ctx, k);
        Dialog[] dialog = new Dialog[1];
        list.setMinimumWidth(dp(460));   // room for the longest names, such as "Makkah - Ali Ahmad Mulla 2"
        TextView[] focus = new TextView[1];
        for (String path : paths) {
            TextView row = text(list, 18, path.equals(chosen) ? GOLD : 0xFFFFFFFF, R.string.font_regular);
            if (path.equals(chosen) || focus[0] == null) focus[0] = row;
            row.setText(Salah.azanName(path) + (path.equals(chosen) ? "   ✓" : ""));
            row.setPadding(dp(16), dp(8), dp(16), dp(8));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) row.getLayoutParams();
            lp.width = LayoutParams.MATCH_PARENT;
            lp.topMargin = dp(path.isEmpty() ? 14 : 4);
            focusable(row, box(0, 10, 1.5f, 0x33E8C36A), 0x33E8C36A, () -> {
                Salah.setAzan(ctx, k, path);
                after.run();
                dialog[0].dismiss();
                open(new Intent(ctx, AdhanActivity.class).putExtra("prayer", k));
            });
        }
        if (paths.size() == 1) {
            TextView hint = text(list, 13, 0x99FFFFFF, R.string.font_regular);
            hint.setText("Copy MP3 files to the Azan folder on the TV to add your own.");
            hint.setPadding(0, dp(12), 0, 0);
        }
        // A long list of azans scrolls, following the focus.
        android.widget.ScrollView scroll = new android.widget.ScrollView(ctx);
        scroll.addView(list);
        dialog[0] = dialog(scroll);
        focus[0].post(focus[0]::requestFocus);   // the list opens on the azan already chosen
    }

    private Dialog dialog(View content) {
        Dialog dialog = new Dialog(getContext(), android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        dialog.setContentView(content);
        dialog.getWindow().setBackgroundDrawable(null);
        dialog.show();
        return dialog;
    }

    private void youtube(String query) {
        Intent search = new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query)));
        if (getContext().getPackageManager().resolveActivity(search.setPackage(YOUTUBE), 0) == null) {
            search.setPackage(null);
        }
        open(search);
    }

    private void open(Intent intent) {
        try {
            getContext().startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(getContext(), "Could not open", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- building blocks ----

    private View menu(LinearLayout side, String label, Runnable action) {
        TextView item = text(side, 13, 0xE6FFFFFF, R.string.font_medium);
        item.setText(label);
        item.setSingleLine(true);
        item.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(86), dp(38));
        lp.topMargin = lp.bottomMargin = dp(3);
        item.setLayoutParams(lp);
        return focusable(item, box(0, 12, 0, 0), 0, action);
    }

    private LinearLayout tileRow(LinearLayout tiles) {
        LinearLayout row = new LinearLayout(getContext());
        row.setClipChildren(false);
        tiles.addView(row, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        return row;
    }

    private void tile(LinearLayout row, String label, int photo, String query) {
        TextView tile = new TextView(getContext());
        tile.setText(label);
        tile.setTextSize(15);
        tile.setTextColor(0xFFFFFFFF);
        tile.setTypeface(UiFont.get(getContext(), R.string.font_medium));
        tile.setGravity(Gravity.BOTTOM | Gravity.START);
        tile.setPadding(dp(12), dp(10), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        lp.setMargins(dp(7), dp(7), dp(7), dp(7));
        row.addView(tile, lp);
        tile.setShadowLayer(dp(3), 0, dp(1), 0xE6000000);
        GradientDrawable border = box(0, 14, 1.5f, GOLD_DIM);
        focusable(tile, border, GOLD_DIM, () -> youtube(query));
        tile.setBackground(new LayerDrawable(new Drawable[]{
                new Photo(IslamicArt.decodeSampled(getResources(), photo, dp(220), dp(156), false)), border}));
    }

    /** Makes a view take focus and OK: focused, it grows a little and its border turns bright gold. */
    private View focusable(View v, GradientDrawable bg, int idleStroke, Runnable action) {
        v.setBackground(bg);
        v.setFocusable(true);
        v.setOnClickListener(x -> action.run());
        v.setOnFocusChangeListener((x, has) -> {
            bg.setStroke(dp(has ? 3 : 1.5f), has ? GOLD : idleStroke);
            x.animate().scaleX(has ? 1.04f : 1f).scaleY(has ? 1.04f : 1f).setDuration(140).start();
        });
        return v;
    }

    private GradientDrawable box(int fill, int radiusDp, float strokeDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(LinearLayout parent, int sp, int color, int font) {
        TextView t = new TextView(getContext());
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(UiFont.get(getContext(), font));
        parent.addView(t, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        return t;
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    /** A tile's photo: cropped to fill the tile, with round corners and a dark fade under the label. */
    private final class Photo extends Drawable {
        private final Bitmap bitmap;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint fade = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix matrix = new Matrix();

        Photo(Bitmap bitmap) {
            this.bitmap = bitmap;
            paint.setShader(new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onBoundsChange(Rect b) {
            float scale = Math.max(b.width() / (float) bitmap.getWidth(), b.height() / (float) bitmap.getHeight());
            matrix.setScale(scale, scale);
            matrix.postTranslate(b.left + (b.width() - bitmap.getWidth() * scale) / 2,
                    b.top + (b.height() - bitmap.getHeight() * scale) / 2);
            paint.getShader().setLocalMatrix(matrix);
            fade.setShader(new LinearGradient(0, b.top + b.height() * 0.35f, 0, b.bottom,
                    0x00000000, 0xD9000000, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float r = dp(14);
            c.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, paint);
            c.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, fade);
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
}
