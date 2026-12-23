package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Coordinates Home's dual interactive Live Map:
 * - Overview: 60fps OpenGL ES 2.0 3D Earth ({@link GlobeTextureView}) + {@link GlobePinOverlayView}
 * - Extreme Zoom (z = 3..19): Snap-Map-style {@link HybridMapView} (Satellite + Street Labels)
 * with seamless toggle and automatic zoom-threshold handoff between both views.
 */
final class EarthWallpaper {

    private static final long REFRESH_MS = 10 * 60_000L;

    private final Context context;
    private final FrameLayout root;
    private final GlobeTextureView globeView;
    private final GlobeCameraController camera;
    private final FirebaseGlobeRepository firebaseRepo;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final int width, height;
    private final double lat, lon;

    private GlobePinOverlayView pinOverlay;
    private HybridMapView hybridMap;
    private TextView zoomBadge;
    private ModeListener modeListener;
    private Earth.View backdropView;

    interface ModeListener {
        void onMapModeChanged(boolean mapMode);
    }

    interface FriendsListener {
        void onFriendsUpdated(List<FriendLocation> friends);
    }

    private FriendsListener friendsListener;

    void setModeListener(ModeListener listener) {
        this.modeListener = listener;
    }

    void setFriendsListener(FriendsListener listener) {
        this.friendsListener = listener;
        if (listener != null) listener.onFriendsUpdated(latestFriends);
    }
    private List<FriendLocation> latestFriends = Collections.emptyList();
    private boolean mapMode;
    private boolean backdropHidden;
    private boolean active, closed, backdropRendering, animating;

    void setBackdropHidden(boolean hidden) {
        this.backdropHidden = hidden;
        if (hidden) {
            globeView.onPauseRender();
            globeView.setVisibility(View.GONE);
            if (pinOverlay != null) pinOverlay.setVisibility(View.GONE);
        }
    }
    private long backdropRenderedAt;
    private long lastFrameNanos;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            renderStaticBackdrop();
            if (!mapMode) {
                globeView.setCamera(camera.getCurrentLat(), camera.getCurrentLon(),
                        camera.getCurrentZoom(), System.currentTimeMillis());
            }
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!animating || closed || !active || mapMode) return;
            float dt = lastFrameNanos == 0L
                    ? 0.016f
                    : Math.min(0.05f, (frameTimeNanos - lastFrameNanos) / 1_000_000_000f);
            lastFrameNanos = frameTimeNanos;
            boolean stillMoving = camera.step(dt);
            syncViewsToCamera();
            if (stillMoving) {
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                animating = false;
                lastFrameNanos = 0L;
            }
        }
    };

    EarthWallpaper(Context context, FrameLayout root) {
        this.context = context.getApplicationContext();
        this.root = root;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        width = dm.widthPixels;
        height = dm.heightPixels;
        lat = Salah.lat(context);
        lon = Salah.lon(context);

        camera = new GlobeCameraController(lat - 12.0, lon);
        globeView = new GlobeTextureView(context);
        globeView.setCamera(camera.getCurrentLat(), camera.getCurrentLon(),
                camera.getCurrentZoom(), System.currentTimeMillis());
        root.addView(globeView, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        firebaseRepo = new FirebaseGlobeRepository(this.context, new FirebaseGlobeRepository.Listener() {
            @Override
            public void onFriendsChanged(List<FriendLocation> activeFriends) {
                latestFriends = activeFriends != null ? activeFriends : Collections.emptyList();
                if (pinOverlay != null) pinOverlay.setFriends(latestFriends);
                if (hybridMap != null) hybridMap.setFriends(latestFriends);
                if (friendsListener != null) friendsListener.onFriendsUpdated(latestFriends);
            }

            @Override
            public void onConnectionStateChanged(String statusLabel) {
            }
        });
    }

    void bindOverlay(GlobePinOverlayView overlay, HybridMapView map, TextView zoomBadgeView,
                     GlobePinOverlayView.Host host) {
        this.pinOverlay = overlay;
        this.hybridMap = map;
        this.zoomBadge = zoomBadgeView;

        if (hybridMap != null) {
            hybridMap.setFriends(latestFriends);
            hybridMap.setHost(new HybridMapView.Host() {
                @Override
                public void onExitMapToGlobe() {
                    showGlobeMode();
                }

                @Override
                public void onMapZoomChanged(float z) {
                    updateZoomBadgeForMap(z);
                }

                @Override
                public void onLeaveMapUp() {
                    if (host != null) host.onLeavePinsUp();
                }

                @Override
                public void onLeaveMapDown() {
                    if (host != null) host.onLeavePinsDown();
                }

                @Override
                public void onLeaveMapToControls() {
                    if (host != null) host.onLeavePinsToZoomControls();
                }
            });
        }

        if (pinOverlay != null) {
            pinOverlay.setHost(new GlobePinOverlayView.Host() {
                @Override
                public void onPinActivated(PinClusterer.MarkerItem item) {
                    if (item.isCluster()) {
                        float nextZoom = Math.min(GlobeCameraController.MAX_ZOOM,
                                Math.max(camera.getTargetZoom() + 1.25f, PinClusterer.UNCLUSTER_ZOOM + 0.15f));
                        camera.flyTo(item.centroidLat, item.centroidLng, nextZoom);
                        ensureAnimating();
                    } else {
                        // Fly straight into extreme-zoom Street + Satellite Hybrid view over this friend!
                        openHybridMapAt(item.centroidLat, item.centroidLng, 16.0f);
                    }
                    if (host != null) host.onPinActivated(item);
                }

                @Override
                public void onPinFocused(PinClusterer.MarkerItem item) {
                    if (item.cosc < 0.35f) {
                        camera.flyTo(item.centroidLat, item.centroidLng, camera.getTargetZoom());
                        ensureAnimating();
                    }
                    if (host != null) host.onPinFocused(item);
                }

                @Override
                public void onLeavePinsUp() {
                    if (host != null) host.onLeavePinsUp();
                }

                @Override
                public void onLeavePinsDown() {
                    if (host != null) host.onLeavePinsDown();
                }

                @Override
                public void onLeavePinsToZoomControls() {
                    if (host != null) host.onLeavePinsToZoomControls();
                }
            });
            syncViewsToCamera();
        }
    }

    boolean isMapMode() {
        return mapMode;
    }

    void toggleMapMode() {
        if (mapMode) {
            showGlobeMode();
        } else {
            double targetLat = lat;
            double targetLng = lon;
            float z = 14.5f;
            if (!latestFriends.isEmpty()) {
                FriendLocation f = latestFriends.get(0);
                targetLat = f.lat;
                targetLng = f.lng;
                z = 15.5f;
            }
            openHybridMapAt(targetLat, targetLng, z);
        }
    }

    void openHybridMapAt(double targetLat, double targetLng, float targetZoom) {
        if (hybridMap == null) return;
        mapMode = true;
        stopAnimating();
        globeView.onPauseRender();
        globeView.setVisibility(View.INVISIBLE);
        if (pinOverlay != null) pinOverlay.setVisibility(View.GONE);
        hybridMap.setVisibility(View.VISIBLE);
        hybridMap.openAt(targetLat, targetLng, targetZoom);
        hybridMap.focusNearestOrFirst();
        updateZoomBadgeForMap(targetZoom);
        if (modeListener != null) modeListener.onMapModeChanged(true);
    }

    void showGlobeMode() {
        mapMode = false;
        if (hybridMap != null) {
            hybridMap.setVisibility(View.GONE);
            hybridMap.trimCaches();
        }
        if (backdropHidden) {
            globeView.setVisibility(View.GONE);
            globeView.onPauseRender();
            if (pinOverlay != null) pinOverlay.setVisibility(View.GONE);
        } else {
            globeView.setVisibility(View.VISIBLE);
            globeView.onResumeRender();
            if (pinOverlay != null) pinOverlay.setVisibility(View.VISIBLE);
            camera.resetOverview();
            syncViewsToCamera();
            ensureAnimating();
        }
        if (modeListener != null) modeListener.onMapModeChanged(false);
    }

    void zoomIn() {
        if (mapMode && hybridMap != null) {
            hybridMap.zoomIn();
            return;
        }
        if (camera.getTargetZoom() >= GlobeCameraController.MAX_ZOOM - 0.1f && hybridMap != null) {
            double tLat = !latestFriends.isEmpty() ? latestFriends.get(0).lat : lat;
            double tLng = !latestFriends.isEmpty() ? latestFriends.get(0).lng : lon;
            openHybridMapAt(tLat, tLng, 7.0f);
            return;
        }
        camera.zoomIn();
        ensureAnimating();
    }

    void zoomOut() {
        if (mapMode && hybridMap != null) {
            hybridMap.zoomOutOrExit();
            return;
        }
        camera.zoomOut();
        ensureAnimating();
    }

    void panBy(double latSign, double lonSign) {
        if (mapMode && hybridMap != null) {
            hybridMap.panScreenFraction((float) (lonSign * 0.2f), (float) (-latSign * 0.2f));
            return;
        }
        camera.panByUnits(latSign, lonSign);
        ensureAnimating();
    }

    void resetOverview() {
        if (mapMode) {
            showGlobeMode();
            return;
        }
        camera.resetOverview();
        ensureAnimating();
    }

    boolean isZoomedIn() {
        return mapMode || camera.getTargetZoom() > GlobeCameraController.MIN_ZOOM + 0.05f;
    }

    boolean handleBackReset() {
        if (mapMode) {
            showGlobeMode();
            return true;
        }
        if (camera.isModifiedFromOverview()) {
            resetOverview();
            return true;
        }
        return false;
    }

    void start() {
        active = true;
        if (!mapMode && !backdropHidden) globeView.onResumeRender();
        firebaseRepo.start();
        if (!backdropHidden) {
            handler.removeCallbacks(refresh);
            long due = backdropRenderedAt == 0L
                    ? 0L
                    : Math.max(0L, REFRESH_MS - (System.currentTimeMillis() - backdropRenderedAt));
            handler.postDelayed(refresh, due);
            if (!mapMode) syncViewsToCamera();
        }
    }

    void stop() {
        active = false;
        stopAnimating();
        handler.removeCallbacks(refresh);
        globeView.onPauseRender();
        if (hybridMap != null) hybridMap.trimCaches();
        firebaseRepo.stop();
        if (!closed) {
            worker.execute(() -> {
                backdropView = null;
                Earth.release();
            });
        }
    }

    void close() {
        active = false;
        stopAnimating();
        handler.removeCallbacks(refresh);
        closed = true;
        firebaseRepo.stop();
        if (pinOverlay != null) pinOverlay.release();
        if (hybridMap != null) hybridMap.release();
        globeView.release();
        worker.shutdownNow();
    }

    void release() {
        backdropView = null;
        if (hybridMap != null) hybridMap.trimCaches();
        Earth.release();
    }

    private void ensureAnimating() {
        if (!active || closed || mapMode) return;
        if (!animating) {
            animating = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(frameCallback);
        }
    }

    private void stopAnimating() {
        animating = false;
        lastFrameNanos = 0L;
        Choreographer.getInstance().removeFrameCallback(frameCallback);
    }

    private void syncViewsToCamera() {
        double cLat = camera.getCurrentLat();
        double cLon = camera.getCurrentLon();
        float z = camera.getCurrentZoom();
        globeView.setCamera(cLat, cLon, z, System.currentTimeMillis());
        if (pinOverlay != null) pinOverlay.setCamera(cLat, cLon, z);
        if (zoomBadge != null && !mapMode) {
            if (z > 1.06f) {
                zoomBadge.setVisibility(View.VISIBLE);
                zoomBadge.setText(String.format(Locale.US, "%.1fx", z));
            } else {
                zoomBadge.setVisibility(View.GONE);
            }
        }
    }

    private void updateZoomBadgeForMap(float z) {
        if (zoomBadge == null) return;
        zoomBadge.setVisibility(View.VISIBLE);
        zoomBadge.setText(String.format(Locale.US, "SAT z%.0f", z));
    }

    private void renderStaticBackdrop() {
        if (backdropRendering || closed) return;
        backdropRendering = true;
        long now = System.currentTimeMillis();
        worker.execute(() -> {
            Bitmap frame = null;
            try {
                if (Earth.load(context)) {
                    int size = Math.round(height * 0.68f);
                    if (backdropView == null || backdropView.size != size) {
                        backdropView = new Earth.View(size, lat - 12, lon);
                    }
                    frame = Earth.scene(width, height, backdropView, 0.50f, 0.465f, now, 0xFF02040B, 0xFF0A1530);
                }
            } catch (Exception | OutOfMemoryError ignored) {
                frame = null;
            }
            Bitmap result = frame;
            handler.post(() -> {
                backdropRendering = false;
                if (result == null) return;
                if (!closed) {
                    LiquidGlass.setBackdrop(result);
                    backdropRenderedAt = now;
                    root.setBackground(null);
                }
                result.recycle();
            });
        });
    }
}
