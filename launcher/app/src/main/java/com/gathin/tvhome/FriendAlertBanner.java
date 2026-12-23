package com.gathin.tvhome;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Screen-saver trip & vehicle alert popup (zero backend cost):
 * - Scooter/Car movement alerts pop up with an audible alert tone even when zoomed in or in Map Mode.
 * - Home arrive/leave and general move/stop bubbles stay quiet & bottom-edge, suppressed when zoomed or in Map Mode.
 * - Clicking the popup jumps straight into Map Mode tracking that friend.
 */
final class FriendAlertBanner {

    interface OnAlertClickListener {
        void onAlertClicked(FriendLocation friend);
    }

    interface OnVehicleAlertListener {
        void onVehicleAlert(FriendLocation friend, String vehicleType);
    }

    private static final String TAG = "FriendAlertBanner";
    private static final double HOME_RADIUS_KM = 0.25;
    private static final long SHOW_MS = 5_500L;
    private static final long VEHICLE_SHOW_MS = 8_000L;
    private static final long MOVE_COOLDOWN_MS = 90_000L;
    private static final long VEHICLE_COOLDOWN_MS = 90_000L;
    private static final long VEHICLE_UPGRADE_COOLDOWN_MS = 20_000L;
    private static final long SOUND_COOLDOWN_MS = 2_500L;
    private static final int SAMPLE_RATE = 24_000;

    private final Context ctx;
    private final float density;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final GlassPanel pill;
    private final View accentBar;
    private final TextView titleText;
    private final TextView text;
    private final Map<String, Boolean> homeState = new HashMap<>();
    private final Map<String, Boolean> movingState = new HashMap<>();
    private final Map<String, Long> lastMoveAlertAt = new HashMap<>();
    private final Map<String, String> vehicleAlertState = new HashMap<>();
    private final Map<String, Long> lastVehicleAlertAt = new HashMap<>();
    private final Map<String, String> lastVehicleAlertType = new HashMap<>();
    private FriendLocation activeFriend;
    private OnAlertClickListener clickListener;
    private OnVehicleAlertListener vehicleAlertListener;
    private boolean suppressed;
    private boolean vehicleAlertsAlwaysOn;
    private boolean topMode;
    private boolean activeIsVehicleAlert;
    private boolean seeded;
    private volatile boolean released;
    private long lastSoundAtMs;
    private AudioTrack activeTrack;

    private final Runnable hideTask = new Runnable() {
        @Override
        public void run() {
            pill.animate().alpha(0f).setDuration(260)
                    .withEndAction(() -> {
                        pill.setVisibility(View.GONE);
                        activeFriend = null;
                        activeIsVehicleAlert = false;
                    }).start();
        }
    };

    FriendAlertBanner(Context ctx, FrameLayout root) {
        this.ctx = ctx;
        this.density = ctx.getResources().getDisplayMetrics().density;
        float d = density;

        pill = new GlassPanel(ctx, null);
        pill.setOrientation(GlassPanel.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setShade(0x780A1428);
        pill.setPadding(Math.round(18 * d), Math.round(9 * d), Math.round(18 * d), Math.round(9 * d));
        pill.setFocusable(true);
        pill.setClickable(true);
        pill.setAlpha(0f);
        pill.setVisibility(View.GONE);
        pill.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (activeFriend != null && clickListener != null) {
                clickListener.onAlertClicked(activeFriend);
            }
            main.removeCallbacks(hideTask);
            pill.setVisibility(View.GONE);
            activeFriend = null;
            activeIsVehicleAlert = false;
        });
        pill.setOnFocusChangeListener((v, hasFocus) -> {
            v.animate().scaleX(hasFocus ? 1.06f : 1f).scaleY(hasFocus ? 1.06f : 1f).setDuration(120).start();
        });
        LiquidGlass.register(pill);

        accentBar = new View(ctx);
        accentBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                Math.round(4 * d), Math.round(34 * d));
        abLp.setMarginEnd(Math.round(12 * d));
        pill.addView(accentBar, abLp);

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);

        titleText = new TextView(ctx);
        titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        titleText.setLetterSpacing(0.12f);
        titleText.setTypeface(UiFont.get(ctx, R.string.font_medium));
        titleText.setIncludeFontPadding(false);
        titleText.setVisibility(View.GONE);
        textCol.addView(titleText);

        text = new TextView(ctx);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        text.setTextColor(0xFFFFFFFF);
        text.setTypeface(UiFont.get(ctx, R.string.font_medium));
        text.setIncludeFontPadding(false);
        textCol.addView(text);

        pill.addView(textCol);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Math.round(24 * d);
        root.addView(pill, lp);
    }

    void setOnAlertClickListener(OnAlertClickListener listener) {
        this.clickListener = listener;
    }

    void setOnVehicleAlertListener(OnVehicleAlertListener listener) {
        this.vehicleAlertListener = listener;
    }

    void setVehicleAlertsAlwaysOn(boolean enabled) {
        this.vehicleAlertsAlwaysOn = enabled;
    }

    void setTopMode(boolean top) {
        if (this.topMode == top) return;
        this.topMode = top;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pill.getLayoutParams();
        if (lp == null) return;
        if (top) {
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.topMargin = Math.round(20 * density);
            lp.bottomMargin = 0;
        } else {
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.topMargin = 0;
            lp.bottomMargin = Math.round(24 * density);
        }
        pill.setLayoutParams(lp);
    }

    void bringToFront() {
        pill.bringToFront();
    }

    void setSuppressed(boolean suppressed) {
        this.suppressed = suppressed;
        if (suppressed && pill.getVisibility() == View.VISIBLE && !(vehicleAlertsAlwaysOn && activeIsVehicleAlert)) {
            main.removeCallbacks(hideTask);
            pill.animate().cancel();
            pill.setAlpha(0f);
            pill.setVisibility(View.GONE);
            activeFriend = null;
            activeIsVehicleAlert = false;
        }
    }

    void onFriendsUpdated(List<FriendLocation> friends) {
        if (friends == null || friends.isEmpty()) return;
        double homeLat = Salah.lat(ctx);
        double homeLng = Salah.lon(ctx);
        long now = System.currentTimeMillis();

        for (FriendLocation f : friends) {
            if (!f.sharingLocation || !f.hasValidCoordinates() || f.isStale(now)) continue;

            boolean atHome = FriendLocation.distanceKm(homeLat, homeLng, f.lat, f.lng) <= HOME_RADIUS_KM;
            Boolean prevHome = homeState.put(f.snapUserId, atHome);

            boolean isMoving = f.isMoving();
            Boolean prevMove = movingState.put(f.snapUserId, isMoving);

            String vehicleType = FriendLocation.vehicleAlertType(f.speedKmh, f.vehiclePref);
            String prevVehicle = vehicleAlertState.put(f.snapUserId, vehicleType);

            if (!seeded) continue;

            // High-priority Scooter / Car movement alert (not blocked by zoom or Map Mode when enabled).
            if (prevVehicle != null && !vehicleType.isEmpty() && !vehicleType.equals(prevVehicle)
                    && (!suppressed || vehicleAlertsAlwaysOn)) {
                boolean isDownshiftFromCar = "car".equals(prevVehicle) && "vehicle".equals(vehicleType);
                if (!isDownshiftFromCar) {
                    long last = lastVehicleAlertAt.containsKey(f.snapUserId) ? lastVehicleAlertAt.get(f.snapUserId) : 0L;
                    String lastType = lastVehicleAlertType.get(f.snapUserId);
                    long cooldown = (lastType != null && !lastType.equals(vehicleType))
                            ? VEHICLE_UPGRADE_COOLDOWN_MS
                            : VEHICLE_COOLDOWN_MS;
                    if (now - last >= cooldown) {
                        lastVehicleAlertAt.put(f.snapUserId, now);
                        lastVehicleAlertType.put(f.snapUserId, vehicleType);
                        showVehicleAlert(f, vehicleType);
                        continue;
                    }
                }
            }

            if (suppressed) continue;

            if (prevHome != null && prevHome != atHome) {
                String msg = atHome
                        ? "\uD83C\uDFE0  " + f.displayName + " arrived Home  \u00B7  OK to view"
                        : "\uD83D\uDEB6  " + f.displayName + " left Home  \u00B7  OK to view";
                show(f, msg, atHome);
                continue;
            }

            if (prevMove != null && prevMove != isMoving) {
                long last = lastMoveAlertAt.containsKey(f.snapUserId) ? lastMoveAlertAt.get(f.snapUserId) : 0L;
                if (now - last >= MOVE_COOLDOWN_MS) {
                    lastMoveAlertAt.put(f.snapUserId, now);
                    String msg = isMoving
                            ? String.format(Locale.US, "\uD83D\uDE97  %s started moving \u00B7 %.0f km/h  \u00B7  OK to follow",
                                    f.displayName, f.speedKmh)
                            : "\uD83D\uDCCD  " + f.displayName + " stopped  \u00B7  OK to view";
                    show(f, msg, isMoving);
                }
            }
        }
        seeded = true;
    }

    private void showVehicleAlert(FriendLocation f, String vehicleType) {
        if (released || (suppressed && !vehicleAlertsAlwaysOn)) return;
        activeFriend = f;
        activeIsVehicleAlert = true;
        main.removeCallbacks(hideTask);

        boolean isCar = "car".equals(vehicleType);
        boolean isScooterOnly = "scooter".equals(vehicleType);
        int accent = isCar ? 0xFF6BE3FF : 0xFFFFFC00;
        String title = isCar ? "\uD83D\uDE97  CAR ALERT"
                : (isScooterOnly ? "\uD83D\uDEF5  SCOOTER ALERT" : "\uD83D\uDEF5  SCOOTER / CAR ALERT");
        String body = String.format(Locale.US, "%s is moving \u00B7 %.0f km/h", f.displayName, f.speedKmh);

        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(accent);
        barBg.setCornerRadius(Math.round(2 * density));
        accentBar.setBackground(barBg);
        accentBar.setVisibility(View.VISIBLE);

        titleText.setText(title);
        titleText.setTextColor(accent);
        titleText.setVisibility(View.VISIBLE);

        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        text.setText(body);

        pill.setShade(0xEC0A1428);
        pill.setPadding(Math.round(16 * density), Math.round(11 * density),
                Math.round(20 * density), Math.round(11 * density));
        pill.bringToFront();
        pill.animate().cancel();
        pill.setVisibility(View.VISIBLE);
        pill.setAlpha(0f);
        pill.setTranslationY(topMode ? -20f : 20f);
        pill.animate().alpha(1f).translationY(0f).setDuration(260).start();
        main.postDelayed(hideTask, VEHICLE_SHOW_MS);
        playVehicleAlertTone(isCar);
        if (vehicleAlertListener != null) {
            vehicleAlertListener.onVehicleAlert(f, vehicleType);
        }
    }

    private void show(FriendLocation f, String message, boolean positiveTone) {
        if (suppressed || released) return;
        activeFriend = f;
        activeIsVehicleAlert = false;
        main.removeCallbacks(hideTask);

        accentBar.setVisibility(View.GONE);
        titleText.setVisibility(View.GONE);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        text.setText(message);
        pill.setShade(0x780A1428);
        pill.setPadding(Math.round(18 * density), Math.round(9 * density),
                Math.round(18 * density), Math.round(9 * density));
        pill.bringToFront();
        pill.animate().cancel();
        pill.setVisibility(View.VISIBLE);
        pill.setAlpha(0f);
        pill.setTranslationY(topMode ? -18f : 18f);
        pill.animate().alpha(1f).translationY(0f).setDuration(240).start();
        main.postDelayed(hideTask, SHOW_MS);
        playAlertChime(positiveTone);
    }

    private void playVehicleAlertTone(boolean isCar) {
        final double[] freqs = isCar
                ? new double[]{523.25, 659.25, 783.99, 1046.50} // C5 -> E5 -> G5 -> C6
                : new double[]{698.46, 880.00, 1046.50};        // F5 -> A5 -> C6
        final double stepSec = isCar ? 0.13 : 0.14;
        playPcmTone(freqs, stepSec, 0.90, true);
    }

    private void playAlertChime(boolean positiveTone) {
        // Warm two-note bell chime: ascending (arrive/start), soft descending (leave/stop).
        final double[] freqs = positiveTone
                ? new double[]{659.25, 880.00}  // E5 -> A5
                : new double[]{783.99, 659.25}; // G5 -> E5
        playPcmTone(freqs, 0.14, 0.50, false);
    }

    private void playPcmTone(double[] freqs, double stepSec, double totalSec, boolean useMediaStream) {
        long now = System.currentTimeMillis();
        if (now - lastSoundAtMs < SOUND_COOLDOWN_MS) return;
        lastSoundAtMs = now;

        Thread t = new Thread(() -> {
            AudioTrack track = null;
            AudioManager am = null;
            AudioFocusRequest focusReq = null;
            try {
                if (released) return;
                short[] pcm = buildChimePcm(freqs, stepSec, totalSec, useMediaStream ? 0.36 : 0.28);
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(useMediaStream ? AudioAttributes.USAGE_MEDIA : AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                if (useMediaStream) {
                    am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                                .setAudioAttributes(attrs)
                                .build();
                        am.requestAudioFocus(focusReq);
                    }
                }
                AudioFormat format = new AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build();
                int bytes = pcm.length * 2;
                track = new AudioTrack(attrs, format, bytes, AudioTrack.MODE_STATIC,
                        AudioManager.AUDIO_SESSION_ID_GENERATE);
                if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                    track.release();
                    return;
                }
                track.write(pcm, 0, pcm.length);
                synchronized (FriendAlertBanner.this) {
                    if (released) {
                        track.release();
                        return;
                    }
                    if (activeTrack != null) {
                        try {
                            activeTrack.release();
                        } catch (Throwable ignored) {
                        }
                    }
                    activeTrack = track;
                }
                track.play();
                Thread.sleep(Math.round(totalSec * 1000.0) + 80L);
            } catch (Throwable e) {
                Log.w(TAG, "alert chime failed: " + e.getMessage());
            } finally {
                if (track != null) {
                    synchronized (FriendAlertBanner.this) {
                        if (activeTrack == track) activeTrack = null;
                    }
                    try {
                        track.release();
                    } catch (Throwable ignored) {
                    }
                }
                if (am != null && focusReq != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    try {
                        am.abandonAudioFocusRequest(focusReq);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "alert-chime");
        t.setDaemon(true);
        t.start();
    }

    private static short[] buildChimePcm(double[] freqs, double stepSec, double totalSec, double decaySec) {
        int totalSamples = (int) (SAMPLE_RATE * totalSec);
        int stepSamples = Math.max(1, (int) (SAMPLE_RATE * stepSec));
        short[] out = new short[totalSamples];
        double twoPiOverSr = 2.0 * Math.PI / SAMPLE_RATE;
        double noteWeight = freqs.length > 2 ? 0.58 : 1.0;

        for (int i = 0; i < totalSamples; i++) {
            double s = 0.0;
            for (int n = 0; n < freqs.length; n++) {
                int start = n * stepSamples;
                if (i >= start) {
                    double noteDecay = (n == freqs.length - 1) ? decaySec + 0.06 : decaySec;
                    s += noteWeight * chimeNote(i - start, freqs[n], twoPiOverSr, noteDecay);
                }
            }
            double clamped = Math.max(-0.92, Math.min(0.92, s));
            out[i] = (short) (clamped * 32767.0);
        }
        return out;
    }

    private static double chimeNote(int sample, double freq, double twoPiOverSr, double decaySec) {
        double t = sample / (double) SAMPLE_RATE;
        double attack = Math.min(1.0, t / 0.008);
        double env = attack * Math.exp(-t / decaySec);
        double w = twoPiOverSr * freq * sample;
        return env * (0.62 * Math.sin(w) + 0.14 * Math.sin(2.0 * w));
    }

    void release() {
        released = true;
        main.removeCallbacks(hideTask);
        synchronized (this) {
            if (activeTrack != null) {
                try {
                    activeTrack.release();
                } catch (Throwable ignored) {
                }
                activeTrack = null;
            }
        }
    }
}
