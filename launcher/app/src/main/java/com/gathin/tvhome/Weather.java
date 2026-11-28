package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Live weather for the screensaver from Open-Meteo (free, no key): now, today's high and low, sunrise and
 * sunset, and the next hours. The last answer is kept in preferences so the screensaver has something to show
 * at once and while offline. fetch() blocks; call it off the main thread.
 */
final class Weather {

    /** One reading. Temperatures in °C, wind in km/h, times as "HH:mm" local. */
    static final class Now {
        double temp, feels, high, low, wind;
        int humidity, code;
        boolean isDay;
        String sunrise = "", sunset = "";
        String[] hourLabels = new String[0];
        double[] hourTemps = new double[0];
        int[] hourCodes = new int[0];
        /** The coming days, today first: "Today", "Tue", … with their low, high and weather code. */
        String[] dayNames = new String[0];
        double[] dayMin = new double[0], dayMax = new double[0];
        int[] dayCodes = new int[0];
        long fetchedAt;
    }

    private static final String PREFS = "weather";
    private static final String TAG = "TvHome.Weather";

    private Weather() {
    }

    static Now cached(Context context) {
        String json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("json", null);
        long at = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("at", 0);
        if (json == null) return null;
        try {
            Now n = parse(new JSONObject(json));
            n.fetchedAt = at;
            return n;
        } catch (Exception e) {
            return null;
        }
    }

    static Now fetch(Context context, double lat, double lon) {
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,is_day"
                        + "&hourly=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset,weather_code"
                        + "&timezone=auto&forecast_days=5", lat, lon);
        HttpURLConnection http = null;
        try {
            http = (HttpURLConnection) new URL(url).openConnection();
            http.setConnectTimeout(15000);
            http.setReadTimeout(15000);
            int status = http.getResponseCode();
            if (status != 200) {
                Log.w(TAG, "Open-Meteo answered HTTP " + status);
                return null;
            }
            String body;
            try (InputStream in = http.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
                body = buf.toString("UTF-8");
            }
            Now now = parse(new JSONObject(body));
            now.fetchedAt = System.currentTimeMillis();
            SharedPreferences.Editor e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
            e.putString("json", body).putLong("at", now.fetchedAt).apply();
            return now;
        } catch (Exception e) {
            Log.w(TAG, "weather fetch failed", e);
            return null;
        } finally {
            if (http != null) http.disconnect();
        }
    }

    private static Now parse(JSONObject root) throws Exception {
        Now n = new Now();
        JSONObject cur = root.getJSONObject("current");
        n.temp = cur.getDouble("temperature_2m");
        n.feels = cur.getDouble("apparent_temperature");
        n.humidity = cur.getInt("relative_humidity_2m");
        n.code = cur.getInt("weather_code");
        n.wind = cur.getDouble("wind_speed_10m");
        n.isDay = cur.optInt("is_day", 1) == 1;
        // The place's local time now ("yyyy-MM-ddTHH"), not the answer's: a cached answer from hours or days ago
        // must still start its forecast at the coming hour and at today.
        long offsetMs = root.has("utc_offset_seconds") ? root.getLong("utc_offset_seconds") * 1000L
                : java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis());
        java.text.SimpleDateFormat local = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US);
        local.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        String hourNow = local.format(new java.util.Date(System.currentTimeMillis() + offsetMs));
        String today = hourNow.substring(0, 10);
        JSONObject daily = root.getJSONObject("daily");
        JSONArray days = daily.getJSONArray("time");
        int first = 0;
        while (first < days.length() - 1 && days.getString(first).compareTo(today) < 0) first++;
        n.high = daily.getJSONArray("temperature_2m_max").getDouble(first);
        n.low = daily.getJSONArray("temperature_2m_min").getDouble(first);
        n.sunrise = hhmm(daily.getJSONArray("sunrise").getString(first));
        n.sunset = hhmm(daily.getJSONArray("sunset").getString(first));
        JSONArray dayCodes = daily.optJSONArray("weather_code");
        int dayCount = days.getString(first).compareTo(today) < 0 ? 0 : days.length() - first;
        n.dayNames = new String[dayCount];
        n.dayMin = new double[dayCount];
        n.dayMax = new double[dayCount];
        n.dayCodes = new int[dayCount];
        for (int k = 0; k < dayCount; k++) {
            String date = days.getString(first + k);
            n.dayNames[k] = date.equals(today) ? "Today" : java.time.LocalDate.parse(date).getDayOfWeek()
                    .getDisplayName(java.time.format.TextStyle.SHORT, Locale.US);
            n.dayMin[k] = daily.getJSONArray("temperature_2m_min").getDouble(first + k);
            n.dayMax[k] = daily.getJSONArray("temperature_2m_max").getDouble(first + k);
            n.dayCodes[k] = dayCodes != null ? dayCodes.getInt(first + k) : 0;
        }
        // The next six hours, starting after the current one.
        JSONObject hourly = root.getJSONObject("hourly");
        JSONArray times = hourly.getJSONArray("time");
        JSONArray temps = hourly.getJSONArray("temperature_2m");
        JSONArray codes = hourly.getJSONArray("weather_code");
        int start = times.length();
        for (int i = 0; i < times.length(); i++) {
            String t = times.getString(i);
            if (t.length() >= 13 && t.substring(0, 13).compareTo(hourNow) > 0) {
                start = i;
                break;
            }
        }
        int count = Math.max(0, Math.min(6, times.length() - start));
        n.hourLabels = new String[count];
        n.hourTemps = new double[count];
        n.hourCodes = new int[count];
        for (int k = 0; k < count; k++) {
            n.hourLabels[k] = hourLabel(times.getString(start + k));
            n.hourTemps[k] = temps.getDouble(start + k);
            n.hourCodes[k] = codes.getInt(start + k);
        }
        return n;
    }

    private static String hhmm(String iso) {
        int t = iso.indexOf('T');
        return t >= 0 && iso.length() >= t + 6 ? iso.substring(t + 1, t + 6) : iso;
    }

    /** "2026-11-02T15:00" → "3 PM". */
    private static String hourLabel(String iso) {
        try {
            int h = Integer.parseInt(hhmm(iso).substring(0, 2));
            int h12 = h % 12 == 0 ? 12 : h % 12;
            return h12 + (h < 12 ? " AM" : " PM");
        } catch (Exception e) {
            return "";
        }
    }

    /** WMO weather code in words. */
    static String describe(int code) {
        if (code == 0) return "Clear sky";
        if (code == 1) return "Mostly clear";
        if (code == 2) return "Partly cloudy";
        if (code == 3) return "Overcast";
        if (code == 45 || code == 48) return "Fog";
        if (code >= 51 && code <= 57) return "Drizzle";
        if (code >= 61 && code <= 67) return code >= 65 ? "Heavy rain" : "Rain";
        if (code >= 71 && code <= 77) return "Snow";
        if (code >= 80 && code <= 82) return "Rain showers";
        if (code == 85 || code == 86) return "Snow showers";
        if (code >= 95) return "Thunderstorm";
        return "—";
    }

    /** The icon family for a code: 0 sun/moon, 1 partly cloudy, 2 cloud, 3 fog, 4 rain, 5 storm, 6 snow. */
    static int kind(int code) {
        if (code <= 1) return 0;
        if (code == 2) return 1;
        if (code == 3) return 2;
        if (code == 45 || code == 48) return 3;
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return 6;
        if (code >= 95) return 5;
        if (code >= 51) return 4;
        return 2;
    }
}
