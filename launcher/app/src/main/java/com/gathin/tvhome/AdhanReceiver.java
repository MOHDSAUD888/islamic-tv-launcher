package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.PowerManager;
import android.view.View;
import android.view.WindowManager;

/**
 * The azan alarm (Salah.schedule): opens AdhanActivity, or DuaActivity for Tahajjud, then sets the alarm for the next
 * prayer.
 */
public class AdhanReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {   // alarms are gone after a reboot: set the next
            if (ctx.getResources().getBoolean(R.bool.islamic_theme)) Salah.schedule(ctx);
            return;
        }
        long late = System.currentTimeMillis() - intent.getLongExtra("at", 0);
        int prayer = intent.getIntExtra("prayer", 0);
        // The five turn a TV in standby on (the user asked); Tahajjud, at night, plays only on a TV already on.
        // Nothing long after its time, as when an alarm was held back.
        if (late < 5 * 60_000 && (prayer != Salah.TAHAJJUD
                || ((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).isInteractive())) {
            // Fajr over the screensaver is the TV's On timer with nobody up: back to standby after it, too.
            boolean standby = !((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).isInteractive()
                    || (prayer == 0 && ClockDream.dreaming);
            wake(ctx);
            ctx.startActivity(new Intent(ctx, prayer == Salah.TAHAJJUD ? DuaActivity.class : AdhanActivity.class)
                    .putExtra("prayer", prayer)
                    .putExtra("standby", standby)   // the azan put it back when it plays to the end
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        Salah.schedule(ctx);
    }

    /**
     * A page opened under the screensaver stays hidden behind it, and this TV ignores ACQUIRE_CAUSES_WAKEUP. A window
     * that asks to turn the screen on wakes it out of the screensaver or standby (WindowManager does so while dreaming
     * or not interactive); an overlay is laid out at once, above it. The window is one clear pixel, gone after a few seconds.
     */
    @SuppressWarnings("deprecation")   // FLAG_TURN_SCREEN_ON: deprecated for activities, still what a window uses
    private static void wake(Context ctx) {
        WindowManager wm = ctx.getApplicationContext().getSystemService(WindowManager.class);
        View pixel = new View(ctx.getApplicationContext());
        try {
            wm.addView(pixel, new WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT));
            pixel.postDelayed(() -> wm.removeView(pixel), 5000);
        } catch (RuntimeException e) {   // no overlay permission: the page opens, the screensaver may hide it
            android.util.Log.w("AdhanReceiver", "cannot wake the screen", e);
        }
    }
}
