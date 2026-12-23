package com.gathin.tvhome;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowManager;

/**
 * Live Friends Globe activity opened from Home's Screen Saver list.
 * Reuses the exact same interactive {@link FriendsGlobeScene} as {@link EarthDream}.
 */
public class EarthActivity extends Activity {

    private FriendsGlobeScene scene;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        scene = new FriendsGlobeScene(this, false);
        setContentView(scene.getRootView());
    }

    @Override
    protected void onStart() {
        super.onStart();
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
    public void onBackPressed() {
        if (scene == null || !scene.handleBack()) super.onBackPressed();
    }

    @Override
    protected void onStop() {
        if (scene != null) scene.stop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (scene != null) {
            scene.release();
            scene = null;
        }
        super.onDestroy();
    }
}
