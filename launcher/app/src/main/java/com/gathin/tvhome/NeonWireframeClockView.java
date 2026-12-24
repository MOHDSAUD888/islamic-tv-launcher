package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;

/**
 * Animated architectural wireframe neon clock with unmistakable living motion across a TV room:
 * - Multi-line concentric contour tubes sweeping amber-gold -> cyan-blue
 * - Bright glowing comet pulses racing continuously along every digit outline (PathMeasure)
 * - Counter-rotating blueprint orbital rings with riding luminous nodes
 * - Second-beat expanding pulse rings around the colon (:)
 * - Gently rising floating sparkles & minute-change glow burst
 * Uses stacked translucent strokes + preallocated paths (no BlurMaskFilter, zero frame allocations)
 * so it stays silky smooth on low-RAM Android TV GPUs.
 */
final class NeonWireframeClockView extends View {

    private static final long FRAME_INTERVAL_MS = 28L; // ~35 fps: fluid motion, light on TV CPU
    private static final int PARTICLE_COUNT = 22;

    private final float d;
    private final Paint textMetricPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bloomWide = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bloomMid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tubeOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tubeGap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tubeCore = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint traceGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint traceCore = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonGap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonCore = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint colonRipple = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path[] digitPaths = {new Path(), new Path(), new Path(), new Path()};
    // Up to 2 contours per digit (e.g., 0, 6, 8, 9 have outer + inner loops).
    private final PathMeasure[][] contourMeasures = new PathMeasure[4][2];
    private final float[][] contourLengths = new float[4][2];
    private final int[] contourCounts = new int[4];
    private final Path tracePath = new Path();
    private final float[] tracePos = new float[2];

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
    private final float[] pYOffset = new float[PARTICLE_COUNT];
    private final float[] pRiseSpeed = new float[PARTICLE_COUNT];
    private final float[] pWobble = new float[PARTICLE_COUNT];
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

        configureStroke(bloomWide, 10.5f * d);
        configureStroke(bloomMid, 5.4f * d);
        configureStroke(tubeOuter, 2.5f * d);
        configureStroke(tubeGap, 1.45f * d);
        tubeGap.setColor(0xF0040812);
        configureStroke(tubeCore, 0.72f * d);

        configureStroke(traceGlow, 5.8f * d);
        configureStroke(traceCore, 1.85f * d);

        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeWidth(Math.max(0.85f, 0.7f * d));

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeWidth(Math.max(1.0f, 0.85f * d));

        nodePaint.setStyle(Paint.Style.FILL);
        dotPaint.setStyle(Paint.Style.FILL);

        configureStroke(colonGlow, 5.2f * d);
        configureStroke(colonOuter, 2.2f * d);
        configureStroke(colonGap, 1.15f * d);
        colonGap.setColor(0xF0040812);
        configureStroke(colonCore, 0.7f * d);
        configureStroke(colonRipple, 1.15f * d);

        // Deterministic rising luminous dust particles across the clock area.
        int seed = 0x5A17C3;
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            seed = seed * 1103515245 + 12345;
            pX[i] = ((seed >>> 16) & 0xFF) / 255f;
            seed = seed * 1103515245 + 12345;
            pYOffset[i] = ((seed >>> 16) & 0xFF) / 255f;
            seed = seed * 1103515245 + 12345;
            pRiseSpeed[i] = 0.08f + (((seed >>> 16) & 0xFF) / 255f) * 0.14f;
            seed = seed * 1103515245 + 12345;
            pWobble[i] = (2.5f + (((seed >>> 16) & 0xFF) / 255f) * 5.0f) * d;
            seed = seed * 1103515245 + 12345;
            pPhase[i] = (((seed >>> 16) & 0xFF) / 255f) * (float) (Math.PI * 2.0);
            seed = seed * 1103515245 + 12345;
            pSize[i] = (0.85f + (((seed >>> 16) & 0xFF) / 255f) * 1.25f) * d;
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

            // Capture outer (and inner) contours for traveling neon comet traces.
            PathMeasure pm = new PathMeasure(digitPaths[i], false);
            int cIdx = 0;
            do {
                float len = pm.getLength();
                if (len > 4f * d && cIdx < 2) {
                    Path contour = new Path();
                    pm.getSegment(0f, len, contour, true);
                    contourMeasures[i][cIdx] = new PathMeasure(contour, false);
                    contourLengths[i][cIdx] = len;
                    cIdx++;
                }
            } while (pm.nextContour() && cIdx < 2);
            contourCounts[i] = cIdx;
        }

        float spanPad = 84f * d;
        bodyGradient = new LinearGradient(
                contentLeft - spanPad, contentTop,
                contentRight + spanPad, contentBottom,
                new int[]{0xFFFF7A18, 0xFFFFB240, 0xFFFFDE8A, 0xFF7BE8FF, 0xFF2EB4FF, 0xFF1E7AF0, 0xFF7BE8FF, 0xFFFFB240},
                new float[]{0f, 0.16f, 0.34f, 0.50f, 0.66f, 0.80f, 0.91f, 1f},
                Shader.TileMode.CLAMP);
        coreGradient = new LinearGradient(
                contentLeft - spanPad, contentTop,
                contentRight + spanPad, contentBottom,
                new int[]{0xFFFFE5B0, 0xFFFFFFFF, 0xFFCCF4FF, 0xFFFFFFFF, 0xFFFFE5B0},
                new float[]{0f, 0.32f, 0.52f, 0.72f, 1f},
                Shader.TileMode.CLAMP);
        guideGradient = new LinearGradient(
                contentLeft - 14f * d, 0f,
                contentRight + 14f * d, 0f,
                new int[]{0x00FFAA44, 0x62FFB85A, 0x4A7CE8FF, 0x6258CCFF, 0x0044AAFF},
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

        // 1. Visible sweeping amber -> cyan shimmer wave across digits.
        float sweep = (float) Math.sin(sec * 1.15) * (58f * d);
        shaderMatrix.setTranslate(sweep, 0f);
        bodyGradient.setLocalMatrix(shaderMatrix);
        coreGradient.setLocalMatrix(shaderMatrix);

        long dtMin = now - minuteChangeMs;
        float minuteBurst = (minuteChangeMs > 0L && dtMin < 650L)
                ? (1f - (dtMin / 650f)) * 0.6f : 0f;
        float breath = 0.68f + 0.32f * (0.5f + 0.5f * (float) Math.sin(sec * 2.1)) + minuteBurst;

        // 2. Architectural blueprint lines + counter-rotating radar arcs with orbiting nodes.
        float ext = 12f * d;
        c.drawLine(contentLeft - ext, contentTop - 1f * d, contentRight + ext, contentTop - 1f * d, guidePaint);
        c.drawLine(contentLeft - ext, ringCenterY, contentRight + ext, ringCenterY, guidePaint);
        c.drawLine(contentLeft - ext, contentBottom + 1f * d, contentRight + ext, contentBottom + 1f * d, guidePaint);
        c.drawLine(hourCenterX, contentTop - 9f * d, hourCenterX, contentBottom + 9f * d, guidePaint);
        c.drawLine(minCenterX, contentTop - 9f * d, minCenterX, contentBottom + 9f * d, guidePaint);

        float rOuter = (contentBottom - contentTop) * 0.78f;
        float rInner = (contentBottom - contentTop) * 0.60f;
        float rotA = (sec * 22f) % 360f;
        float rotB = -(sec * 16f) % 360f;

        arcPaint.setColor(0x88FFB44E);
        drawOrbitalRings(c, hourCenterX, ringCenterY, rOuter, rInner, rotA, rotB, 0xFFFFCA74);
        arcPaint.setColor(0x885CE1FF);
        drawOrbitalRings(c, minCenterX, ringCenterY, rOuter, rInner, rotB + 35f, rotA + 120f, 0xFF8CEEFF);

        // 3. Rising glowing dust sparkles drifting continuously upward.
        float spanW = Math.max(1f, getWidth());
        float spanH = Math.max(1f, getHeight());
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            float progress = (pYOffset[i] + sec * pRiseSpeed[i]) % 1f;
            float y = (1f - progress) * spanH;
            float x = pX[i] * spanW + (float) Math.sin(sec * 1.4 + pPhase[i]) * pWobble[i];
            float edgeFade = (float) Math.sin(progress * Math.PI);
            float twinkle = 0.45f + 0.55f * (0.5f + 0.5f * (float) Math.sin(sec * 3.0 + pPhase[i] * 2f));
            int alpha = Math.round(edgeFade * twinkle * 0xCC);
            int rgb = pX[i] < 0.5f ? 0x00FFC468 : 0x007CE8FF;
            dotPaint.setColor((alpha << 24) | rgb);
            c.drawCircle(x, y, pSize[i], dotPaint);
        }

        // 4. Minute-change vertical slide + crossfade (650ms).
        float enterT = minuteChangeMs > 0L && dtMin < 650L ? Math.max(0f, Math.min(1f, dtMin / 650f)) : 1f;
        if (enterT < 1f) {
            float outAlpha = (1f - enterT) * 0.72f;
            c.save();
            c.translate(0f, -enterT * 8f * d);
            drawContourPath(c, prevMinutePath, outAlpha * breath, outAlpha);
            c.restore();
        }

        // 5. Stacked multi-line glowing neon contour digits.
        float ease = 1f - (1f - enterT) * (1f - enterT);
        c.save();
        if (enterT < 1f) {
            c.translate(0f, (1f - ease) * 8f * d);
        }
        drawContourPath(c, combinedPath, breath * ease, ease);

        // 6. Bright glowing comet traces racing continuously around each digit contour!
        for (int i = 0; i < 4; i++) {
            boolean warm = i < 2;
            int glowColor = warm ? 0x99FFA838 : 0x994DD4FF;
            int coreColor = warm ? 0xFFFFF0C8 : 0xFFE6FAFF;
            int headColor = warm ? 0xFFFFE09E : 0xFFC2F3FF;
            traceGlow.setColor(glowColor);
            traceCore.setColor(coreColor);
            nodePaint.setColor(headColor);

            float speed = 0.24f; // ~4.2s per full loop
            int count = contourCounts[i];
            for (int k = 0; k < count; k++) {
                PathMeasure pm = contourMeasures[i][k];
                float len = contourLengths[i][k];
                if (pm == null || len <= 0f) continue;

                float headFrac = (sec * speed + i * 0.21f + k * 0.5f) % 1f;
                float segLen = Math.max(12f * d, len * 0.20f);
                float endDist = headFrac * len;
                float startDist = endDist - segLen;

                tracePath.reset();
                if (startDist >= 0f) {
                    pm.getSegment(startDist, endDist, tracePath, true);
                } else {
                    pm.getSegment(len + startDist, len, tracePath, true);
                    pm.getSegment(0f, endDist, tracePath, true);
                }
                c.drawPath(tracePath, traceGlow);
                c.drawPath(tracePath, traceCore);

                if (pm.getPosTan(endDist, tracePos, null)) {
                    nodePaint.setAlpha(0x70);
                    c.drawCircle(tracePos[0], tracePos[1], 4.2f * d, nodePaint);
                    nodePaint.setAlpha(0xFF);
                    c.drawCircle(tracePos[0], tracePos[1], 1.9f * d, nodePaint);
                }
            }
        }
        c.restore();

        // 7. Second-by-second heartbeat colon with expanding ripple rings.
        float secFrac = sec % 1f;
        float colonBeat = (float) Math.pow(1f - secFrac, 2.2);
        colonGlow.setAlpha(Math.round(0x36 + 0x5A * colonBeat));
        colonOuter.setAlpha(Math.round(0xCC + 0x33 * colonBeat));
        colonCore.setAlpha(Math.round(0xBB + 0x44 * colonBeat));

        float rippleR = colonRadius * (1.25f + secFrac * 1.45f);
        colonRipple.setColor((Math.round((1f - secFrac) * 0x99) << 24) | 0x00AEEFFF);
        for (float cy : new float[]{colonTopY, colonBottomY}) {
            c.drawCircle(colonCenterX, cy, rippleR, colonRipple);
            c.drawCircle(colonCenterX, cy, colonRadius, colonGlow);
            c.drawCircle(colonCenterX, cy, colonRadius, colonOuter);
            c.drawCircle(colonCenterX, cy, colonRadius * 0.72f, colonGap);
            c.drawCircle(colonCenterX, cy, colonRadius * 0.45f, colonCore);
        }
    }

    private void drawOrbitalRings(Canvas c, float cx, float cy,
                                  float rOuter, float rInner,
                                  float rotA, float rotB, int nodeColor) {
        arcRect.set(cx - rOuter, cy - rOuter, cx + rOuter, cy + rOuter);
        c.drawArc(arcRect, rotA, 78f, false, arcPaint);
        c.drawArc(arcRect, rotA + 180f, 64f, false, arcPaint);

        // Luminous tiny satellite dots riding the leading tips of the outer arcs.
        double rad1 = Math.toRadians(rotA + 78f);
        double rad2 = Math.toRadians(rotA + 244f);
        nodePaint.setColor((0x66 << 24) | (nodeColor & 0x00FFFFFF));
        c.drawCircle(cx + (float) Math.cos(rad1) * rOuter, cy + (float) Math.sin(rad1) * rOuter, 3.0f * d, nodePaint);
        c.drawCircle(cx + (float) Math.cos(rad2) * rOuter, cy + (float) Math.sin(rad2) * rOuter, 2.5f * d, nodePaint);
        nodePaint.setColor(nodeColor);
        c.drawCircle(cx + (float) Math.cos(rad1) * rOuter, cy + (float) Math.sin(rad1) * rOuter, 1.3f * d, nodePaint);
        c.drawCircle(cx + (float) Math.cos(rad2) * rOuter, cy + (float) Math.sin(rad2) * rOuter, 1.1f * d, nodePaint);

        arcRect.set(cx - rInner, cy - rInner, cx + rInner, cy + rInner);
        c.drawArc(arcRect, rotB + 45f, 110f, false, arcPaint);
    }

    private void drawContourPath(Canvas c, Path path, float glowFactor, float mainFactor) {
        bloomWide.setAlpha(Math.min(255, Math.round(0x28 * glowFactor)));
        bloomMid.setAlpha(Math.min(255, Math.round(0x4E * glowFactor)));
        tubeOuter.setAlpha(Math.min(255, Math.round(0xFA * mainFactor)));
        tubeGap.setAlpha(Math.min(255, Math.round(0xEE * mainFactor)));
        tubeCore.setAlpha(Math.min(255, Math.round(0xEB * mainFactor)));

        c.drawPath(path, bloomWide);
        c.drawPath(path, bloomMid);
        c.drawPath(path, tubeOuter);
        c.drawPath(path, tubeGap);
        c.drawPath(path, tubeCore);
    }
}
