package com.gathin.tvhome;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * Wi-Fi Advanced, opened from Home's network pill: the live details of the connection (signal, band, channel, link
 * speed, IP, gateway, DNS and Private DNS, whether the internet is reachable) beside shortcuts into the system's own
 * network screens, where networks are joined, forgotten and given static IPs or proxies. Back closes it.
 */
public class WifiActivity extends Activity {

    private static final long REFRESH_MS = 2000;

    /** Android TV's own network screens; each is offered only where this firmware has it. */
    private static final ComponentName TV_NETWORK =
            new ComponentName("com.android.tv.settings", "com.android.tv.settings.connectivity.NetworkActivity");
    private static final ComponentName SONY_NETWORK =
            new ComponentName("com.android.tv.settings", "com.android.tv.settings.oemlink.NetworkSettingsActivity");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<TextView> values = new ArrayList<>();
    private TextView title, status;
    private float d;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            show();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    private static final String[] KEYS = {
            "Signal", "Band", "Channel", "Link speed", "Wi-Fi standard", "IP address", "Gateway", "DNS",
            "Private DNS", "BSSID", "MAC"};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        d = getResources().getDisplayMetrics().density;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xB3000000);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(18), dp(22), dp(18));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xF0222833, 0xF0121620});
        bg.setCornerRadius(dp(18));
        bg.setStroke(Math.max(1, dp(1) / 2 + 1), 0x40FFFFFF);
        panel.setBackground(bg);
        root.addView(panel, new FrameLayout.LayoutParams(dp(560), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        TextView caption = text("WI-FI ADVANCED", 9, 0x99FFFFFF, R.string.font_medium);
        caption.setLetterSpacing(0.12f);
        panel.addView(caption);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        title = text("", 20, 0xFFFFFFFF, R.string.font_medium);
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        status = text("", 10, 0xFFFFFFFF, R.string.font_medium);
        status.setPadding(dp(9), dp(3), dp(9), dp(3));
        head.addView(status);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.bottomMargin = dp(12);
        panel.addView(head, hp);

        LinearLayout columns = new LinearLayout(this);
        panel.addView(columns);

        // Left: the details.
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        for (String key : KEYS) {
            LinearLayout row = new LinearLayout(this);
            row.addView(text(key, 11, 0x8CFFFFFF, R.string.font_regular),
                    new LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.WRAP_CONTENT));
            TextView v = text("–", 11, 0xFFFFFFFF, R.string.font_medium);
            values.add(v);
            row.addView(v, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rp.bottomMargin = dp(5);
            info.addView(row, rp);
        }
        columns.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // Right: the shortcuts.
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(190), LinearLayout.LayoutParams.WRAP_CONTENT);
        ap.setMarginStart(dp(16));
        columns.addView(actions, ap);
        Intent wifi = SystemSettings.intent(this, Settings.ACTION_WIFI_SETTINGS);
        View first = action(actions, "Wi-Fi networks", "Join, forget, password", wifi);
        // On most TVs the Wi-Fi screen is Network & Internet itself; list it only when it is a different screen.
        Intent network = known(new Intent().setComponent(TV_NETWORK));
        ComponentName wifiScreen = wifi != null ? wifi.resolveActivity(getPackageManager()) : null;
        if (!TV_NETWORK.equals(wifiScreen)) action(actions, "Network & Internet", "Static IP, proxy, DNS", network);
        action(actions, "Sony network setup", "Wired, Wi-Fi Direct, test", known(new Intent().setComponent(SONY_NETWORK)));
        action(actions, "Data saver & usage", "Background data", known(new Intent(Settings.ACTION_DATA_USAGE_SETTINGS)));

        setContentView(root);
        if (first != null) first.requestFocus();
    }

    @Override
    protected void onStart() {
        super.onStart();
        handler.post(refresh);
    }

    @Override
    protected void onStop() {
        handler.removeCallbacks(refresh);
        super.onStop();
    }

    // ---- details ----

    private void show() {
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        WifiInfo w = wm != null ? wm.getConnectionInfo() : null;
        Network net = cm != null ? cm.getActiveNetwork() : null;
        NetworkCapabilities caps = net != null ? cm.getNetworkCapabilities(net) : null;
        LinkProperties lp = net != null ? cm.getLinkProperties(net) : null;
        boolean onWifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);

        if (wm != null && !wm.isWifiEnabled()) {
            title.setText("Wi-Fi is off");
        } else if (w == null || w.getNetworkId() == -1) {
            title.setText("Not connected");
        } else {
            String ssid = w.getSSID();
            if (ssid != null && ssid.startsWith("\"") && ssid.endsWith("\"")) ssid = ssid.substring(1, ssid.length() - 1);
            title.setText(ssid == null || ssid.equals(WifiManager.UNKNOWN_SSID) ? "Wi-Fi" : ssid);
        }
        boolean validated = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        setStatus(net == null ? "Offline" : validated ? "Internet OK" : "No internet",
                net == null ? 0xFFFF5A5F : validated ? 0xFF2FB955 : 0xFFE0A030);

        boolean have = w != null && w.getNetworkId() != -1;
        int rssi = have ? w.getRssi() : 0;
        int freq = have ? w.getFrequency() : 0;
        set(0, have ? rssi + " dBm  ·  " + quality(rssi) : "–");
        set(1, have ? (freq >= 5925 ? "6 GHz" : freq >= 4900 ? "5 GHz" : "2.4 GHz") + "  ·  " + freq + " MHz" : "–");
        set(2, have ? String.valueOf(channel(freq)) : "–");
        set(3, have ? w.getLinkSpeed() + " Mbps" : "–");
        set(4, have && Build.VERSION.SDK_INT >= 30 ? standard(w.getWifiStandard()) : "–");
        set(5, lp != null ? ipv4(lp) : "–");
        set(6, lp != null ? gateway(lp) : "–");
        set(7, lp != null ? dns(lp) : "–");
        set(8, privateDns(lp));
        set(9, have && w.getBSSID() != null ? w.getBSSID() : "–");
        // Android hides the real address from apps and hands out 02:00:00:00:00:00.
        String mac = have ? w.getMacAddress() : null;
        set(10, mac == null || mac.equals("02:00:00:00:00:00") ? "Hidden by Android" : mac);
        if (!onWifi && net != null) title.setText("Wired / other network");
    }

    private void set(int i, String v) {
        values.get(i).setText(v);
    }

    private void setStatus(String s, int color) {
        status.setText(s);
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(dp(9));
        pill.setColor(color);
        status.setBackground(pill);
    }

    private static String quality(int rssi) {
        if (rssi >= -55) return "Excellent";
        if (rssi >= -67) return "Good";
        if (rssi >= -75) return "Fair";
        return "Weak";
    }

    private static int channel(int freq) {
        if (freq == 2484) return 14;
        if (freq >= 2412 && freq < 2484) return (freq - 2407) / 5;
        if (freq >= 5955) return (freq - 5950) / 5;
        if (freq >= 5000) return (freq - 5000) / 5;
        return 0;
    }

    private static String standard(int s) {
        switch (s) {
            case 1: return "Legacy (802.11a/b/g)";
            case 4: return "Wi-Fi 4 (802.11n)";
            case 5: return "Wi-Fi 5 (802.11ac)";
            case 6: return "Wi-Fi 6 (802.11ax)";
            default: return "–";
        }
    }

    private static String ipv4(LinkProperties lp) {
        for (LinkAddress a : lp.getLinkAddresses()) {
            if (a.getAddress() instanceof Inet4Address) return a.getAddress().getHostAddress() + "/" + a.getPrefixLength();
        }
        return "–";
    }

    private static String gateway(LinkProperties lp) {
        for (RouteInfo r : lp.getRoutes()) {
            if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) return r.getGateway().getHostAddress();
        }
        return "–";
    }

    private static String dns(LinkProperties lp) {
        StringBuilder sb = new StringBuilder();
        for (InetAddress a : lp.getDnsServers()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(a.getHostAddress());
        }
        return sb.length() == 0 ? "–" : sb.toString();
    }

    private String privateDns(LinkProperties lp) {
        String mode = Settings.Global.getString(getContentResolver(), "private_dns_mode");
        if ("off".equals(mode)) return "Off";
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return mode == null ? "Off" : mode;   // Android 8: no Private DNS
        String host = lp != null ? lp.getPrivateDnsServerName() : null;
        if (host != null) return host + (lp.isPrivateDnsActive() ? "  ·  active" : "  ·  not reachable");
        return lp != null && lp.isPrivateDnsActive() ? "Automatic  ·  active" : "Automatic";
    }

    // ---- shortcuts ----

    /** The intent when something on this TV opens it, else null. */
    private Intent known(Intent i) {
        return i.resolveActivity(getPackageManager()) != null ? i : null;
    }

    /** A focusable row that opens the intent; nothing when the intent is null. */
    private View action(LinearLayout parent, String name, String hint, Intent intent) {
        if (intent == null) return null;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(11), dp(7), dp(11), dp(7));
        row.setFocusable(true);
        row.setClickable(true);
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(dp(10));
        focused.setColor(0x38FFFFFF);
        focused.setStroke(Math.max(1, Math.round(d)), 0x8CFFFFFF);
        GradientDrawable plain = new GradientDrawable();
        plain.setCornerRadius(dp(10));
        plain.setColor(0x12FFFFFF);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{}, plain);
        row.setBackground(s);
        row.addView(text(name, 12, 0xFFFFFFFF, R.string.font_medium));
        row.addView(text(hint, 9, 0x8CFFFFFF, R.string.font_regular));
        row.setOnClickListener(v -> {
            try {
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                Toast.makeText(this, "Can't open " + name, Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(7);
        parent.addView(row, p);
        return row;
    }

    // ---- views ----

    private TextView text(String s, int sp, int color, int font) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        try {
            Typeface f = UiFont.get(this, font);
            if (f != null) t.setTypeface(f);
        } catch (Exception ignored) {
            // the system font is fine
        }
        return t;
    }

    private int dp(float v) {
        return Math.round(v * d);
    }
}
