package com.gathin.tvhome;

import android.service.dreams.DreamService;

/**
 * Screensaver: the Live Satellite view (SatelliteScene), Zoom Earth style. Not interactive, so any key wakes the
 * TV; the Map Layers menu shows which layers are on, as picked in the Live Satellite app (SatelliteActivity).
 */
public class SatelliteDream extends DreamService {

    private SatelliteScene scene;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(false);
        setContentView(R.layout.dream_satellite);
        scene = new SatelliteScene(this, getWindow().getDecorView(), false);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        scene.start();
    }

    @Override
    public void onDreamingStopped() {
        scene.stop();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        if (scene != null) scene.stop();
        super.onDetachedFromWindow();
    }
}
