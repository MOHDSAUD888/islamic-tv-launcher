package com.gathin.tvhome;

import android.service.dreams.DreamService;
import android.view.KeyEvent;

/**
 * Interactive Live 3D Friends Globe screensaver powered by {@link FriendsGlobeScene}.
 */
public class EarthDream extends DreamService {

    private FriendsGlobeScene scene;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(true);
        setFullscreen(true);
        setScreenBright(true);
        scene = new FriendsGlobeScene(this, true);
        setContentView(scene.getRootView());
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        if (scene != null) scene.start();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (scene != null && scene.handleKeyEvent(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onDreamingStopped() {
        if (scene != null) scene.stop();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        if (scene != null) {
            scene.release();
            scene = null;
        }
        super.onDetachedFromWindow();
    }
}
