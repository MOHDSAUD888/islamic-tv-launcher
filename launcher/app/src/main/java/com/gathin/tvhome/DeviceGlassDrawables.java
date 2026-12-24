package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Reusable API 26+ dark frosted Liquid Glass tokens and {@link Drawable} factories
 * harmonized with {@link GlobeTextureView} and {@link LiquidGlass}.
 *
 * <p>All token helpers return pure-Java ARGB integers / arrays / dp floats with zero Android
 * {@link Paint}, {@link Canvas}, or {@link Drawable} allocation so pure-JVM unit tests can
 * verify contrast, state separation, and palette invariants directly.
 */
final class DeviceGlassDrawables {

    static final int ROW_STATE_UNFOCUSED = 0;
    static final int ROW_STATE_ROW_FOCUSED = 1;
    static final int ROW_STATE_CHILD_FOCUSED = 2;

    static final int VARIANT_NEUTRAL = 0;
    static final int VARIANT_MARK = 1;
    static final int VARIANT_TRACK = 2;
    static final int VARIANT_FRIEND = 3;

    private static final float GLOW_INSET_DP = 2.0f;

    private DeviceGlassDrawables() {
    }

    static float glowInsetDp() {
        return GLOW_INSET_DP;
    }

    static int[] cardBodyColors() {
        return new int[]{0xE0111C33, 0xD60B1324, 0xE6070D1A};
    }

    static int[] rowBodyColors(int rowState) {
        if (rowState == ROW_STATE_ROW_FOCUSED) {
            return new int[]{0x46233E68, 0x2E152848};
        }
        if (rowState == ROW_STATE_CHILD_FOCUSED) {
            return new int[]{0x341C3258, 0x22101D34};
        }
        return new int[]{0x2815233D, 0x1C0B1424};
    }

    static int[] rowRimColors(int rowState) {
        if (rowState == ROW_STATE_ROW_FOCUSED) {
            return new int[]{0xF2FFFFFF, 0x706BE3FF, 0xD96BE3FF};
        }
        if (rowState == ROW_STATE_CHILD_FOCUSED) {
            return new int[]{0x666BE3FF, 0x28FFFFFF};
        }
        return new int[]{0x1FFFFFFF, 0x14FFFFFF};
    }

    static int[] pillBodyColors(int variant, boolean active, boolean focused) {
        if (focused) {
            return new int[]{0xF5F6FAFF, 0xE0DCEBFF};
        }
        if (active) {
            if (variant == VARIANT_MARK) {
                return new int[]{0x42FFD54F, 0x26E09F2D};
            }
            if (variant == VARIANT_TRACK) {
                return new int[]{0x3E4CE0B3, 0x286BE3FF};
            }
            return new int[]{0x386BE3FF, 0x223078A8};
        }
        return new int[]{0x6B152440, 0x800B1426};
    }

    static int[] pillRimColors(int variant, boolean active, boolean focused) {
        if (focused) {
            if (active && variant == VARIANT_MARK) {
                return new int[]{0xFFFFE082, 0xFFFFB300};
            }
            if (active && variant == VARIANT_TRACK) {
                return new int[]{0xFF6BE3FF, 0xFF1ED4A0};
            }
            if (active && (variant == VARIANT_FRIEND || variant == VARIANT_NEUTRAL)) {
                return new int[]{0xFFFFFFFF, 0xFF38BDF8};
            }
            return new int[]{0xFFFFFFFF, 0xFF6BE3FF};
        }
        if (active) {
            if (variant == VARIANT_MARK) {
                return new int[]{0xD9FFD54F, 0x66FFE082};
            }
            if (variant == VARIANT_TRACK) {
                return new int[]{0xCC4CE0B3, 0xA66BE3FF};
            }
            return new int[]{0xCC6BE3FF, 0x80FFFFFF};
        }
        return new int[]{0x66FFFFFF, 0x20FFFFFF, 0x526BE3FF};
    }

    static int pillInkColor(int variant, boolean active, boolean focused) {
        if (focused) {
            return 0xFF07101E;
        }
        if (active) {
            if (variant == VARIANT_MARK) {
                return 0xFFFFD54F;
            }
            if (variant == VARIANT_TRACK) {
                return 0xFFE8FFF8;
            }
            return 0xFFFFFFFF;
        }
        if (variant == VARIANT_MARK) {
            return 0xCCE8F1FF;
        }
        return 0xECF2F8FF;
    }

    static int speedTextColor() {
        return 0xFF6BE3FF;
    }

    static int statusColor(boolean fresh, boolean stale) {
        if (fresh) return 0xFF4CE0B3;
        if (stale) return 0xFFFF6B6B;
        return 0xFFFFD54F;
    }

    static Drawable createCardSurface(float density) {
        return new CardSurfaceDrawable(density);
    }

    static Drawable createRowSurface(float density, int rowState) {
        return new RowSurfaceDrawable(density, rowState);
    }

    static Drawable createPillSurface(float density, int variant, boolean active, boolean focused) {
        return new PillSurfaceDrawable(density, variant, active, focused);
    }

    static Drawable createHeaderLivePillSurface(float density, boolean hasLive) {
        return new HeaderLivePillDrawable(density, hasLive);
    }

    static Drawable createAvatarBadgeSurface(float density) {
        return new AvatarBadgeDrawable(density, true);
    }

    static Drawable createAvatarRingSurface(float density) {
        return new AvatarBadgeDrawable(density, false);
    }

    private static final class CardSurfaceDrawable extends Drawable {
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

        CardSurfaceDrawable(float density) {
            this.density = density;
            this.radius = 18f * density;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1.2f, 1.3f * density));
            hairline.setStyle(Paint.Style.STROKE);
            hairline.setStrokeWidth(Math.max(1f, 0.9f * density));
            hairline.setColor(0x78000000);
        }

        @Override
        public void draw(@NonNull Canvas c) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;

            rf.set(b.left, b.top, b.right, b.bottom);
            if (w != lastW || h != lastH) {
                lastW = w;
                lastH = h;
                body.setShader(new LinearGradient(0f, rf.top, 0f, rf.bottom,
                        cardBodyColors(),
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                tintGlow.setShader(new LinearGradient(rf.left, rf.top, rf.right, rf.bottom,
                        new int[]{0x186BE3FF, 0x066BE3FF, 0x104CE0B3},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                sheen.setShader(new LinearGradient(0f, rf.top, 0f, rf.top + h * 0.40f,
                        new int[]{0x26FFFFFF, 0x09FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                rim.setShader(new LinearGradient(rf.left, rf.top, rf.right, rf.bottom,
                        new int[]{0xB8FFFFFF, 0x28FFFFFF, 0x16FFFFFF, 0x7A6BE3FF},
                        new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            }

            c.drawRoundRect(rf, radius, radius, body);
            c.drawRoundRect(rf, radius, radius, tintGlow);

            c.save();
            c.clipRect(rf.left, rf.top, rf.right, rf.top + h * 0.40f);
            c.drawRoundRect(rf, radius, radius, sheen);
            c.restore();

            c.drawRoundRect(rf, radius, radius, hairline);
            float inset = rim.getStrokeWidth() * 0.5f + 0.5f * density;
            inner.set(rf.left + inset, rf.top + inset, rf.right - inset, rf.bottom - inset);
            if (inner.width() <= 0f || inner.height() <= 0f) return;
            c.drawRoundRect(inner, Math.max(0f, radius - inset), Math.max(0f, radius - inset), rim);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class RowSurfaceDrawable extends Drawable {
        private final float density;
        private final int rowState;
        private final float radius;
        private final float glowInset;
        private final Paint glowOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowInner = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF glowRect = new RectF();
        private final RectF inner = new RectF();
        private final RectF rimRect = new RectF();
        private int lastW = -1, lastH = -1;

        RowSurfaceDrawable(float density, int rowState) {
            this.density = density;
            this.rowState = rowState;
            this.radius = 12f * density;
            this.glowInset = GLOW_INSET_DP * density;
            rim.setStyle(Paint.Style.STROKE);
            float rimWidthDp = rowState == ROW_STATE_ROW_FOCUSED ? 1.3f
                    : (rowState == ROW_STATE_CHILD_FOCUSED ? 1.0f : 0.8f);
            rim.setStrokeWidth(Math.max(1.0f, rimWidthDp * density));
            glowOuter.setStyle(Paint.Style.FILL);
            glowOuter.setColor(0x186BE3FF);
            glowInner.setStyle(Paint.Style.FILL);
            glowInner.setColor(0x346BE3FF);
        }

        @Override
        public void draw(@NonNull Canvas c) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;

            float in = Math.min(glowInset, Math.min(w, h) * 0.2f);
            inner.set(b.left + in, b.top + in, b.right - in, b.bottom - in);
            if (inner.width() <= 0f || inner.height() <= 0f) return;

            if (w != lastW || h != lastH) {
                lastW = w;
                lastH = h;
                body.setShader(new LinearGradient(0f, inner.top, 0f, inner.bottom,
                        rowBodyColors(rowState), null, Shader.TileMode.CLAMP));
                int[] rimColors = rowRimColors(rowState);
                float[] rimPos = rimColors.length == 3 ? new float[]{0f, 0.45f, 1f} : null;
                rim.setShader(new LinearGradient(inner.left, inner.top, inner.right, inner.bottom,
                        rimColors, rimPos, Shader.TileMode.CLAMP));
                sheen.setShader(new LinearGradient(0f, inner.top, 0f, inner.top + inner.height() * 0.45f,
                        new int[]{0x32FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
            }

            if (rowState == ROW_STATE_ROW_FOCUSED) {
                float step1 = Math.max(0f, in - 1.5f * density);
                glowRect.set(b.left + step1, b.top + step1, b.right - step1, b.bottom - step1);
                c.drawRoundRect(glowRect, radius + (in - step1), radius + (in - step1), glowOuter);

                float step2 = Math.max(0f, in - 0.75f * density);
                glowRect.set(b.left + step2, b.top + step2, b.right - step2, b.bottom - step2);
                c.drawRoundRect(glowRect, radius + (in - step2), radius + (in - step2), glowInner);
            }

            c.drawRoundRect(inner, radius, radius, body);

            if (rowState == ROW_STATE_ROW_FOCUSED) {
                c.save();
                c.clipRect(inner.left, inner.top, inner.right, inner.top + inner.height() * 0.45f);
                c.drawRoundRect(inner, radius, radius, sheen);
                c.restore();
            }

            float halfRim = rim.getStrokeWidth() * 0.5f;
            rimRect.set(inner.left + halfRim, inner.top + halfRim,
                    inner.right - halfRim, inner.bottom - halfRim);
            if (rimRect.width() <= 0f || rimRect.height() <= 0f) return;
            c.drawRoundRect(rimRect, Math.max(0f, radius - halfRim), Math.max(0f, radius - halfRim), rim);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class PillSurfaceDrawable extends Drawable {
        private final float density;
        private final int variant;
        private final boolean active;
        private final boolean focused;
        private final float glowInset;
        private final Paint glowOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowInner = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint darkBase = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF glowRect = new RectF();
        private final RectF inner = new RectF();
        private final RectF rimRect = new RectF();
        private int lastW = -1, lastH = -1;

        PillSurfaceDrawable(float density, int variant, boolean active, boolean focused) {
            this.density = density;
            this.variant = variant;
            this.active = active;
            this.focused = focused;
            this.glowInset = GLOW_INSET_DP * density;

            if (active && variant == VARIANT_MARK) {
                darkBase.setColor(0xB80E1626);
            } else if (active && variant == VARIANT_TRACK) {
                darkBase.setColor(0xB80A1826);
            } else {
                darkBase.setColor(0xB80A1628);
            }

            if (focused && active && variant == VARIANT_MARK) {
                glowOuter.setColor(0x22FFB300);
                glowInner.setColor(0x4AFFD54F);
            } else if (focused && active && variant == VARIANT_TRACK) {
                glowOuter.setColor(0x221ED4A0);
                glowInner.setColor(0x4A4CE0B3);
            } else {
                glowOuter.setColor(0x1E6BE3FF);
                glowInner.setColor(0x446BE3FF);
            }

            rim.setStyle(Paint.Style.STROKE);
            float rimDp;
            if (focused) {
                rimDp = active ? 1.6f : 1.3f;
            } else if (active) {
                rimDp = variant == VARIANT_FRIEND ? 1.2f : 1.1f;
            } else {
                rimDp = 1.0f;
            }
            rim.setStrokeWidth(Math.max(1.0f, rimDp * density));
        }

        @Override
        public void draw(@NonNull Canvas c) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;

            float in = Math.min(glowInset, Math.min(w, h) * 0.25f);
            inner.set(b.left + in, b.top + in, b.right - in, b.bottom - in);
            if (inner.width() <= 0f || inner.height() <= 0f) return;
            float r = inner.height() * 0.5f;

            if (w != lastW || h != lastH) {
                lastW = w;
                lastH = h;
                body.setShader(new LinearGradient(0f, inner.top, 0f, inner.bottom,
                        pillBodyColors(variant, active, focused), null, Shader.TileMode.CLAMP));
                int[] rimColors = pillRimColors(variant, active, focused);
                float[] rimPos = rimColors.length == 3 ? new float[]{0f, 0.45f, 1f} : null;
                rim.setShader(new LinearGradient(inner.left, inner.top, inner.right, inner.bottom,
                        rimColors, rimPos, Shader.TileMode.CLAMP));
                int sheenTop = focused ? 0x45FFFFFF : 0x20FFFFFF;
                sheen.setShader(new LinearGradient(0f, inner.top, 0f, inner.top + inner.height() * 0.48f,
                        new int[]{sheenTop, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
            }

            if (focused) {
                float step1 = Math.max(0f, in - 1.5f * density);
                glowRect.set(b.left + step1, b.top + step1, b.right - step1, b.bottom - step1);
                c.drawRoundRect(glowRect, glowRect.height() * 0.5f, glowRect.height() * 0.5f, glowOuter);

                float step2 = Math.max(0f, in - 0.75f * density);
                glowRect.set(b.left + step2, b.top + step2, b.right - step2, b.bottom - step2);
                c.drawRoundRect(glowRect, glowRect.height() * 0.5f, glowRect.height() * 0.5f, glowInner);
            }

            if (active && !focused) {
                c.drawRoundRect(inner, r, r, darkBase);
            }
            c.drawRoundRect(inner, r, r, body);

            c.save();
            c.clipRect(inner.left, inner.top, inner.right, inner.top + inner.height() * 0.48f);
            c.drawRoundRect(inner, r, r, sheen);
            c.restore();

            float halfRim = rim.getStrokeWidth() * 0.5f;
            rimRect.set(inner.left + halfRim, inner.top + halfRim,
                    inner.right - halfRim, inner.bottom - halfRim);
            if (rimRect.width() <= 0f || rimRect.height() <= 0f) return;
            float rimR = Math.max(0f, rimRect.height() * 0.5f);
            c.drawRoundRect(rimRect, rimR, rimR, rim);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class HeaderLivePillDrawable extends Drawable {
        private final boolean hasLive;
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        HeaderLivePillDrawable(float density, boolean hasLive) {
            this.hasLive = hasLive;
            body.setColor(hasLive ? 0x284CE0B3 : 0x18FFFFFF);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1.0f, 0.9f * density));
            rim.setColor(hasLive ? 0x554CE0B3 : 0x2EFFFFFF);
        }

        @Override
        public void draw(@NonNull Canvas c) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            rf.set(b.left, b.top, b.right, b.bottom);
            float r = rf.height() * 0.5f;
            c.drawRoundRect(rf, r, r, body);
            float half = rim.getStrokeWidth() * 0.5f;
            rf.inset(half, half);
            if (rf.width() <= 0f || rf.height() <= 0f) return;
            c.drawRoundRect(rf, Math.max(0f, r - half), Math.max(0f, r - half), rim);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class AvatarBadgeDrawable extends Drawable {
        private final boolean fillFrosted;
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private int lastW = -1, lastH = -1;

        AvatarBadgeDrawable(float density, boolean fillFrosted) {
            this.fillFrosted = fillFrosted;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1.0f, 1.0f * density));
            rim.setColor(fillFrosted ? 0x4DFFFFFF : 0x55FFFFFF);
        }

        @Override
        public void draw(@NonNull Canvas c) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;

            rf.set(b.left, b.top, b.right, b.bottom);
            float cx = rf.centerX();
            float cy = rf.centerY();
            float radius = Math.min(rf.width(), rf.height()) * 0.5f;

            if (fillFrosted) {
                if (w != lastW || h != lastH) {
                    lastW = w;
                    lastH = h;
                    body.setShader(new LinearGradient(0f, rf.top, 0f, rf.bottom,
                            new int[]{0x38203456, 0x28111D33}, null, Shader.TileMode.CLAMP));
                }
                c.drawCircle(cx, cy, radius, body);
            }

            float half = rim.getStrokeWidth() * 0.5f;
            if (radius > half) {
                c.drawCircle(cx, cy, radius - half, rim);
            }
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
