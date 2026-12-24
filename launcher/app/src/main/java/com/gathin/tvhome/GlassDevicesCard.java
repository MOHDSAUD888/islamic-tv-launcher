package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.Base64;
import android.util.LruCache;
import android.view.Gravity;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Compact frosted Liquid Glass mini-list card in the bottom-left dark space above the dock.
 * Uses crisp vector symbol icons per row (Charging bolt, Bluetooth rune, Ringer bell/vibrate/silent)
 * so every device fits on one tidy line with minimal footprint beside the 3D Earth.
 */
final class GlassDevicesCard {

    private static final int MAX_VISIBLE_DEVICES = 5;

    private static final int COLOR_GREEN = 0xFF4CE0B3;
    private static final int COLOR_RED = 0xFFFF5252;
    private static final int COLOR_CORAL = 0xFFFF8A80;
    private static final int COLOR_AMBER = 0xFFFFD54F;
    private static final int COLOR_MUTED = 0xB8FFFFFF;
    private static final int COLOR_DIM = 0x4DFFFFFF;

    private final Context ctx;
    private final float d;
    interface OnDeviceClickListener {
        void onDeviceClicked(FriendLocation friend);
    }

    interface OnPingClickListener {
        void onPingClicked(FriendLocation friend);
    }

    interface OnTrackClickListener {
        void onTrackClicked(FriendLocation friend);
    }

    interface OnMarkClickListener {
        void onMarkClicked(FriendLocation friend);
    }

    interface OnExitRightListener {
        void onExitRight();
    }

    private final LinearLayout card;
    private final TextView countView;
    private final LinearLayout rowsBox;
    private final LruCache<String, Bitmap> photoCache = new LruCache<>(16);
    private final List<View> rowViews = new ArrayList<>();
    private final List<View> markViews = new ArrayList<>();
    private final List<View> trackViews = new ArrayList<>();
    private final List<View> pingViews = new ArrayList<>();
    private OnDeviceClickListener clickListener;
    private OnMarkClickListener markListener;
    private OnTrackClickListener trackListener;
    private OnPingClickListener pingListener;
    private OnExitRightListener exitRightListener;
    private String trackedUserId;
    private Set<String> markedUserIds = Collections.emptySet();

    private List<FriendLocation> lastFriends = Collections.emptyList();
    private boolean shown = true;

    void setOnDeviceClickListener(OnDeviceClickListener listener) {
        this.clickListener = listener;
    }

    void setOnMarkClickListener(OnMarkClickListener listener) {
        this.markListener = listener;
    }

    void setOnTrackClickListener(OnTrackClickListener listener) {
        this.trackListener = listener;
    }

    void setOnPingClickListener(OnPingClickListener listener) {
        this.pingListener = listener;
    }

    void setTrackedUserId(String userId) {
        if (TextUtils.equals(this.trackedUserId, userId)) return;
        this.trackedUserId = userId;
        render(lastFriends);
    }

    void setMarkedUserIds(Set<String> userIds) {
        Set<String> next = userIds != null ? new HashSet<>(userIds) : Collections.emptySet();
        if (this.markedUserIds.equals(next)) return;
        this.markedUserIds = next;
        render(lastFriends);
    }

    void setOnExitRightListener(OnExitRightListener listener) {
        this.exitRightListener = listener;
    }

    boolean focusFirstDevice() {
        if (rowViews.isEmpty()) return false;
        return rowViews.get(0).requestFocus();
    }

    boolean hasDevices() {
        return !rowViews.isEmpty();
    }

    GlassDevicesCard(Context ctx, FrameLayout root) {
        this.ctx = ctx;
        this.d = ctx.getResources().getDisplayMetrics().density;

        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(new LiquidGlassCardDrawable(d));
        card.setPadding(dp(11), dp(9), dp(11), dp(9));
        card.setFocusable(false);
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = label(9.5f, 0xE8EAF2FF, R.string.font_medium);
        title.setText("DEVICES");
        title.setLetterSpacing(0.16f);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        countView = label(9.5f, COLOR_GREEN, R.string.font_medium);
        countView.setText("0");
        header.addView(countView);
        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View topSep = new View(ctx);
        topSep.setBackgroundColor(0x36FFFFFF);
        LinearLayout.LayoutParams tsp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.8f)));
        tsp.topMargin = dp(6);
        tsp.bottomMargin = dp(6);
        card.addView(topSep, tsp);

        rowsBox = new LinearLayout(ctx);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        card.addView(rowsBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                dp(306), ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        lp.setMarginStart(dp(34));
        lp.topMargin = dp(104);

        View anchor = root.findViewById(R.id.hero);
        int idx = anchor != null ? root.indexOfChild(anchor) : -1;
        if (idx >= 0) {
            root.addView(card, idx, lp);
        } else {
            root.addView(card, lp);
        }

        render(Collections.emptyList());
    }

    void setFriends(List<FriendLocation> friends) {
        lastFriends = friends != null ? new ArrayList<>(friends) : Collections.emptyList();
        render(lastFriends);
    }

    void refresh() {
        render(lastFriends);
    }

    void setVisible(boolean visible) {
        if (shown == visible) return;
        shown = visible;
        card.animate().cancel();
        if (visible) {
            card.setVisibility(View.VISIBLE);
            card.animate().alpha(1f).setDuration(200).start();
        } else {
            card.animate().alpha(0f).setDuration(160)
                    .withEndAction(() -> {
                        if (!shown) card.setVisibility(View.GONE);
                    }).start();
        }
    }

    View getRootView() {
        return card;
    }

    void setInteractive(boolean interactive) {
        this.interactive = interactive;
        render(lastFriends);
    }

    private boolean interactive = true;

    private void render(List<FriendLocation> friends) {
        int prevRowIdx = -1;
        int prevCol = 0; // 0 = row, 1 = mark, 2 = track, 3 = ping
        for (int i = 0; i < rowViews.size(); i++) {
            if (rowViews.get(i).hasFocus()) { prevRowIdx = i; prevCol = 0; break; }
            if (markViews.get(i).hasFocus()) { prevRowIdx = i; prevCol = 1; break; }
            if (trackViews.get(i).hasFocus()) { prevRowIdx = i; prevCol = 2; break; }
            if (pingViews.get(i).hasFocus()) { prevRowIdx = i; prevCol = 3; break; }
        }
        rowsBox.removeAllViews();
        rowViews.clear();
        markViews.clear();
        trackViews.clear();
        pingViews.clear();
        int total = friends.size();
        countView.setText(total + " live");
        countView.setTextColor(total > 0 ? COLOR_GREEN : COLOR_MUTED);

        if (total == 0) {
            TextView empty = label(9.5f, COLOR_MUTED, R.string.font_regular);
            empty.setText("No active devices");
            empty.setPadding(0, dp(2), 0, dp(2));
            rowsBox.addView(empty);
            return;
        }

        long now = System.currentTimeMillis();
        int showCount = Math.min(total, MAX_VISIBLE_DEVICES);
        for (int i = 0; i < showCount; i++) {
            if (i > 0) {
                View sep = new View(ctx);
                sep.setBackgroundColor(0x1CFFFFFF);
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f)));
                sp.topMargin = dp(8);
                sp.bottomMargin = dp(8);
                rowsBox.addView(sep, sp);
            }
            rowsBox.addView(buildRow(friends.get(i), i, now));
        }
        wireRowKeyNavigation();
        if (prevRowIdx >= 0 && !rowViews.isEmpty()) {
            int idx = Math.min(prevRowIdx, rowViews.size() - 1);
            View target = prevCol == 1 ? markViews.get(idx)
                    : (prevCol == 2 ? trackViews.get(idx)
                    : (prevCol == 3 ? pingViews.get(idx) : rowViews.get(idx)));
            target.post(target::requestFocus);
        }

        if (total > MAX_VISIBLE_DEVICES) {
            TextView more = label(8f, COLOR_MUTED, R.string.font_regular);
            more.setText("+" + (total - MAX_VISIBLE_DEVICES) + " more");
            more.setPadding(0, dp(3), 0, 0);
            rowsBox.addView(more);
        }
    }

    private void wireRowKeyNavigation() {
        int n = rowViews.size();
        for (int i = 0; i < n; i++) {
            final int idx = i;
            final View row = rowViews.get(i);
            final View mark = markViews.get(i);
            final View track = trackViews.get(i);
            final View ping = pingViews.get(i);
            row.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return mark.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_DOWN && idx + 1 < n) {
                    return rowViews.get(idx + 1).requestFocus();
                }
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_UP && idx > 0) {
                    return rowViews.get(idx - 1).requestFocus();
                }
                return false;
            });
            mark.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return row.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return track.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_DOWN && idx + 1 < n) {
                    return markViews.get(idx + 1).requestFocus();
                }
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_UP && idx > 0) {
                    return markViews.get(idx - 1).requestFocus();
                }
                return false;
            });
            track.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return mark.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return ping.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_DOWN && idx + 1 < n) {
                    return trackViews.get(idx + 1).requestFocus();
                }
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_UP && idx > 0) {
                    return trackViews.get(idx - 1).requestFocus();
                }
                return false;
            });
            ping.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return track.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (exitRightListener != null) {
                        exitRightListener.onExitRight();
                        return true;
                    }
                    return false;
                }
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_DOWN && idx + 1 < n) {
                    return pingViews.get(idx + 1).requestFocus();
                }
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_UP && idx > 0) {
                    return pingViews.get(idx - 1).requestFocus();
                }
                return false;
            });
        }
    }

    private View buildRow(FriendLocation f, int index, long now) {
        boolean stale = f.isStale(now);
        boolean fresh = f.lastUpdated > 0 && (now - f.lastUpdated) < 2 * 60_000L;
        int onlineColor = fresh ? COLOR_GREEN : (stale ? COLOR_RED : COLOR_AMBER);

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);

        // Top line: Online dot + Avatar + Name + Speed/Battery + Age
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setMinimumHeight(dp(24));
        top.setPadding(dp(4), dp(2), dp(4), dp(2));
        top.setFocusable(interactive);
        top.setClickable(interactive);
        GradientDrawable focusBg = new GradientDrawable();
        focusBg.setColor(0x38FFFC00);
        focusBg.setCornerRadius(dp(8));
        focusBg.setStroke(Math.max(1, dp(1)), 0xCCFFFC00);
        top.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(hasFocus ? focusBg : null);
            v.animate().scaleX(hasFocus ? 1.03f : 1f).scaleY(hasFocus ? 1.03f : 1f).setDuration(120).start();
        });
        top.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (clickListener != null) clickListener.onDeviceClicked(f);
        });

        // 0. Online status dot (Green = online, Amber = idle, Red = offline >30m)
        View dot = new View(ctx);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(onlineColor);
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dotLp.setMarginEnd(dp(6));
        top.addView(dot, dotLp);

        // 1. Face photo (if set) or Emoji + Name
        Bitmap face = decodeFace(f.bitmojiAvatarUrl);
        if (face != null) {
            ImageView av = new ImageView(ctx);
            av.setImageDrawable(new CircleBitmapDrawable(face));
            LinearLayout.LayoutParams avp = new LinearLayout.LayoutParams(dp(22), dp(22));
            avp.setMarginEnd(dp(7));
            top.addView(av, avp);
        }
        String glyph = (face == null && !f.emoji.isEmpty()) ? f.emoji + " " : "";
        TextView name = label(12.2f, 0xF5FFFFFF, R.string.font_medium);
        name.setTypeface(UiFont.get(ctx, R.string.font_medium), Typeface.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        if (!f.platform.isEmpty()) {
            PlatformBadgeDrawable badge = new PlatformBadgeDrawable(
                    f.platform, PlatformBadgeDrawable.defaultColor(f.platform, false), dp(12));
            name.setCompoundDrawablesRelative(badge, null, null, null);
            name.setCompoundDrawablePadding(dp(4));
        }
        name.setText(glyph + f.displayName);
        top.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 2. Live speed when moving, otherwise battery %
        boolean moving = f.isMoving() && !stale;
        String battText = moving
                ? String.format(java.util.Locale.US, "\u25CF %.0f km/h", f.speedKmh)
                : (f.batteryPct >= 0 ? f.batteryPct + "%" : "--");
        int battColor = moving ? 0xFFFFFC00
                : (f.charging == 1 ? COLOR_GREEN
                : (f.batteryPct >= 0 && f.batteryPct <= 20 ? COLOR_RED : 0xD8FFFFFF));
        TextView battView = label(10.0f, battColor, R.string.font_medium);
        battView.setText(battText);
        battView.setSingleLine(true);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.setMarginStart(dp(6));
        top.addView(battView, bp);

        // 3. Compact age (red when offline)
        TextView age = label(9.0f, stale ? COLOR_RED : 0xB8FFFFFF, R.string.font_regular);
        age.setText(compactAge(f.lastUpdated, now));
        age.setSingleLine(true);
        age.setGravity(Gravity.END);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.setMarginStart(dp(6));
        top.addView(age, ap);

        container.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Second line: Status icons + MARK/TRACK/PING buttons.
        // For iOS users, show ONLY active/ON (green) icons and hide offline/unsupported ones for a compact row.
        LinearLayout statusRow = new LinearLayout(ctx);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(dp(16), dp(3), dp(4), dp(1));

        boolean showWifi = shouldShowStatusIcon(f.platform, f.wifiOn);
        boolean showCell = shouldShowStatusIcon(f.platform, f.cellOn);
        boolean showGps = shouldShowStatusIcon(f.platform, f.gpsOn);
        boolean showChg = shouldShowStatusIcon(f.platform, f.charging);
        boolean showBt = shouldShowStatusIcon(f.platform, f.btConnected);
        int ringerState = "normal".equals(f.ringerMode) ? 1
                : ("silent".equals(f.ringerMode) || "vibrate".equals(f.ringerMode) ? 0 : -1);
        boolean showRinger = shouldShowStatusIcon(f.platform, ringerState);
        boolean hasLeftGroup = showWifi || showCell || showGps;
        boolean hasRightGroup = showChg || showBt || showRinger;

        if (showWifi) {
            int wifiColor = f.wifiOn == 1 ? COLOR_GREEN : (f.wifiOn == 0 ? COLOR_RED : COLOR_DIM);
            addIcon(statusRow, new StatusIcon(StatusIcon.WIFI, wifiColor, f.wifiOn == 0), dp(13));
        }
        if (showCell) {
            int cellColor = f.cellOn == 1 ? COLOR_GREEN : (f.cellOn == 0 ? COLOR_RED : COLOR_DIM);
            addIcon(statusRow, new StatusIcon(StatusIcon.CELL, cellColor, f.cellOn == 0), dp(13));
        }
        if (showGps) {
            int gpsColor = f.gpsOn == 1 ? COLOR_GREEN : (f.gpsOn == 0 ? COLOR_RED : COLOR_DIM);
            addIcon(statusRow, new StatusIcon(StatusIcon.GPS, gpsColor, f.gpsOn == 0), dp(13));
        }

        if (hasLeftGroup && hasRightGroup) {
            TextView sepDot = label(9f, 0x55FFFFFF, R.string.font_regular);
            sepDot.setText("\u00B7");
            LinearLayout.LayoutParams sdp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sdp.setMarginStart(dp(6));
            statusRow.addView(sepDot, sdp);
        }

        if (showChg) {
            int chgColor = f.charging == 1 ? COLOR_GREEN : (f.charging == 0 ? 0x66FFFFFF : COLOR_DIM);
            addIcon(statusRow, new StatusIcon(StatusIcon.BOLT, chgColor, f.charging == 0), dp(12));
        }
        if (showBt) {
            int btColor = f.btConnected == 1 ? COLOR_GREEN : (f.btConnected == 0 ? COLOR_RED : COLOR_DIM);
            boolean btSlash = f.btConnected == 0 && "Off".equalsIgnoreCase(f.btName);
            addIcon(statusRow, new StatusIcon(StatusIcon.BT, btColor, btSlash), dp(12));
        }
        if (showRinger) {
            int ringerType = "silent".equals(f.ringerMode) ? StatusIcon.BELL_OFF
                    : ("vibrate".equals(f.ringerMode) ? StatusIcon.VIBRATE : StatusIcon.BELL);
            int ringerColor = "silent".equals(f.ringerMode) ? COLOR_RED
                    : ("vibrate".equals(f.ringerMode) ? COLOR_AMBER
                    : ("normal".equals(f.ringerMode) ? COLOR_GREEN : COLOR_DIM));
            addIcon(statusRow, new StatusIcon(ringerType, ringerColor, false), dp(12));
        }

        // Spacer
        statusRow.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1f));

        // Focusable MARK star button (auto-zoom & follow when this user triggers an alert)
        boolean isMarked = markedUserIds.contains(f.snapUserId);
        ImageView markBtn = new ImageView(ctx);
        markBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        markBtn.setPadding(dp(5), dp(3), dp(5), dp(3));
        markBtn.setContentDescription(isMarked ? "Unmark auto-track" : "Mark for auto-track");
        markBtn.setFocusable(interactive);
        markBtn.setClickable(interactive);
        StatusIcon starIdle = new StatusIcon(
                isMarked ? StatusIcon.STAR_FILLED : StatusIcon.STAR_OUTLINE,
                isMarked ? 0xFF0A1020 : 0xCCFFFFFF, false);
        StatusIcon starFocus = new StatusIcon(
                isMarked ? StatusIcon.STAR_FILLED : StatusIcon.STAR_OUTLINE,
                0xFF0A1020, false);
        GradientDrawable markNormal = new GradientDrawable();
        markNormal.setColor(isMarked ? COLOR_AMBER : 0x28FFFFFF);
        markNormal.setCornerRadius(dp(999));
        markNormal.setStroke(Math.max(1, dp(0.8f)), isMarked ? 0xFFFFFC00 : 0x66FFFFFF);
        GradientDrawable markFocus = new GradientDrawable();
        markFocus.setColor(0xEEFFFC00);
        markFocus.setCornerRadius(dp(999));
        markBtn.setImageDrawable(starIdle);
        markBtn.setBackground(markNormal);
        markBtn.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(hasFocus ? markFocus : markNormal);
            markBtn.setImageDrawable(hasFocus ? starFocus : starIdle);
            v.animate().scaleX(hasFocus ? 1.12f : 1f).scaleY(hasFocus ? 1.12f : 1f).setDuration(110).start();
        });
        markBtn.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (markListener != null) markListener.onMarkClicked(f);
        });
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(dp(22), dp(17));
        markLp.setMarginEnd(dp(5));
        statusRow.addView(markBtn, markLp);

        // Focusable TRACK (auto-follow on TV Map) pill button
        boolean isTracked = trackedUserId != null && trackedUserId.equals(f.snapUserId);
        TextView trackBtn = label(8.0f, isTracked ? 0xFF0A1020 : 0xFFE8F5FF, R.string.font_medium);
        trackBtn.setText(isTracked ? "TRACKING" : "TRACK");
        trackBtn.setLetterSpacing(0.06f);
        trackBtn.setPadding(dp(7), dp(2), dp(7), dp(2));
        trackBtn.setFocusable(interactive);
        trackBtn.setClickable(interactive);
        GradientDrawable trackNormal = new GradientDrawable();
        trackNormal.setColor(isTracked ? COLOR_GREEN : 0x28FFFFFF);
        trackNormal.setCornerRadius(dp(999));
        trackNormal.setStroke(Math.max(1, dp(0.8f)), isTracked ? 0xFF6BE3FF : 0x66FFFFFF);
        GradientDrawable trackFocus = new GradientDrawable();
        trackFocus.setColor(0xEEFFFC00);
        trackFocus.setCornerRadius(dp(999));
        trackBtn.setBackground(trackNormal);
        trackBtn.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(hasFocus ? trackFocus : trackNormal);
            trackBtn.setTextColor((hasFocus || isTracked) ? 0xFF0A1020 : 0xFFE8F5FF);
            v.animate().scaleX(hasFocus ? 1.1f : 1f).scaleY(hasFocus ? 1.1f : 1f).setDuration(110).start();
        });
        trackBtn.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (trackListener != null) trackListener.onTrackClicked(f);
        });
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trackLp.setMarginEnd(dp(5));
        statusRow.addView(trackBtn, trackLp);

        // Focusable PING pill button
        TextView pingBtn = label(8.2f, 0xFFE8F5FF, R.string.font_medium);
        pingBtn.setText("PING");
        pingBtn.setLetterSpacing(0.08f);
        pingBtn.setPadding(dp(7), dp(2), dp(7), dp(2));
        pingBtn.setFocusable(interactive);
        pingBtn.setClickable(interactive);
        GradientDrawable pingNormal = new GradientDrawable();
        pingNormal.setColor(0x28FFFFFF);
        pingNormal.setCornerRadius(dp(999));
        pingNormal.setStroke(Math.max(1, dp(0.8f)), 0x66FFFFFF);
        GradientDrawable pingFocus = new GradientDrawable();
        pingFocus.setColor(0xEEFFFC00);
        pingFocus.setCornerRadius(dp(999));
        pingBtn.setBackground(pingNormal);
        pingBtn.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(hasFocus ? pingFocus : pingNormal);
            pingBtn.setTextColor(hasFocus ? 0xFF0A1020 : 0xFFE8F5FF);
            v.animate().scaleX(hasFocus ? 1.1f : 1f).scaleY(hasFocus ? 1.1f : 1f).setDuration(110).start();
        });
        pingBtn.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (pingListener != null) pingListener.onPingClicked(f);
        });
        statusRow.addView(pingBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rowViews.add(top);
        markViews.add(markBtn);
        trackViews.add(trackBtn);
        pingViews.add(pingBtn);
        container.addView(statusRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return container;
    }

    private void addIcon(LinearLayout parent, Drawable icon, int sizePx) {
        ImageView iv = new ImageView(ctx);
        iv.setImageDrawable(icon);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sizePx, sizePx);
        lp.setMarginStart(dp(6));
        parent.addView(iv, lp);
    }

    private static String compactAge(long lastUpdatedMs, long nowMs) {
        if (lastUpdatedMs <= 0) return "--";
        long diffSec = Math.max(0L, (nowMs - lastUpdatedMs) / 1000L);
        if (diffSec < 90L) return "now";
        long mins = diffSec / 60L;
        if (mins < 60L) return mins + "m";
        long hours = mins / 60L;
        if (hours < 24L) return hours + "h";
        return (hours / 24L) + "d";
    }

    private Bitmap decodeFace(String dataUrl) {
        if (dataUrl == null || !dataUrl.startsWith("data:image/")) return null;
        Bitmap cached = photoCache.get(dataUrl);
        if (cached != null && !cached.isRecycled()) return cached;
        int comma = dataUrl.indexOf(',');
        if (comma < 0 || comma + 1 >= dataUrl.length()) return null;
        try {
            byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bmp != null) {
                photoCache.put(dataUrl, bmp);
                return bmp;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static final class CircleBitmapDrawable extends Drawable {
        private final Bitmap bmp;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix matrix = new Matrix();

        CircleBitmapDrawable(Bitmap bmp) {
            this.bmp = bmp;
            paint.setShader(new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(@NonNull Canvas c) {
            float w = getBounds().width();
            float h = getBounds().height();
            float r = Math.min(w, h) * 0.5f;
            float cx = getBounds().left + w * 0.5f;
            float cy = getBounds().top + h * 0.5f;
            float s = Math.max(w / bmp.getWidth(), h / bmp.getHeight());
            matrix.reset();
            matrix.setScale(s, s);
            matrix.postTranslate(cx - bmp.getWidth() * s * 0.5f, cy - bmp.getHeight() * s * 0.5f);
            paint.getShader().setLocalMatrix(matrix);
            c.drawCircle(cx, cy, r, paint);
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private TextView label(float sp, int color, int fontRes) {
        TextView tv = new TextView(ctx);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setTypeface(UiFont.get(ctx, fontRes));
        tv.setIncludeFontPadding(false);
        return tv;
    }

    static boolean shouldShowStatusIcon(String platform, int state) {
        return !"ios".equals(platform) || state == 1;
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    /**
     * Smoked dark Liquid Glass surface matching {@link LiquidGlass}'s lens-rim look without
     * coupling to Home's static wallpaper backdrop: high-contrast translucent body, top specular
     * sheen, upper-left/lower-right lens rim, and dark outer hairline for crisp TV readability.
     */
    private static final class LiquidGlassCardDrawable extends Drawable {
        private final float density;
        private final float radius;
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tintGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hairline = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final RectF inner = new RectF();
        private int lastW = -1, lastH = -1;

        LiquidGlassCardDrawable(float density) {
            this.density = density;
            this.radius = 16f * density;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1.2f, 1.3f * density));
            hairline.setStyle(Paint.Style.STROKE);
            hairline.setStrokeWidth(Math.max(1f, 0.9f * density));
            hairline.setColor(0x66000000);
        }

        @Override
        public void draw(@NonNull Canvas c) {
            android.graphics.Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;

            rf.set(b.left, b.top, b.right, b.bottom);
            if (w != lastW || h != lastH) {
                lastW = w;
                lastH = h;
                body.setShader(new LinearGradient(0f, rf.top, 0f, rf.bottom,
                        new int[]{0xD8142038, 0xCF0D172B, 0xDC080F1E},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                tintGlow.setShader(new LinearGradient(rf.left, rf.top, rf.right, rf.bottom,
                        new int[]{0x1E6BE3FF, 0x066BE3FF, 0x104CE0B3},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                sheen.setShader(new LinearGradient(0f, rf.top, 0f, rf.top + h * 0.42f,
                        new int[]{0x28FFFFFF, 0x0BFFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                rim.setShader(new LinearGradient(rf.left, rf.top, rf.right, rf.bottom,
                        new int[]{0xBDFFFFFF, 0x2EFFFFFF, 0x1AFFFFFF, 0x7A8FE8FF},
                        new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            }

            c.drawRoundRect(rf, radius, radius, body);
            c.drawRoundRect(rf, radius, radius, tintGlow);

            c.save();
            c.clipRect(rf.left, rf.top, rf.right, rf.top + h * 0.42f);
            c.drawRoundRect(rf, radius, radius, sheen);
            c.restore();

            float inset = rim.getStrokeWidth() * 0.5f + 0.5f * density;
            inner.set(rf.left + inset, rf.top + inset, rf.right - inset, rf.bottom - inset);
            c.drawRoundRect(inner, Math.max(0f, radius - inset), Math.max(0f, radius - inset), rim);
            c.drawRoundRect(rf, radius, radius, hairline);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Crisp tiny vector status glyphs so TV fonts never show missing-glyph boxes. */
    private static final class StatusIcon extends Drawable {
        static final int BOLT = 0;
        static final int BT = 1;
        static final int BELL = 2;
        static final int BELL_OFF = 3;
        static final int VIBRATE = 4;
        static final int WIFI = 5;
        static final int CELL = 6;
        static final int GPS = 7;
        static final int STAR_OUTLINE = 8;
        static final int STAR_FILLED = 9;

        private final int type;
        private final boolean slash;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rf = new RectF();

        StatusIcon(int type, int color, boolean slash) {
            this.type = type;
            this.slash = slash;
            fill.setColor(color);
            fill.setStyle(Paint.Style.FILL);
            stroke.setColor(color);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas c) {
            float w = getBounds().width();
            float h = getBounds().height();
            float sw = Math.max(1.2f, Math.min(w, h) * 0.11f);
            stroke.setStrokeWidth(sw);

            c.save();
            c.translate(getBounds().left, getBounds().top);

            switch (type) {
                case BOLT:
                    path.reset();
                    path.moveTo(w * 0.58f, h * 0.08f);
                    path.lineTo(w * 0.24f, h * 0.54f);
                    path.lineTo(w * 0.50f, h * 0.54f);
                    path.lineTo(w * 0.42f, h * 0.92f);
                    path.lineTo(w * 0.76f, h * 0.46f);
                    path.lineTo(w * 0.50f, h * 0.46f);
                    path.close();
                    c.drawPath(path, fill);
                    break;

                case BT:
                    path.reset();
                    path.moveTo(w * 0.30f, h * 0.28f);
                    path.lineTo(w * 0.72f, h * 0.68f);
                    path.lineTo(w * 0.50f, h * 0.90f);
                    path.lineTo(w * 0.50f, h * 0.10f);
                    path.lineTo(w * 0.72f, h * 0.32f);
                    path.lineTo(w * 0.30f, h * 0.72f);
                    c.drawPath(path, stroke);
                    if (slash) c.drawLine(w * 0.16f, h * 0.16f, w * 0.84f, h * 0.84f, stroke);
                    break;

                case BELL:
                case BELL_OFF:
                    path.reset();
                    path.moveTo(w * 0.24f, h * 0.70f);
                    path.lineTo(w * 0.28f, h * 0.44f);
                    rf.set(w * 0.28f, h * 0.18f, w * 0.72f, h * 0.60f);
                    path.arcTo(rf, 180f, 180f, false);
                    path.lineTo(w * 0.76f, h * 0.70f);
                    path.close();
                    c.drawPath(path, stroke);
                    c.drawLine(w * 0.18f, h * 0.72f, w * 0.82f, h * 0.72f, stroke);
                    c.drawCircle(w * 0.50f, h * 0.83f, sw * 0.58f, fill);
                    if (type == BELL_OFF) {
                        c.drawLine(w * 0.16f, h * 0.16f, w * 0.84f, h * 0.84f, stroke);
                    }
                    break;

                case VIBRATE:
                    rf.set(w * 0.36f, h * 0.22f, w * 0.64f, h * 0.78f);
                    c.drawRoundRect(rf, sw, sw, stroke);
                    c.drawLine(w * 0.19f, h * 0.33f, w * 0.19f, h * 0.67f, stroke);
                    c.drawLine(w * 0.81f, h * 0.33f, w * 0.81f, h * 0.67f, stroke);
                    break;

                case WIFI:
                    rf.set(w * 0.08f, h * 0.22f, w * 0.92f, h * 1.06f);
                    c.drawArc(rf, 225f, 90f, false, stroke);
                    rf.set(w * 0.26f, h * 0.42f, w * 0.74f, h * 0.90f);
                    c.drawArc(rf, 225f, 90f, false, stroke);
                    c.drawCircle(w * 0.50f, h * 0.76f, sw * 0.78f, fill);
                    if (slash) c.drawLine(w * 0.16f, h * 0.16f, w * 0.84f, h * 0.84f, stroke);
                    break;

                case CELL:
                    float bw = w * 0.15f;
                    c.drawRoundRect(new RectF(w * 0.12f, h * 0.62f, w * 0.12f + bw, h * 0.86f), sw * 0.4f, sw * 0.4f, fill);
                    c.drawRoundRect(new RectF(w * 0.34f, h * 0.44f, w * 0.34f + bw, h * 0.86f), sw * 0.4f, sw * 0.4f, fill);
                    c.drawRoundRect(new RectF(w * 0.56f, h * 0.28f, w * 0.56f + bw, h * 0.86f), sw * 0.4f, sw * 0.4f, fill);
                    c.drawRoundRect(new RectF(w * 0.78f, h * 0.14f, w * 0.78f + bw, h * 0.86f), sw * 0.4f, sw * 0.4f, fill);
                    if (slash) c.drawLine(w * 0.12f, h * 0.14f, w * 0.88f, h * 0.86f, stroke);
                    break;

                case GPS:
                    c.drawCircle(w * 0.50f, h * 0.50f, w * 0.28f, stroke);
                    c.drawCircle(w * 0.50f, h * 0.50f, w * 0.10f, fill);
                    c.drawLine(w * 0.50f, h * 0.06f, w * 0.50f, h * 0.22f, stroke);
                    c.drawLine(w * 0.50f, h * 0.78f, w * 0.50f, h * 0.94f, stroke);
                    c.drawLine(w * 0.06f, h * 0.50f, w * 0.22f, h * 0.50f, stroke);
                    c.drawLine(w * 0.78f, h * 0.50f, w * 0.94f, h * 0.50f, stroke);
                    if (slash) c.drawLine(w * 0.14f, h * 0.14f, w * 0.86f, h * 0.86f, stroke);
                    break;

                case STAR_OUTLINE:
                case STAR_FILLED:
                    path.reset();
                    float cx = w * 0.50f;
                    float cy = h * 0.52f;
                    float outerR = Math.min(w, h) * 0.44f;
                    float innerR = outerR * 0.44f;
                    for (int i = 0; i < 10; i++) {
                        double ang = Math.toRadians(-90.0 + i * 36.0);
                        float rad = (i % 2 == 0) ? outerR : innerR;
                        float px = cx + (float) (Math.cos(ang) * rad);
                        float py = cy + (float) (Math.sin(ang) * rad);
                        if (i == 0) path.moveTo(px, py);
                        else path.lineTo(px, py);
                    }
                    path.close();
                    c.drawPath(path, type == STAR_FILLED ? fill : stroke);
                    break;
            }
            c.restore();
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); stroke.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { fill.setColorFilter(cf); stroke.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
