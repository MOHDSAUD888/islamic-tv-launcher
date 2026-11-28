package com.gathin.tvhome;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * New landscape photos from Unsplash for the wallpaper rotation, while Home is visible. On only when a theme's
 * config.json has "unsplash_key" (an Unsplash Access Key). The theme's wallpapers/ holds two slots, unsplash-a.jpg and
 * unsplash-b.jpg, and WallpaperPlayer rotates between them (wallpaper_rotation_minutes); each round this replaces the
 * older slot with a new photo and writes its photographer to captions.txt, as Unsplash's guidelines ask.
 */
final class UnsplashFeed {
    private static final String TAG = "UnsplashFeed";
    static final String[] SLOTS = {"unsplash-a.jpg", "unsplash-b.jpg"};
    private static final long EVERY_MS = 2 * 60_000L;

    private final String key;
    private final File dir;
    private final int width, height;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** Photos listed but not shown yet: {image url, photographer, download_location}. Worker thread only. */
    private final ArrayDeque<String[]> queue = new ArrayDeque<>();
    private volatile long fetchedAt;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (System.currentTimeMillis() - fetchedAt >= EVERY_MS - 5_000) worker.execute(UnsplashFeed.this::next);
            main.postDelayed(this, EVERY_MS);
        }
    };

    /** The feed when the theme has an Unsplash key, else null. Reads the launcher's private copy of config.json. */
    static UnsplashFeed from(Context ctx) {
        JSONObject o = Config.read(new File(ctx.getFilesDir(), Config.FILE_NAME));
        String key = o == null ? "" : o.optString("unsplash_key", "").trim();
        File ext = ctx.getExternalFilesDir(null);
        if (key.isEmpty() || ext == null) return null;
        android.util.DisplayMetrics m = ctx.getResources().getDisplayMetrics();
        return new UnsplashFeed(key, new File(ext, "wallpapers"), Math.max(m.widthPixels, m.heightPixels),
                Math.min(m.widthPixels, m.heightPixels));
    }

    private UnsplashFeed(String key, File dir, int width, int height) {
        this.key = key;
        this.dir = dir;
        this.width = width;
        this.height = height;
    }

    void start() {
        main.removeCallbacks(tick);
        main.post(tick);
    }

    void stop() {
        main.removeCallbacks(tick);
    }

    void close() {
        stop();
        worker.shutdownNow();
    }

    private void next() {
        try {
            if (queue.isEmpty()) list();
            String[] photo = queue.poll();
            if (photo == null) return;
            File slot = olderSlot();
            File tmp = new File(dir, slot.getName() + ".part");
            try (InputStream in = open(photo[0], false); OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            // Renamed whole, so the rotation never decodes a half-written picture.
            if (!tmp.renameTo(slot)) throw new Exception("could not replace " + slot.getName());
            writeCaption(slot.getName(), "Photo: " + photo[1] + " / Unsplash");
            fetchedAt = System.currentTimeMillis();
            // Unsplash asks for this request whenever a photo is used, as a wallpaper is.
            if (!photo[2].isEmpty()) open(photo[2], true).close();
        } catch (Exception e) {
            Log.w(TAG, "no new photo: " + e);
        }
    }

    /** Ten random landscape photos in one request: the free key allows 50 requests an hour. */
    private void list() throws Exception {
        String body;
        try (InputStream in = open("https://api.unsplash.com/photos/random?count=10&orientation=landscape"
                + "&content_filter=high&query=landscape%20nature", true)) {
            body = new String(readAll(in), StandardCharsets.UTF_8);
        }
        JSONArray photos = new JSONArray(body);
        for (int i = 0; i < photos.length(); i++) {
            JSONObject p = photos.getJSONObject(i);
            String raw = p.getJSONObject("urls").optString("raw");
            if (!raw.startsWith("https://")) continue;
            queue.add(new String[]{raw + (raw.contains("?") ? "&" : "?") + "w=" + width + "&h=" + height
                    + "&fit=crop&crop=entropy&fm=jpg&q=82",
                    p.getJSONObject("user").optString("name", "Unsplash"),
                    p.getJSONObject("links").optString("download_location", "")});
        }
    }

    private InputStream open(String url, boolean api) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(20_000);
        if (api) {
            c.setRequestProperty("Authorization", "Client-ID " + key);
            c.setRequestProperty("Accept-Version", "v1");
        }
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode() + " for " + c.getURL().getPath());
        return c.getInputStream();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }

    /** The slot changed longest ago (a missing one first), which is not the one on screen. */
    private File olderSlot() {
        File a = new File(dir, SLOTS[0]), b = new File(dir, SLOTS[1]);
        return a.lastModified() <= b.lastModified() ? a : b;
    }

    private void writeCaption(String file, String name) throws Exception {
        Map<String, String> names = new TreeMap<>(WallpaperCaptions.read(dir));
        names.put(file, name.replace('\t', ' ').replace('\n', ' '));
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> e : names.entrySet()) text.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        File tmp = new File(dir, WallpaperCaptions.FILE_NAME + ".part");
        Files.write(tmp.toPath(), Collections.singletonList(text.toString().trim()), StandardCharsets.UTF_8);
        if (!tmp.renameTo(new File(dir, WallpaperCaptions.FILE_NAME))) throw new Exception("could not write captions");
    }
}
