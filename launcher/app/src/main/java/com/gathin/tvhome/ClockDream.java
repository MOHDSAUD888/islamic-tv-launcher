package com.gathin.tvhome;

import android.service.dreams.DreamService;

/**
 * Screensaver: the launcher's thin clock and date on black, over a slow ambient glow (ClockScene).
 * No network, no images: cheap enough for a 1 GB TV. With islamic_theme, the masjid prayer board (MasjidBoard).
 */
public class ClockDream extends DreamService {

    private ClockScene scene;
    /** True while this screensaver shows: nobody is watching (AdhanReceiver, for Fajr after the TV's On timer). */
    static volatile boolean dreaming;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);   // any key wakes the TV back to where it was
        setFullscreen(true);
        if (getResources().getBoolean(R.bool.islamic_theme)) {
            setContentView(new MasjidBoard(this));
            Salah.schedule(this);
            return;
        }
        setScreenBright(false);
        setContentView(R.layout.dream_clock);
        ClockFormat.apply(getWindow().getDecorView(), Config.load(this).clockFormat);
        scene = new ClockScene(getWindow().getDecorView());
        scene.useHomeWallpaper(this);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        dreaming = true;
        if (scene != null) scene.start();
    }

    @Override
    public void onDreamingStopped() {
        dreaming = false;
        if (scene != null) scene.stop();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        if (scene != null) scene.stop();
        super.onDetachedFromWindow();
    }
}
