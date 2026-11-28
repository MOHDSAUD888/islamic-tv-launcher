package com.gathin.tvhome;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

/**
 * Screensaver: the Live Satellite view (SatelliteScene), Zoom Earth style. Interactive: the arrows move between the
 * round buttons and their popups (Map Layers; Move & Zoom with the joystick), OK opens a popup, switches a layer,
 * zooms or takes the joystick, Back lets go or closes the popup and then the screensaver, and OK pressed twice
 * quickly goes straight to Home.
 */
public class SatelliteDream extends DreamService {

    /** Two OK presses closer than this are a double press. */
    private static final long DOUBLE_PRESS_MS = 350;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SatelliteScene scene;
    /** A first OK press waiting to see whether a second follows. */
    private boolean okPending;

    private final Runnable singlePress = () -> {
        okPending = false;
        View focused = getWindow().getCurrentFocus();
        if (focused != null) focused.performClick();
    };

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(true);
        setFullscreen(true);
        setScreenBright(false);
        setContentView(R.layout.dream_satellite);
        scene = new SatelliteScene(this, getWindow().getDecorView(), true);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        BackgroundApps.trim(this);
        if (scene != null) scene.start();
    }

    @Override
    public void onDreamingStopped() {
        handler.removeCallbacks(singlePress);
        // The window can go first (Home pressed), and with it the scene.
        if (scene != null) scene.stop();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        handler.removeCallbacks(singlePress);
        if (scene != null) {
            scene.release();
            scene = null;
        }
        // Android 11 keeps this service and its window after the screensaver has ended (SatelliteScene.release):
        // without its views the window that stays behind holds nothing worth the memory. The views are already
        // detached here, so taking them out draws and animates nothing.
        Window window = getWindow();
        View content = window == null ? null : window.getDecorView().findViewById(android.R.id.content);
        if (content instanceof ViewGroup) ((ViewGroup) content).removeAllViews();
        super.onDetachedFromWindow();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (okPending) {
                    handler.removeCallbacks(singlePress);
                    okPending = false;
                    goHome();
                } else {
                    okPending = true;
                    handler.postDelayed(singlePress, DOUBLE_PRESS_MS);
                }
            }
            return true;
        }
        // Back closes the popup first; with it closed, DreamService's own Back ends the screensaver.
        if (key == KeyEvent.KEYCODE_BACK && scene != null && scene.wantsBack()) {
            if (event.getAction() == KeyEvent.ACTION_UP) scene.handleBack();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** Ends the screensaver on Home, whatever was on screen before it started. */
    private void goHome() {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setPackage(getPackageName()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
            // waking up still shows what was there
        }
        wakeUp();
    }
}
