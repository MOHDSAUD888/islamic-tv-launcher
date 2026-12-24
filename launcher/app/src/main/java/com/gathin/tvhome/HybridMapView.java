package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;

import androidx.annotation.NonNull;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Snap Map style extreme-zoom Hybrid Satellite + Street tile map ({@code z = 3 .. 19}).
 *
 * Bakes Esri World Imagery + Transportation + Place labels ONCE offscreen into a single opaque
 * {@code 256x256 RGB_565} tile (128 KB instead of 640 KB per cell). This eliminates layer pop-in,
 * alpha-blend overdraw, black-box partial tiles, and LRU cache thrashing on memory-constrained TVs.
 */
final class HybridMapView extends View {

    interface Host {
        void onExitMapToGlobe();

        void onMapZoomChanged(float zoom);

        void onLeaveMapUp();

        void onLeaveMapDown();

        void onLeaveMapToControls();
    }

    private static final String URL_SAT =
            "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/%d/%d/%d";
    private static final String URL_ROADS =
            "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile/%d/%d/%d";
    private static final String URL_LABELS =
            "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/%d/%d/%d";
    private static final String URL_STREET =
            "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/%d/%d/%d";

    enum MapStyle {
        HYBRID("HYBRID", "hyb"),
        DARK("DARK", "str"),
        STREET("STREET", "str");
        final String label;
        final String prefix;
        MapStyle(String label, String prefix) {
            this.label = label;
            this.prefix = prefix;
        }
        MapStyle next() {
            MapStyle[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    private static final class AnimPin {
        double curLat, curLng;
        double targetLat, targetLng;
        AnimPin(double lat, double lng) {
            this.curLat = lat;
            this.curLng = lng;
            this.targetLat = lat;
            this.targetLng = lng;
        }
    }

    private static final double PIN_GLIDE_RATE = 4.2;           // tight ~1s smooth glide matching 1s live GPS

    interface StyleListener {
        void onStyleChanged(String label);
    }

    interface FocusFriendListener {
        void onFocusedFriendChanged(String userId);
    }

    interface TrackingListener {
        void onTrackingChanged(String trackedUserId, boolean pausedByUser);
    }

    private StyleListener styleListener;
    private FocusFriendListener focusFriendListener;
    private TrackingListener trackingListener;

    void setStyleListener(StyleListener listener) {
        this.styleListener = listener;
        if (listener != null) listener.onStyleChanged(mapStyle.label);
    }

    void setFocusFriendListener(FocusFriendListener listener) {
        this.focusFriendListener = listener;
    }

    void setTrackingListener(TrackingListener listener) {
        this.trackingListener = listener;
    }

    private static final int TILE_BYTES_RGB565 = WebMercator.TILE_SIZE * WebMercator.TILE_SIZE * 2;
    private static final int MAX_CACHE_BYTES = 8 * 1024 * 1024; // ~64 baked tiles (~2.6 screens at 720p)
    private static final long MIN_FRAME_NS = 28_000_000L;       // ~30fps pacing for TV GPU headroom

    private final float density;
    private final File diskCacheDir;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService tileExecutor = Executors.newFixedThreadPool(3);
    private final Set<String> inFlight = Collections.synchronizedSet(new HashSet<>());
    private final LruCache<String, Bitmap> tileCache = new LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(TILE_BYTES_RGB565, value.getByteCount());
        }
    };
    private final LruCache<String, Bitmap> avatarCache = new LruCache<String, Bitmap>(2 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private final Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint darkTilePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint placeholderPaint = new Paint();
    private final Paint topShadePaint = new Paint();
    private final Paint bottomShadePaint = new Paint();
    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emojiPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailCasingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path trailPath = new Path();
    private final Path arrowPath = new Path();
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final RectF pillRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();

    private final PlaceNameResolver placeResolver = new PlaceNameResolver();
    private final RouteTrailManager trailManager = new RouteTrailManager();
    private final Map<String, AnimPin> animPins = new HashMap<>();
    private MapStyle mapStyle = MapStyle.HYBRID;
    private double homeLat = 26.8602594;
    private double homeLng = 80.9018668;

    private double centerLat = 26.85;
    private double centerLng = 80.95;
    private float zoom = 14.0f;
    private double targetLat = 26.85;
    private double targetLng = 80.95;
    private float targetZoom = 14.0f;

    private List<FriendLocation> friends = Collections.emptyList();
    private List<MapMarker> visibleMarkers = Collections.emptyList();
    private String focusedKey;
    private String trackedUserId;
    private boolean animating;
    private boolean invalidateScheduled;
    private long lastFrameNanos;
    private boolean closed;
    private Host host;

    private final Runnable batchedInvalidate = () -> {
        invalidateScheduled = false;
        if (!closed && getVisibility() == VISIBLE) invalidate();
    };

    private boolean pulseRunning;
    private final Runnable pulseTick = new Runnable() {
        @Override
        public void run() {
            pulseRunning = false;
            if (closed || getVisibility() != VISIBLE || friends.isEmpty()) return;
            invalidate();
            pulseRunning = true;
            mainHandler.postDelayed(this, 45L); // ~22fps smooth Snap-style pulse, light on TV GPU
        }
    };

    private void ensurePulseLoop() {
        if (!pulseRunning && !closed && getVisibility() == VISIBLE && !friends.isEmpty()) {
            pulseRunning = true;
            mainHandler.postDelayed(pulseTick, 45L);
        }
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            ensurePulseLoop();
        } else {
            mainHandler.removeCallbacks(pulseTick);
            pulseRunning = false;
        }
    }

    private final Choreographer.FrameCallback frameCb = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!animating || closed || getVisibility() != VISIBLE) return;
            if (lastFrameNanos != 0L && (frameTimeNanos - lastFrameNanos) < MIN_FRAME_NS) {
                Choreographer.getInstance().postFrameCallback(this);
                return;
            }
            float dt = lastFrameNanos == 0L ? 0.032f
                    : Math.min(0.06f, (frameTimeNanos - lastFrameNanos) / 1_000_000_000f);
            lastFrameNanos = frameTimeNanos;

            // Smooth pin glide (lerp toward live 1s GPS updates).
            double pinAlpha = 1.0 - Math.exp(-PIN_GLIDE_RATE * dt);
            boolean pinMoving = false;
            for (AnimPin ap : animPins.values()) {
                double pDLat = ap.targetLat - ap.curLat;
                double pDLng = GlobeCameraController.shortestLonDelta(ap.curLng, ap.targetLng);
                if (Math.abs(pDLat) > 0.000001 || Math.abs(pDLng) > 0.000001) {
                    ap.curLat += pDLat * pinAlpha;
                    ap.curLng = WebMercator.wrapLng(ap.curLng + pDLng * pinAlpha);
                    pinMoving = true;
                } else {
                    ap.curLat = ap.targetLat;
                    ap.curLng = ap.targetLng;
                }
            }

            // Self-track keeps the subject centered without altering targetZoom.
            if (trackedUserId != null) {
                AnimPin trackedPin = animPins.get(trackedUserId);
                if (trackedPin != null) {
                    targetLat = WebMercator.clampLat(trackedPin.curLat);
                    targetLng = WebMercator.wrapLng(trackedPin.curLng);
                }
            }

            double alpha = 1.0 - Math.exp(-11.0 * dt);
            double dLat = targetLat - centerLat;
            double dLng = GlobeCameraController.shortestLonDelta(centerLng, targetLng);
            float dZoom = targetZoom - zoom;

            boolean moving = Math.abs(dLat) > 0.00002 || Math.abs(dLng) > 0.00002 || Math.abs(dZoom) > 0.005f;
            if (!moving) {
                centerLat = targetLat;
                centerLng = targetLng;
                zoom = targetZoom;
            } else {
                centerLat = WebMercator.clampLat(centerLat + dLat * alpha);
                centerLng = WebMercator.wrapLng(centerLng + dLng * alpha);
                zoom = Math.max(WebMercator.MIN_ZOOM, Math.min(WebMercator.MAX_ZOOM, (float) (zoom + dZoom * alpha)));
            }

            if (moving || pinMoving) {
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                animating = false;
                lastFrameNanos = 0L;
            }
            if (host != null) host.onMapZoomChanged(zoom);
            invalidate();
        }
    };

    private static final class MapMarker {
        final List<FriendLocation> group;
        final double lat, lng;
        final float sx, sy;

        MapMarker(List<FriendLocation> group, double lat, double lng, float sx, float sy) {
            this.group = group;
            this.lat = lat;
            this.lng = lng;
            this.sx = sx;
            this.sy = sy;
        }

        boolean isCluster() {
            return group.size() > 1;
        }

        FriendLocation primary() {
            return group.get(0);
        }
    }

    HybridMapView(Context context) {
        this(context, null);
    }

    HybridMapView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        // New versioned folder clears any previously corrupted partial tiles or old provider caches.
        deleteDirQuietly(new File(context.getCacheDir(), "hybrid_tiles"));
        deleteDirQuietly(new File(context.getCacheDir(), "hybrid_tiles_v2"));
        deleteDirQuietly(new File(context.getCacheDir(), "hybrid_tiles_v3"));
        diskCacheDir = new File(context.getCacheDir(), "hybrid_tiles_v4");
        //noinspection ResultOfMethodCallIgnored
        diskCacheDir.mkdirs();

        // Midnight-blue inverted filter turns Esri World Street Map into crisp Dark Mode (no API key).
        ColorMatrix darkCm = new ColorMatrix(new float[]{
                -0.88f, 0f, 0f, 0f, 218f,
                0f, -0.84f, 0f, 0f, 224f,
                0f, 0f, -0.70f, 0f, 240f,
                0f, 0f, 0f, 1f, 0f
        });
        darkTilePaint.setColorFilter(new ColorMatrixColorFilter(darkCm));

        setFocusable(true);
        setFocusableInTouchMode(false);
        placeholderPaint.setColor(0xFF0B162C);
        borderPaint.setStyle(Paint.Style.STROKE);
        focusPaint.setStyle(Paint.Style.STROKE);
        focusPaint.setColor(0xFF6BE3FF);
        pillPaint.setStyle(Paint.Style.FILL);
        pillStrokePaint.setStyle(Paint.Style.STROKE);
        pillStrokePaint.setStrokeWidth(Math.max(1f, density));
        emojiPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
        subTextPaint.setTextAlign(Paint.Align.CENTER);

        // Google Maps style thick route line: dark outer casing + bright blue core + subtle center sheen.
        trailCasingPaint.setStyle(Paint.Style.STROKE);
        trailCasingPaint.setColor(0xE00A1A36);
        trailCasingPaint.setStrokeCap(Paint.Cap.ROUND);
        trailCasingPaint.setStrokeJoin(Paint.Join.ROUND);
        trailCasingPaint.setStrokeWidth(7.5f * density);

        trailPaint.setStyle(Paint.Style.STROKE);
        trailPaint.setColor(0xFF2E8BFF);
        trailPaint.setStrokeCap(Paint.Cap.ROUND);
        trailPaint.setStrokeJoin(Paint.Join.ROUND);
        trailPaint.setStrokeWidth(4.8f * density);

        trailHighlightPaint.setStyle(Paint.Style.STROKE);
        trailHighlightPaint.setColor(0xCC8CC8FF);
        trailHighlightPaint.setStrokeCap(Paint.Cap.ROUND);
        trailHighlightPaint.setStrokeJoin(Paint.Join.ROUND);
        trailHighlightPaint.setStrokeWidth(1.6f * density);

        accFillPaint.setStyle(Paint.Style.FILL);
        accFillPaint.setColor(0x226BE3FF);
        accStrokePaint.setStyle(Paint.Style.STROKE);
        accStrokePaint.setColor(0x666BE3FF);
        accStrokePaint.setStrokeWidth(Math.max(1f, 1.2f * density));

        arrowPaint.setStyle(Paint.Style.FILL);
        arrowPaint.setColor(0xFFFFFC00);

        pulsePaint.setStyle(Paint.Style.STROKE);
        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(0x66000000);

        homeLat = Salah.lat(context);
        homeLng = Salah.lon(context);
    }

    MapStyle getMapStyle() {
        return mapStyle;
    }

    void cycleMapStyle() {
        mapStyle = mapStyle.next();
        if (styleListener != null) styleListener.onStyleChanged(mapStyle.label);
        invalidate();
    }

    void setHost(Host host) {
        this.host = host;
    }

    void setFriends(List<FriendLocation> list) {
        this.friends = list != null ? new ArrayList<>(list) : Collections.emptyList();
        homeLat = Salah.lat(getContext());
        homeLng = Salah.lon(getContext());
        boolean needAnim = false;
        long now = System.currentTimeMillis();
        for (FriendLocation f : this.friends) {
            if (!f.sharingLocation || !f.hasValidCoordinates()) continue;
            AnimPin ap = animPins.get(f.snapUserId);
            if (ap == null) {
                animPins.put(f.snapUserId, new AnimPin(f.lat, f.lng));
            } else {
                double driftM = FriendLocation.distanceKm(ap.targetLat, ap.targetLng, f.lat, f.lng) * 1000.0;
                if (!FriendLocation.isIndoorDrift(driftM, f.speedKmh, f.accuracyM)) {
                    ap.targetLat = f.lat;
                    ap.targetLng = f.lng;
                    if (Math.abs(ap.targetLat - ap.curLat) > 0.000002
                            || Math.abs(ap.targetLng - ap.curLng) > 0.000002) {
                        needAnim = true;
                    }
                }
            }
            trailManager.onLocation(f.snapUserId, f.lat, f.lng, f.speedKmh, f.accuracyM,
                    now, this::scheduleTileInvalidate);
        }
        if (trackedUserId != null) {
            AnimPin trackedPin = animPins.get(trackedUserId);
            if (trackedPin != null) {
                targetLat = WebMercator.clampLat(trackedPin.curLat);
                targetLng = WebMercator.wrapLng(trackedPin.curLng);
                if (Math.abs(trackedPin.targetLat - centerLat) > 0.00002
                        || Math.abs(GlobeCameraController.shortestLonDelta(centerLng, trackedPin.targetLng)) > 0.00002) {
                    needAnim = true;
                }
            }
        }
        if (needAnim && getVisibility() == VISIBLE) ensureAnimating();
        ensurePulseLoop();
        invalidate();
    }

    void openAt(double lat, double lng, float targetZ) {
        centerLat = WebMercator.clampLat(lat);
        centerLng = WebMercator.wrapLng(lng);
        zoom = Math.max(WebMercator.MIN_ZOOM, Math.min(WebMercator.MAX_ZOOM, targetZ));
        targetLat = centerLat;
        targetLng = centerLng;
        targetZoom = zoom;
        if (host != null) host.onMapZoomChanged(zoom);
        invalidate();
    }

    void flyTo(double lat, double lng, float targetZ) {
        targetLat = WebMercator.clampLat(lat);
        targetLng = WebMercator.wrapLng(lng);
        targetZoom = Math.max(WebMercator.MIN_ZOOM, Math.min(WebMercator.MAX_ZOOM, targetZ));
        ensureAnimating();
    }

    void zoomIn() {
        targetZoom = Math.min(WebMercator.MAX_ZOOM, targetZoom + 1.0f);
        ensureAnimating();
    }

    boolean zoomOutOrExit() {
        if (targetZoom <= WebMercator.MIN_ZOOM + 0.35f) {
            if (host != null) host.onExitMapToGlobe();
            return false;
        }
        targetZoom = Math.max(WebMercator.MIN_ZOOM, targetZoom - 1.0f);
        ensureAnimating();
        return true;
    }

    void panScreenFraction(float dxFrac, float dyFrac) {
        if (trackedUserId != null) {
            stopTracking(true);
        }
        int w = Math.max(1, getWidth());
        int h = Math.max(1, getHeight());
        double wx = WebMercator.lngToWorldX(targetLng, targetZoom) + dxFrac * w;
        double wy = WebMercator.latToWorldY(targetLat, targetZoom) + dyFrac * h;
        targetLng = WebMercator.worldXToLng(wx, targetZoom);
        targetLat = WebMercator.worldYToLat(wy, targetZoom);
        ensureAnimating();
    }

    double getCenterLat() {
        return centerLat;
    }

    double getCenterLng() {
        return centerLng;
    }

    float getZoomLevel() {
        return zoom;
    }

    boolean focusNearestOrFirst() {
        if (focusedKey == null && !visibleMarkers.isEmpty()) {
            focusedKey = visibleMarkers.get(0).primary().snapUserId;
            invalidate();
        }
        return requestFocus();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (h > 0) {
            topShadePaint.setShader(new LinearGradient(0, 0, 0, h * 0.22f,
                    0x7A000000, 0x00000000, Shader.TileMode.CLAMP));
            bottomShadePaint.setShader(new LinearGradient(0, h * 0.72f, 0, h,
                    0x00000000, 0x8A000000, Shader.TileMode.CLAMP));
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                panScreenFraction(-0.22f, 0f);
                playSoundEffect(SoundEffectConstants.NAVIGATION_LEFT);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (host != null && event.isLongPress()) {
                    host.onLeaveMapToControls();
                    return true;
                }
                panScreenFraction(0.22f, 0f);
                playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                panScreenFraction(0f, -0.22f);
                playSoundEffect(SoundEffectConstants.NAVIGATION_UP);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                panScreenFraction(0f, 0.22f);
                playSoundEffect(SoundEffectConstants.NAVIGATION_DOWN);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (cycleFriend(1)) {
                    playSoundEffect(SoundEffectConstants.CLICK);
                    return true;
                }
                zoomIn();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (cycleFriend(-1)) {
                    playSoundEffect(SoundEffectConstants.CLICK);
                    return true;
                }
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_PROG_YELLOW:
            case KeyEvent.KEYCODE_L:
                cycleMapStyle();
                playSoundEffect(SoundEffectConstants.CLICK);
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    /** Cycles across ALL sharing friends (including off-screen ones hundreds of km away). */
    boolean cycleFriend(int delta) {
        List<FriendLocation> valid = new ArrayList<>();
        for (FriendLocation f : friends) {
            if (f.sharingLocation && f.hasValidCoordinates()) valid.add(f);
        }
        if (valid.isEmpty()) return false;
        int cur = -1;
        for (int i = 0; i < valid.size(); i++) {
            if (valid.get(i).snapUserId.equals(focusedKey)) {
                cur = i;
                break;
            }
        }
        int next = cur < 0 ? 0 : ((cur + delta) % valid.size() + valid.size()) % valid.size();
        focusFriend(valid.get(next), 16.0f);
        return true;
    }

    void focusFriend(FriendLocation f, float targetZ) {
        if (f == null || !f.hasValidCoordinates()) return;
        if (trackedUserId != null && !trackedUserId.equals(f.snapUserId)) {
            stopTracking(false);
        }
        focusedKey = f.snapUserId;
        flyTo(f.lat, f.lng, targetZ);
        if (focusFriendListener != null) focusFriendListener.onFocusedFriendChanged(focusedKey);
    }

    /** Follows {@code f} automatically on every location update while keeping {@code targetZoom} untouched. */
    void startTracking(FriendLocation f) {
        if (f == null || !f.hasValidCoordinates() || f.snapUserId.isEmpty()) return;
        String prev = trackedUserId;
        String prevFocus = focusedKey;
        trackedUserId = f.snapUserId;
        focusedKey = f.snapUserId;
        AnimPin ap = animPins.get(f.snapUserId);
        if (ap == null) {
            ap = new AnimPin(f.lat, f.lng);
            animPins.put(f.snapUserId, ap);
        } else {
            ap.targetLat = f.lat;
            ap.targetLng = f.lng;
        }
        targetLat = WebMercator.clampLat(ap.curLat);
        targetLng = WebMercator.wrapLng(ap.curLng);
        ensureAnimating();
        if (focusFriendListener != null && !f.snapUserId.equals(prevFocus)) {
            focusFriendListener.onFocusedFriendChanged(focusedKey);
        }
        if (trackingListener != null && !trackedUserId.equals(prev)) {
            trackingListener.onTrackingChanged(trackedUserId, false);
        }
        invalidate();
    }

    void stopTracking(boolean pausedByUser) {
        if (trackedUserId == null) return;
        trackedUserId = null;
        if (trackingListener != null) {
            trackingListener.onTrackingChanged(null, pausedByUser);
        }
        invalidate();
    }

    String getTrackedUserId() {
        return trackedUserId;
    }

    boolean isTracking(String userId) {
        return trackedUserId != null && trackedUserId.equals(userId);
    }

    String getFocusedKey() {
        return focusedKey;
    }

    private int findFocusedMarkerIdx() {
        if (focusedKey == null) return -1;
        for (int i = 0; i < visibleMarkers.size(); i++) {
            if (focusedKey.equals(visibleMarkers.get(i).primary().snapUserId)) return i;
        }
        return -1;
    }

    private void ensureAnimating() {
        if (closed || getVisibility() != VISIBLE) return;
        if (!animating) {
            animating = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(frameCb);
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawColor(mapStyle == MapStyle.STREET ? 0xFFE9ECEF : 0xFF0B162C);
        drawBakedTiles(canvas, w, h);
        canvas.drawRect(0, 0, w, h * 0.22f, topShadePaint);
        canvas.drawRect(0, h * 0.72f, w, h, bottomShadePaint);
        drawTrails(canvas, w, h);
        drawMarkers(canvas, w, h);
    }

    private void drawTrails(Canvas c, int w, int h) {
        if (zoom < 10.5f) return;
        long now = System.currentTimeMillis();
        trailManager.pruneExpired(now);

        float thicknessScale = zoom >= 17.5f ? 1.28f : (zoom >= 15.0f ? 1.12f : 1.0f);
        trailCasingPaint.setStrokeWidth(7.5f * density * thicknessScale);
        trailPaint.setStrokeWidth(4.8f * density * thicknessScale);
        trailHighlightPaint.setStrokeWidth(1.6f * density * thicknessScale);

        FriendLocation trackedFriend = null;
        for (FriendLocation f : friends) {
            if (!f.sharingLocation) continue;
            if (trackedUserId != null && trackedUserId.equals(f.snapUserId)) {
                trackedFriend = f;
                continue;
            }
            drawSingleTrail(c, w, h, f, now, false);
        }
        // Always paint the actively tracked user's route on top so it stays clearest.
        if (trackedFriend != null) {
            drawSingleTrail(c, w, h, trackedFriend, now, true);
        }
    }

    private void drawSingleTrail(Canvas c, int w, int h, FriendLocation f, long now, boolean isTracked) {
        float fade = trailManager.alphaFactor(f.snapUserId, now);
        if (fade <= 0.01f) return;
        AnimPin ap = animPins.get(f.snapUserId);
        List<double[]> pts = trailManager.getDisplayPoints(
                f.snapUserId,
                ap != null ? ap.curLat : f.lat,
                ap != null ? ap.curLng : f.lng,
                ap != null,
                now);
        if (pts.size() < 2) return;

        trailPath.reset();
        boolean first = true;
        for (double[] pt : pts) {
            float[] sp = WebMercator.projectToScreen(pt[0], pt[1], centerLat, centerLng, zoom, w, h);
            if (first) {
                trailPath.moveTo(sp[0], sp[1]);
                first = false;
            } else {
                trailPath.lineTo(sp[0], sp[1]);
            }
        }
        int baseAlpha = isTracked ? 255 : 220;
        trailCasingPaint.setAlpha(Math.round(224 * fade * (baseAlpha / 255f)));
        trailPaint.setAlpha(Math.round(baseAlpha * fade));
        trailHighlightPaint.setAlpha(Math.round(204 * fade * (baseAlpha / 255f)));

        c.drawPath(trailPath, trailCasingPaint);
        c.drawPath(trailPath, trailPaint);
        c.drawPath(trailPath, trailHighlightPaint);
    }

    private void drawBakedTiles(Canvas c, int w, int h) {
        int rawZ = Math.max(3, Math.min(19, Math.round(zoom)));
        // Esri World Street Map caps at z=17 in many cities (z>=18 returns "Map data not yet available").
        // Overzoom crisp z=17 tiles cleanly when in DARK/STREET mode while keeping HYBRID sharp to z=19.
        int maxTileZ = (mapStyle == MapStyle.HYBRID) ? 19 : 17;
        int zInt = Math.min(rawZ, maxTileZ);
        double scale = Math.pow(2.0, zoom - zInt);
        double tilePx = WebMercator.TILE_SIZE * scale;
        int nTiles = 1 << zInt;

        double centerWx = WebMercator.lngToWorldX(centerLng, zInt);
        double centerWy = WebMercator.latToWorldY(centerLat, zInt);
        double halfTilesX = (w * 0.5) / tilePx;
        double halfTilesY = (h * 0.5) / tilePx;

        int minTx = (int) Math.floor(centerWx / WebMercator.TILE_SIZE - halfTilesX);
        int maxTx = (int) Math.floor(centerWx / WebMercator.TILE_SIZE + halfTilesX);
        int minTy = Math.max(0, (int) Math.floor(centerWy / WebMercator.TILE_SIZE - halfTilesY));
        int maxTy = Math.min(nTiles - 1, (int) Math.floor(centerWy / WebMercator.TILE_SIZE + halfTilesY));

        for (int ty = minTy; ty <= maxTy; ty++) {
            for (int tx = minTx; tx <= maxTx; tx++) {
                int wrappedTx = ((tx % nTiles) + nTiles) % nTiles;
                float left = (float) (w * 0.5 + (tx * WebMercator.TILE_SIZE - centerWx) * scale);
                float top = (float) (h * 0.5 + (ty * WebMercator.TILE_SIZE - centerWy) * scale);
                dstRect.set(left, top, (float) Math.ceil(left + tilePx + 0.5), (float) Math.ceil(top + tilePx + 0.5));

                String key = mapStyle.prefix + "/" + zInt + "/" + wrappedTx + "/" + ty;
                Paint drawPaint = mapStyle == MapStyle.DARK ? darkTilePaint : tilePaint;
                Bitmap baked = tileCache.get(key);
                if (baked != null && !baked.isRecycled()) {
                    c.drawBitmap(baked, null, dstRect, drawPaint);
                    continue;
                }
                if (!drawParentFallback(c, mapStyle.prefix, zInt, wrappedTx, ty, dstRect, drawPaint)) {
                    c.drawRect(dstRect, placeholderPaint);
                }
                requestBakedTile(mapStyle, zInt, wrappedTx, ty, key);
            }
        }
    }

    private boolean drawParentFallback(Canvas c, String prefix, int z, int x, int y, RectF dest, Paint p) {
        for (int pz = z - 1; pz >= 3; pz--) {
            int shift = z - pz;
            int px = x >> shift;
            int py = y >> shift;
            Bitmap parent = tileCache.get(prefix + "/" + pz + "/" + px + "/" + py);
            if (parent != null && !parent.isRecycled()) {
                int span = 1 << shift;
                int subX = x & (span - 1);
                int subY = y & (span - 1);
                int tilePart = Math.max(1, parent.getWidth() / span);
                srcRect.set(subX * tilePart, subY * tilePart,
                        (subX + 1) * tilePart, (subY + 1) * tilePart);
                c.drawBitmap(parent, srcRect, dest, p);
                return true;
            }
        }
        return false;
    }

    private void scheduleTileInvalidate() {
        mainHandler.post(() -> {
            if (closed || invalidateScheduled) return;
            invalidateScheduled = true;
            mainHandler.postDelayed(batchedInvalidate, 32L);
        });
    }

    private void requestBakedTile(MapStyle style, int z, int x, int y, String key) {
        if (closed || !inFlight.add(key)) return;
        tileExecutor.execute(() -> {
            try {
                // Skip stale zoom-level requests queued during fast remote zooming.
                int desiredMaxZ = (style == MapStyle.HYBRID) ? 19 : 17;
                if (Math.abs(z - Math.min(Math.round(targetZoom), desiredMaxZ)) > 1) return;

                File diskFile = new File(diskCacheDir, style.prefix + "_" + z + "_" + x + "_" + y + ".jpg");
                BitmapFactory.Options rgbOpts = new BitmapFactory.Options();
                rgbOpts.inPreferredConfig = Bitmap.Config.RGB_565;

                Bitmap baked = null;
                if (diskFile.exists() && diskFile.length() > 500) {
                    baked = BitmapFactory.decodeFile(diskFile.getAbsolutePath(), rgbOpts);
                }

                if (baked == null) {
                    String baseUrl = style == MapStyle.HYBRID ? URL_SAT : URL_STREET;
                    String fmt = String.format(Locale.US, baseUrl, z, y, x);
                    byte[] satBytes = downloadBytes(fmt, 5000);
                    // Reject tiny Esri placeholder tiles (e.g. 2521B "Map data not yet available" JPEG).
                    if (satBytes == null || satBytes.length < 3000) return;

                    BitmapFactory.Options mutOpts = new BitmapFactory.Options();
                    mutOpts.inPreferredConfig = Bitmap.Config.RGB_565;
                    mutOpts.inMutable = true;
                    Bitmap canvasBmp = BitmapFactory.decodeByteArray(satBytes, 0, satBytes.length, mutOpts);
                    if (canvasBmp == null) return;

                    // Ensure we have a mutable 256x256 RGB_565 canvas before compositing overlays.
                    if (!canvasBmp.isMutable() || canvasBmp.getWidth() != WebMercator.TILE_SIZE
                            || canvasBmp.getHeight() != WebMercator.TILE_SIZE) {
                        Bitmap copy = Bitmap.createBitmap(WebMercator.TILE_SIZE, WebMercator.TILE_SIZE, Bitmap.Config.RGB_565);
                        Canvas fix = new Canvas(copy);
                        fix.drawBitmap(canvasBmp, null, new Rect(0, 0, WebMercator.TILE_SIZE, WebMercator.TILE_SIZE), null);
                        canvasBmp.recycle();
                        canvasBmp = copy;
                    }

                    if (style == MapStyle.HYBRID) {
                        Canvas compose = new Canvas(canvasBmp);
                        if (z >= 6) {
                            drawOverlayOnto(compose, String.format(Locale.US, URL_ROADS, z, y, x));
                        }
                        if (z >= 4) {
                            drawOverlayOnto(compose, String.format(Locale.US, URL_LABELS, z, y, x));
                        }
                    }

                    // Atomic disk write prevents partial/black corrupt tiles if killed mid-write.
                    File tmpFile = new File(diskCacheDir, style.prefix + "_" + z + "_" + x + "_" + y + ".tmp");
                    try (FileOutputStream out = new FileOutputStream(tmpFile)) {
                        canvasBmp.compress(Bitmap.CompressFormat.JPEG, 86, out);
                    }
                    if (tmpFile.exists() && tmpFile.length() > 500) {
                        //noinspection ResultOfMethodCallIgnored
                        tmpFile.renameTo(diskFile);
                    } else {
                        //noinspection ResultOfMethodCallIgnored
                        tmpFile.delete();
                    }
                    baked = canvasBmp;
                }

                if (baked != null && !closed) {
                    tileCache.put(key, baked);
                    scheduleTileInvalidate();
                }
            } catch (Exception ignored) {
            } finally {
                inFlight.remove(key);
            }
        });
    }

    private static void drawOverlayOnto(Canvas compose, String url) {
        byte[] bytes = downloadBytes(url, 3200);
        if (bytes == null || bytes.length < 150) return;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap ov = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (ov != null) {
            compose.drawBitmap(ov, null, new Rect(0, 0, WebMercator.TILE_SIZE, WebMercator.TILE_SIZE), null);
            ov.recycle();
        }
    }

    private static byte[] downloadBytes(String urlStr, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("User-Agent", "CleanYourTV-FriendGlobe/1.0");
            if (conn.getResponseCode() != 200) return null;
            ByteArrayOutputStream baos = new ByteArrayOutputStream(16384);
            byte[] buf = new byte[8192];
            try (InputStream in = conn.getInputStream()) {
                for (int n; (n = in.read(buf)) != -1; ) baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void deleteDirQuietly(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) deleteDirQuietly(f);
                else //noinspection ResultOfMethodCallIgnored
                    f.delete();
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    private void drawMarkers(Canvas c, int w, int h) {
        if (friends.isEmpty()) {
            visibleMarkers = Collections.emptyList();
            return;
        }
        List<MapMarker> raw = new ArrayList<>();
        float margin = 60f * density;
        for (FriendLocation f : friends) {
            if (!f.sharingLocation || !f.hasValidCoordinates()) continue;
            AnimPin ap = animPins.get(f.snapUserId);
            double dLat = ap != null ? ap.curLat : f.lat;
            double dLng = ap != null ? ap.curLng : f.lng;
            float[] pt = WebMercator.projectToScreen(dLat, dLng, centerLat, centerLng, zoom, w, h);
            if (pt[0] < -margin || pt[0] > w + margin || pt[1] < -margin || pt[1] > h + margin) continue;
            raw.add(new MapMarker(Collections.singletonList(f), dLat, dLng, pt[0], pt[1]));
        }

        float clusterPx = zoom >= 15.5f ? 0f : 48f * density;
        float clusterSq = clusterPx * clusterPx;
        boolean[] used = new boolean[raw.size()];
        List<MapMarker> out = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            if (used[i]) continue;
            used[i] = true;
            MapMarker seed = raw.get(i);
            List<FriendLocation> group = new ArrayList<>(seed.group);
            double sumLat = seed.lat, sumLng = seed.lng;
            if (clusterSq > 0f) {
                for (int j = i + 1; j < raw.size(); j++) {
                    if (used[j]) continue;
                    MapMarker cand = raw.get(j);
                    float dx = cand.sx - seed.sx, dy = cand.sy - seed.sy;
                    if (dx * dx + dy * dy <= clusterSq) {
                        used[j] = true;
                        group.addAll(cand.group);
                        sumLat += cand.lat;
                        sumLng += cand.lng;
                    }
                }
            }
            double cLat = sumLat / group.size(), cLng = sumLng / group.size();
            float[] cpt = WebMercator.projectToScreen(cLat, cLng, centerLat, centerLng, zoom, w, h);
            out.add(new MapMarker(group, cLat, cLng, cpt[0], cpt[1]));
        }
        visibleMarkers = out;

        long now = System.currentTimeMillis();
        boolean focused = hasFocus();
        int focusedIdx = focused ? findFocusedMarkerIdx() : -1;
        int trackedIdx = -1;
        if (trackedUserId != null) {
            for (int i = 0; i < out.size(); i++) {
                if (trackedUserId.equals(out.get(i).primary().snapUserId)) {
                    trackedIdx = i;
                    break;
                }
            }
        }
        int highlightIdx = trackedIdx >= 0 ? trackedIdx : focusedIdx;
        for (int i = 0; i < out.size(); i++) {
            if (i == highlightIdx) continue;
            drawPin(c, out.get(i), i == focusedIdx, now);
        }
        if (highlightIdx >= 0 && highlightIdx < out.size()) {
            drawPin(c, out.get(highlightIdx), true, now);
        }
    }

    private void drawPin(Canvas c, MapMarker m, boolean isFocused, long now) {
        float x = m.sx;
        float baseY = m.sy;
        float r = (isFocused ? 15.5f : 12.8f) * density;

        FriendLocation primary = m.primary();
        boolean stale = !m.isCluster() && primary.isStale(now);
        float phaseSeed = Math.abs(primary.snapUserId.hashCode() % 100) / 100f;
        float tSec = (now % 100_000L) / 1000f;

        // Snap Map style gentle floating bob on live/focused pins + ground shadow.
        float bob = (!stale && (isFocused || primary.isMoving()))
                ? (float) Math.sin((tSec * 2.6f) + phaseSeed * 6.283f) * 2.2f * density
                : 0f;
        float y = baseY - Math.max(0f, bob + (isFocused ? 1.5f * density : 0f));

        // Snap Map style expanding radar pulse ring on live pins.
        if (!stale) {
            float cycle = ((tSec * 0.52f) + phaseSeed) % 1.0f;
            float pulseR = r + cycle * 19f * density;
            int pulseAlpha = Math.round((1f - cycle) * (isFocused ? 190 : 125));
            pulsePaint.setColor(isFocused || primary.isMoving() ? 0xFFFFFC00 : 0xFF4CE0B3);
            pulsePaint.setStrokeWidth((isFocused ? 2.2f : 1.6f) * density);
            pulsePaint.setAlpha(pulseAlpha);
            c.drawCircle(x, baseY, pulseR, pulsePaint);
        }

        // Ground shadow ellipse directly under floating pin.
        pillRect.set(x - r * 0.65f, baseY + r * 0.65f, x + r * 0.65f, baseY + r * 1.05f);
        c.drawOval(pillRect, shadowPaint);

        if (isFocused) {
            focusPaint.setStrokeWidth(2.0f * density);
            c.drawCircle(x, y, r + 3.2f * density, focusPaint);
        }

        if (m.isCluster()) {
            pillPaint.setColor(isFocused ? 0xFFFFFC00 : 0xEB101B32);
            c.drawCircle(x, y, r, pillPaint);
            borderPaint.setColor(isFocused ? 0xFF6BE3FF : 0xE6FFFFFF);
            borderPaint.setStrokeWidth(1.6f * density);
            c.drawCircle(x, y, r, borderPaint);
            textPaint.setColor(isFocused ? 0xFF0A1020 : 0xFFFFFFFF);
            textPaint.setTextSize(10f * density);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            c.drawText("+" + m.group.size(), x, y - (fm.ascent + fm.descent) * 0.5f, textPaint);
            drawLabelPill(c, x, baseY + r + 5f * density, m.group.size() + " nearby", "OK to zoom in");
            return;
        }

        FriendLocation f = primary;
        int pinAlpha = stale ? 140 : 255;

        // GPS accuracy translucent circle on close zooms.
        if (zoom >= 13.0f && f.accuracyM > 5.0) {
            double metersPerPx = 156543.03392 * Math.cos(Math.toRadians(m.lat)) / Math.pow(2.0, zoom);
            float accR = (float) (f.accuracyM / Math.max(0.05, metersPerPx));
            accR = Math.max(r + 4f * density, Math.min(accR, 140f * density));
            c.drawCircle(x, baseY, accR, accFillPaint);
            c.drawCircle(x, baseY, accR, accStrokePaint);
        }

        // Heading directional cone when moving.
        if (f.isMoving()) {
            c.save();
            c.rotate((float) f.courseDeg, x, y);
            arrowPath.reset();
            arrowPath.moveTo(x, y - r - 8f * density);
            arrowPath.lineTo(x - 5f * density, y - r + 1.5f * density);
            arrowPath.lineTo(x + 5f * density, y - r + 1.5f * density);
            arrowPath.close();
            arrowPaint.setAlpha(pinAlpha);
            c.drawPath(arrowPath, arrowPaint);
            c.restore();
        }

        String vehicle = FriendLocation.vehicleEmoji(f.speedKmh, f.vehiclePref);
        Bitmap avatar = getOrFetchAvatar(f.bitmojiAvatarUrl);

        if (avatar != null) {
            BitmapShader shader = new BitmapShader(avatar, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float s = (2f * r) / Math.min(avatar.getWidth(), avatar.getHeight());
            shaderMatrix.reset();
            shaderMatrix.setScale(s, s);
            shaderMatrix.postTranslate(x - avatar.getWidth() * s * 0.5f, y - avatar.getHeight() * s * 0.5f);
            shader.setLocalMatrix(shaderMatrix);
            circlePaint.setShader(shader);
            circlePaint.setAlpha(pinAlpha);
            c.drawCircle(x, y, r, circlePaint);
            circlePaint.setShader(null);
            circlePaint.setAlpha(255);
        } else {
            circlePaint.setShader(null);
            circlePaint.setColor(0xEB162644);
            circlePaint.setAlpha(pinAlpha);
            c.drawCircle(x, y, r, circlePaint);
            circlePaint.setAlpha(255);
            String glyph = !f.emoji.isEmpty() ? f.emoji : FriendLocation.initials(f.displayName);
            emojiPaint.setColor(0xFFFFFFFF);
            emojiPaint.setAlpha(pinAlpha);
            emojiPaint.setTextSize((!f.emoji.isEmpty() ? 14.5f : 9f) * density);
            Paint.FontMetrics fm = emojiPaint.getFontMetrics();
            c.drawText(glyph, x, y - (fm.ascent + fm.descent) * 0.5f, emojiPaint);
            emojiPaint.setAlpha(255);
        }

        borderPaint.setColor(isFocused ? 0xFFFFFC00 : 0xF0FFFFFF);
        borderPaint.setStrokeWidth((isFocused ? 1.9f : 1.4f) * density);
        borderPaint.setAlpha(pinAlpha);
        c.drawCircle(x, y, r, borderPaint);
        borderPaint.setAlpha(255);

        if (!vehicle.isEmpty()) {
            float bx = x + r * 0.74f, by = y - r * 0.74f, br = 8.2f * density;
            pillPaint.setColor(0xF5FFFC00);
            c.drawCircle(bx, by, br, pillPaint);
            emojiPaint.setTextSize(9.2f * density);
            Paint.FontMetrics fm = emojiPaint.getFontMetrics();
            c.drawText(vehicle, bx, by - (fm.ascent + fm.descent) * 0.5f, emojiPaint);
        }

        String rel = FriendLocation.formatRelativeTime(f.lastUpdated, now);
        String dist = FriendLocation.formatDistance(FriendLocation.distanceKm(homeLat, homeLng, f.lat, f.lng));
        String line2 = f.isMoving()
                ? String.format(Locale.US, "%.0f km/h \u00B7 %s", f.speedKmh, rel)
                : (f.batteryPct >= 0 ? f.batteryPct + "% \u00B7 " + rel : rel);
        if (!dist.isEmpty()) line2 = dist + " \u00B7 " + line2;

        String line3 = null;
        int line3Color = 0xCCFFFFFF;
        if (isFocused && zoom >= 12.0f) {
            String area = placeResolver.getOrFetch(f.lat, f.lng, this::scheduleTileInvalidate);
            if (!area.isEmpty()) {
                line3 = area;
                line3Color = 0xFF6BE3FF;
            }
        }
        if (line3 == null) {
            String btText = f.btStatusText();
            if (!btText.isEmpty()) {
                line3 = btText;
                line3Color = f.btConnected == 1 ? 0xFF4CE0B3 : 0xFFFF8A80;
            }
        }
        drawLabelPill(c, x, baseY + r + 5f * density, f.platform, f.displayName, line2, line3, line3Color);
    }

    private void drawLabelPill(Canvas c, float cx, float topY, String line1, String line2) {
        drawLabelPill(c, cx, topY, "", line1, line2, null, 0xCCFFFFFF);
    }

    private void drawLabelPill(Canvas c, float cx, float topY, String platform, String line1, String line2,
                               String line3, int line3Color) {
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(9.2f * density);
        subTextPaint.setColor(0xCCFFFFFF);
        subTextPaint.setTextSize(7.8f * density);

        boolean hasBadge = platform != null && !platform.isEmpty();
        float badgeSize = hasBadge ? 9.5f * density : 0f;
        float badgeGap = hasBadge ? 3.2f * density : 0f;

        float textW1 = textPaint.measureText(line1);
        float w1 = badgeSize + badgeGap + textW1;
        float w2 = line2 != null ? subTextPaint.measureText(line2) : 0f;
        float w3 = line3 != null ? subTextPaint.measureText(line3) : 0f;
        float hPad = 7f * density;
        float vPad = 3f * density;
        float pillW = Math.max(w1, Math.max(w2, w3)) + hPad * 2f;
        float contentH = line3 != null ? 30f : (line2 != null ? 21f : 12f);
        float pillH = contentH * density + vPad;

        pillRect.set(cx - pillW * 0.5f, topY, cx + pillW * 0.5f, topY + pillH);
        pillPaint.setColor(0xC8081020);
        pillStrokePaint.setColor(0x55FFFFFF);
        float corner = line3 != null ? 8.5f * density : pillH * 0.45f;
        c.drawRoundRect(pillRect, corner, corner, pillPaint);
        c.drawRoundRect(pillRect, corner, corner, pillStrokePaint);

        float y1 = topY + vPad + textPaint.getTextSize() * 0.85f;
        if (hasBadge) {
            float rowLeft = cx - w1 * 0.5f;
            float badgeTop = y1 - badgeSize * 0.86f;
            PlatformBadgeDrawable.drawBadge(c, platform, rowLeft, badgeTop, badgeSize,
                    PlatformBadgeDrawable.defaultColor(platform, false), 255);
            c.drawText(line1, rowLeft + badgeSize + badgeGap + textW1 * 0.5f, y1, textPaint);
        } else {
            c.drawText(line1, cx, y1, textPaint);
        }
        if (line2 != null) {
            float y2 = y1 + subTextPaint.getTextSize() * 1.15f;
            c.drawText(line2, cx, y2, subTextPaint);
            if (line3 != null) {
                subTextPaint.setColor(line3Color);
                c.drawText(line3, cx, y2 + subTextPaint.getTextSize() * 1.15f, subTextPaint);
            }
        } else if (line3 != null) {
            subTextPaint.setColor(line3Color);
            c.drawText(line3, cx, y1 + subTextPaint.getTextSize() * 1.15f, subTextPaint);
        }
    }

    private Bitmap getOrFetchAvatar(String url) {
        if (url == null || url.isEmpty()) return null;
        Bitmap cached = avatarCache.get(url);
        if (cached != null && !cached.isRecycled()) return cached;
        if (url.startsWith("data:image/")) {
            int comma = url.indexOf(',');
            if (comma < 0 || comma + 1 >= url.length()) return null;
            try {
                byte[] bytes = android.util.Base64.decode(url.substring(comma + 1), android.util.Base64.DEFAULT);
                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bmp != null) {
                    avatarCache.put(url, bmp);
                    return bmp;
                }
            } catch (Exception ignored) {
            }
            return null;
        }
        if (!url.startsWith("https://")) return null;
        if (!inFlight.add("av:" + url)) return null;
        tileExecutor.execute(() -> {
            try {
                byte[] bytes = downloadBytes(url, 5000);
                if (bytes != null) {
                    Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bmp != null && !closed) {
                        avatarCache.put(url, bmp);
                        scheduleTileInvalidate();
                    }
                }
            } finally {
                inFlight.remove("av:" + url);
            }
        });
        return null;
    }

    void trimCaches() {
        animating = false;
        Choreographer.getInstance().removeFrameCallback(frameCb);
        tileCache.trimToSize(2 * 1024 * 1024);
        avatarCache.evictAll();
    }

    void release() {
        closed = true;
        animating = false;
        mainHandler.removeCallbacks(batchedInvalidate);
        mainHandler.removeCallbacks(pulseTick);
        pulseRunning = false;
        Choreographer.getInstance().removeFrameCallback(frameCb);
        tileExecutor.shutdownNow();
        trailManager.release();
        placeResolver.release();
        tileCache.evictAll();
        avatarCache.evictAll();
    }
}
