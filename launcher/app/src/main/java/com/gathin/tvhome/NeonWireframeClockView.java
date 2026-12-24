package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;

/**
 * Animated architectural wireframe neon clock inspired by concentric contour drafting lines:
 * warm amber-gold on the left sweeping smoothly into cool cyan-blue on the right, paired with
 * slowly rotating blueprint rings, subtle tick crosshairs, pulsing colon, and floating sparkles.
 * Uses stacked translucent strokes + gradient matrix translation (no BlurMaskFilter) so it stays
 * silky smooth on low-RAM Android TV GPUs.
 */
final class NeonWireframeClockView extends View {

    private static final long FRAME_INTERVAL_MS = 32L; // ~30 fps: smooth & gentle on TV CPU
    private static final int PARTICLE_COUNT = 16;

    private final float d;
    private final Paint textMetricPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bloomWide = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bloomMid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tubeOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tubeGap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tubeCore = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonGap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonCore = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path[] digitPaths = {new Path(), new Path(), new Path(), new Path()};
    private final Path prevMinutePath = new Path();
    private final Path combinedPath = new Path();
    private final Rect tmpBounds = new Rect();
    private final RectF arcRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();

    private LinearGradient bodyGradient;
    private LinearGradient coreGradient;
    private LinearGradient guideGradient;
    private float contentLeft, contentTop, contentRight, contentBottom;
    private float colonCenterX, colonTopY, colonBottomY, colonRadius;
    private float hourCenterX, minCenterX, ringCenterY;
    private float lastBuildW = -1f, lastBuildH = -1f;
    private boolean hasPaths;

    private String timeText = "03:09";
    private String builtForText = "";
    private long minuteChangeMs;

    private final float[] pX = new float[PARTICLE_COUNT];
    private final float[] pY = new float[PARTICLE_COUNT];
    private final float[] pSpeed = new float[PARTICLE_COUNT];
    private final float[] pPhase = new float[PARTICLE_COUNT];
    private final float[] pSize = new float[PARTICLE_COUNT];

    private boolean running;
    private boolean frameQueued;
    private long lastDrawMs;
    private final long startMs = SystemClock.uptimeMillis();

    private final Choreographer.FrameCallback frameCb = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            frameQueued = false;
            if (!shouldAnimate()) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastDrawMs >= FRAME_INTERVAL_MS) {
                lastDrawMs = now;
                invalidate();
            }
            scheduleNextFrame();
        }
    };

    NeonWireframeClockView(Context ctx) {
        super(ctx);
        this.d = ctx.getResources().getDisplayMetrics().density;

        Typeface base = UiFont.get(ctx, R.string.font_medium);
        Typeface bold = Typeface.create(base, Typeface.BOLD);
        textMetricPaint.setTypeface(bold);
        textMetricPaint.setTextSize(62f * d);
        textMetricPaint.setStyle(Paint.Style.FILL);

        configureStroke(bloomWide, 9.5f * d);
        configureStroke(bloomMid, 5.0f * d);
        configureStroke(tubeOuter, 2.5f * d);
        configureStroke(tubeGap, 1.45f * d);
        tubeGap.setColor(0xF0040812);
        configureStroke(tubeCore, 0.72f * d);

        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeWidth(Math.max(0.8f, 0.65f * d));

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeWidth(Math.max(0.9f, 0.75f * d));

        dotPaint.setStyle(Paint.Style.FILL);

        configureStroke(colonGlow, 4.6f * d);
        configureStroke(colonOuter, 2.1f * d);
        configureStroke(colonGap, 1.15f * d);
        colonGap.setColor(0xF0040812);
        configureStroke(colonCore, 0.65f * d);

        // Deterministic gentle dust sparkles spanning the clock area.
        int seed = 0x5A17C3;
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            seed = seed * 1103515245 + 12345;
            pX[i] = ((seed >>> 16) & 0xFF) / 255f;
            seed = seed * 1103515245 + 12345;
            pY[i] = ((seed >>> 16) & 0xFF) / 255f;
            seed = seed * 1103515245 + 12345;
            pSpeed[i] = 0.35f + (((seed >>> 16) & 0xFF) / 255f) * 0.75f;
            seed = seed * 1103515245 + 12345;
            pPhase[i] = (((seed >>> 16) & 0xFF) / 255f) * (float) (Math.PI * 2.0);
            seed = seed * 1103515245 + 12345;
            pSize[i] = (0.7f + (((seed >>> 16) & 0xFF) / 255f) * 1.1f) * d;
        }
    }

    private static void configureStroke(Paint p, float widthPx) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(widthPx);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    void setTimeText(String hhmm) {
        if (hhmm == null) return;
        String clean = hhmm.trim();
        if (clean.length() != 5 || clean.charAt(2) != ':') return;
        if (clean.equals(timeText) && hasPaths) return;
        if (hasPaths) {
            prevMinutePath.set(combinedPath);
            minuteChangeMs = SystemClock.uptimeMillis();
        }
        timeText = clean;
        builtForText = "";
        if (getWidth() > 0 && getHeight() > 0) {
            rebuildPaths(getWidth(), getHeight());
        }
        invalidate();
    }

    void start() {
        running = true;
        scheduleNextFrame();
    }

    void stop() {
        running = false;
        if (frameQueued) {
            Choreographer.getInstance().removeFrameCallback(frameCb);
            frameQueued = false;
        }
    }

    private boolean shouldAnimate() {
        return running && isAttachedToWindow() && getVisibility() == View.VISIBLE;
    }

    private void scheduleNextFrame() {
        if (!frameQueued && shouldAnimate()) {
            frameQueued = true;
            Choreographer.getInstance().postFrameCallback(frameCb);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        scheduleNextFrame();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (frameQueued) {
            Choreographer.getInstance().removeFrameCallback(frameCb);
            frameQueued = false;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == View.VISIBLE) {
            scheduleNextFrame();
        } else if (frameQueued) {
            Choreographer.getInstance().removeFrameCallback(frameCb);
            frameQueued = false;
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredW = Math.round(296f * d);
        int desiredH = Math.round(86f * d);
        setMeasuredDimension(
                resolveSize(desiredW, widthMeasureSpec),
                resolveSize(desiredH, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            rebuildPaths(w, h);
        }
    }

    private void rebuildPaths(float w, float h) {
        if (timeText.equals(builtForText) && w == lastBuildW && h == lastBuildH && hasPaths) return;
        lastBuildW = w;
        lastBuildH = h;
        builtForText = timeText;

        float textSize = Math.min(62f * d, h * 0.78f);
        textMetricPaint.setTextSize(textSize);
        textMetricPaint.getTextBounds("0", 0, 1, tmpBounds);
        float capH = tmpBounds.height();
        float digitAdvance = Math.max(tmpBounds.width() * 1.18f, textMetricPaint.measureText("0") * 1.04f);
        float digitGap = 5.5f * d;
        float colonSlot = 17f * d;

        float totalW = digitAdvance * 4f + digitGap * 2f + colonSlot;
        float startX = 12f * d;
        float maxAvail = w - 24f * d;
        if (totalW > maxAvail && maxAvail > 0f) {
            float scale = maxAvail / totalW;
            textSize *= scale;
            textMetricPaint.setTextSize(textSize);
            textMetricPaint.getTextBounds("0", 0, 1, tmpBounds);
            capH = tmpBounds.height();
            digitAdvance *= scale;
            digitGap *= scale;
            colonSlot *= scale;
            totalW = digitAdvance * 4f + digitGap * 2f + colonSlot;
        }

        float baselineY = (h + capH) * 0.5f;
        contentLeft = startX;
        contentRight = startX + totalW;
        contentTop = baselineY - capH;
        contentBottom = baselineY;
        ringCenterY = (contentTop + contentBottom) * 0.5f;

        char[] chars = {
                timeText.charAt(0),
                timeText.charAt(1),
                timeText.charAt(3),
                timeText.charAt(4)
        };
        float[] slotCenters = {
                startX + digitAdvance * 0.5f,
                startX + digitAdvance * 1.5f + digitGap,
                startX + digitAdvance * 2.0f + digitGap + colonSlot + digitAdvance * 0.5f,
                startX + digitAdvance * 3.0f + digitGap * 2f + colonSlot + digitAdvance * 0.5f
        };
        hourCenterX = (slotCenters[0] + slotCenters[1]) * 0.5f;
        minCenterX = (slotCenters[2] + slotCenters[3]) * 0.5f;
        colonCenterX = startX + digitAdvance * 2.0f + digitGap + colonSlot * 0.5f;
        colonTopY = ringCenterY - capH * 0.23f;
        colonBottomY = ringCenterY + capH * 0.23f;
        colonRadius = Math.max(2.6f * d, textSize * 0.064f);

        combinedPath.reset();
        for (int i = 0; i < 4; i++) {
            String s = String.valueOf(chars[i]);
            digitPaths[i].reset();
            textMetricPaint.getTextPath(s, 0, 1, 0f, baselineY, digitPaths[i]);
            float glyphW = textMetricPaint.measureText(s);
            digitPaths[i].offset(slotCenters[i] - glyphW * 0.5f, 0f);
            combinedPath.addPath(digitPaths[i]);
        }

        // Amber-gold left -> crisp cyan-blue right gradient spanning slightly beyond text edges for smooth sweep.
        float spanPad = 34f * d;
        bodyGradient = new LinearGradient(
                contentLeft - spanPad, contentTop,
                contentRight + spanPad, contentBottom,
                new int[]{0xFFFF8F24, 0xFFFFBA57, 0xFFFFD88A, 0xFF7CE8FF, 0xFF39B6FF, 0xFF2386F5},
                new float[]{0f, 0.22f, 0.44f, 0.58f, 0.80f, 1f},
                Shader.TileMode.CLAMP);
        coreGradient = new LinearGradient(
                contentLeft - spanPad, contentTop,
                contentRight + spanPad, contentBottom,
                new int[]{0xFFFFE0A3, 0xFFFFF5DC, 0xFFE6FAFF, 0xFFB0EEFF},
                new float[]{0f, 0.42f, 0.58f, 1f},
                Shader.TileMode.CLAMP);
        guideGradient = new LinearGradient(
                contentLeft - 14f * d, 0f,
                contentRight + 14f * d, 0f,
                new int[]{0x00FFAA44, 0x48FFB85A, 0x387CE8FF, 0x4858CCFF, 0x0044AAFF},
                new float[]{0f, 0.25f, 0.5f, 0.78f, 1f},
                Shader.TileMode.CLAMP);

        bloomWide.setShader(bodyGradient);
        bloomMid.setShader(bodyGradient);
        tubeOuter.setShader(bodyGradient);
        tubeCore.setShader(coreGradient);
        guidePaint.setShader(guideGradient);
        colonGlow.setShader(bodyGradient);
        colonOuter.setShader(bodyGradient);
        colonCore.setShader(coreGradient);
        hasPaths = true;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!hasPaths) {
            rebuildPaths(getWidth(), getHeight());
            if (!hasPaths) return;
        }

        long now = SystemClock.uptimeMillis();
        float sec = (now - startMs) / 1000f;

        // Smooth shimmer drift across the amber -> cyan gradient.
        float sweep = (float) Math.sin(sec * 0.82) * (18f * d);
        shaderMatrix.setTranslate(sweep, 0f);
        bodyGradient.setLocalMatrix(shaderMatrix);
        coreGradient.setLocalMatrix(shaderMatrix);

        float breath = 0.76f + 0.24f * (float) Math.sin(sec * 1.35);

        // 1. Subtle architectural blueprint lines & counter-rotating orbital arcs.
        float ext = 11f * d;
        c.drawLine(contentLeft - ext, contentTop - 1f * d, contentRight + ext, contentTop - 1f * d, guidePaint);
        c.drawLine(contentLeft - ext, ringCenterY, contentRight + ext, ringCenterY, guidePaint);
        c.drawLine(contentLeft - ext, contentBottom + 1f * d, contentRight + ext, contentBottom + 1f * d, guidePaint);
        c.drawLine(hourCenterX, contentTop - 9f * d, hourCenterX, contentBottom + 9f * d, guidePaint);
        c.drawLine(minCenterX, contentTop - 9f * d, minCenterX, contentBottom + 9f * d, guidePaint);

        float rOuter = (contentBottom - contentTop) * 0.78f;
        float rInner = (contentBottom - contentTop) * 0.60f;
        float rotA = (sec * 5.2f) % 360f;
        float rotB = -(sec * 3.8f) % 360f;

        arcPaint.setColor(0x46FFB44E);
        arcRect.set(hourCenterX - rOuter, ringCenterY - rOuter, hourCenterX + rOuter, ringCenterY + rOuter);
        c.drawArc(arcRect, rotA, 78f, false, arcPaint);
        c.drawArc(arcRect, rotA + 180f, 64f, false, arcPaint);
        arcRect.set(hourCenterX - rInner, ringCenterY - rInner, hourCenterX + rInner, ringCenterY + rInner);
        c.drawArc(arcRect, rotB + 45f, 110f, false, arcPaint);

        arcPaint.setColor(0x465CE1FF);
        arcRect.set(minCenterX - rOuter, ringCenterY - rOuter, minCenterX + rOuter, ringCenterY + rOuter);
        c.drawArc(arcRect, rotB + 20f, 82f, false, arcPaint);
        c.drawArc(arcRect, rotB + 200f, 62f, false, arcPaint);
        arcRect.set(minCenterX - rInner, ringCenterY - rInner, minCenterX + rInner, ringCenterY + rInner);
        c.drawArc(arcRect, rotA + 115f, 105f, false, arcPaint);

        // 2. Tiny floating luminous sparkles (amber left, cyan right).
        float spanW = Math.max(1f, getWidth());
        float spanH = Math.max(1f, getHeight());
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            float x = pX[i] * spanW;
            float y = pY[i] * spanH + (float) Math.sin(sec * pSpeed[i] + pPhase[i]) * (4.5f * d);
            float twinkle = 0.25f + 0.75f * (0.5f + 0.5f * (float) Math.sin(sec * (1.2f + pSpeed[i]) + pPhase[i] * 2f));
            int alpha = Math.round(twinkle * 0x90);
            int rgb = pX[i] < 0.5f ? 0x00FFBE5C : 0x006BE3FF;
            dotPaint.setColor((alpha << 24) | rgb);
            c.drawCircle(x, y, pSize[i], dotPaint);
        }

        // 3. Soft minute-transition crossfade (450ms).
        long dtMin = now - minuteChangeMs;
        float enterT = minuteChangeMs > 0L && dtMin < 450L ? Math.max(0f, Math.min(1f, dtMin / 450f)) : 1f;
        if (enterT < 1f) {
            float outAlpha = (1f - enterT) * 0.65f;
            c.save();
            c.translate(0f, -enterT * 5f * d);
            drawContourPath(c, prevMinutePath, outAlpha * breath, outAlpha);
            c.restore();
        }

        // 4. Stacked multi-line glowing neon contour digits (no BlurMaskFilter).
        float ease = 1f - (1f - enterT) * (1f - enterT);
        c.save();
        if (enterT < 1f) {
            c.translate(0f, (1f - ease) * 5f * d);
        }
        drawContourPath(c, combinedPath, breath * ease, ease);
        c.restore();

        // 5. Gently pulsing outlined colon capsules.
        float colonPulse = 0.58f + 0.42f * (0.5f + 0.5f * (float) Math.sin(sec * Math.PI * 2.0));
        colonGlow.setAlpha(Math.round(0x46 * colonPulse));
        colonOuter.setAlpha(Math.round(0xFF * (0.72f + 0.28f * colonPulse)));
        colonCore.setAlpha(Math.round(0xEE * (0.68f + 0.32f * colonPulse)));
        for (float cy : new float[]{colonTopY, colonBottomY}) {
            c.drawCircle(colonCenterX, cy, colonRadius, colonGlow);
            c.drawCircle(colonCenterX, cy, colonRadius, colonOuter);
            c.drawCircle(colonCenterX, cy, colonRadius * 0.72f, colonGap);
            c.drawCircle(colonCenterX, cy, colonRadius * 0.45f, colonCore);
        }
    }

    private void drawContourPath(Canvas c, Path path, float glowFactor, float mainFactor) {
        bloomWide.setAlpha(Math.round(0x28 * glowFactor));
        bloomMid.setAlpha(Math.round(0x4C * glowFactor));
        tubeOuter.setAlpha(Math.round(0xFA * mainFactor));
        tubeGap.setAlpha(Math.round(0xEE * mainFactor));
        tubeCore.setAlpha(Math.round(0xEA * mainFactor));

        c.drawPath(path, bloomWide);
        c.drawPath(path, bloomMid);
        c.drawPath(path, tubeOuter);
        c.drawPath(path, tubeGap);
        c.drawPath(path, tubeCore);
    }
}
