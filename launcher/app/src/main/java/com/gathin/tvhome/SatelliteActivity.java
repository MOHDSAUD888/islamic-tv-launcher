package com.gathin.tvhome;

import android.app.Activity;
import android.os.Bundle;
import android.view.WindowManager;

/**
 * The Live Satellite app, opened from Home's Satellite pill: the same view as the screensaver (SatelliteScene),
 * with the Map Layers menu taking the remote. Up and Down move through the layers, OK switches one, Back closes.
 * The choice is kept, so the screensaver shows the same layers.
 */
public class SatelliteActivity extends Activity {

    private SatelliteScene scene;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // The map is for watching: keep the screen on while it is open.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.dream_satellite);
        scene = new SatelliteScene(this, getWindow().getDecorView(), true);
    }

    @Override
    protected void onStart() {
        super.onStart();
        scene.start();
    }

    @Override
    public void onBackPressed() {
        if (!scene.handleBack()) super.onBackPressed();
    }

    @Override
    protected void onStop() {
        scene.stop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        // The loop's pictures go now rather than at the next collection: about 22 MB on a TV with little to spare.
        if (scene != null) scene.release();
        super.onDestroy();
    }
}
