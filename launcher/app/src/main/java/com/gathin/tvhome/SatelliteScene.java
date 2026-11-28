package com.gathin.tvhome;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * The Live Satellite view (layout dream_satellite), shared by the screensaver (SatelliteDream) and the app
 * (SatelliteActivity): the satellite map around India as a loop of the last three hours (SatelliteMap), the data
 * layers (Overlays, WindView, Cyclones) and the time and five-day forecast on liquid glass. The Map Layers menu at
 * the bottom right switches layers in the app, and shows which are on in the screensaver.
 * A new picture is fetched every fifteen minutes; the layers and the weather are refreshed with it.
 */
final class SatelliteScene {

    /** How often to look for a new picture: a new one is ready every 15 minutes, and is shown within 5 of it. */
    private static final long SYNC_MS = 5 * 60_000L;
    /** Downloads at once: the servers answer slowly, so several in flight fill the wait. */
    private static final int DOWNLOADS = 4;
    /**
     * The loop: each picture dissolves into the next over the whole step with no pause between, so the clouds seem
     * to flow rather than jump 15 minutes at a time; the newest is held before the loop starts again.
     */
    private static final long STEP_MS = 1200, HOLD_MS = 2500, RESTART_MS = 700;
    /** How long a zoom may show the stretched old picture while the new area's first picture comes. */
    private static final long PREVIEW_MAX_MS = 8000;

    private final Context ctx;
    private final boolean interactive;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ExecutorService worker;
    /** The worker of the last run, still finishing a download after stop(); the next one waits for it. */
    private ExecutorService retired;
    private final SatelliteMap map;
    private final Overlays overlays;
    private final SatLayers layers;
    private final ImageView back, front, overlayView, labelView;
    private final WindView windView;
    private final View holder, liveDot, layersBtn, moveBtn;
    private final GlassPanel movePanel;
    private final JoystickView pad;
    private final TextView zoomLabel, padHint;
    private final FrameLayout stormLayer;
    private final GlassPanel clockCard, forecastCard, liveCard, menuCard;
    private final TextView time, liveLabel, tempsPage;
    private final LinearLayout temps, menuRows;
    /** The temperature list: place names and °C, home first; shown a page at a time. */
    private final List<String> tempNames = new ArrayList<>();
    private final List<Double> tempValues = new ArrayList<>();
    private int tempPage;
    /** Home's temperature from the weather, which the list puts first. */
    private double homeTemp = Double.NaN;
    /** Whether home is in the area on screen, so the list starts with it. */
    private boolean homeShown = true;
    private static final int TEMP_ROWS = 9;
    /** The list's length at most: the largest places, four pages. */
    private static final int TEMP_MAX = TEMP_ROWS * 4;
    private static final long TEMP_PAGE_MS = 8000;
    private final Runnable nextTempPage = new Runnable() {
        @Override
        public void run() {
            tempPage++;
            renderTemps();
        }
    };
    /** The composed pictures by slot, oldest first. Main thread only. */
    private final TreeMap<Long, Bitmap> frames = new TreeMap<>();
    /** The storms last fetched. Worker thread only. */
    private List<Cyclones.Storm> storms = new ArrayList<>();
    private String stormKey = "";
    private int position = -1;
    /** The time of the picture on screen, for where the storms are drawn; 0 before the first. */
    private long shownSlot;
    /** The storms' symbols and name labels, in the order of stormList. */
    private final List<View[]> stormViews = new ArrayList<>();
    private List<Cyclones.Storm> stormList = new ArrayList<>();
    /** Bumped on every area change (main thread); work for an older area is dropped. */
    private volatile int generation;
    /** The newest area chosen, and the generation the worker last applied with it (worker thread). */
    private volatile MapArea committed;
    private int appliedGen;
    /** The area the owner chose and the area the frames on screen show (they differ until the new frames come). */
    private MapArea target, shown;
    /** Waiting for the first frame of a new area: the old picture stays, stretched to preview the new area. */
    private boolean awaitingFirst;
    /** The new area's layers, held until its first frame shows. */
    private Runnable pendingOverlay;
    private final Runnable commitArea = this::commitArea;
    private final int width, height;
    private final double lat, lon;
    private final String city;
    private boolean running;
    private ObjectAnimator pulse;
    private final List<ObjectAnimator> spins = new ArrayList<>();
    private final SimpleDateFormat clock = new SimpleDateFormat("d MMM  h:mm a", Locale.US);

    private final Runnable syncTick = new Runnable() {
        @Override
        public void run() {
            sync();
            handler.postDelayed(this, SYNC_MS);
        }
    };

    private final Runnable step = this::step;

    /** root is the inflated dream_satellite layout; interactive makes the Map Layers menu take the remote. */
    SatelliteScene(Context context, View root, boolean interactive) {
        ctx = context;
        this.interactive = interactive;
        holder = root.findViewById(R.id.satHolder);
        back = root.findViewById(R.id.satBack);
        front = root.findViewById(R.id.satFront);
        overlayView = root.findViewById(R.id.satOverlay);
        labelView = root.findViewById(R.id.satLabels);
        stormLayer = root.findViewById(R.id.satStorms);
        clockCard = root.findViewById(R.id.satClockCard);
        forecastCard = root.findViewById(R.id.satForecast);
        liveCard = root.findViewById(R.id.satLive);
        menuCard = root.findViewById(R.id.satMenu);
        menuRows = root.findViewById(R.id.satMenuRows);
        layersBtn = root.findViewById(R.id.satLayersBtn);
        moveBtn = root.findViewById(R.id.satMoveBtn);
        movePanel = root.findViewById(R.id.satMovePanel);
        // The glass shows the clouds behind it, white by day: a dark tint keeps the white text readable on them.
        for (GlassPanel p : new GlassPanel[]{clockCard, forecastCard, liveCard, menuCard, movePanel}) p.setShade(0x8C070B12);
        pad = root.findViewById(R.id.satPad);
        zoomLabel = root.findViewById(R.id.satZoomLabel);
        padHint = root.findViewById(R.id.satPadHint);
        liveDot = root.findViewById(R.id.satLiveDot);
        liveLabel = root.findViewById(R.id.satLiveLabel);
        time = root.findViewById(R.id.satTime);
        temps = root.findViewById(R.id.satTemps);
        tempsPage = root.findViewById(R.id.satTempsPage);
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        width = dm.widthPixels;
        height = dm.heightPixels;
        lat = parse(ctx.getString(R.string.latitude), 21.42);
        lon = parse(ctx.getString(R.string.longitude), 39.83);
        city = ctx.getString(R.string.weather_city);
        target = shown = MapArea.saved(ctx);
        map = new SatelliteMap(ctx, width, height, target);
        overlays = new Overlays(ctx, width, height, target);
        layers = new SatLayers(ctx);
        windView = new WindView(ctx);
        ((FrameLayout) root.findViewById(R.id.satWind)).addView(windView,
                new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        buildMenu();
        float d = ctx.getResources().getDisplayMetrics().density;
        for (View b : new View[]{layersBtn, moveBtn, root.findViewById(R.id.satZoomIn), root.findViewById(R.id.satZoomOut),
                root.findViewById(R.id.satZoomHome)}) {
            b.setBackground(circleBackground(d));
            b.setOnFocusChangeListener((v, focused) ->
                    v.animate().scaleX(focused ? 1.12f : 1f).scaleY(focused ? 1.12f : 1f).setDuration(150).start());
        }
        layersBtn.setOnClickListener(v -> toggleMenu());
        moveBtn.setOnClickListener(v -> toggleMove());
        root.findViewById(R.id.satZoomIn).setOnClickListener(v -> changeArea(target.zoomed(1)));
        root.findViewById(R.id.satZoomOut).setOnClickListener(v -> changeArea(target.zoomed(-1)));
        root.findViewById(R.id.satZoomHome).setOnClickListener(v -> changeArea(MapArea.home()));
        pad.setListener((dx, dy) -> changeArea(target.panned(dx, dy)));
        pad.setOnClickListener(v -> showPadHint());
        showPadHint();
        zoomLabel.setText(target.label());
        time.setText("Satellite  ·  loading pictures…");
        Weather.Now cached = Weather.cached(ctx);
        if (cached != null) showWeather(cached);
        renderTemps();
    }

    void start() {
        running = true;
        // Downloads and composing run at background priority, so the loop's animation keeps the CPU it needs.
        worker = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "satellite"));
        long now = System.currentTimeMillis();
        ExecutorService previous = retired;
        retired = null;
        worker.execute(() -> {
            int gen = appliedGen;
            // Back in the app soon after leaving it: a download of the last run may still be going (it does not
            // stop on interrupt). Let it end first, so two threads never share the map, the layers or the storms.
            if (previous != null) {
                try {
                    previous.awaitTermination(3, TimeUnit.MINUTES);
                } catch (InterruptedException e) {
                    return;
                }
            }
            // What is cached first, so the loop starts at once; then the newest pictures.
            Cities.load(ctx);
            map.setRain(layers.on(SatLayers.RADAR));
            storms = Cyclones.cached(ctx, now);
            stormKey = key(storms);
            showOverlays(gen);
            long[] want = SatelliteMap.wanted(now);
            for (int i = want.length - 1; i >= 0; i--) if (map.have(want[i])) composeFrame(want[i], want[0], gen);
        });
        handler.post(syncTick);
        handler.post(step);
        startMotion();
        // Left while a move was waiting to be drawn: draw it now.
        if (!target.equals(shown)) handler.post(commitArea);
        if (interactive) layersBtn.requestFocus();
    }

    // ---- zoom and move ----

    /**
     * Shows another area: at once the picture on screen is stretched and moved to preview it, and shortly after (so a
     * run of presses makes one change) the new area's pictures are fetched and drawn. The choice is kept.
     */
    private void changeArea(MapArea next) {
        if (next.equals(target)) return;
        target = next;
        next.save(ctx);
        zoomLabel.setText(next.label());
        float s = (float) (shown.lonSpan() / next.lonSpan());
        holder.setPivotX(0);
        holder.setPivotY(0);
        holder.animate().scaleX(s).scaleY(s).translationX(-shown.x(next.lon0, width) * s)
                .translationY(-shown.y(next.lat1, height) * s).setDuration(250).start();
        handler.removeCallbacks(commitArea);
        handler.postDelayed(commitArea, 800);
    }

    private void commitArea() {
        if (worker == null) return;
        committed = target;
        generation++;
        awaitingFirst = true;
        pendingOverlay = null;
        frames.clear();
        position = -1;
        long now = System.currentTimeMillis();
        worker.execute(() -> {
            // Always the newest choice: an earlier commit still queued must not leave the map on an old area while
            // the generation already belongs to a newer one.
            int gen = generation;
            MapArea a = committed;
            appliedGen = gen;
            if (!a.equals(map.area())) {
                map.setArea(a);
                overlays.setArea(a);
            }
            showOverlays(gen);
            long[] want = SatelliteMap.wanted(now);
            for (int i = want.length - 1; i >= 0; i--) {
                if (gen == generation && map.have(want[i])) composeFrame(want[i], want[0], gen);
            }
        });
        handler.removeCallbacks(syncTick);
        handler.post(syncTick);
        handler.removeCallbacks(endPreview);
        handler.postDelayed(endPreview, PREVIEW_MAX_MS);
    }

    /**
     * No picture of the new area yet (the satellite server is slow or failing): stop stretching the old area's
     * picture, which blurs and misplaces everything, and show the new area's names and layers sharp on the dark map.
     * Its pictures join the loop when they come.
     */
    private final Runnable endPreview = this::endPreview;

    private void endPreview() {
        if (!awaitingFirst || !running) return;
        awaitingFirst = false;
        shown = committed;
        holder.animate().cancel();
        holder.setScaleX(1f);
        holder.setScaleY(1f);
        holder.setTranslationX(0f);
        holder.setTranslationY(0f);
        front.animate().cancel();
        front.setImageDrawable(null);
        back.setImageDrawable(null);
        if (pendingOverlay != null) {
            pendingOverlay.run();
            pendingOverlay = null;
        }
    }

    /** The first picture of a new area: the preview stretch ends and the loop starts again from it. */
    private void showFirst(MapArea a, long slot, Bitmap picture) {
        handler.removeCallbacks(endPreview);
        awaitingFirst = false;
        shown = a;
        holder.animate().cancel();
        holder.setScaleX(1f);
        holder.setScaleY(1f);
        holder.setTranslationX(0f);
        holder.setTranslationY(0f);
        front.animate().cancel();
        back.setImageDrawable(null);
        front.setAlpha(1f);
        front.setImageBitmap(picture);
        position = frames.headMap(slot).size();
        if (pendingOverlay != null) {
            pendingOverlay.run();
            pendingOverlay = null;
        } else {
            overlayView.setImageDrawable(null);
            labelView.setImageDrawable(null);
            showStorms(new ArrayList<>(), new float[0][]);
            windView.stop();
            windView.setVisibility(View.GONE);
        }
        handler.removeCallbacks(step);
        handler.postDelayed(step, HOLD_MS);
    }

    private void toggleMove() {
        if (closeMove()) return;
        closeMenu();
        movePanel.setVisibility(View.VISIBLE);
        movePanel.setAlpha(0f);
        movePanel.setTranslationY(12 * ctx.getResources().getDisplayMetrics().density);
        movePanel.animate().alpha(1f).translationY(0f).setDuration(180).start();
        pad.requestFocus();
    }

    private boolean closeMove() {
        if (movePanel.getVisibility() != View.VISIBLE) return false;
        pad.release();
        showPadHint();
        movePanel.animate().cancel();
        movePanel.setVisibility(View.GONE);
        moveBtn.requestFocus();
        return true;
    }

    private void showPadHint() {
        padHint.setText(pad.isEngaged() ? "Arrows move the map  ·  OK to stop" : "OK on the joystick, then arrows");
    }

    /** Whether Back has something to close here (a held joystick or a popup) before it leaves. */
    boolean wantsBack() {
        return pad.isEngaged() || isMenuOpen() || movePanel.getVisibility() == View.VISIBLE;
    }

    /** Back: lets go of the joystick, else closes a popup. False when there was nothing to close. */
    boolean handleBack() {
        if (pad.isEngaged()) {
            pad.release();
            showPadHint();
            return true;
        }
        return closeMenu() || closeMove();
    }

    /** The layers button: opens the Map Layers popup above it, or closes it. */
    private void toggleMenu() {
        if (closeMenu()) return;
        closeMove();
        menuCard.setVisibility(View.VISIBLE);
        menuCard.setAlpha(0f);
        menuCard.setTranslationY(12 * ctx.getResources().getDisplayMetrics().density);
        menuCard.animate().alpha(1f).translationY(0f).setDuration(180).start();
        if (menuRows.getChildCount() > 0) menuRows.getChildAt(0).requestFocus();
    }

    boolean isMenuOpen() {
        return menuCard.getVisibility() == View.VISIBLE;
    }

    /** Closes the Map Layers popup and gives focus back to its button. False when it was not open. */
    boolean closeMenu() {
        if (menuCard.getVisibility() != View.VISIBLE) return false;
        menuCard.animate().cancel();
        menuCard.setVisibility(View.GONE);
        layersBtn.requestFocus();
        return true;
    }

    private static StateListDrawable circleBackground(float d) {
        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.OVAL);
        focused.setColor(0x59FFFFFF);
        focused.setStroke(Math.max(2, Math.round(2 * d)), 0xFFFFFFFF);
        GradientDrawable plain = new GradientDrawable();
        plain.setShape(GradientDrawable.OVAL);
        plain.setColor(0x66101418);
        plain.setStroke(Math.max(1, Math.round(d)), 0x8CFFFFFF);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{}, plain);
        return s;
    }

    void stop() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        // A dissolve still running would post the next step when it ends; after a quick restart that made two
        // loops at once. Cancelling skips its end action.
        front.animate().cancel();
        holder.animate().cancel();
        if (pulse != null) pulse.cancel();
        for (ObjectAnimator a : spins) a.cancel();
        windView.stop();
        if (worker != null) {
            worker.shutdownNow();
            retired = worker;
        }
        worker = null;
    }

    /**
     * After stop(), for a view that will not start again: lets go of the loop's pictures and the storm symbols.
     * Android 11 keeps a finished screensaver's window alive in this process (a plain ClockDream too: one more
     * Activity in `dumpsys meminfo` at every start), and with the pictures still on it each start held 25 MB or
     * more for good, until the launcher was killed for memory. Main thread.
     */
    void release() {
        stop();
        for (ImageView v : new ImageView[]{back, front, overlayView, labelView}) v.setImageDrawable(null);
        // Nothing draws them now: the views above were their only users, and the worker's late posts are dropped.
        for (Bitmap b : frames.values()) b.recycle();
        frames.clear();
        pendingOverlay = null;
        stormLayer.removeAllViews();
        stormViews.clear();
        spins.clear();
    }

    // ---- data ----

    /** Fetches what is new (layers, storms, missing pictures newest first, weather), on the worker. */
    private void sync() {
        if (worker == null) return;
        worker.execute(() -> {
            int gen = appliedGen;
            SatelliteMap.refreshLatest();
            long now = System.currentTimeMillis();
            long[] want = SatelliteMap.wanted(now);
            if (gen != generation) return;
            // The rest downloads several at a time, the layers and storms alongside the pictures; drawing stays on
            // this worker, newest picture first, as each download it waits for comes in.
            ExecutorService pool = Executors.newFixedThreadPool(DOWNLOADS, r -> new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                r.run();
            }, "satellite-download"));
            try {
                // The newest picture first, so a new area shows soon; then the layers, which show while the rest comes in.
                if (!map.have(want[0]) && succeeded(pool.submit(() -> map.fetch(want[0])), gen)) {
                    composeFrame(want[0], want[0], gen);
                }
                if (gen != generation) return;
                Future<Boolean> layers = pool.submit(() -> overlays.fetch(Cities.coords(Cities.visible(map.area()))));
                Future<List<Cyclones.Storm>> stormFetch = pool.submit(() -> Cyclones.fetch(ctx, MapArea.LIMIT_LON0,
                        MapArea.LIMIT_LON1, MapArea.LIMIT_LAT0, MapArea.LIMIT_LAT1));
                List<Future<Boolean>> pictures = new ArrayList<>();
                for (long slot : want) {
                    if (!map.have(slot)) pictures.add(pool.submit(() -> map.fetch(slot)));
                    else if (map.wantsRain(slot)) pictures.add(pool.submit(() -> map.fetchRain(slot)));
                    else pictures.add(null);
                }
                Boolean layersCame = await(layers, gen);
                boolean redraw = layersCame != null && layersCame;
                List<Cyclones.Storm> fresh = await(stormFetch, gen);
                if (gen != generation) return;
                if (fresh != null && !key(fresh).equals(stormKey)) {
                    storms = fresh;
                    stormKey = key(fresh);
                    redraw = true;
                }
                if (redraw && gen == generation) showOverlays(gen);
                for (int i = 0; i < want.length; i++) {
                    if (Thread.currentThread().isInterrupted() || gen != generation) return;
                    if (succeeded(pictures.get(i), gen)) composeFrame(want[i], want[0], gen);
                }
            } catch (InterruptedException e) {
                // a download that threw is simply missing until the next sync (await gives null)
                return;
            } finally {
                pool.shutdownNow();
            }
            map.prune(want);
            handler.post(() -> frames.headMap(want[want.length - 1]).clear());
            Weather.Now w = Weather.fetch(ctx, lat, lon);
            if (w != null) handler.post(() -> {
                if (running) showWeather(w);
            });
        });
    }

    /** Draws the layers that are on into the overlay picture and updates the wind and storm symbols (worker). */
    private void showOverlays(int gen) {
        if (gen != generation) return;
        MapArea area = map.area();
        long now = System.currentTimeMillis();
        // Each storm where it is now on its track, so the symbol, the name and the wind's eye sit on the clouds.
        for (Cyclones.Storm st : storms) {
            double[] p = Cyclones.positionAt(st, now);
            st.lat = p[0];
            st.lon = p[1];
        }
        Bitmap picture, names;
        try {
            picture = overlays.draw(Cities.visible(area));
            List<Cities.City> places = Cities.visible(area);
            double[][] values = overlays.temperatures(places);
            map.setStorms(layers.on(SatLayers.STORMS) ? storms : new ArrayList<>());
            names = map.labelLayer(lat, lon, city, now, layers.on(SatLayers.TEMPS) ? values : null);
            handler.post(() -> {
                if (running && gen == generation) showTemps(places, values, area.contains(lat, lon));
            });
            if (layers.on(SatLayers.STORMS)) map.drawStorms(new Canvas(picture), storms);
        } catch (Exception | OutOfMemoryError e) {
            return;
        }
        boolean windOn = layers.on(SatLayers.WIND), stormsOn = layers.on(SatLayers.STORMS);
        double[][] wind = windOn ? overlays.wind() : null;
        List<Cyclones.Storm> list = stormsOn ? storms : new ArrayList<>();
        float[][] at = new float[list.size()][];
        double[][] eyes = new double[list.size()][];
        for (int i = 0; i < at.length; i++) {
            at[i] = map.position(list.get(i).lat, list.get(i).lon);
            eyes[i] = new double[]{list.get(i).lat, list.get(i).lon};
        }
        handler.post(() -> {
            if (!running || gen != generation) return;
            Runnable apply = () -> {
                overlayView.setImageBitmap(picture);
                labelView.setImageBitmap(names);
                if (wind != null) {
                    windView.setVisibility(View.VISIBLE);
                    windView.setWind(wind, area, eyes);
                    windView.start();
                } else {
                    windView.stop();
                    windView.setVisibility(View.GONE);
                }
                showStorms(list, at);
            };
            if (awaitingFirst) pendingOverlay = apply;
            else apply.run();
        });
    }

    /** Composes one slot's picture (on the worker) and adds it to the loop; the newest also feeds the glass. */
    private void composeFrame(long slot, long newest, int gen) {
        if (gen != generation) return;
        MapArea area = map.area();
        Bitmap full;
        try {
            full = map.compose(slot, lat, lon, city);
        } catch (Exception | OutOfMemoryError e) {
            return;
        }
        if (full == null) return;
        Bitmap blur = slot == newest ? LiquidGlass.blur(full) : null;
        // Home's dashboard shows the newest picture too.
        if (slot == newest) Dashboard.saveThumb(ctx, full, slot);
        // Half the memory per picture; twelve of them stay in the loop.
        Bitmap small = full.copy(Bitmap.Config.RGB_565, false);
        full.recycle();
        if (small == null) return;
        handler.post(() -> {
            if (!running || gen != generation) return;
            frames.put(slot, small);
            if (blur != null) {
                for (GlassPanel p : new GlassPanel[]{clockCard, forecastCard, liveCard, menuCard, movePanel}) {
                    p.setBackdrop(blur, width, height);
                }
            }
                if (awaitingFirst) showFirst(area, slot, small);
        });
    }

    // ---- the loop and motion ----

    /** One step of the loop: dissolve into the next picture, and hold the newest before starting over. */
    private void step() {
        if (!running) return;
        List<Long> slots = new ArrayList<>(frames.keySet());
        if (slots.isEmpty()) {
            handler.postDelayed(step, 1000);
            return;
        }
        boolean restart = position + 1 >= slots.size();
        position = restart ? 0 : position + 1;
        long slot = slots.get(position);
        boolean newest = position == slots.size() - 1;
        back.setImageDrawable(front.getDrawable());
        front.setAlpha(0f);
        front.setImageBitmap(frames.get(slot));
        // Linear and as long as the step: one dissolve ends as the next begins.
        front.animate().alpha(1f).setDuration(restart ? RESTART_MS : STEP_MS).setInterpolator(new LinearInterpolator())
                .withEndAction(() -> handler.postDelayed(step, newest ? HOLD_MS : 0)).start();
        shownSlot = slot;
        // The storms move along their tracks with the pictures, over the same dissolve.
        moveStorms(slot, restart ? 0 : STEP_MS);
        liveLabel.setText(newest ? "LIVE" : "LOOP");
        liveDot.setVisibility(newest ? View.VISIBLE : View.INVISIBLE);
        time.setText("Satellite  ·  " + clock.format(new Date(slot)));
    }

    /** A turning symbol over each storm, in its alert colour; anticlockwise, as storms north of the equator turn. */
    private void showStorms(List<Cyclones.Storm> list, float[][] positions) {
        for (ObjectAnimator a : spins) a.cancel();
        spins.clear();
        stormLayer.removeAllViews();
        stormViews.clear();
        stormList = list;
        float d = ctx.getResources().getDisplayMetrics().density;
        int size = Math.round(36 * d);
        for (int i = 0; i < list.size(); i++) {
            Cyclones.Storm st = list.get(i);
            float[] at = positions[i];
            ImageView v = new ImageView(ctx);
            v.setImageDrawable(new CycloneIcon(SatelliteMap.alertColor(st.alert)));
            stormLayer.addView(v, new FrameLayout.LayoutParams(size, size));
            v.setTranslationX(at[0] - size / 2f);
            v.setTranslationY(at[1] - size / 2f);
            // Name and wind in a small dark pill, its left edge in the storm's alert colour.
            TextView label = new TextView(ctx);
            label.setText(SatelliteMap.stormLabel(st));
            label.setTextColor(0xFFFFFFFF);
            label.setTextSize(TypedValue.COMPLEX_UNIT_PX, 12.5f * d);
            label.setTypeface(UiFont.get(ctx, R.string.font_medium));
            label.setSingleLine(true);
            label.setGravity(Gravity.CENTER_VERTICAL);
            label.setPadding(Math.round(12 * d), 0, Math.round(9 * d), 0);
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(0xB3101418);
            pill.setCornerRadius(10 * d);
            GradientDrawable chip = new GradientDrawable();
            chip.setColor(SatelliteMap.alertColor(st.alert));
            chip.setCornerRadius(2 * d);
            android.graphics.drawable.LayerDrawable bg = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{pill, chip});
            bg.setLayerSize(1, Math.round(4 * d), Math.round(20 * d));
            bg.setLayerGravity(1, Gravity.START | Gravity.CENTER_VERTICAL);
            label.setBackground(bg);
            stormLayer.addView(label, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, Math.round(20 * d)));
            label.setTranslationX(at[0] + 14 * d);
            label.setTranslationY(at[1] - 28 * d);
            stormViews.add(new View[]{v, label});
            ObjectAnimator spin = ObjectAnimator.ofFloat(v, View.ROTATION, 0f, -360f);
            spin.setDuration(3500);
            spin.setRepeatCount(ValueAnimator.INFINITE);
            spin.setInterpolator(new LinearInterpolator());
            spin.start();
            spins.add(spin);
        }
        moveStorms(shownSlot, 0);
    }

    /**
     * Puts each storm where it was at the time of the picture on screen, along its track, moving there over
     * duration ms (at once when 0), so the symbol keeps to the clouds through the loop.
     */
    private void moveStorms(long slot, long duration) {
        if (slot <= 0) return;
        float d = ctx.getResources().getDisplayMetrics().density;
        for (int i = 0; i < stormViews.size() && i < stormList.size(); i++) {
            double[] p = Cyclones.positionAt(stormList.get(i), slot);
            float[] xy = map.position(p[0], p[1]);
            View icon = stormViews.get(i)[0], label = stormViews.get(i)[1];
            float ix = xy[0] - icon.getLayoutParams().width / 2f, iy = xy[1] - icon.getLayoutParams().height / 2f;
            float lx = xy[0] + 14 * d, ly = xy[1] - 28 * d;
            for (View v : new View[]{icon, label}) v.animate().cancel();
            if (duration <= 0) {
                icon.setTranslationX(ix);
                icon.setTranslationY(iy);
                label.setTranslationX(lx);
                label.setTranslationY(ly);
            } else {
                icon.animate().translationX(ix).translationY(iy).setDuration(duration)
                        .setInterpolator(new LinearInterpolator()).start();
                label.animate().translationX(lx).translationY(ly).setDuration(duration)
                        .setInterpolator(new LinearInterpolator()).start();
            }
        }
    }

    /** Whether a download came in; false when it failed or threw. Waits for it. */
    /**
     * Whether a download came, waiting for it only while the area stays the same: after a zoom the worker moves on
     * at once (the download ends by itself, into its own area's folder), so the new area's pictures do not wait
     * behind minutes of the old one's from a slow server.
     */
    private boolean succeeded(Future<Boolean> download, int gen) throws InterruptedException {
        Boolean ok = await(download, gen);
        return ok != null && ok;
    }

    /** A download's result, or null when it failed or the owner moved to another area meanwhile. */
    private <T> T await(Future<T> download, int gen) throws InterruptedException {
        if (download == null) return null;
        while (gen == generation) {
            try {
                return download.get(300, TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException ignored) {
                // still coming
            } catch (java.util.concurrent.ExecutionException e) {
                return null;
            }
        }
        return null;
    }

    /** What makes two storm lists draw differently: names, positions and track lengths. */
    private static String key(List<Cyclones.Storm> list) {
        StringBuilder k = new StringBuilder();
        // Not the position: that is moved along the track as time goes on.
        for (Cyclones.Storm s : list) {
            k.append(s.name).append(s.track.size()).append(' ').append(s.windKmh);
            if (!s.track.isEmpty()) k.append(s.track.get(s.track.size() - 1).utc);
            k.append(';');
        }
        return k.toString();
    }

    /** The LIVE dot's pulse. */
    private void startMotion() {
        pulse = ObjectAnimator.ofFloat(liveDot, View.ALPHA, 1f, 0.25f);
        pulse.setDuration(1100);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.start();
    }

    // ---- the Map Layers menu ----

    /** One row per layer: icon, name and an on/off pill. Focusable and switched with OK in the app only. */
    private void buildMenu() {
        float d = ctx.getResources().getDisplayMetrics().density;
        for (int i = 0; i < SatLayers.KEYS.length; i++) {
            String key = SatLayers.KEYS[i];
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Math.round(8 * d), 0, Math.round(8 * d), 0);
            row.setTag(key);
            if (interactive) {
                row.setFocusable(true);
                row.setClickable(true);
                row.setBackground(rowBackground(d));
                row.setOnClickListener(v -> toggle(key));
            }
            ImageView icon = new ImageView(ctx);
            icon.setImageDrawable(new LayerIcon(key));
            row.addView(icon, new LinearLayout.LayoutParams(Math.round(16 * d), Math.round(16 * d)));
            TextView name = new TextView(ctx);
            name.setText(SatLayers.NAMES[i]);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            name.setTextColor(0xFFFFFFFF);
            try {
                name.setTypeface(UiFont.get(ctx, R.string.font_medium));
            } catch (Exception ignored) {
                // the system font is fine
            }
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            np.setMarginStart(Math.round(9 * d));
            row.addView(name, np);
            TextView state = new TextView(ctx);
            state.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8);
            state.setGravity(Gravity.CENTER);
            state.setPadding(Math.round(6 * d), Math.round(1 * d), Math.round(6 * d), Math.round(1 * d));
            row.addView(state);
            menuRows.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.round(24 * d)));
            showRow(row);
        }
    }

    /** A row's look for its layer's state: bright with a green ON pill, or dimmed with OFF. */
    private void showRow(View rowView) {
        LinearLayout row = (LinearLayout) rowView;
        boolean on = layers.on((String) row.getTag());
        float d = ctx.getResources().getDisplayMetrics().density;
        ((LayerIcon) ((ImageView) row.getChildAt(0)).getDrawable()).setColor(on ? 0xFFFFFFFF : 0x73FFFFFF);
        ((TextView) row.getChildAt(1)).setTextColor(on ? 0xFFFFFFFF : 0x80FFFFFF);
        TextView state = (TextView) row.getChildAt(2);
        state.setText(on ? "ON" : "OFF");
        state.setTextColor(on ? 0xFF0B2A12 : 0x99FFFFFF);
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(8 * d);
        pill.setColor(on ? 0xFF4CD964 : 0x26FFFFFF);
        state.setBackground(pill);
    }

    private static StateListDrawable rowBackground(float d) {
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(9 * d);
        focused.setColor(0x38FFFFFF);
        focused.setStroke(Math.max(1, Math.round(d)), 0x8CFFFFFF);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0));
        return s;
    }

    /** Switches one layer, shows it in the menu at once, and redraws the layers (fetching one just turned on). */
    private void toggle(String key) {
        layers.set(key, !layers.on(key));
        for (int i = 0; i < menuRows.getChildCount(); i++) {
            View row = menuRows.getChildAt(i);
            if (key.equals(row.getTag())) showRow(row);
        }
        if (worker == null) return;
        worker.execute(() -> {
            int gen = appliedGen;
            if (SatLayers.RADAR.equals(key)) {
                // The rain is in the pictures themselves: compose them again, newest first.
                map.setRain(layers.on(SatLayers.RADAR));
                long[] want = SatelliteMap.wanted(System.currentTimeMillis());
                for (long slot : want) {
                    if (gen != generation) return;
                    if (!map.have(slot)) continue;
                    if (map.wantsRain(slot)) map.fetchRain(slot);
                    composeFrame(slot, want[0], gen);
                }
                return;
            }
            overlays.fetch(Cities.coords(Cities.visible(map.area())));
            showOverlays(gen);
        });
    }

    // ---- the temperature list ----

    private void showWeather(Weather.Now w) {
        boolean had = !Double.isNaN(homeTemp);
        homeTemp = w.temp;
        if (!tempNames.isEmpty() && tempNames.get(0).equals(city)) tempValues.set(0, homeTemp);
        else if (!had && homeShown) {
            tempNames.add(0, city);
            tempValues.add(0, homeTemp);
        }
        renderTemps();
    }

    /**
     * The places in the area with their temperature now, home first when it is in the area; places without a value
     * are left out.
     */
    private void showTemps(List<Cities.City> places, double[][] values, boolean homeInArea) {
        tempNames.clear();
        tempValues.clear();
        homeShown = homeInArea;
        if (homeInArea && !Double.isNaN(homeTemp)) {
            tempNames.add(city);
            tempValues.add(homeTemp);
        }
        for (int i = 0; values != null && i < places.size() && i < values.length && tempNames.size() < TEMP_MAX; i++) {
            if (Double.isNaN(values[i][0]) || places.get(i).name.equals(city)) continue;
            tempNames.add(places.get(i).name);
            tempValues.add(values[i][0]);
        }
        tempPage = 0;
        renderTemps();
    }

    /** One page of the list: name and a pill in the map's temperature colours. */
    private void renderTemps() {
        handler.removeCallbacks(nextTempPage);
        temps.removeAllViews();
        float d = ctx.getResources().getDisplayMetrics().density;
        if (tempNames.isEmpty()) {
            temps.addView(label("Loading temperatures…", 10, 0xB3FFFFFF, Gravity.START));
            tempsPage.setText("");
            return;
        }
        int pages = (tempNames.size() + TEMP_ROWS - 1) / TEMP_ROWS;
        tempPage %= pages;
        tempsPage.setText(pages > 1 ? (tempPage + 1) + " / " + pages : "");
        // A short last page keeps the card's height, so the clock above it stays put.
        temps.setMinimumHeight(pages > 1 ? Math.round(TEMP_ROWS * 19 * d) : 0);
        for (int i = tempPage * TEMP_ROWS; i < Math.min(tempNames.size(), (tempPage + 1) * TEMP_ROWS); i++) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            temps.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.round(19 * d)));
            boolean home = i == 0 && tempNames.get(0).equals(city);
            TextView name = label(tempNames.get(i), 11, home ? 0xFFFFFFFF : 0xE6FFFFFF, Gravity.START);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            double t = tempValues.get(i);
            TextView pill = label(String.format(Locale.US, "%d°", Math.round(t)), 10, 0xFF101010, Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(7 * d);
            bg.setColor(Overlays.tempColor(t));
            pill.setBackground(bg);
            row.addView(pill, new LinearLayout.LayoutParams(Math.round(34 * d), Math.round(15 * d)));
        }
        if (pages > 1 && running) handler.postDelayed(nextTempPage, TEMP_PAGE_MS);
    }

    private TextView label(String text, int sp, int color, int gravity) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(gravity);
        try {
            t.setTypeface(UiFont.get(ctx, R.string.font_regular));
        } catch (Exception ignored) {
            // the system font is fine
        }
        return t;
    }

    private static double parse(String s, double fallback) {
        try {
            return s == null || s.trim().isEmpty() ? fallback : Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
