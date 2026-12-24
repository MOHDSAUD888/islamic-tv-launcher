package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;

import androidx.annotation.NonNull;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Transparent TV overlay drawn directly above the 3D Earth globe:
 * renders circular Bitmoji friend pins with relative timestamps, zoom-aware proximity clusters ({@code +N}),
 * inverse-distance marker scaling, and crisp TV D-pad focus selection with spring fly-to.
 */
final class GlobePinOverlayView extends View {

    interface Host {
        void onPinActivated(PinClusterer.MarkerItem item);

        void onPinFocused(PinClusterer.MarkerItem item);

        void onLeavePinsUp();

        void onLeavePinsDown();

        void onLeavePinsToZoomControls();
    }

    interface RotateHandler {
        void onRotateGlobe(double latSign, double lonSign);
    }

    private RotateHandler rotateHandler;

    void setRotateHandler(RotateHandler handler) {
        this.rotateHandler = handler;
    }

    private static final int MAX_AVATAR_BYTES = 512 * 1024;
    private static final float BASE_PIN_RADIUS_DP = 12.2f;
    private static final float CLUSTER_DIST_DP = 36f;

    private boolean pulseRunning;
    private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Runnable pulseTick = new Runnable() {
        @Override
        public void run() {
            pulseRunning = false;
            if (getVisibility() != VISIBLE || visibleMarkers.isEmpty()) return;
            invalidate();
            pulseRunning = true;
            mainHandler.postDelayed(this, 55L);
        }
    };

    private final float density;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService imageLoader = Executors.newFixedThreadPool(2);
    private final Set<String> inFlightUrls = Collections.synchronizedSet(new HashSet<>());
    private final LruCache<String, Bitmap> avatarCache = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();

    private List<FriendLocation> allFriends = Collections.emptyList();
    private List<PinClusterer.MarkerItem> visibleMarkers = Collections.emptyList();
    private double camLat;
    private double camLon;
    private float camZoom = 1.0f;
    private String focusedKey;
    private Host host;

    GlobePinOverlayView(Context context) {
        this(context, null);
    }

    GlobePinOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        setFocusable(true);
        setFocusableInTouchMode(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);

        borderPaint.setStyle(Paint.Style.STROKE);
        focusRingPaint.setStyle(Paint.Style.STROKE);
        focusRingPaint.setColor(0xFF6BE3FF);
        pillBgPaint.setStyle(Paint.Style.FILL);
        pillBorderPaint.setStyle(Paint.Style.STROKE);
        pillBorderPaint.setStrokeWidth(Math.max(1f, density));

        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);

        subTextPaint.setColor(0xCCFFFFFF);
        subTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    void setHost(Host host) {
        this.host = host;
    }

    void setFriends(List<FriendLocation> friends) {
        this.allFriends = friends != null ? new ArrayList<>(friends) : Collections.emptyList();
        recluster();
        invalidate();
    }

    void setCamera(double lat, double lon, float zoom) {
        this.camLat = lat;
        this.camLon = lon;
        this.camZoom = Math.max(1.0f, zoom);
        recluster();
        invalidate();
    }

    boolean hasMarkers() {
        return !allFriends.isEmpty();
    }

    boolean hasVisibleMarkers() {
        return !visibleMarkers.isEmpty();
    }

    boolean focusFirstVisibleMarker() {
        if (visibleMarkers.isEmpty()) return false;
        setFocusedIndex(0);
        return requestFocus();
    }

    void clearPinFocus() {
        focusedKey = null;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        recluster();
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        if (gainFocus) {
            if (visibleMarkers.isEmpty()) {
                if (host != null) host.onLeavePinsToZoomControls();
                return;
            }
            if (findFocusedIndex() < 0) {
                setFocusedIndex(0);
            }
        }
        invalidate();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (rotateHandler != null) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    rotateHandler.onRotateGlobe(0, -1);
                    playSoundEffect(SoundEffectConstants.NAVIGATION_LEFT);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    rotateHandler.onRotateGlobe(0, 1);
                    playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT);
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    rotateHandler.onRotateGlobe(1, 0);
                    playSoundEffect(SoundEffectConstants.NAVIGATION_UP);
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    rotateHandler.onRotateGlobe(-1, 0);
                    playSoundEffect(SoundEffectConstants.NAVIGATION_DOWN);
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (!visibleMarkers.isEmpty()) {
                        int idx = Math.max(0, findFocusedIndex());
                        if (host != null) host.onPinActivated(visibleMarkers.get(idx));
                        playSoundEffect(SoundEffectConstants.CLICK);
                        return true;
                    }
                    break;
            }
        }
        if (visibleMarkers.isEmpty()) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP && host != null) {
                host.onLeavePinsUp();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && host != null) {
                host.onLeavePinsDown();
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
        int idx = findFocusedIndex();
        if (idx < 0) idx = 0;

        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT: {
                int prev = (idx - 1 + visibleMarkers.size()) % visibleMarkers.size();
                setFocusedIndex(prev);
                playSoundEffect(SoundEffectConstants.NAVIGATION_LEFT);
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_RIGHT: {
                if (idx == visibleMarkers.size() - 1 && host != null) {
                    host.onLeavePinsToZoomControls();
                    return true;
                }
                int next = (idx + 1) % visibleMarkers.size();
                setFocusedIndex(next);
                playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT);
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_UP:
                if (host != null) host.onLeavePinsUp();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (host != null) host.onLeavePinsDown();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (host != null && idx >= 0 && idx < visibleMarkers.size()) {
                    host.onPinActivated(visibleMarkers.get(idx));
                    playSoundEffect(SoundEffectConstants.CLICK);
                }
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    private void setFocusedIndex(int idx) {
        if (idx < 0 || idx >= visibleMarkers.size()) {
            focusedKey = null;
            return;
        }
        PinClusterer.MarkerItem item = visibleMarkers.get(idx);
        focusedKey = keyFor(item);
        if (host != null) host.onPinFocused(item);
        invalidate();
    }

    private int findFocusedIndex() {
        if (focusedKey == null) return -1;
        for (int i = 0; i < visibleMarkers.size(); i++) {
            if (focusedKey.equals(keyFor(visibleMarkers.get(i)))) return i;
        }
        return -1;
    }

    private static String keyFor(PinClusterer.MarkerItem item) {
        return item.primary().snapUserId;
    }

    private void recluster() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float gx = w * GlobeTextureView.CENTER_X_FRACTION;
        float gy = h * GlobeTextureView.CENTER_Y_FRACTION;
        float baseRadius = h * GlobeTextureView.BASE_DIAMETER_FRACTION * 0.5f;
        visibleMarkers = PinClusterer.cluster(
                allFriends, camLat, camLon, gx, gy, baseRadius, camZoom, w, h, CLUSTER_DIST_DP * density);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (visibleMarkers.isEmpty()) return;

        float pinScale = PinClusterer.pinScaleForZoom(camZoom);
        long now = System.currentTimeMillis();
        boolean hasFocus = hasFocus();
        int focusedIdx = hasFocus ? findFocusedIndex() : -1;

        for (int i = 0; i < visibleMarkers.size(); i++) {
            if (i == focusedIdx) continue;
            drawMarker(canvas, visibleMarkers.get(i), pinScale, false, now);
        }
        if (focusedIdx >= 0 && focusedIdx < visibleMarkers.size()) {
            drawMarker(canvas, visibleMarkers.get(focusedIdx), pinScale * 1.15f, true, now);
        }
    }

    private void drawMarker(Canvas c, PinClusterer.MarkerItem item, float scale, boolean focused, long now) {
        float x = item.screenX;
        float y = item.screenY;
        float r = BASE_PIN_RADIUS_DP * density * scale;
        float limbAlpha = Math.max(0.25f, Math.min(1f, item.cosc * 8f));
        int alpha255 = Math.round(255 * limbAlpha);

        if (focused) {
            focusRingPaint.setStrokeWidth(2.0f * density);
            focusRingPaint.setAlpha(alpha255);
            c.drawCircle(x, y, r + 3.2f * density, focusRingPaint);
        }

        if (!item.isCluster() && !item.primary().isStale(now)) {
            float tSec = (now % 100_000L) / 1000f;
            float seed = Math.abs(item.primary().snapUserId.hashCode() % 100) / 100f;
            float cycle = ((tSec * 0.48f) + seed) % 1.0f;
            pulsePaint.setStyle(Paint.Style.STROKE);
            pulsePaint.setColor(focused ? 0xFFFFFC00 : 0xFF4CE0B3);
            pulsePaint.setStrokeWidth(1.5f * density);
            pulsePaint.setAlpha(Math.round((1f - cycle) * alpha255 * 0.72f));
            c.drawCircle(x, y, r + cycle * 15f * density, pulsePaint);
            if (!pulseRunning && getVisibility() == VISIBLE) {
                pulseRunning = true;
                mainHandler.postDelayed(pulseTick, 55L);
            }
        }

        if (item.isCluster()) {
            pillBgPaint.setColor(focused ? 0xE6FFFC00 : 0xCC162038);
            pillBgPaint.setAlpha(alpha255);
            c.drawCircle(x, y, r, pillBgPaint);

            borderPaint.setColor(focused ? 0xFF6BE3FF : 0xD9FFFFFF);
            borderPaint.setStrokeWidth(2f * density);
            borderPaint.setAlpha(alpha255);
            c.drawCircle(x, y, r, borderPaint);

            textPaint.setColor(focused ? 0xFF0A1020 : 0xFFFFFFFF);
            textPaint.setTextSize(12.5f * density * scale);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float textY = y - (fm.ascent + fm.descent) * 0.5f;
            c.drawText(item.badgeText(), x, textY, textPaint);

            String caption = item.friends.size() + " friends nearby";
            drawLabelPill(c, x, y + r + 5f * density, caption, focused ? "Press OK to zoom" : null, scale, alpha255);
            return;
        }

        FriendLocation friend = item.primary();
        boolean stale = friend.isStale(now);
        int pinAlpha = stale ? Math.min(alpha255, 145) : alpha255;
        String vehicle = FriendLocation.vehicleEmoji(friend.speedKmh, friend.vehiclePref);
        Bitmap bmp = getOrFetchAvatar(friend.bitmojiAvatarUrl);
        if (bmp != null) {
            BitmapShader shader = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float s = (2f * r) / Math.min(bmp.getWidth(), bmp.getHeight());
            shaderMatrix.reset();
            shaderMatrix.setScale(s, s);
            shaderMatrix.postTranslate(x - bmp.getWidth() * s * 0.5f, y - bmp.getHeight() * s * 0.5f);
            shader.setLocalMatrix(shaderMatrix);
            circlePaint.setShader(shader);
            circlePaint.setAlpha(pinAlpha);
            c.drawCircle(x, y, r, circlePaint);
            circlePaint.setShader(null);
        } else {
            circlePaint.setShader(null);
            circlePaint.setColor(0xFF1E325C);
            circlePaint.setAlpha(pinAlpha);
            c.drawCircle(x, y, r, circlePaint);

            String glyph = !friend.emoji.isEmpty() ? friend.emoji : FriendLocation.initials(friend.displayName);
            textPaint.setColor(0xFFFFFFFF);
            textPaint.setAlpha(pinAlpha);
            textPaint.setTextSize((!friend.emoji.isEmpty() ? 13.5f : 8.5f) * density * scale);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            c.drawText(glyph, x, y - (fm.ascent + fm.descent) * 0.5f, textPaint);
            textPaint.setAlpha(255);
        }

        borderPaint.setColor(focused ? 0xFFFFFC00 : 0xE6FFFFFF);
        borderPaint.setStrokeWidth((focused ? 2.4f : 1.7f) * density);
        borderPaint.setAlpha(pinAlpha);
        c.drawCircle(x, y, r, borderPaint);

        if (!vehicle.isEmpty()) {
            float bx = x + r * 0.72f, by = y - r * 0.72f, br = 7.8f * density * scale;
            pillBgPaint.setColor(0xF5FFFC00);
            pillBgPaint.setAlpha(pinAlpha);
            c.drawCircle(bx, by, br, pillBgPaint);
            textPaint.setTextSize(8.5f * density * scale);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            c.drawText(vehicle, bx, by - (fm.ascent + fm.descent) * 0.5f, textPaint);
        }

        String rel = FriendLocation.formatRelativeTime(friend.lastUpdated, now);
        String dist = FriendLocation.formatDistance(
                FriendLocation.distanceKm(Salah.lat(getContext()), Salah.lon(getContext()), friend.lat, friend.lng));
        String sub = friend.isMoving()
                ? String.format(java.util.Locale.US, "%.0f km/h · %s", friend.speedKmh, rel)
                : (friend.batteryPct >= 0 ? friend.batteryPct + "% · " + rel : rel);
        if (!dist.isEmpty()) sub = dist + " · " + sub;
        String btText = friend.btStatusText();
        int btColor = friend.btConnected == 1 ? 0xFF4CE0B3 : 0xFFFF8A80;
        drawLabelPill(c, x, y + r + 5f * density, friend.platform, friend.displayName, sub,
                btText.isEmpty() ? null : btText, btColor, scale, pinAlpha);
    }

    private void drawLabelPill(Canvas c, float cx, float topY, String line1, String line2, float scale, int alpha255) {
        drawLabelPill(c, cx, topY, "", line1, line2, null, 0xCCFFFFFF, scale, alpha255);
    }

    private void drawLabelPill(Canvas c, float cx, float topY, String platform, String line1, String line2,
                               String line3, int line3Color, float scale, int alpha255) {
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(10.5f * density * scale);
        subTextPaint.setColor(0xCCFFFFFF);
        subTextPaint.setTextSize(9f * density * scale);

        boolean hasBadge = platform != null && !platform.isEmpty();
        float badgeSize = hasBadge ? 10.5f * density * scale : 0f;
        float badgeGap = hasBadge ? 3.5f * density * scale : 0f;

        float textW1 = textPaint.measureText(line1);
        float w1 = badgeSize + badgeGap + textW1;
        float w2 = line2 != null ? subTextPaint.measureText(line2) : 0f;
        float w3 = line3 != null ? subTextPaint.measureText(line3) : 0f;
        float hPad = 8f * density * scale;
        float vPad = 4f * density * scale;
        float pillW = Math.max(w1, Math.max(w2, w3)) + hPad * 2f;
        float contentH = line3 != null ? 35f : (line2 != null ? 24f : 14f);
        float pillH = contentH * density * scale + vPad;

        pillRect.set(cx - pillW * 0.5f, topY, cx + pillW * 0.5f, topY + pillH);
        pillBgPaint.setColor(0xBA091020);
        pillBgPaint.setAlpha(Math.min(220, alpha255));
        pillBorderPaint.setColor(0x55FFFFFF);
        pillBorderPaint.setAlpha(Math.min(140, alpha255));

        float corner = line3 != null ? 9f * density * scale : pillH * 0.45f;
        c.drawRoundRect(pillRect, corner, corner, pillBgPaint);
        c.drawRoundRect(pillRect, corner, corner, pillBorderPaint);

        float y1 = topY + vPad + textPaint.getTextSize() * 0.85f;
        if (hasBadge) {
            float rowLeft = cx - w1 * 0.5f;
            float badgeTop = y1 - badgeSize * 0.86f;
            PlatformBadgeDrawable.drawBadge(c, platform, rowLeft, badgeTop, badgeSize,
                    PlatformBadgeDrawable.defaultColor(platform, false), alpha255);
            c.drawText(line1, rowLeft + badgeSize + badgeGap + textW1 * 0.5f, y1, textPaint);
        } else {
            c.drawText(line1, cx, y1, textPaint);
        }
        if (line2 != null) {
            float y2 = y1 + subTextPaint.getTextSize() * 1.15f;
            subTextPaint.setAlpha(Math.min(210, alpha255));
            c.drawText(line2, cx, y2, subTextPaint);
            if (line3 != null) {
                subTextPaint.setColor(line3Color);
                subTextPaint.setAlpha(Math.min(240, alpha255));
                c.drawText(line3, cx, y2 + subTextPaint.getTextSize() * 1.15f, subTextPaint);
            }
        } else if (line3 != null) {
            subTextPaint.setColor(line3Color);
            subTextPaint.setAlpha(Math.min(240, alpha255));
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
                Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (decoded != null) {
                    avatarCache.put(url, decoded);
                    return decoded;
                }
            } catch (Exception ignored) {
            }
            return null;
        }
        if (!url.startsWith("https://")) return null;
        if (!inFlightUrls.add(url)) return null;

        imageLoader.execute(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                if (conn.getResponseCode() == 200) {
                    try (InputStream in = conn.getInputStream()) {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inSampleSize = 1;
                        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                        Bitmap decoded = BitmapFactory.decodeStream(in, null, o);
                        if (decoded != null && decoded.getByteCount() <= MAX_AVATAR_BYTES * 8) {
                            avatarCache.put(url, decoded);
                            mainHandler.post(this::invalidate);
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
                inFlightUrls.remove(url);
            }
        });
        return null;
    }

    void release() {
        mainHandler.removeCallbacks(pulseTick);
        pulseRunning = false;
        imageLoader.shutdownNow();
        avatarCache.evictAll();
    }
}
