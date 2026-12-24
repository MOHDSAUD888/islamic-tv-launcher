package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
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
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Dark frosted Liquid Glass device telemetry card on the left side of the Earth scene.
 * Uses crisp vector symbol icons per row (Charging bolt, Bluetooth rune, Ringer bell/vibrate/silent)
 * and {@link DeviceGlassDrawables} glass surfaces harmonized with {@link GlobeTextureView}.
 */
final class GlassDevicesCard {

    private static final int MAX_VISIBLE_DEVICES = 5;

    private static final int COLOR_GREEN = 0xFF4CE0B3;
    private static final int COLOR_RED = 0xFFFF6B6B;
    private static final int COLOR_AMBER = 0xFFFFD54F;
    private static final int COLOR_MUTED = 0x9EB4C8E0;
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
    private final View headerDot;
    private final TextView countView;
    private final MaxHeightScrollView rowsScroll;
    private final LinearLayout rowsBox;
    private final TextView scrollHintView;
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
    private boolean interactive = true;
    private Runnable pendingFocusRestore;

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
        if (!shown || !interactive || rowViews.isEmpty()) return false;
        scrollRowIntoView(0, false);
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
        card.setBackground(DeviceGlassDrawables.createCardSurface(d));
        // Keep 8dp card + 4dp rowsBox horizontal padding (= 12dp total) so 1.018x row focus scale never clips.
        card.setPadding(dp(8), dp(8), dp(8), dp(4));
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setFocusable(false);
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), 0, dp(4), 0);
        header.setClipChildren(false);
        header.setClipToPadding(false);

        headerDot = new View(ctx);
        headerDot.setBackground(new StatusDotDrawable(0x55FFFFFF, false));
        LinearLayout.LayoutParams hdp = new LinearLayout.LayoutParams(dp(5), dp(5));
        hdp.setMarginEnd(dp(6));
        header.addView(headerDot, hdp);

        TextView title = label(10.0f, 0xDEE8F5FF, R.string.font_medium);
        title.setText("DEVICES");
        title.setLetterSpacing(0.18f);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        countView = label(9.5f, 0x99FFFFFF, R.string.font_medium);
        countView.setText("0 live");
        countView.setGravity(Gravity.CENTER);
        countView.setPadding(dp(7), dp(1), dp(7), dp(1));
        countView.setBackground(DeviceGlassDrawables.createHeaderLivePillSurface(d, false));
        header.addView(countView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(18)));

        View topSep = new View(ctx);
        topSep.setBackgroundColor(0x24FFFFFF);
        LinearLayout.LayoutParams tsp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        tsp.setMarginStart(dp(4));
        tsp.setMarginEnd(dp(4));
        tsp.topMargin = dp(4);
        // Combined with rowsBox top padding (4dp), keeps the visual 5dp gap unchanged.
        tsp.bottomMargin = dp(1);
        card.addView(topSep, tsp);

        int maxViewportPx = MAX_VISIBLE_DEVICES * dp(56)
                + (MAX_VISIBLE_DEVICES - 1) * dp(4)
                + dp(4) * 2;
        rowsScroll = new MaxHeightScrollView(ctx, maxViewportPx);
        rowsScroll.setFocusable(false);
        rowsScroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        rowsScroll.setVerticalScrollBarEnabled(false);
        rowsScroll.setHorizontalScrollBarEnabled(false);
        rowsScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        rowsScroll.setVerticalFadingEdgeEnabled(true);
        rowsScroll.setFadingEdgeLength(dp(12));
        // Must clip at ScrollView bounds so off-screen rows never bleed over the card bottom/footer.
        // rowsBox keeps 4dp internal padding + clipChildren=false so 1.018x row scale fits without clipping.
        rowsScroll.setClipChildren(true);
        rowsScroll.setClipToPadding(true);
        rowsScroll.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRect(0, 0, view.getWidth(), view.getHeight());
            }
        });
        rowsScroll.setClipToOutline(true);
        rowsScroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> updateScrollHint());

        rowsBox = new LinearLayout(ctx);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        rowsBox.setPadding(dp(4), dp(4), dp(4), dp(4));
        rowsBox.setClipChildren(true);
        rowsBox.setClipToPadding(false);
        rowsScroll.addView(rowsBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(rowsScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scrollHintView = label(8.6f, COLOR_MUTED, R.string.font_regular);
        scrollHintView.setSingleLine(true);
        scrollHintView.setGravity(Gravity.END);
        scrollHintView.setPadding(dp(4), dp(2), dp(4), dp(4));
        scrollHintView.setVisibility(View.GONE);
        card.addView(scrollHintView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                dp(344), ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        lp.setMarginStart(dp(28));
        lp.topMargin = dp(148);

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
        if (friends == null || friends.isEmpty()) {
            lastFriends = Collections.emptyList();
        } else {
            List<FriendLocation> copy = new ArrayList<>(friends.size());
            for (FriendLocation f : friends) {
                if (f != null) copy.add(f);
            }
            lastFriends = copy;
        }
        render(lastFriends);
    }

    void refresh() {
        render(lastFriends);
    }

    void setVisible(boolean visible) {
        if (!visible) {
            cancelPendingFocusRestore();
        }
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
        if (!interactive) {
            cancelPendingFocusRestore();
        }
        this.interactive = interactive;
        render(lastFriends);
    }

    private void cancelPendingFocusRestore() {
        if (pendingFocusRestore != null) {
            rowsBox.removeCallbacks(pendingFocusRestore);
            pendingFocusRestore = null;
        }
    }

    private void render(List<FriendLocation> friends) {
        cancelPendingFocusRestore();
        int prevRowIdx = -1;
        int prevCol = 0; // 0 = row, 1 = mark, 2 = track, 3 = ping
        int prevScrollY = rowsScroll.getScrollY();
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
        boolean hasLive = total > 0;
        headerDot.setBackground(new StatusDotDrawable(hasLive ? COLOR_GREEN : 0x55FFFFFF, false));
        countView.setText(total + " live");
        countView.setTextColor(hasLive ? COLOR_GREEN : 0x99FFFFFF);
        countView.setBackground(DeviceGlassDrawables.createHeaderLivePillSurface(d, hasLive));

        if (total == 0) {
            TextView empty = label(10.2f, COLOR_MUTED, R.string.font_regular);
            empty.setText("No active devices");
            empty.setPadding(dp(4), dp(8), dp(4), dp(8));
            rowsBox.addView(empty);
            scrollHintView.setVisibility(View.GONE);
            rowsScroll.scrollTo(0, 0);
            return;
        }

        long now = System.currentTimeMillis();
        for (int i = 0; i < total; i++) {
            View rowContainer = buildRow(friends.get(i), i, now);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
            if (i > 0) {
                rlp.topMargin = dp(4);
            }
            rowsBox.addView(rowContainer, rlp);
        }
        wireRowKeyNavigation();

        final boolean showHint = total > MAX_VISIBLE_DEVICES;
        if (showHint) {
            scrollHintView.setVisibility(View.VISIBLE);
            if (prevScrollY <= 0) {
                scrollHintView.setText(scrollHintText(total, 1, MAX_VISIBLE_DEVICES));
            }
        } else {
            scrollHintView.setVisibility(View.GONE);
            rowsScroll.scrollTo(0, 0);
        }

        final int restoreIdx = shouldPostFocusRestore(shown, interactive, prevRowIdx, rowViews.size())
                ? resolveRestoredRowIndex(prevRowIdx, rowViews.size())
                : -1;
        if (restoreIdx >= 0 || showHint) {
            final int col = prevCol;
            Runnable restore = () -> {
                pendingFocusRestore = null;
                if (showHint) {
                    int maxScroll = Math.max(0, rowsBox.getHeight() - rowsScroll.getHeight());
                    int targetScroll = Math.max(0, Math.min(prevScrollY, maxScroll));
                    rowsScroll.scrollTo(0, targetScroll);
                }
                if (restoreIdx >= 0 && shown && interactive) {
                    View target = col == 1 ? markViews.get(restoreIdx)
                            : (col == 2 ? trackViews.get(restoreIdx)
                            : (col == 3 ? pingViews.get(restoreIdx) : rowViews.get(restoreIdx)));
                    if (target.isFocusable()) {
                        scrollRowIntoView(restoreIdx, false);
                        target.requestFocus();
                    }
                }
                if (showHint) {
                    updateScrollHint();
                }
            };
            pendingFocusRestore = restore;
            rowsBox.post(restore);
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
                    scrollRowIntoView(idx + 1, true);
                    return rowViews.get(idx + 1).requestFocus();
                }
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_UP && idx > 0) {
                    scrollRowIntoView(idx - 1, true);
                    return rowViews.get(idx - 1).requestFocus();
                }
                return false;
            });
            mark.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return row.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return track.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_DOWN && idx + 1 < n) {
                    scrollRowIntoView(idx + 1, true);
                    return markViews.get(idx + 1).requestFocus();
                }
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_UP && idx > 0) {
                    scrollRowIntoView(idx - 1, true);
                    return markViews.get(idx - 1).requestFocus();
                }
                return false;
            });
            track.setOnKeyListener((v, kc, ev) -> {
                if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return mark.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return ping.requestFocus();
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_DOWN && idx + 1 < n) {
                    scrollRowIntoView(idx + 1, true);
                    return trackViews.get(idx + 1).requestFocus();
                }
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_UP && idx > 0) {
                    scrollRowIntoView(idx - 1, true);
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
                    scrollRowIntoView(idx + 1, true);
                    return pingViews.get(idx + 1).requestFocus();
                }
                if (kc == android.view.KeyEvent.KEYCODE_DPAD_UP && idx > 0) {
                    scrollRowIntoView(idx - 1, true);
                    return pingViews.get(idx - 1).requestFocus();
                }
                return false;
            });
        }
    }

    private void scrollRowIntoView(int idx, boolean smooth) {
        if (idx < 0 || idx >= rowsBox.getChildCount()) return;
        int viewportH = rowsScroll.getHeight();
        if (viewportH <= 0) return;
        View rowContainer = rowsBox.getChildAt(idx);
        int targetY = computeScrollTargetY(
                rowsScroll.getScrollY(),
                viewportH,
                rowContainer.getTop(),
                rowContainer.getBottom(),
                dp(4));
        if (targetY == rowsScroll.getScrollY()) return;
        if (smooth) {
            rowsScroll.smoothScrollTo(0, targetY);
        } else {
            rowsScroll.scrollTo(0, targetY);
        }
    }

    private void updateScrollHint() {
        int total = rowViews.size();
        if (total <= MAX_VISIBLE_DEVICES) {
            scrollHintView.setVisibility(View.GONE);
            return;
        }
        int viewportH = rowsScroll.getHeight();
        int scrollY = rowsScroll.getScrollY();
        int first = 0;
        int last = 0;
        int pad = dp(4);
        int count = Math.min(total, rowsBox.getChildCount());
        if (viewportH > 0) {
            for (int i = 0; i < count; i++) {
                View child = rowsBox.getChildAt(i);
                int cTop = child.getTop();
                int cBot = child.getBottom();
                if (cBot > scrollY + pad && cTop < scrollY + viewportH - pad) {
                    if (first == 0) first = i + 1;
                    last = i + 1;
                }
            }
        }
        if (first == 0) {
            first = 1;
            last = Math.min(total, MAX_VISIBLE_DEVICES);
        }
        scrollHintView.setText(scrollHintText(total, first, last));
        scrollHintView.setVisibility(View.VISIBLE);
    }

    private View buildRow(FriendLocation f, int index, long now) {
        boolean stale = f.isStale(now);
        boolean fresh = f.lastUpdated > 0 && (now - f.lastUpdated) < 2 * 60_000L;
        int onlineColor = DeviceGlassDrawables.statusColor(fresh, stale);

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(8), dp(5), dp(8), dp(5));
        container.setClipChildren(false);
        container.setClipToPadding(false);

        Drawable rowUnfocusedBg = DeviceGlassDrawables.createRowSurface(d, DeviceGlassDrawables.ROW_STATE_UNFOCUSED);
        Drawable rowFocusedBg = DeviceGlassDrawables.createRowSurface(d, DeviceGlassDrawables.ROW_STATE_ROW_FOCUSED);
        Drawable rowChildFocusedBg = DeviceGlassDrawables.createRowSurface(d, DeviceGlassDrawables.ROW_STATE_CHILD_FOCUSED);
        container.setBackground(rowUnfocusedBg);

        // Top line: Online dot + Avatar + Name + Speed/Battery + Age
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackground(null);
        top.setClipChildren(false);
        top.setClipToPadding(false);
        top.setFocusable(interactive);
        top.setClickable(interactive);
        top.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (clickListener != null) clickListener.onDeviceClicked(f);
        });

        // 0. Online status dot (6dp core + 10dp translucent halo ring)
        View dot = new View(ctx);
        dot.setBackground(new StatusDotDrawable(onlineColor, true));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dotLp.setMarginEnd(dp(6));
        top.addView(dot, dotLp);

        // 1. Face photo (20dp circular with 1dp glass ring) or 20dp circular dark frosted monogram/emoji badge
        Bitmap face = decodeFace(f.bitmojiAvatarUrl);
        LinearLayout.LayoutParams avp = new LinearLayout.LayoutParams(dp(20), dp(20));
        avp.setMarginEnd(dp(7));
        if (face != null) {
            FrameLayout avatarFrame = new FrameLayout(ctx);
            ImageView av = new ImageView(ctx);
            av.setImageDrawable(new CircleBitmapDrawable(face));
            avatarFrame.addView(av, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            View ring = new View(ctx);
            ring.setBackground(DeviceGlassDrawables.createAvatarRingSurface(d));
            avatarFrame.addView(ring, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            top.addView(avatarFrame, avp);
        } else {
            boolean hasEmoji = !f.emoji.isEmpty();
            TextView badgeAv = label(hasEmoji ? 10.0f : 8.5f, 0xF2FFFFFF, R.string.font_medium);
            badgeAv.setText(hasEmoji ? f.emoji : FriendLocation.initials(f.displayName));
            badgeAv.setGravity(Gravity.CENTER);
            badgeAv.setSingleLine(true);
            badgeAv.setBackground(DeviceGlassDrawables.createAvatarBadgeSurface(d));
            top.addView(badgeAv, avp);
        }

        TextView name = label(12.5f, 0xF5FFFFFF, R.string.font_medium);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        if (!f.platform.isEmpty()) {
            PlatformBadgeDrawable badge = new PlatformBadgeDrawable(
                    f.platform, PlatformBadgeDrawable.defaultColor(f.platform, false), dp(11.5f));
            name.setCompoundDrawablesRelative(badge, null, null, null);
            name.setCompoundDrawablePadding(dp(4));
        }
        name.setText(f.displayName);
        top.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 2. Live speed when moving, otherwise battery %
        boolean moving = f.isMoving() && !stale;
        String battText = moving
                ? String.format(Locale.US, "\u2022 %.0f km/h", f.speedKmh)
                : (f.batteryPct >= 0 ? f.batteryPct + "%" : "--");
        int battColor = moving ? DeviceGlassDrawables.speedTextColor()
                : (f.charging == 1 ? COLOR_GREEN
                : (f.batteryPct >= 0 && f.batteryPct <= 20 ? COLOR_RED : 0xD8E4F0FF));
        TextView battView = label(10.0f, battColor, R.string.font_medium);
        battView.setText(battText);
        battView.setSingleLine(true);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.setMarginStart(dp(6));
        top.addView(battView, bp);

        // 3. Compact age (red when stale)
        TextView age = label(9.0f, stale ? COLOR_RED : COLOR_MUTED, R.string.font_regular);
        age.setText(compactAge(f.lastUpdated, now));
        age.setSingleLine(true);
        age.setGravity(Gravity.END);
        age.setMinWidth(dp(28));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.setMarginStart(dp(6));
        top.addView(age, ap);

        container.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(21)));

        // Second line: Status icons + MARK/TRACK/PING buttons.
        // For iOS users, show ONLY active/ON (green) icons and hide offline/unsupported ones for a compact row.
        LinearLayout statusRow = new LinearLayout(ctx);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(dp(16), 0, 0, 0);
        statusRow.setClipChildren(false);
        statusRow.setClipToPadding(false);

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
            addIcon(statusRow, new StatusIcon(StatusIcon.WIFI, wifiColor, f.wifiOn == 0), dp(12), statusRow.getChildCount() > 0);
        }
        if (showCell) {
            int cellColor = f.cellOn == 1 ? COLOR_GREEN : (f.cellOn == 0 ? COLOR_RED : COLOR_DIM);
            addIcon(statusRow, new StatusIcon(StatusIcon.CELL, cellColor, f.cellOn == 0), dp(12), statusRow.getChildCount() > 0);
        }
        if (showGps) {
            int gpsColor = f.gpsOn == 1 ? COLOR_GREEN : (f.gpsOn == 0 ? COLOR_RED : COLOR_DIM);
            addIcon(statusRow, new StatusIcon(StatusIcon.GPS, gpsColor, f.gpsOn == 0), dp(12), statusRow.getChildCount() > 0);
        }

        if (hasLeftGroup && hasRightGroup) {
            TextView sepDot = label(9f, 0x55FFFFFF, R.string.font_regular);
            sepDot.setText("\u00B7");
            LinearLayout.LayoutParams sdp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sdp.setMarginStart(dp(5.5f));
            statusRow.addView(sepDot, sdp);
        }

        if (showChg) {
            int chgColor = f.charging == 1 ? COLOR_GREEN : (f.charging == 0 ? 0x66FFFFFF : COLOR_DIM);
            addIcon(statusRow, new StatusIcon(StatusIcon.BOLT, chgColor, f.charging == 0), dp(12), statusRow.getChildCount() > 0);
        }
        if (showBt) {
            int btColor = f.btConnected == 1 ? COLOR_GREEN : (f.btConnected == 0 ? COLOR_RED : COLOR_DIM);
            boolean btSlash = f.btConnected == 0 && "Off".equalsIgnoreCase(f.btName);
            addIcon(statusRow, new StatusIcon(StatusIcon.BT, btColor, btSlash), dp(12), statusRow.getChildCount() > 0);
        }
        if (showRinger) {
            int ringerType = "silent".equals(f.ringerMode) ? StatusIcon.BELL_OFF
                    : ("vibrate".equals(f.ringerMode) ? StatusIcon.VIBRATE : StatusIcon.BELL);
            int ringerColor = "silent".equals(f.ringerMode) ? COLOR_RED
                    : ("vibrate".equals(f.ringerMode) ? COLOR_AMBER
                    : ("normal".equals(f.ringerMode) ? COLOR_GREEN : COLOR_DIM));
            addIcon(statusRow, new StatusIcon(ringerType, ringerColor, false), dp(12), statusRow.getChildCount() > 0);
        }

        // Spacer
        statusRow.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1f));

        // Focusable MARK star button (auto-zoom & follow when this user triggers an alert)
        boolean isMarked = markedUserIds.contains(f.snapUserId);
        ImageView markBtn = new ImageView(ctx);
        markBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        markBtn.setPadding(dp(6), dp(5), dp(6), dp(5));
        markBtn.setContentDescription(isMarked ? "Unmark auto-track" : "Mark for auto-track");
        markBtn.setFocusable(interactive);
        markBtn.setClickable(interactive);
        int starIdleInk = DeviceGlassDrawables.pillInkColor(DeviceGlassDrawables.VARIANT_MARK, isMarked, false);
        int starFocusInk = DeviceGlassDrawables.pillInkColor(DeviceGlassDrawables.VARIANT_MARK, isMarked, true);
        StatusIcon starIdle = new StatusIcon(
                isMarked ? StatusIcon.STAR_FILLED : StatusIcon.STAR_OUTLINE,
                starIdleInk, false);
        StatusIcon starFocus = new StatusIcon(
                isMarked ? StatusIcon.STAR_FILLED : StatusIcon.STAR_OUTLINE,
                starFocusInk, false);
        Drawable markNormal = DeviceGlassDrawables.createPillSurface(
                d, DeviceGlassDrawables.VARIANT_MARK, isMarked, false);
        Drawable markFocus = DeviceGlassDrawables.createPillSurface(
                d, DeviceGlassDrawables.VARIANT_MARK, isMarked, true);
        markBtn.setImageDrawable(starIdle);
        markBtn.setBackground(markNormal);
        markBtn.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (markListener != null) markListener.onMarkClicked(f);
        });
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(dp(28), dp(23));
        markLp.setMarginEnd(dp(5));
        statusRow.addView(markBtn, markLp);

        // Focusable TRACK (auto-follow on TV Map) pill button
        boolean isTracked = trackedUserId != null && trackedUserId.equals(f.snapUserId);
        int trackNormalInk = DeviceGlassDrawables.pillInkColor(DeviceGlassDrawables.VARIANT_TRACK, isTracked, false);
        int trackFocusInk = DeviceGlassDrawables.pillInkColor(DeviceGlassDrawables.VARIANT_TRACK, isTracked, true);
        TextView trackBtn = label(8.6f, trackNormalInk, R.string.font_medium);
        trackBtn.setText(isTracked ? "TRACKING" : "TRACK");
        trackBtn.setGravity(Gravity.CENTER);
        trackBtn.setSingleLine(true);
        trackBtn.setLetterSpacing(0.06f);
        trackBtn.setPadding(dp(9), 0, dp(9), 0);
        trackBtn.setFocusable(interactive);
        trackBtn.setClickable(interactive);
        Drawable trackNormal = DeviceGlassDrawables.createPillSurface(
                d, DeviceGlassDrawables.VARIANT_TRACK, isTracked, false);
        Drawable trackFocus = DeviceGlassDrawables.createPillSurface(
                d, DeviceGlassDrawables.VARIANT_TRACK, isTracked, true);
        trackBtn.setBackground(trackNormal);
        trackBtn.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (trackListener != null) trackListener.onTrackClicked(f);
        });
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(23));
        trackLp.setMarginEnd(dp(5));
        statusRow.addView(trackBtn, trackLp);

        // Focusable PING pill button
        int pingNormalInk = DeviceGlassDrawables.pillInkColor(DeviceGlassDrawables.VARIANT_NEUTRAL, false, false);
        int pingFocusInk = DeviceGlassDrawables.pillInkColor(DeviceGlassDrawables.VARIANT_NEUTRAL, false, true);
        TextView pingBtn = label(8.6f, pingNormalInk, R.string.font_medium);
        pingBtn.setText("PING");
        pingBtn.setGravity(Gravity.CENTER);
        pingBtn.setSingleLine(true);
        pingBtn.setLetterSpacing(0.08f);
        pingBtn.setPadding(dp(9), 0, dp(9), 0);
        pingBtn.setFocusable(interactive);
        pingBtn.setClickable(interactive);
        Drawable pingNormal = DeviceGlassDrawables.createPillSurface(
                d, DeviceGlassDrawables.VARIANT_NEUTRAL, false, false);
        Drawable pingFocus = DeviceGlassDrawables.createPillSurface(
                d, DeviceGlassDrawables.VARIANT_NEUTRAL, false, true);
        pingBtn.setBackground(pingNormal);
        pingBtn.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (pingListener != null) pingListener.onPingClicked(f);
        });
        statusRow.addView(pingBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(23)));

        top.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) scrollRowIntoView(index, true);
            syncRowContainerState(
                    container, top, markBtn, trackBtn, pingBtn,
                    rowUnfocusedBg, rowFocusedBg, rowChildFocusedBg);
        });
        markBtn.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) scrollRowIntoView(index, true);
            v.setBackground(hasFocus ? markFocus : markNormal);
            markBtn.setImageDrawable(hasFocus ? starFocus : starIdle);
            v.animate().scaleX(hasFocus ? 1.06f : 1f).scaleY(hasFocus ? 1.06f : 1f).setDuration(110).start();
            syncRowContainerState(container, top, markBtn, trackBtn, pingBtn,
                    rowUnfocusedBg, rowFocusedBg, rowChildFocusedBg);
        });
        trackBtn.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) scrollRowIntoView(index, true);
            v.setBackground(hasFocus ? trackFocus : trackNormal);
            trackBtn.setTextColor(hasFocus ? trackFocusInk : trackNormalInk);
            v.animate().scaleX(hasFocus ? 1.06f : 1f).scaleY(hasFocus ? 1.06f : 1f).setDuration(110).start();
            syncRowContainerState(container, top, markBtn, trackBtn, pingBtn,
                    rowUnfocusedBg, rowFocusedBg, rowChildFocusedBg);
        });
        pingBtn.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) scrollRowIntoView(index, true);
            v.setBackground(hasFocus ? pingFocus : pingNormal);
            pingBtn.setTextColor(hasFocus ? pingFocusInk : pingNormalInk);
            v.animate().scaleX(hasFocus ? 1.06f : 1f).scaleY(hasFocus ? 1.06f : 1f).setDuration(110).start();
            syncRowContainerState(container, top, markBtn, trackBtn, pingBtn,
                    rowUnfocusedBg, rowFocusedBg, rowChildFocusedBg);
        });

        rowViews.add(top);
        markViews.add(markBtn);
        trackViews.add(trackBtn);
        pingViews.add(pingBtn);

        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(23));
        srp.topMargin = dp(2);
        container.addView(statusRow, srp);
        return container;
    }

    private static void syncRowContainerState(LinearLayout container, View top,
                                              View markBtn, View trackBtn, View pingBtn,
                                              Drawable rowUnfocusedBg, Drawable rowFocusedBg,
                                              Drawable rowChildFocusedBg) {
        if (top.isFocused()) {
            container.setBackground(rowFocusedBg);
            container.animate().scaleX(1.018f).scaleY(1.018f).setDuration(120).start();
        } else if (markBtn.isFocused() || trackBtn.isFocused() || pingBtn.isFocused()) {
            container.setBackground(rowChildFocusedBg);
            container.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        } else {
            container.setBackground(rowUnfocusedBg);
            container.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        }
    }

    private void addIcon(LinearLayout parent, Drawable icon, int sizePx, boolean addSpacing) {
        ImageView iv = new ImageView(ctx);
        iv.setImageDrawable(icon);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sizePx, sizePx);
        if (addSpacing) {
            lp.setMarginStart(dp(5.5f));
        }
        parent.addView(iv, lp);
    }

    static String compactAge(long lastUpdatedMs, long nowMs) {
        if (lastUpdatedMs <= 0) return "--";
        long diffSec = Math.max(0L, (nowMs - lastUpdatedMs) / 1000L);
        if (diffSec < 90L) return "now";
        long mins = diffSec / 60L;
        if (mins < 60L) return mins + "m";
        long hours = mins / 60L;
        if (hours < 24L) return hours + "h";
        return (hours / 24L) + "d";
    }

    static int resolveRestoredRowIndex(int prevRowIdx, int rowCount) {
        if (prevRowIdx < 0 || rowCount <= 0) return -1;
        return Math.min(prevRowIdx, rowCount - 1);
    }

    static boolean shouldPostFocusRestore(boolean shown, boolean interactive, int prevRowIdx, int rowCount) {
        return shown && interactive && prevRowIdx >= 0 && rowCount > 0;
    }

    static int computeScrollTargetY(int scrollY, int viewportHeight, int childTop, int childBottom, int padPx) {
        if (viewportHeight <= 0) return Math.max(0, scrollY);
        int topEdge = Math.max(0, childTop - padPx);
        int bottomEdge = childBottom + padPx;
        if (topEdge < scrollY) {
            return topEdge;
        }
        if (bottomEdge > scrollY + viewportHeight) {
            return Math.max(0, bottomEdge - viewportHeight);
        }
        return Math.max(0, scrollY);
    }

    static String scrollHintText(int total, int firstVisible, int lastVisible) {
        if (total <= 0) return "";
        int first = Math.max(1, Math.min(firstVisible, total));
        int last = Math.max(first, Math.min(lastVisible, total));
        boolean hasAbove = first > 1;
        boolean hasBelow = last < total;
        String suffix = (hasAbove && hasBelow) ? "  \u2195"
                : (hasBelow ? "  \u2193" : (hasAbove ? "  \u2191" : ""));
        return first + "\u2013" + last + " of " + total + suffix;
    }

    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context ctx, int maxHeightPx) {
            super(ctx);
            this.maxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int mode = MeasureSpec.getMode(heightMeasureSpec);
            int size = MeasureSpec.getSize(heightMeasureSpec);
            int capped = (mode == MeasureSpec.UNSPECIFIED)
                    ? maxHeightPx
                    : Math.min(size, maxHeightPx);
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST));
        }

        @Override
        protected void dispatchDraw(@NonNull Canvas canvas) {
            // Hardware-accelerated ScrollView with clipChildren=false ancestors can draw
            // nested scaled row children past its bottom edge unless clipped explicitly here.
            int save = canvas.save();
            canvas.clipRect(0, getScrollY(), getWidth(), getScrollY() + getHeight());
            super.dispatchDraw(canvas);
            canvas.restoreToCount(save);
        }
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

    /** Online status dot with optional translucent outer halo ring, drawn strictly within bounds. */
    private static final class StatusDotDrawable extends Drawable {
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean withHalo;

        StatusDotDrawable(int color, boolean withHalo) {
            this.withHalo = withHalo;
            corePaint.setColor(color);
            haloPaint.setColor((0x38 << 24) | (color & 0x00FFFFFF));
        }

        @Override
        public void draw(@NonNull Canvas c) {
            android.graphics.Rect b = getBounds();
            float r = Math.min(b.width(), b.height()) * 0.5f;
            if (r <= 0f) return;
            float cx = b.centerX();
            float cy = b.centerY();
            if (withHalo) {
                c.drawCircle(cx, cy, r, haloPaint);
                c.drawCircle(cx, cy, r * 0.6f, corePaint);
            } else {
                c.drawCircle(cx, cy, r, corePaint);
            }
        }

        @Override public void setAlpha(int alpha) { corePaint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { corePaint.setColorFilter(cf); }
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
