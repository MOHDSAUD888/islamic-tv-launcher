package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.SurfaceTexture;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.AttributeSet;
import android.view.TextureView;

import androidx.annotation.NonNull;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.egl.EGLSurface;

/**
 * Hardware-accelerated OpenGL ES 2.0 globe renderer in a {@link TextureView} that renders the exact
 * {@link Earth} camera basis {@code (C, E, N)}, solar terminator, city lights, and space backdrop at 60fps
 * during smooth zoom/fly-to transitions and sleeps when idle.
 */
final class GlobeTextureView extends TextureView implements TextureView.SurfaceTextureListener {

    static final float CENTER_X_FRACTION = 0.65f;
    static final float CENTER_Y_FRACTION = 0.465f;
    static final float BASE_DIAMETER_FRACTION = 0.68f;

    private static final String VERTEX_SHADER =
            "attribute vec2 aPos;\n" +
            "void main() {\n" +
            "    gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "}\n";

    private static final long AMBIENT_FRAME_MS = 33L; // ~30 fps ambient shader animation

    private static final String FRAGMENT_SHADER =
            "precision highp float;\n" +
            "uniform vec2 uRes;\n" +
            "uniform vec2 uGlobeCenter;\n" +
            "uniform float uRadius;\n" +
            "uniform vec3 uCamC;\n" +
            "uniform vec3 uCamE;\n" +
            "uniform vec3 uCamN;\n" +
            "uniform vec3 uSunDir;\n" +
            "uniform float uTime;\n" +
            "uniform sampler2D uDayTex;\n" +
            "uniform sampler2D uNightTex;\n" +
            "const float PI = 3.14159265359;\n" +
            "const float TAU = 6.28318530718;\n" +
            "float hash21(vec2 p) {\n" +
            "    p = fract(p * vec2(123.34, 456.21));\n" +
            "    p += dot(p, p + 45.32);\n" +
            "    return fract(p.x * p.y);\n" +
            "}\n" +
            "// Evaluates one tilted orbital ellipse ring + riding satellite dot + tail.\n" +
            "// Returns vec2(intensity, frontMask) where frontMask=1 means in front of Earth.\n" +
            "vec2 orbitRing(vec2 uv, float tiltRad, float a, float b, float speed, float phase, float dir) {\n" +
            "    float ct = cos(tiltRad);\n" +
            "    float st = sin(tiltRad);\n" +
            "    vec2 q = vec2(uv.x * ct + uv.y * st, -uv.x * st + uv.y * ct);\n" +
            "    float ell = sqrt((q.x * q.x) / (a * a) + (q.y * q.y) / (b * b));\n" +
            "    float line = smoothstep(0.015, 0.002, abs(ell - 1.0));\n" +
            "    float front = q.y < 0.0 ? 1.0 : 0.0;\n" +
            "    float ang = atan(q.y / b, q.x / a);\n" +
            "    float satAng = mod(uTime * speed * dir + phase, TAU);\n" +
            "    if (satAng > PI) satAng -= TAU;\n" +
            "    float diff = mod((satAng - ang) * dir + TAU, TAU);\n" +
            "    float tail = exp(-diff * 3.8) * smoothstep(1.3, 0.0, diff);\n" +
            "    vec2 satPos = vec2(cos(satAng) * a, sin(satAng) * b);\n" +
            "    float dSat = length(q - satPos);\n" +
            "    float satGlow = smoothstep(0.060, 0.0, dSat) * 0.85;\n" +
            "    float satCore = smoothstep(0.019, 0.005, dSat) * 1.4;\n" +
            "    float ringVal = line * (0.20 + 0.65 * tail) + satGlow + satCore;\n" +
            "    return vec2(ringVal, front);\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 px = vec2(gl_FragCoord.x, uRes.y - gl_FragCoord.y);\n" +
            "    float sy = clamp(px.y / max(1.0, uRes.y), 0.0, 1.0);\n" +
            "    vec3 col = mix(vec3(0.008, 0.016, 0.043), vec3(0.039, 0.082, 0.188), sy);\n" +
            "    // 1. Twinkling starfield.\n" +
            "    vec2 starUv = px * 0.055;\n" +
            "    vec2 grid = floor(starUv);\n" +
            "    float h = hash21(grid);\n" +
            "    if (h > 0.983) {\n" +
            "        vec2 d = fract(starUv) - vec2(0.5);\n" +
            "        float baseStar = smoothstep(0.16, 0.02, length(d)) * (0.25 + 0.75 * fract(h * 113.0));\n" +
            "        float twFreq = 0.8 + fract(h * 37.0) * 2.6;\n" +
            "        float twPhase = fract(h * 71.0) * TAU;\n" +
            "        float twinkle = 0.45 + 0.55 * sin(uTime * twFreq + twPhase);\n" +
            "        vec3 starTint = mix(vec3(0.85, 0.93, 1.0), vec3(1.0, 0.92, 0.78), fract(h * 19.0));\n" +
            "        col += starTint * baseStar * twinkle;\n" +
            "    }\n" +
            "    // Rare diagonal shooting star every ~9 seconds.\n" +
            "    float sCycle = floor(uTime / 9.0);\n" +
            "    float sT = fract(uTime / 9.0);\n" +
            "    if (sT < 0.14) {\n" +
            "        float sp = sT / 0.14;\n" +
            "        float sx0 = 0.18 + 0.48 * hash21(vec2(sCycle, 3.7));\n" +
            "        float sy0 = 0.05 + 0.25 * hash21(vec2(sCycle, 9.1));\n" +
            "        vec2 head = vec2((sx0 + sp * 0.34) * uRes.x, (sy0 + sp * 0.20) * uRes.y);\n" +
            "        vec2 dir = normalize(vec2(0.34 * uRes.x, 0.20 * uRes.y));\n" +
            "        vec2 rel = px - head;\n" +
            "        float along = dot(rel, -dir);\n" +
            "        float perp = abs(dot(rel, vec2(-dir.y, dir.x)));\n" +
            "        float tailLen = 115.0;\n" +
            "        if (along > -6.0 && along < tailLen) {\n" +
            "            float fade = sin(sp * PI) * (1.0 - smoothstep(0.0, tailLen, max(0.0, along)));\n" +
            "            float streak = smoothstep(2.2, 0.2, perp) * fade;\n" +
            "            float headDot = smoothstep(4.2, 0.0, length(rel)) * sin(sp * PI);\n" +
            "            col += vec3(0.85, 0.95, 1.0) * (streak * 0.72 + headDot * 0.95);\n" +
            "        }\n" +
            "    }\n" +
            "    float u = (px.x - uGlobeCenter.x) / uRadius;\n" +
            "    float v = (uGlobeCenter.y - px.y) / uRadius;\n" +
            "    float rho2 = u * u + v * v;\n" +
            "    float rho = sqrt(rho2);\n" +
            "    vec2 orbUv = vec2(u, -v);\n" +
            "    vec2 ringCyan = orbitRing(orbUv, -0.40, 1.24, 0.34, 0.42, 0.5, 1.0);\n" +
            "    vec2 ringAmber = orbitRing(orbUv, 0.32, 1.35, 0.25, 0.28, 2.4, -1.0);\n" +
            "    vec3 cyanCol = vec3(0.36, 0.88, 1.0);\n" +
            "    vec3 amberCol = vec3(1.0, 0.71, 0.31);\n" +
            "    // Back halves of orbital rings (occluded naturally behind Earth).\n" +
            "    if (ringCyan.y < 0.5) col += cyanCol * ringCyan.x * 0.55;\n" +
            "    if (ringAmber.y < 0.5) col += amberCol * ringAmber.x * 0.52;\n" +
            "    // 2. Breathing atmosphere halo.\n" +
            "    float haloReach = 1.16 + 0.028 * sin(uTime * 1.15);\n" +
            "    if (rho < haloReach && rho2 >= 0.97) {\n" +
            "        float hBreath = 0.36 + 0.11 * sin(uTime * 1.15);\n" +
            "        float rimAng = atan(v, u);\n" +
            "        float rimWave = 0.82 + 0.18 * sin(rimAng * 2.0 - uTime * 0.9);\n" +
            "        float halo = smoothstep(haloReach, 1.0, rho) * hBreath * rimWave;\n" +
            "        vec3 haloCol = mix(vec3(0.28, 0.60, 1.0), vec3(0.38, 0.86, 1.0), 0.5 + 0.5 * sin(rimAng - uTime * 0.6));\n" +
            "        col = mix(col, haloCol, halo);\n" +
            "    }\n" +
            "    if (rho2 < 1.0) {\n" +
            "        float w = sqrt(max(0.0, 1.0 - rho2));\n" +
            "        vec3 p = u * uCamE + v * uCamN + w * uCamC;\n" +
            "        float lat = asin(clamp(p.z, -1.0, 1.0));\n" +
            "        float lon = atan(p.y, p.x);\n" +
            "        float uTex = fract(0.5 + lon / TAU);\n" +
            "        float vTex = clamp(0.5 - lat / PI, 0.001, 0.999);\n" +
            "        vec3 dc = texture2D(uDayTex, vec2(uTex, vTex)).rgb;\n" +
            "        vec3 nc = texture2D(uNightTex, vec2(uTex, vTex)).rgb;\n" +
            "        float cosSun = dot(p, uSunDir);\n" +
            "        float d = smoothstep(-0.06, 0.10, cosSun);\n" +
            "        float light = 0.45 + 0.75 * max(0.0, cosSun);\n" +
            "        vec3 dayCol = dc * light;\n" +
            "        // 3. Shimmering night city lights.\n" +
            "        float lum = dot(nc, vec3(0.30, 0.59, 0.11));\n" +
            "        float citySeed = hash21(floor(vec2(uTex, vTex) * 280.0));\n" +
            "        float cityShimmer = 0.74 + 0.34 * sin(uTime * (1.8 + citySeed * 2.4) + citySeed * TAU);\n" +
            "        float glow = min(1.0, lum * 1.65) * cityShimmer;\n" +
            "        vec3 nightCol = vec3(6.0 / 255.0 + glow, 10.0 / 255.0 + glow * (196.0 / 255.0), 26.0 / 255.0 + glow * (120.0 / 255.0));\n" +
            "        vec3 earthCol = mix(nightCol, dayCol, d);\n" +
            "        // Softly pulsing sunset terminator band.\n" +
            "        float twDiff = cosSun - 0.01;\n" +
            "        float twPulse = 0.28 + 0.08 * sin(uTime * 0.95 + lat * 5.0);\n" +
            "        float tw = exp(-(twDiff * twDiff) / 0.0016) * twPulse;\n" +
            "        earthCol.r += (1.0 - earthCol.r) * tw * 0.9;\n" +
            "        earthCol.g += (140.0 / 255.0 - earthCol.g) * tw * 0.6;\n" +
            "        earthCol.b *= (1.0 - tw * 0.6);\n" +
            "        float haze = rho2 * rho2 * (0.2 + 0.4 * d + 0.04 * sin(uTime * 1.15));\n" +
            "        earthCol = mix(earthCol, vec3(110.0 / 255.0, 170.0 / 255.0, 1.0), haze);\n" +
            "        float edgeAlpha = smoothstep(1.0, 0.985, rho2);\n" +
            "        col = mix(col, earthCol, edgeAlpha);\n" +
            "    }\n" +
            "    // 4. Front halves of orbital rings + glowing satellite dots.\n" +
            "    if (ringCyan.y >= 0.5) col += cyanCol * ringCyan.x * 0.78;\n" +
            "    if (ringAmber.y >= 0.5) col += amberCol * ringAmber.x * 0.75;\n" +
            "    float topCorner = smoothstep(uRes.y * 0.42, 0.0, px.y) * smoothstep(uRes.x * 0.55, 0.0, px.x);\n" +
            "    col *= (1.0 - 0.48 * topCorner);\n" +
            "    float dockShade = smoothstep(uRes.y * 0.60, uRes.y, px.y);\n" +
            "    col *= (1.0 - 0.32 * dockShade);\n" +
            "    gl_FragColor = vec4(col, 1.0);\n" +
            "}\n";

    private final Object renderLock = new Object();
    private double centerLat;
    private double centerLon;
    private float zoom = 1.0f;
    private long utcMillis = System.currentTimeMillis();
    private int viewWidth;
    private int viewHeight;
    private boolean dirty = true;
    private boolean paused = false;
    private RenderThread thread;

    GlobeTextureView(Context context) {
        this(context, null);
    }

    GlobeTextureView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOpaque(true);
        setSurfaceTextureListener(this);
    }

    void setCamera(double lat, double lon, float zoom, long utcMillis) {
        synchronized (renderLock) {
            this.centerLat = lat;
            this.centerLon = lon;
            this.zoom = Math.max(1.0f, zoom);
            this.utcMillis = utcMillis;
            this.dirty = true;
            renderLock.notifyAll();
        }
    }

    void requestRenderFrame() {
        synchronized (renderLock) {
            dirty = true;
            renderLock.notifyAll();
        }
    }

    void onResumeRender() {
        synchronized (renderLock) {
            paused = false;
            dirty = true;
            renderLock.notifyAll();
        }
    }

    void onPauseRender() {
        synchronized (renderLock) {
            paused = true;
            renderLock.notifyAll();
        }
    }

    void release() {
        RenderThread t;
        synchronized (renderLock) {
            t = thread;
            thread = null;
            if (t != null) t.requestStop();
            renderLock.notifyAll();
        }
        if (t != null) {
            try {
                t.join(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surface, int width, int height) {
        synchronized (renderLock) {
            viewWidth = width;
            viewHeight = height;
            dirty = true;
            if (thread == null) {
                thread = new RenderThread(getContext().getApplicationContext(), surface);
                thread.start();
            }
            renderLock.notifyAll();
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surface, int width, int height) {
        synchronized (renderLock) {
            viewWidth = width;
            viewHeight = height;
            dirty = true;
            renderLock.notifyAll();
        }
    }

    @Override
    public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surface) {
        release();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surface) {
    }

    private final class RenderThread extends Thread {
        private final Context appContext;
        private final SurfaceTexture surfaceTexture;
        private volatile boolean stopRequested;

        RenderThread(Context appContext, SurfaceTexture surfaceTexture) {
            super("GlobeGLThread");
            this.appContext = appContext;
            this.surfaceTexture = surfaceTexture;
        }

        void requestStop() {
            stopRequested = true;
        }

        @Override
        public void run() {
            EGL10 egl = (EGL10) EGLContext.getEGL();
            EGLDisplay display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
            if (display == EGL10.EGL_NO_DISPLAY) return;
            int[] version = new int[2];
            if (!egl.eglInitialize(display, version)) return;

            int[] configSpec = {
                    EGL10.EGL_RENDERABLE_TYPE, 4,
                    EGL10.EGL_RED_SIZE, 8,
                    EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] numConfigs = new int[1];
            if (!egl.eglChooseConfig(display, configSpec, configs, 1, numConfigs) || numConfigs[0] == 0) {
                egl.eglTerminate(display);
                return;
            }
            EGLConfig config = configs[0];
            int[] ctxAttrs = {0x3098, 2, EGL10.EGL_NONE};
            EGLContext context = egl.eglCreateContext(display, config, EGL10.EGL_NO_CONTEXT, ctxAttrs);
            EGLSurface surface = egl.eglCreateWindowSurface(display, config, surfaceTexture, null);
            if (context == null || context == EGL10.EGL_NO_CONTEXT
                    || surface == null || surface == EGL10.EGL_NO_SURFACE) {
                if (surface != null) egl.eglDestroySurface(display, surface);
                if (context != null) egl.eglDestroyContext(display, context);
                egl.eglTerminate(display);
                return;
            }
            egl.eglMakeCurrent(display, surface, surface, context);

            int program = buildProgram();
            int dayTex = loadTexture("earth/day.jpg");
            int nightTex = loadTexture("earth/night.jpg");
            FloatBuffer quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            quad.put(new float[]{-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f}).position(0);

            int aPos = GLES20.glGetAttribLocation(program, "aPos");
            int uRes = GLES20.glGetUniformLocation(program, "uRes");
            int uCenter = GLES20.glGetUniformLocation(program, "uGlobeCenter");
            int uRadius = GLES20.glGetUniformLocation(program, "uRadius");
            int uCamC = GLES20.glGetUniformLocation(program, "uCamC");
            int uCamE = GLES20.glGetUniformLocation(program, "uCamE");
            int uCamN = GLES20.glGetUniformLocation(program, "uCamN");
            int uSunDir = GLES20.glGetUniformLocation(program, "uSunDir");
            int uTime = GLES20.glGetUniformLocation(program, "uTime");
            int uDayTex = GLES20.glGetUniformLocation(program, "uDayTex");
            int uNightTex = GLES20.glGetUniformLocation(program, "uNightTex");
            long shaderStartMs = android.os.SystemClock.uptimeMillis();
            long lastRenderMs = 0L;

            try {
                while (!stopRequested) {
                    int w, h;
                    double lat, lon;
                    float z;
                    long now;
                    synchronized (renderLock) {
                        while (!stopRequested && (paused || viewWidth <= 0 || viewHeight <= 0)) {
                            renderLock.wait(250);
                        }
                        if (stopRequested) break;
                        if (!dirty) {
                            long elapsed = android.os.SystemClock.uptimeMillis() - lastRenderMs;
                            long waitMs = AMBIENT_FRAME_MS - elapsed;
                            if (waitMs > 0L) {
                                renderLock.wait(waitMs);
                                if (stopRequested || paused) continue;
                            }
                        }
                        dirty = false;
                        w = viewWidth;
                        h = viewHeight;
                        lat = centerLat;
                        lon = centerLon;
                        z = zoom;
                        now = utcMillis;
                    }
                    lastRenderMs = android.os.SystemClock.uptimeMillis();
                    float animSec = ((lastRenderMs - shaderStartMs) % 3_600_000L) / 1000.0f;

                    GLES20.glViewport(0, 0, w, h);
                    GLES20.glUseProgram(program);

                    double phi = Math.toRadians(lat), lam = Math.toRadians(lon);
                    float cx = (float) (Math.cos(phi) * Math.cos(lam));
                    float cy = (float) (Math.cos(phi) * Math.sin(lam));
                    float cz = (float) Math.sin(phi);
                    float ex = (float) (-Math.sin(lam));
                    float ey = (float) Math.cos(lam);
                    float nx = (float) (-Math.sin(phi) * Math.cos(lam));
                    float ny = (float) (-Math.sin(phi) * Math.sin(lam));
                    float nz = (float) Math.cos(phi);
                    double[] sun = Earth.sunVector(now);

                    GLES20.glUniform2f(uRes, w, h);
                    GLES20.glUniform2f(uCenter, w * CENTER_X_FRACTION, h * CENTER_Y_FRACTION);
                    GLES20.glUniform1f(uRadius, h * BASE_DIAMETER_FRACTION * 0.5f * z);
                    GLES20.glUniform3f(uCamC, cx, cy, cz);
                    GLES20.glUniform3f(uCamE, ex, ey, 0f);
                    GLES20.glUniform3f(uCamN, nx, ny, nz);
                    GLES20.glUniform3f(uSunDir, (float) sun[0], (float) sun[1], (float) sun[2]);
                    GLES20.glUniform1f(uTime, animSec);

                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, dayTex);
                    GLES20.glUniform1i(uDayTex, 0);

                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, nightTex);
                    GLES20.glUniform1i(uNightTex, 1);

                    GLES20.glEnableVertexAttribArray(aPos);
                    GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad);
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
                    GLES20.glDisableVertexAttribArray(aPos);

                    egl.eglSwapBuffers(display, surface);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                if (dayTex != 0) GLES20.glDeleteTextures(1, new int[]{dayTex}, 0);
                if (nightTex != 0) GLES20.glDeleteTextures(1, new int[]{nightTex}, 0);
                if (program != 0) GLES20.glDeleteProgram(program);
                egl.eglMakeCurrent(display, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT);
                egl.eglDestroySurface(display, surface);
                egl.eglDestroyContext(display, context);
                egl.eglTerminate(display);
            }
        }

        private int loadTexture(String asset) {
            int[] ids = new int[1];
            GLES20.glGenTextures(1, ids, 0);
            int id = ids[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            try (InputStream in = appContext.getAssets().open(asset)) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bmp = BitmapFactory.decodeStream(in, null, o);
                if (bmp != null) {
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
                    bmp.recycle();
                }
            } catch (Exception ignored) {
            }
            return id;
        }

        private int buildProgram() {
            int vs = compile(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
            int fs = compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
            int prog = GLES20.glCreateProgram();
            GLES20.glAttachShader(prog, vs);
            GLES20.glAttachShader(prog, fs);
            GLES20.glLinkProgram(prog);
            GLES20.glDeleteShader(vs);
            GLES20.glDeleteShader(fs);
            return prog;
        }

        private int compile(int type, String src) {
            int shader = GLES20.glCreateShader(type);
            GLES20.glShaderSource(shader, src);
            GLES20.glCompileShader(shader);
            return shader;
        }
    }
}
