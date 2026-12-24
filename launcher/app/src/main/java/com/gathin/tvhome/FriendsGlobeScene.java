package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shared interactive Live 3D Friends Globe + Hybrid/Dark/Street Map scene, used identically by:
 * - {@link EarthDream} (TV idle screensaver, interactive via remote)
 * - {@link EarthActivity} ("Open Live Friends Globe now" in the launcher's Screen Saver list)
 */
final class FriendsGlobeScene {

    private static final long CLOCK_TICK_MS = 30_000L;
    private static final float AUTO_TRACK_ZOOM = 19.0f;
    private static final String PREFS_NAME = "friend_globe_prefs";
    private static final String KEY_MARKED_UIDS = "marked_user_ids";

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Set<String> markedUserIds = new HashSet<>();
    private final float d;
    private final boolean driftEnabled;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final FrameLayout root;
    private final GlobeTextureView globeView;
    private final GlobePinOverlayView pinOverlay;
    private final HybridMapView hybridMap;
    private final GlobeCameraController camera;
    private final FirebaseGlobeRepository firebaseRepo;
    private final GlassDevicesCard devicesCard;
    private final FriendAlertBanner alertBanner;
    private final LinearLayout clockBlock;
    private final NeonWireframeClockView clockView;
    private final TextView dateText, cityTempText;
    private final LinearLayout controlsBar;
    private final TextView btnLayers, btnZoomIn, btnZoomOut, btnMapStyle, zoomBadge, hintView;
    private final LinearLayout friendSwitcherBar;

    private final double homeLat, homeLon;
    private List<FriendLocation> latestFriends = Collections.emptyList();
    private boolean debugDeviceFeedActive;
    private boolean mapMode;
    private boolean running;
    private boolean animating;
    private long lastFrameNanos;
    private int driftStep;
    private String pendingPingUid;
    private String pendingPingName;
    private long pendingPingPrevUpdated;
    private final Runnable pendingPingTimeout = new Runnable() {
        @Override
        public void run() {
            if (pendingPingUid != null) {
                String name = pendingPingName != null ? pendingPingName : "Device";
                pendingPingUid = null;
                pendingPingName = null;
                if (running) {
                    android.widget.Toast.makeText(ctx,
                            "No reply from " + name + " (offline / sleeping)",
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            }
        }
    };

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            updateClockAndWeather();
            if (driftEnabled && !mapMode) {
                driftStep = (driftStep + 1) % 6;
                float ox = (driftStep % 3 - 1) * 4f;
                float oy = (driftStep / 3 - 0.5f) * 3f;
                clockBlock.animate().translationX(ox).translationY(oy).setDuration(1200).start();
            }
            handler.postDelayed(this, CLOCK_TICK_MS);
        }
    };

    private final Choreographer.FrameCallback frameCb = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!animating || !running || mapMode) return;
            float dt = lastFrameNanos == 0L ? 0.016f
                    : Math.min(0.05f, (frameTimeNanos - lastFrameNanos) / 1_000_000_000f);
            lastFrameNanos = frameTimeNanos;
            boolean still = camera.step(dt);
            syncGlobeToCamera();
            if (still) {
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                animating = false;
                lastFrameNanos = 0L;
            }
        }
    };

    FriendsGlobeScene(Context ctx, boolean driftEnabled) {
        this.ctx = ctx;
        this.prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        Set<String> savedMarked = prefs.getStringSet(KEY_MARKED_UIDS, Collections.emptySet());
        if (savedMarked != null) markedUserIds.addAll(savedMarked);
        this.driftEnabled = driftEnabled;
        this.d = ctx.getResources().getDisplayMetrics().density;
        this.homeLat = Salah.lat(ctx);
        this.homeLon = Salah.lon(ctx);
        this.camera = new GlobeCameraController(homeLat - 8.0, homeLon - 2.0);

        root = new FrameLayout(ctx);
        root.setBackgroundColor(Color.BLACK);
        root.setClipChildren(false);

        // 1. OpenGL ES 2.0 3D Earth on the right side (CENTER_X_FRACTION = 0.65f).
        globeView = new GlobeTextureView(ctx);
        globeView.setCamera(camera.getCurrentLat(), camera.getCurrentLon(),
                camera.getCurrentZoom(), System.currentTimeMillis());
        root.addView(globeView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Slim animated Snap-Map pins synced to exact globe center.
        pinOverlay = new GlobePinOverlayView(ctx);
        pinOverlay.setCamera(camera.getCurrentLat(), camera.getCurrentLon(), camera.getCurrentZoom());
        pinOverlay.setRotateHandler((latSign, lonSign) -> {
            camera.panByUnits(latSign, lonSign);
            ensureAnimating();
        });
        pinOverlay.setHost(new GlobePinOverlayView.Host() {
            @Override
            public void onPinActivated(PinClusterer.MarkerItem item) {
                if (item.isCluster()) {
                    float nextZoom = Math.min(GlobeCameraController.MAX_ZOOM,
                            Math.max(camera.getTargetZoom() + 1.25f, PinClusterer.UNCLUSTER_ZOOM + 0.15f));
                    camera.flyTo(item.centroidLat, item.centroidLng, nextZoom);
                    ensureAnimating();
                } else {
                    openMapAt(item.centroidLat, item.centroidLng, 16.0f);
                }
            }

            @Override
            public void onPinFocused(PinClusterer.MarkerItem item) {
                if (item.cosc < 0.35f) {
                    camera.flyTo(item.centroidLat, item.centroidLng, camera.getTargetZoom());
                    ensureAnimating();
                }
            }

            @Override public void onLeavePinsUp() { btnLayers.requestFocus(); }
            @Override public void onLeavePinsDown() {
                if (!devicesCard.focusFirstDevice()) btnZoomIn.requestFocus();
            }
            @Override public void onLeavePinsToZoomControls() { btnZoomIn.requestFocus(); }
        });
        root.addView(pinOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3. Full Hybrid / Dark / Street tile map (hidden until Layers or pin OK is pressed).
        hybridMap = new HybridMapView(ctx);
        hybridMap.setVisibility(View.GONE);
        hybridMap.setHost(new HybridMapView.Host() {
            @Override public void onExitMapToGlobe() { showGlobeMode(); }
            @Override public void onMapZoomChanged(float z) { updateZoomBadgeForMap(z); }
            @Override public void onLeaveMapUp() { btnMapStyle.requestFocus(); }
            @Override public void onLeaveMapDown() { btnZoomOut.requestFocus(); }
            @Override public void onLeaveMapToControls() { btnLayers.requestFocus(); }
        });
        root.addView(hybridMap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 4. Animated neon amber->cyan wireframe clock + day/date + temperature at top-left.
        clockBlock = new LinearLayout(ctx);
        clockBlock.setOrientation(LinearLayout.VERTICAL);

        clockView = new NeonWireframeClockView(ctx);
        clockBlock.addView(clockView, new LinearLayout.LayoutParams(
                dp(296), dp(82)));

        dateText = makeText(12.2f, 0xE2EEF8FF, R.string.font_medium);
        dateText.setLetterSpacing(0.08f);
        dateText.setPadding(dp(12), dp(0), 0, 0);
        clockBlock.addView(dateText);

        cityTempText = makeText(11.2f, 0xFF6BE3FF, R.string.font_medium);
        cityTempText.setLetterSpacing(0.04f);
        cityTempText.setPadding(dp(12), dp(3), 0, 0);
        clockBlock.addView(cityTempText);

        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        cp.setMarginStart(dp(22));
        cp.topMargin = dp(24);
        root.addView(clockBlock, cp);

        // 5. Smoked Liquid Glass focusable DEVICES list on the left (OK on any friend flies into 16x street map).
        devicesCard = new GlassDevicesCard(ctx, root);
        FrameLayout.LayoutParams dpLp = new FrameLayout.LayoutParams(
                dp(344), ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        dpLp.setMarginStart(dp(28));
        dpLp.topMargin = dp(148);
        devicesCard.getRootView().setLayoutParams(dpLp);
        devicesCard.setInteractive(true);
        devicesCard.setMarkedUserIds(markedUserIds);
        devicesCard.setOnDeviceClickListener(f -> {
            if (f != null && f.hasValidCoordinates()) {
                openMapForFriend(f, 16.0f, false);
            }
        });
        devicesCard.setOnMarkClickListener(this::toggleMarkedFriend);
        devicesCard.setOnTrackClickListener(f -> {
            if (f == null) return;
            if (!f.hasValidCoordinates()) {
                android.widget.Toast.makeText(ctx,
                        "No GPS location yet for " + f.displayName,
                        android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            if (hybridMap.isTracking(f.snapUserId)) {
                hybridMap.stopTracking(false);
                devicesCard.setTrackedUserId(null);
                android.widget.Toast.makeText(ctx,
                        "Tracking off",
                        android.widget.Toast.LENGTH_SHORT).show();
            } else {
                openMapForFriend(f, AUTO_TRACK_ZOOM, true);
                android.widget.Toast.makeText(ctx,
                        "Tracking " + f.displayName,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        devicesCard.setOnPingClickListener(this::pingFriend);

        // 6. Top-right Map Style selector button (visible only in Map mode).
        btnMapStyle = makePillButton("HYBRID \u25BE");
        btnMapStyle.setVisibility(View.GONE);
        btnMapStyle.setOnClickListener(v -> {
            hybridMap.cycleMapStyle();
            v.playSoundEffect(SoundEffectConstants.CLICK);
        });
        hybridMap.setStyleListener(label -> btnMapStyle.setText(label + " \u25BE"));
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        sp.topMargin = dp(22);
        sp.setMarginEnd(dp(22));
        root.addView(btnMapStyle, sp);

        // 7. Right-side zoom & Layers control bar (lives HERE on the screensaver instead of cluttering Apps).
        controlsBar = new LinearLayout(ctx);
        controlsBar.setOrientation(LinearLayout.VERTICAL);
        controlsBar.setGravity(Gravity.CENTER_HORIZONTAL);

        btnLayers = makeRoundButton("\u25C8");
        btnLayers.setContentDescription("Toggle Satellite Map");
        btnLayers.setOnClickListener(v -> {
            if (mapMode) showGlobeMode();
            else {
                double tLat = !latestFriends.isEmpty() ? latestFriends.get(0).lat : homeLat;
                double tLng = !latestFriends.isEmpty() ? latestFriends.get(0).lng : homeLon;
                openMapAt(tLat, tLng, 15.5f);
            }
            v.playSoundEffect(SoundEffectConstants.CLICK);
        });

        btnZoomIn = makeRoundButton("+");
        btnZoomIn.setContentDescription("Zoom In");
        btnZoomIn.setOnClickListener(v -> {
            zoomIn();
            v.playSoundEffect(SoundEffectConstants.CLICK);
        });

        btnZoomOut = makeRoundButton("\u2212");
        btnZoomOut.setContentDescription("Zoom Out");
        btnZoomOut.setOnClickListener(v -> {
            zoomOut();
            v.playSoundEffect(SoundEffectConstants.CLICK);
        });

        zoomBadge = makeText(9.5f, 0xCCFFFFFF, R.string.font_medium);
        zoomBadge.setVisibility(View.GONE);
        zoomBadge.setPadding(0, dp(4), 0, 0);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(40), dp(40));
        bp.bottomMargin = dp(10);
        controlsBar.addView(btnLayers, bp);
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(dp(40), dp(40));
        bp2.bottomMargin = dp(10);
        controlsBar.addView(btnZoomIn, bp2);
        controlsBar.addView(btnZoomOut, new LinearLayout.LayoutParams(dp(40), dp(40)));
        controlsBar.addView(zoomBadge);

        btnLayers.setOnKeyListener((v, kc, ev) -> handleControlKey(0, kc, ev));
        btnZoomIn.setOnKeyListener((v, kc, ev) -> handleControlKey(1, kc, ev));
        btnZoomOut.setOnKeyListener((v, kc, ev) -> handleControlKey(2, kc, ev));
        devicesCard.setOnExitRightListener(() -> btnZoomIn.requestFocus());
        btnMapStyle.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return btnLayers.requestFocus();
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return hybridMap.focusNearestOrFirst();
            return keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
        });

        FrameLayout.LayoutParams ctrlLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL | Gravity.END);
        ctrlLp.setMarginEnd(dp(22));
        root.addView(controlsBar, ctrlLp);

        // 8. Bottom-center 1-click Friend Switcher Bar (Map Mode only — jump across ALL friends instantly).
        friendSwitcherBar = new LinearLayout(ctx);
        friendSwitcherBar.setOrientation(LinearLayout.HORIZONTAL);
        friendSwitcherBar.setGravity(Gravity.CENTER_VERTICAL);
        friendSwitcherBar.setClipChildren(false);
        friendSwitcherBar.setClipToPadding(false);
        friendSwitcherBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams fbp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fbp.bottomMargin = dp(20);
        root.addView(friendSwitcherBar, fbp);

        // 9. Subtle bottom-right remote hint pill so controls are self-explanatory.
        hintView = makeText(9.5f, 0xA6FFFFFF, R.string.font_regular);
        hintView.setText("\u2190 Devices/Track  \u00B7  OK Map  \u00B7  CH+/- Zoom");
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        hp.bottomMargin = dp(20);
        hp.setMarginEnd(dp(24));
        root.addView(hintView, hp);

        // 10. Trip & Scooter/Car alert popup (Scooter/Car alerts stay active even when zoomed or in Map Mode).
        alertBanner = new FriendAlertBanner(ctx, root);
        alertBanner.setVehicleAlertsAlwaysOn(true);
        alertBanner.setOnAlertClickListener(f -> {
            if (f != null && f.hasValidCoordinates()) {
                openMapForFriend(f, AUTO_TRACK_ZOOM, true);
            }
        });

        // 11. Real-time Firebase sync.
        firebaseRepo = new FirebaseGlobeRepository(ctx, new FirebaseGlobeRepository.Listener() {
            @Override
            public void onFriendsChanged(List<FriendLocation> activeFriends) {
                if (debugDeviceFeedActive && (activeFriends == null || activeFriends.isEmpty())) {
                    return;
                }
                applyFriendsUpdate(activeFriends);
            }

            @Override
            public void onConnectionStateChanged(String statusLabel) {
            }
        });

        hybridMap.setFocusFriendListener(uid -> {
            firebaseRepo.requestLiveSync(uid);
            rebuildFriendSwitcher();
        });
        hybridMap.setTrackingListener((uid, pausedByUser) -> {
            devicesCard.setTrackedUserId(uid);
            if (mapMode) {
                updateZoomBadgeForMap(hybridMap.getZoomLevel());
                rebuildFriendSwitcher();
            }
            if (pausedByUser && running) {
                android.widget.Toast.makeText(ctx,
                        "Tracking paused",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        alertBanner.setOnVehicleAlertListener((f, vehicleType) -> {
            if (f == null || !f.hasValidCoordinates()) return;
            if (!markedUserIds.contains(f.snapUserId)) return;
            String currentTracked = hybridMap.getTrackedUserId();
            if (mapMode && currentTracked != null && !currentTracked.equals(f.snapUserId)) {
                return;
            }
            if (!mapMode) {
                openMapForFriend(f, AUTO_TRACK_ZOOM, true);
            } else {
                hybridMap.startTracking(f);
                if (hybridMap.getZoomLevel() < AUTO_TRACK_ZOOM - 0.5f) {
                    hybridMap.flyTo(f.lat, f.lng, AUTO_TRACK_ZOOM);
                }
                firebaseRepo.requestLiveSync(f.snapUserId);
            }
        });

        updateClockAndWeather();
    }

    View getRootView() {
        return root;
    }

    void start() {
        running = true;
        if (!mapMode) {
            globeView.onResumeRender();
            clockView.start();
        }
        List<FriendLocation> debugFeed = DebugDeviceFeed.maybeLoad(ctx);
        if (debugFeed != null) {
            debugDeviceFeedActive = true;
            applyFriendsUpdate(debugFeed);
        } else {
            debugDeviceFeedActive = false;
        }
        firebaseRepo.start();
        updateClockAndWeather();
        handler.removeCallbacks(clockTick);
        handler.post(clockTick);
        controlsBar.bringToFront();
        btnMapStyle.bringToFront();
        alertBanner.bringToFront();
        if (!mapMode) {
            btnZoomIn.post(() -> btnZoomIn.requestFocus());
        }
    }

    void stop() {
        running = false;
        animating = false;
        Choreographer.getInstance().removeFrameCallback(frameCb);
        handler.removeCallbacksAndMessages(null);
        globeView.onPauseRender();
        clockView.stop();
        hybridMap.trimCaches();
        firebaseRepo.stop();
    }

    void release() {
        stop();
        pinOverlay.release();
        hybridMap.release();
        alertBanner.release();
    }

    boolean handleKeyEvent(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            return handleBack();
        }
        if (keyCode == KeyEvent.KEYCODE_ZOOM_IN || keyCode == KeyEvent.KEYCODE_CHANNEL_UP) {
            zoomIn();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_ZOOM_OUT || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN) {
            zoomOut();
            return true;
        }
        if (mapMode && (keyCode == KeyEvent.KEYCODE_MENU
                || keyCode == KeyEvent.KEYCODE_PROG_YELLOW
                || keyCode == KeyEvent.KEYCODE_L)) {
            hybridMap.cycleMapStyle();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            return jumpToNextFriend(1);
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
            return jumpToNextFriend(-1);
        }
        return false;
    }

    boolean handleBack() {
        if (mapMode) {
            showGlobeMode();
            return true;
        }
        if (camera.isModifiedFromOverview()) {
            camera.resetOverview();
            ensureAnimating();
            btnZoomIn.requestFocus();
            return true;
        }
        return false;
    }

    void openMapAt(double targetLat, double targetLng, float targetZoom) {
        FriendLocation match = null;
        for (FriendLocation f : latestFriends) {
            if (Math.abs(f.lat - targetLat) < 0.0005 && Math.abs(f.lng - targetLng) < 0.0005) {
                match = f;
                break;
            }
        }
        openMapInternal(targetLat, targetLng, targetZoom, match, false);
    }

    private void openMapForFriend(FriendLocation target, float targetZoom, boolean startTracking) {
        openMapInternal(target.lat, target.lng, targetZoom, target, startTracking);
    }

    private void openMapInternal(double targetLat, double targetLng, float targetZoom,
                                 FriendLocation target, boolean startTracking) {
        mapMode = true;
        animating = false;
        Choreographer.getInstance().removeFrameCallback(frameCb);
        globeView.onPauseRender();
        globeView.setVisibility(View.INVISIBLE);
        pinOverlay.setVisibility(View.GONE);
        clockView.stop();
        clockBlock.setVisibility(View.GONE);
        devicesCard.setVisible(false);
        hybridMap.setVisibility(View.VISIBLE);
        hybridMap.openAt(targetLat, targetLng, targetZoom);
        if (target != null && target.hasValidCoordinates()) {
            hybridMap.focusFriend(target, targetZoom);
            if (startTracking) {
                hybridMap.startTracking(target);
            }
            firebaseRepo.requestLiveSync(target.snapUserId);
        }
        hybridMap.post(hybridMap::focusNearestOrFirst);
        btnMapStyle.setVisibility(View.VISIBLE);
        friendSwitcherBar.setVisibility(View.VISIBLE);
        hintView.setVisibility(View.GONE);
        alertBanner.setTopMode(true);
        alertBanner.setSuppressed(true);
        rebuildFriendSwitcher();
        controlsBar.bringToFront();
        btnMapStyle.bringToFront();
        friendSwitcherBar.bringToFront();
        alertBanner.bringToFront();
        updateZoomBadgeForMap(targetZoom);
    }

    void showGlobeMode() {
        mapMode = false;
        hybridMap.stopTracking(false);
        devicesCard.setTrackedUserId(null);
        hybridMap.setVisibility(View.GONE);
        hybridMap.trimCaches();
        btnMapStyle.setVisibility(View.GONE);
        friendSwitcherBar.setVisibility(View.GONE);
        hintView.setVisibility(View.VISIBLE);
        globeView.setVisibility(View.VISIBLE);
        globeView.onResumeRender();
        pinOverlay.setVisibility(View.VISIBLE);
        clockBlock.setVisibility(View.VISIBLE);
        if (running) clockView.start();
        devicesCard.setVisible(true);
        zoomBadge.setVisibility(camera.getCurrentZoom() > 1.05f ? View.VISIBLE : View.GONE);
        camera.resetOverview();
        alertBanner.setTopMode(false);
        alertBanner.setSuppressed(false);
        syncGlobeToCamera();
        ensureAnimating();
        btnLayers.requestFocus();
    }

    private void zoomIn() {
        if (mapMode) {
            hybridMap.zoomIn();
            return;
        }
        if (camera.getTargetZoom() >= GlobeCameraController.MAX_ZOOM - 0.1f) {
            double tLat = !latestFriends.isEmpty() ? latestFriends.get(0).lat : homeLat;
            double tLng = !latestFriends.isEmpty() ? latestFriends.get(0).lng : homeLon;
            openMapAt(tLat, tLng, 7.0f);
            return;
        }
        camera.zoomIn();
        ensureAnimating();
    }

    private void zoomOut() {
        if (mapMode) {
            hybridMap.zoomOutOrExit();
            return;
        }
        camera.zoomOut();
        ensureAnimating();
    }

    private boolean handleControlKey(int idx, int keyCode, KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (idx == 0 && mapMode) return btnMapStyle.requestFocus();
            if (idx == 1) return btnLayers.requestFocus();
            if (idx == 2) return btnZoomIn.requestFocus();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (idx == 0) return btnZoomIn.requestFocus();
            if (idx == 1) return btnZoomOut.requestFocus();
            if (mapMode && friendSwitcherBar.getChildCount() > 0) {
                return friendSwitcherBar.getChildAt(0).requestFocus();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (mapMode) return hybridMap.focusNearestOrFirst();
            if (devicesCard.focusFirstDevice()) return true;
            return pinOverlay.requestFocus();
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (mapMode) {
                hybridMap.panScreenFraction(0.22f, 0f);
            } else {
                camera.panByUnits(0, 1);
                ensureAnimating();
            }
            return true;
        }
        return false;
    }

    private void ensureAnimating() {
        if (!running || mapMode) return;
        syncGlobeToCamera();
        if (!animating) {
            animating = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(frameCb);
        }
    }

    private void syncGlobeToCamera() {
        double cLat = camera.getCurrentLat();
        double cLon = camera.getCurrentLon();
        float z = camera.getCurrentZoom();
        globeView.setCamera(cLat, cLon, z, System.currentTimeMillis());
        pinOverlay.setCamera(cLat, cLon, z);
        if (!mapMode) {
            boolean zoomed = z > 1.05f;
            alertBanner.setTopMode(zoomed);
            alertBanner.setSuppressed(zoomed);
            if (zoomed) {
                zoomBadge.setVisibility(View.VISIBLE);
                zoomBadge.setText(String.format(Locale.US, "%.1fx", z));
            } else {
                zoomBadge.setVisibility(View.GONE);
            }
        }
    }

    private boolean jumpToNextFriend(int delta) {
        if (latestFriends.isEmpty()) return false;
        if (mapMode) {
            boolean ok = hybridMap.cycleFriend(delta);
            rebuildFriendSwitcher();
            return ok;
        }
        openMapAt(latestFriends.get(0).lat, latestFriends.get(0).lng, 16.0f);
        return true;
    }

    private void applyFriendsUpdate(List<FriendLocation> activeFriends) {
        latestFriends = activeFriends != null ? activeFriends : Collections.emptyList();
        pinOverlay.setFriends(latestFriends);
        hybridMap.setFriends(latestFriends);
        devicesCard.setFriends(latestFriends);
        boolean zoomedOrMap = mapMode || camera.getCurrentZoom() > 1.05f;
        alertBanner.setTopMode(zoomedOrMap);
        alertBanner.setSuppressed(zoomedOrMap);
        alertBanner.onFriendsUpdated(latestFriends);
        checkPendingPingReply(latestFriends);
        rebuildFriendSwitcher();
    }

    private void rebuildFriendSwitcher() {
        Object focusedTag = null;
        for (int i = 0; i < friendSwitcherBar.getChildCount(); i++) {
            View child = friendSwitcherBar.getChildAt(i);
            if (child.hasFocus()) {
                focusedTag = child.getTag();
                break;
            }
        }
        friendSwitcherBar.removeAllViews();
        if (latestFriends.isEmpty()) return;
        String activeKey = hybridMap.getFocusedKey();
        View restoreFocus = null;
        int count = Math.min(latestFriends.size(), 6);
        for (int i = 0; i < count; i++) {
            FriendLocation f = latestFriends.get(i);
            boolean active = f.snapUserId.equals(activeKey);
            String glyph = !f.emoji.isEmpty() ? f.emoji + " " : "";
            String tag = "friend:" + f.snapUserId;
            TextView pill = makeDeviceSwitcherPill(glyph + f.displayName, 10.0f);
            pill.setTag(tag);
            Drawable idleBg = DeviceGlassDrawables.createPillSurface(
                    d, DeviceGlassDrawables.VARIANT_FRIEND, active, false);
            Drawable focusBg = DeviceGlassDrawables.createPillSurface(
                    d, DeviceGlassDrawables.VARIANT_FRIEND, active, true);
            int idleInk = DeviceGlassDrawables.pillInkColor(
                    DeviceGlassDrawables.VARIANT_FRIEND, active, false);
            int focusInk = DeviceGlassDrawables.pillInkColor(
                    DeviceGlassDrawables.VARIANT_FRIEND, active, true);
            pill.setBackground(idleBg);
            pill.setTextColor(idleInk);
            if (!f.platform.isEmpty()) {
                PlatformBadgeDrawable badge = new PlatformBadgeDrawable(
                        f.platform, PlatformBadgeDrawable.defaultColor(f.platform, false), dp(11));
                pill.setCompoundDrawablesRelative(badge, null, null, null);
                pill.setCompoundDrawablePadding(dp(4));
            }
            pill.setOnClickListener(v -> {
                if (hybridMap.isTracking(f.snapUserId)) {
                    hybridMap.startTracking(f);
                } else {
                    hybridMap.focusFriend(f, 16.0f);
                }
                rebuildFriendSwitcher();
                v.playSoundEffect(SoundEffectConstants.CLICK);
            });
            pill.setOnFocusChangeListener((v, hasFocus) -> {
                v.setBackground(hasFocus ? focusBg : idleBg);
                pill.setTextColor(hasFocus ? focusInk : idleInk);
                if (!f.platform.isEmpty()) {
                    PlatformBadgeDrawable badge = new PlatformBadgeDrawable(
                            f.platform, PlatformBadgeDrawable.defaultColor(f.platform, hasFocus), dp(11));
                    pill.setCompoundDrawablesRelative(badge, null, null, null);
                }
                v.animate().scaleX(hasFocus ? 1.06f : 1f).scaleY(hasFocus ? 1.06f : 1f).setDuration(110).start();
            });
            pill.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (kc == KeyEvent.KEYCODE_DPAD_UP) return hybridMap.focusNearestOrFirst();
                return false;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(dp(8));
            friendSwitcherBar.addView(pill, lp);
            if (tag.equals(focusedTag)) restoreFocus = pill;
        }

        // Direct MARK toggle + TRACK toggle + PING button for the currently selected friend right in Map Mode.
        if (!latestFriends.isEmpty()) {
            FriendLocation target = latestFriends.get(0);
            for (FriendLocation f : latestFriends) {
                if (f.snapUserId.equals(activeKey)) {
                    target = f;
                    break;
                }
            }
            final FriendLocation actionTarget = target;
            final boolean isMarkedTarget = markedUserIds.contains(actionTarget.snapUserId);
            final boolean isTrackingTarget = hybridMap.isTracking(actionTarget.snapUserId);

            TextView markBtn = makeDeviceSwitcherPill(isMarkedTarget ? "MARKED" : "MARK", 9.5f);
            markBtn.setTag("MARK");
            Drawable markIdleBg = DeviceGlassDrawables.createPillSurface(
                    d, DeviceGlassDrawables.VARIANT_MARK, isMarkedTarget, false);
            Drawable markFocusBg = DeviceGlassDrawables.createPillSurface(
                    d, DeviceGlassDrawables.VARIANT_MARK, isMarkedTarget, true);
            int markIdleInk = DeviceGlassDrawables.pillInkColor(
                    DeviceGlassDrawables.VARIANT_MARK, isMarkedTarget, false);
            int markFocusInk = DeviceGlassDrawables.pillInkColor(
                    DeviceGlassDrawables.VARIANT_MARK, isMarkedTarget, true);
            markBtn.setBackground(markIdleBg);
            markBtn.setTextColor(markIdleInk);
            markBtn.setOnFocusChangeListener((v, hasFocus) -> {
                v.setBackground(hasFocus ? markFocusBg : markIdleBg);
                markBtn.setTextColor(hasFocus ? markFocusInk : markIdleInk);
                v.animate().scaleX(hasFocus ? 1.06f : 1f).scaleY(hasFocus ? 1.06f : 1f).setDuration(110).start();
            });
            markBtn.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (kc == KeyEvent.KEYCODE_DPAD_UP) return hybridMap.focusNearestOrFirst();
                return false;
            });
            markBtn.setOnClickListener(v -> {
                toggleMarkedFriend(actionTarget);
                v.playSoundEffect(SoundEffectConstants.CLICK);
            });
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mp.setMarginStart(dp(12));
            friendSwitcherBar.addView(markBtn, mp);
            if ("MARK".equals(focusedTag)) restoreFocus = markBtn;

            TextView trackBtn = makeDeviceSwitcherPill(isTrackingTarget ? "TRACKING" : "TRACK", 9.5f);
            trackBtn.setTag("TRACK");
            Drawable trackIdleBg = DeviceGlassDrawables.createPillSurface(
                    d, DeviceGlassDrawables.VARIANT_TRACK, isTrackingTarget, false);
            Drawable trackFocusBg = DeviceGlassDrawables.createPillSurface(
                    d, DeviceGlassDrawables.VARIANT_TRACK, isTrackingTarget, true);
            int trackIdleInk = DeviceGlassDrawables.pillInkColor(
                    DeviceGlassDrawables.VARIANT_TRACK, isTrackingTarget, false);
            int trackFocusInk = DeviceGlassDrawables.pillInkColor(
                    DeviceGlassDrawables.VARIANT_TRACK, isTrackingTarget, true);
            trackBtn.setBackground(trackIdleBg);
            trackBtn.setTextColor(trackIdleInk);
            trackBtn.setOnFocusChangeListener((v, hasFocus) -> {
                v.setBackground(hasFocus ? trackFocusBg : trackIdleBg);
                trackBtn.setTextColor(hasFocus ? trackFocusInk : trackIdleInk);
                v.animate().scaleX(hasFocus ? 1.06f : 1f).scaleY(hasFocus ? 1.06f : 1f).setDuration(110).start();
            });
            trackBtn.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (kc == KeyEvent.KEYCODE_DPAD_UP) return hybridMap.focusNearestOrFirst();
                return false;
            });
            trackBtn.setOnClickListener(v -> {
                if (hybridMap.isTracking(actionTarget.snapUserId)) {
                    hybridMap.stopTracking(false);
                    android.widget.Toast.makeText(ctx,
                            "Tracking off",
                            android.widget.Toast.LENGTH_SHORT).show();
                } else if (actionTarget.hasValidCoordinates()) {
                    hybridMap.startTracking(actionTarget);
                    firebaseRepo.requestLiveSync(actionTarget.snapUserId);
                    android.widget.Toast.makeText(ctx,
                            "Tracking " + actionTarget.displayName,
                            android.widget.Toast.LENGTH_SHORT).show();
                } else {
                    android.widget.Toast.makeText(ctx,
                            "No GPS location yet for " + actionTarget.displayName,
                            android.widget.Toast.LENGTH_SHORT).show();
                }
                rebuildFriendSwitcher();
                v.playSoundEffect(SoundEffectConstants.CLICK);
            });
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.setMarginStart(dp(8));
            friendSwitcherBar.addView(trackBtn, tp);
            if ("TRACK".equals(focusedTag)) restoreFocus = trackBtn;

            TextView pingBtn = makeDeviceSwitcherPill("PING", 9.5f);
            pingBtn.setTag("PING");
            Drawable pingIdleBg = DeviceGlassDrawables.createPillSurface(
                    d, DeviceGlassDrawables.VARIANT_NEUTRAL, false, false);
            Drawable pingFocusBg = DeviceGlassDrawables.createPillSurface(
                    d, DeviceGlassDrawables.VARIANT_NEUTRAL, false, true);
            int pingIdleInk = DeviceGlassDrawables.pillInkColor(
                    DeviceGlassDrawables.VARIANT_NEUTRAL, false, false);
            int pingFocusInk = DeviceGlassDrawables.pillInkColor(
                    DeviceGlassDrawables.VARIANT_NEUTRAL, false, true);
            pingBtn.setBackground(pingIdleBg);
            pingBtn.setTextColor(pingIdleInk);
            pingBtn.setOnFocusChangeListener((v, hasFocus) -> {
                v.setBackground(hasFocus ? pingFocusBg : pingIdleBg);
                pingBtn.setTextColor(hasFocus ? pingFocusInk : pingIdleInk);
                v.animate().scaleX(hasFocus ? 1.06f : 1f).scaleY(hasFocus ? 1.06f : 1f).setDuration(110).start();
            });
            pingBtn.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (kc == KeyEvent.KEYCODE_DPAD_UP) return hybridMap.focusNearestOrFirst();
                return false;
            });
            pingBtn.setOnClickListener(v -> {
                pingFriend(actionTarget);
                v.playSoundEffect(SoundEffectConstants.CLICK);
            });
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pp.setMarginStart(dp(8));
            friendSwitcherBar.addView(pingBtn, pp);
            if ("PING".equals(focusedTag)) restoreFocus = pingBtn;
        }
        if (restoreFocus != null) {
            View targetFocus = restoreFocus;
            targetFocus.post(targetFocus::requestFocus);
        }
    }

    private TextView makeDeviceSwitcherPill(String text, float textSizeSp) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        btn.setTypeface(UiFont.get(ctx, R.string.font_medium));
        btn.setIncludeFontPadding(false);
        btn.setSingleLine(true);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(12), dp(6), dp(12), dp(6));
        btn.setFocusable(true);
        btn.setClickable(true);
        return btn;
    }

    private void toggleMarkedFriend(FriendLocation f) {
        if (f == null || f.snapUserId.isEmpty()) return;
        boolean nowMarked;
        if (markedUserIds.contains(f.snapUserId)) {
            markedUserIds.remove(f.snapUserId);
            nowMarked = false;
        } else {
            markedUserIds.add(f.snapUserId);
            nowMarked = true;
        }
        prefs.edit().putStringSet(KEY_MARKED_UIDS, new HashSet<>(markedUserIds)).apply();
        devicesCard.setMarkedUserIds(markedUserIds);
        if (mapMode) rebuildFriendSwitcher();
        String msg = nowMarked
                ? f.displayName + " marked for auto-track"
                : f.displayName + " unmarked";
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void pingFriend(FriendLocation f) {
        if (f == null || f.snapUserId.isEmpty()) return;
        pendingPingUid = f.snapUserId;
        pendingPingName = f.displayName;
        pendingPingPrevUpdated = f.lastUpdated;
        handler.removeCallbacks(pendingPingTimeout);
        handler.postDelayed(pendingPingTimeout, 15_000L);
        firebaseRepo.requestLiveSync(f.snapUserId);
        String msg = f.gpsOn == 0
                ? "Pinged " + f.displayName + " (GPS OFF — reminder sent)"
                : "Pinged " + f.displayName + " for live status…";
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void checkPendingPingReply(List<FriendLocation> friends) {
        if (pendingPingUid == null || friends == null) return;
        for (FriendLocation f : friends) {
            if (!pendingPingUid.equals(f.snapUserId)) continue;
            if (f.lastUpdated > pendingPingPrevUpdated) {
                handler.removeCallbacks(pendingPingTimeout);
                pendingPingUid = null;
                pendingPingName = null;
                StringBuilder sb = new StringBuilder("\u2713 ").append(f.displayName).append(" responded");
                if (f.batteryPct >= 0) sb.append(" \u00B7 ").append(f.batteryPct).append('%');
                if (f.gpsOn >= 0) sb.append(f.gpsOn == 1 ? " \u00B7 GPS ON" : " \u00B7 GPS OFF");
                if (f.wifiOn == 1) sb.append(" \u00B7 Wi-Fi");
                else if (f.cellOn == 1) sb.append(" \u00B7 Data");
                android.widget.Toast.makeText(ctx, sb.toString(), android.widget.Toast.LENGTH_LONG).show();
                break;
            }
        }
    }

    private void updateZoomBadgeForMap(float z) {
        zoomBadge.setVisibility(View.VISIBLE);
        boolean tracking = hybridMap.getTrackedUserId() != null;
        zoomBadge.setTextColor(tracking ? 0xFF4CE0B3 : 0xCCFFFFFF);
        zoomBadge.setText(String.format(Locale.US, tracking ? "\u25CF z%d" : "z%d", Math.round(z)));
    }

    private void updateClockAndWeather() {
        long now = System.currentTimeMillis();
        Date date = new Date(now);
        clockView.setTimeText(new SimpleDateFormat("hh:mm", Locale.US).format(date));
        String amPm = new SimpleDateFormat("a", Locale.US).format(date);
        String dayDate = new SimpleDateFormat("EEEE, d MMMM", Locale.US).format(date);
        dateText.setText(dayDate.toUpperCase(Locale.US) + " \u00B7 " + amPm);
        Weather.Now w = Weather.cached(ctx);
        String city = Salah.cityName(ctx);
        cityTempText.setText(w != null
                ? String.format(Locale.US, "%s \u00B7 %.0f\u00B0C \u00B7 %s", city, w.temp, Weather.describe(w.code))
                : city);
        if (!mapMode) {
            globeView.setCamera(camera.getCurrentLat(), camera.getCurrentLon(),
                    camera.getCurrentZoom(), now);
        }
        devicesCard.refresh();
    }

    private TextView makeRoundButton(String glyph) {
        TextView btn = new TextView(ctx);
        btn.setText(glyph);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btn.setTextColor(0xFFFFFFFF);
        btn.setGravity(Gravity.CENTER);
        btn.setFocusable(true);
        btn.setClickable(true);
        btn.setBackground(roundBg(false));
        btn.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(roundBg(hasFocus));
            btn.setTextColor(hasFocus ? 0xFF0A1020 : 0xFFFFFFFF);
            v.animate().scaleX(hasFocus ? 1.1f : 1f).scaleY(hasFocus ? 1.1f : 1f).setDuration(120).start();
        });
        return btn;
    }

    private TextView makePillButton(String text) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btn.setTextColor(0xFFFFFFFF);
        btn.setTypeface(UiFont.get(ctx, R.string.font_medium));
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(14), dp(7), dp(14), dp(7));
        btn.setFocusable(true);
        btn.setClickable(true);
        btn.setBackground(pillBg(false));
        btn.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(pillBg(hasFocus));
            btn.setTextColor(hasFocus ? 0xFF0A1020 : 0xFFFFFFFF);
            v.animate().scaleX(hasFocus ? 1.07f : 1f).scaleY(hasFocus ? 1.07f : 1f).setDuration(120).start();
        });
        return btn;
    }

    private GradientDrawable roundBg(boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(focused ? 0xFFFFFC00 : 0x80101C34);
        g.setStroke(Math.max(1, dp(focused ? 2f : 1f)), focused ? 0xFF6BE3FF : 0x55FFFFFF);
        return g;
    }

    private GradientDrawable pillBg(boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(focused ? 0xFFFFFC00 : 0x8A101C34);
        g.setCornerRadius(dp(18));
        g.setStroke(Math.max(1, dp(focused ? 1.8f : 1f)), focused ? 0xFF6BE3FF : 0x55FFFFFF);
        return g;
    }

    private TextView makeText(float sp, int color, int fontRes) {
        TextView tv = new TextView(ctx);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(UiFont.get(ctx, fontRes));
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private int dp(float v) {
        return Math.round(v * d);
    }
}
