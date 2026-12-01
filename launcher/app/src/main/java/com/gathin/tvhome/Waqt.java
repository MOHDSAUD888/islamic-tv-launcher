package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.RouteInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The app's own clock (waqt: time), which the Islamic Home, the masjid board, its calendar, the azan and Dua pages and
 * the azan alarm all read, so they always agree. This Bravia has no clock battery: after a power cut Android starts at
 * 1 January 2018 and learns the time from the network only later. So:
 * <ul>
 * <li>Android's clock is used while it looks right: not before the latest time this clock has seen (kept across
 * reboots), which it follows as the network corrects it.</li>
 * <li>An internet check, at boot, when Android's clock changes and every few hours, is the backup: when Android is
 * more than a minute off, the internet's time wins until the two agree again.</li>
 * <li>While neither is known, the screens show no time and no azan is set, rather than one at a wrong hour.</li>
 * <li>When the internet does not answer and Android's clock is the reset one, the home router's clock: in a power cut
 * the internet line often goes down while a router on an inverter keeps the right time. It is trusted only when it
 * is not before the latest time seen, as a router that lost power too has lost its time.</li>
 * </ul>
 * The check reads the Date header of two plain-HTTP pages: HTTPS cannot be used, as its certificates fail on a clock
 * that thinks it is 2018 (res/xml/network_security_config.xml allows those two hosts only).
 */
final class Waqt {

    /** Earlier than this, Android's clock is the reset one: this code was written later. */
    private static final long BUILT = 1_796_000_000_000L;   // 2026-11-30
    /** Within this of the last time seen, Android's clock may have been set back a little, as the network corrects it. */
    private static final long SLACK = 3_600_000L;
    /** How far apart Android and the internet may be before the internet's time is used. */
    private static final long AGREE = 60_000L;
    private static final long EVERY = 6 * 3_600_000L, RETRY = 5 * 60_000L, SOON = 15_000L;
    private static final String[] URLS = {
            "http://clients3.google.com/generate_204", "http://www.msftconnecttest.com/connecttest.txt"};

    private static SharedPreferences prefs;
    /** Wall time minus elapsedRealtime, from the internet; used when useNet. */
    private static long netOffset;
    private static boolean useNet, checking;
    /** The latest trusted time seen: Android's clock is wrong while it is well before this. */
    private static long seen;
    /** elapsedRealtime of the next check due. */
    private static long due;

    private Waqt() {
    }

    private static synchronized void load(Context ctx) {
        if (prefs != null) return;
        prefs = ctx.getApplicationContext().getSharedPreferences("waqt", Context.MODE_PRIVATE);
        seen = Math.max(BUILT, prefs.getLong("seen", 0));
        // An offset from the internet holds only in the boot it was taken in: elapsedRealtime starts again at a boot.
        if (prefs.getInt("boot", -1) == boot(ctx)) {
            useNet = prefs.getBoolean("useNet", false);
            netOffset = prefs.getLong("netOffset", 0);
        }
    }

    private static int boot(Context ctx) {
        return Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }

    /** True when the time is known: from Android's clock while it looks right, or from the internet. */
    static synchronized boolean known(Context ctx) {
        load(ctx);
        return useNet || System.currentTimeMillis() > seen - SLACK;
    }

    /** Now, in wall-clock milliseconds; check known() first, as before then it is the reset clock's. */
    static synchronized long now(Context ctx) {
        load(ctx);
        long t = useNet ? SystemClock.elapsedRealtime() + netOffset : System.currentTimeMillis();
        if (t > seen + 10 * 60_000L && known(ctx)) {   // a few writes an hour at most
            seen = t;
            prefs.edit().putLong("seen", t).apply();
        }
        return t;
    }

    /** now() as a Calendar in the TV's time zone. */
    static Calendar calendar(Context ctx) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now(ctx));
        return c;
    }

    /** How far this clock is ahead of Android's: add it to a time of this clock to get Android's for an alarm. */
    static long behind(Context ctx) {
        return System.currentTimeMillis() - now(ctx);
    }

    /** Checks the internet if one is due (every few hours, sooner after a failed one); then runs after, on the main thread. */
    static synchronized void checkIfDue(Context ctx, Runnable after) {
        if (SystemClock.elapsedRealtime() >= due) check(ctx, after);
    }

    /** Asks the internet for the time now, in the background; after runs on the main thread once it has answered. */
    static synchronized void check(Context ctx, Runnable after) {
        load(ctx);
        if (checking) return;
        checking = true;
        due = SystemClock.elapsedRealtime() + RETRY;   // until it answers
        Context app = ctx.getApplicationContext();
        new Thread(() -> {
            long offset = fetch();
            String from = "internet";
            boolean lost;
            synchronized (Waqt.class) {
                lost = !useNet && System.currentTimeMillis() <= seen - SLACK;
            }
            if (offset == Long.MIN_VALUE && lost) {
                offset = router(app);
                from = "router";
            }
            synchronized (Waqt.class) {
                checking = false;
                if (offset != Long.MIN_VALUE && from.equals("router")
                        && SystemClock.elapsedRealtime() + offset < seen - SLACK) {
                    offset = Long.MIN_VALUE;   // the router lost its time in the same power cut
                }
                if (offset != Long.MIN_VALUE) {
                    take(app, offset, from);
                    if (from.equals("router")) due = SystemClock.elapsedRealtime() + RETRY;   // the internet, soon
                } else if (!useNet && System.currentTimeMillis() <= seen - SLACK) {
                    // No time at all, as after a power cut while Wi-Fi is still joining: ask again soon, not in 5 min.
                    due = SystemClock.elapsedRealtime() + SOON;
                }
            }
            if (after != null) new Handler(Looper.getMainLooper()).post(after);
        }, "waqt").start();
    }

    /** The internet's time is in: use it if Android's clock is off by more than AGREE, else follow Android's. */
    private static void take(Context ctx, long offset, String from) {
        long system = System.currentTimeMillis() - SystemClock.elapsedRealtime();
        useNet = Math.abs(offset - system) > AGREE;
        netOffset = offset;
        due = SystemClock.elapsedRealtime() + EVERY;
        seen = Math.max(seen, SystemClock.elapsedRealtime() + offset);
        prefs.edit().putInt("boot", boot(ctx)).putBoolean("useNet", useNet).putLong("netOffset", offset)
                .putLong("seen", seen).apply();
        android.util.Log.i("Waqt", from + " time " + (useNet ? "used, Android is off by " : "agrees, Android off by ")
                + (system - offset) / 1000 + " s");
    }

    /** Wall time minus elapsedRealtime from the first host that answers, or Long.MIN_VALUE. */
    private static long fetch() {
        for (String u : URLS) {
            HttpURLConnection c = null;
            try {
                long sent = SystemClock.elapsedRealtime();
                c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(3000);
                c.setReadTimeout(3000);
                c.setUseCaches(false);
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("HEAD");
                c.getResponseCode();
                long back = SystemClock.elapsedRealtime();
                long date = c.getHeaderFieldDate("Date", 0);
                // Date has whole seconds (half a second on average is lost), stamped about halfway through the trip.
                if (date > BUILT) return date + 500 + (back - sent) / 2 - back;
            } catch (Exception ignored) {   // no network yet: the next host, then a later try
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return Long.MIN_VALUE;
    }

    /**
     * The home router's time from the Date header of its own web page, or Long.MIN_VALUE. A plain socket, as the
     * app allows clear-text HTTP only to the two hosts in URLS, and the router's address differs in every home.
     */
    private static long router(Context app) {
        InetAddress gateway = gateway(app);
        if (gateway == null) return Long.MIN_VALUE;
        try (Socket s = new Socket()) {
            long sent = SystemClock.elapsedRealtime();
            s.connect(new InetSocketAddress(gateway, 80), 2000);
            s.setSoTimeout(3000);
            s.getOutputStream().write(("HEAD / HTTP/1.0\r\nHost: " + gateway.getHostAddress() + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
            for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) {
                if (!line.regionMatches(true, 0, "Date:", 0, 5)) continue;
                long back = SystemClock.elapsedRealtime();
                SimpleDateFormat f = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("GMT"));
                Date date = f.parse(line.substring(5).trim());
                if (date != null && date.getTime() > BUILT) return date.getTime() + 500 + (back - sent) / 2 - back;
                break;
            }
        } catch (Exception ignored) {   // no router page, or no Date on it
        }
        return Long.MIN_VALUE;
    }

    /** The IPv4 gateway of the network in use: the home router. */
    private static InetAddress gateway(Context app) {
        ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
        Network n = cm == null ? null : cm.getActiveNetwork();
        LinkProperties lp = n == null ? null : cm.getLinkProperties(n);
        if (lp == null) return null;
        for (RouteInfo r : lp.getRoutes()) {
            if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) return r.getGateway();
        }
        return null;
    }

    /** A clock line that ticks with Waqt, in a fixed pattern ("h:mm", "ss", "a"); dashes while the time is not known. */
    static TextView clockView(Context ctx, String pattern) {
        TextView t = new TextView(ctx);
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (!t.isAttachedToWindow()) return;
            long ms = now(ctx);
            t.setText(known(ctx) ? f.format(new Date(ms)) : pattern.replaceAll("[a-zA-Z]", "-"));
            t.postDelayed(tick[0], 1000 - ms % 1000 + 20);
        };
        t.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(android.view.View v) {
                tick[0].run();
            }

            @Override
            public void onViewDetachedFromWindow(android.view.View v) {
                t.removeCallbacks(tick[0]);
            }
        });
        return t;
    }
}
