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

    private static final String FRAGMENT_SHADER =
            "precision highp float;\n" +
            "uniform vec2 uRes;\n" +
            "uniform vec2 uGlobeCenter;\n" +
            "uniform float uRadius;\n" +
            "uniform vec3 uCamC;\n" +
            "uniform vec3 uCamE;\n" +
            "uniform vec3 uCamN;\n" +
            "uniform vec3 uSunDir;\n" +
            "uniform sampler2D uDayTex;\n" +
            "uniform sampler2D uNightTex;\n" +
            "float hash21(vec2 p) {\n" +
            "    p = fract(p * vec2(123.34, 456.21));\n" +
            "    p += dot(p, p + 45.32);\n" +
            "    return fract(p.x * p.y);\n" +
            "}\n" +
            "void main() {\n" +
            "    vec2 px = vec2(gl_FragCoord.x, uRes.y - gl_FragCoord.y);\n" +
            "    float sy = clamp(px.y / max(1.0, uRes.y), 0.0, 1.0);\n" +
            "    vec3 col = mix(vec3(0.008, 0.016, 0.043), vec3(0.039, 0.082, 0.188), sy);\n" +
            "    vec2 grid = floor(px * 0.055);\n" +
            "    float h = hash21(grid);\n" +
            "    if (h > 0.985) {\n" +
            "        vec2 d = fract(px * 0.055) - vec2(0.5);\n" +
            "        float star = smoothstep(0.16, 0.02, length(d)) * (0.25 + 0.75 * fract(h * 113.0));\n" +
            "        col += vec3(star);\n" +
            "    }\n" +
            "    float u = (px.x - uGlobeCenter.x) / uRadius;\n" +
            "    float v = (uGlobeCenter.y - px.y) / uRadius;\n" +
            "    float rho2 = u * u + v * v;\n" +
            "    float rho = sqrt(rho2);\n" +
            "    if (rho < 1.16 && rho2 >= 0.98) {\n" +
            "        float halo = smoothstep(1.16, 1.0, rho) * 0.40;\n" +
            "        col = mix(col, vec3(0.310, 0.608, 1.0), halo);\n" +
            "    }\n" +
            "    if (rho2 < 1.0) {\n" +
            "        float w = sqrt(max(0.0, 1.0 - rho2));\n" +
            "        vec3 p = u * uCamE + v * uCamN + w * uCamC;\n" +
            "        float lat = asin(clamp(p.z, -1.0, 1.0));\n" +
            "        float lon = atan(p.y, p.x);\n" +
            "        float uTex = fract(0.5 + lon / 6.28318530718);\n" +
            "        float vTex = clamp(0.5 - lat / 3.14159265359, 0.001, 0.999);\n" +
            "        vec3 dc = texture2D(uDayTex, vec2(uTex, vTex)).rgb;\n" +
            "        vec3 nc = texture2D(uNightTex, vec2(uTex, vTex)).rgb;\n" +
            "        float cosSun = dot(p, uSunDir);\n" +
            "        float d = smoothstep(-0.06, 0.10, cosSun);\n" +
            "        float light = 0.45 + 0.75 * max(0.0, cosSun);\n" +
            "        vec3 dayCol = dc * light;\n" +
            "        float lum = dot(nc, vec3(0.30, 0.59, 0.11));\n" +
            "        float glow = min(1.0, lum * 1.6);\n" +
            "        vec3 nightCol = vec3(6.0 / 255.0 + glow, 10.0 / 255.0 + glow * (196.0 / 255.0), 26.0 / 255.0 + glow * (120.0 / 255.0));\n" +
            "        vec3 earthCol = mix(nightCol, dayCol, d);\n" +
            "        float twDiff = cosSun - 0.01;\n" +
            "        float tw = exp(-(twDiff * twDiff) / 0.0016) * 0.28;\n" +
            "        earthCol.r += (1.0 - earthCol.r) * tw * 0.9;\n" +
            "        earthCol.g += (140.0 / 255.0 - earthCol.g) * tw * 0.6;\n" +
            "        earthCol.b *= (1.0 - tw * 0.6);\n" +
            "        float haze = rho2 * rho2 * (0.2 + 0.4 * d);\n" +
            "        earthCol = mix(earthCol, vec3(110.0 / 255.0, 170.0 / 255.0, 1.0), haze);\n" +
            "        float edgeAlpha = smoothstep(1.0, 0.985, rho2);\n" +
            "        col = mix(col, earthCol, edgeAlpha);\n" +
            "    }\n" +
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
            int uDayTex = GLES20.glGetUniformLocation(program, "uDayTex");
            int uNightTex = GLES20.glGetUniformLocation(program, "uNightTex");

            try {
                while (!stopRequested) {
                    int w, h;
                    double lat, lon;
                    float z;
                    long now;
                    synchronized (renderLock) {
                        while (!stopRequested && (paused || !dirty || viewWidth <= 0 || viewHeight <= 0)) {
                            renderLock.wait(250);
                        }
                        if (stopRequested) break;
                        dirty = false;
                        w = viewWidth;
                        h = viewHeight;
                        lat = centerLat;
                        lon = centerLon;
                        z = zoom;
                        now = utcMillis;
                    }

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
