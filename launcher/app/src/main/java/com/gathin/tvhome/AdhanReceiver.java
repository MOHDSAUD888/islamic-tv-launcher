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

    /** Salah.schedule's retry while the time is not known (Waqt): ask the internet again. */
    static final String CHECK_TIME = "com.gathin.tvhome.CHECK_TIME";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent.getAction();
        // A reboot clears alarms; a clock that changed (the network's time after a power cut, a new time zone) or a
        // retry asks the internet too, then sets the next azan by the time all screens show.
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action) || CHECK_TIME.equals(action)) {
            if (!ctx.getResources().getBoolean(R.bool.islamic_theme)) return;
            Context app = ctx.getApplicationContext();
            Salah.schedule(app);
            Waqt.check(app, () -> Salah.schedule(app));
            return;
        }
        long late = Waqt.now(ctx) - intent.getLongExtra("at", 0);
        int prayer = intent.getIntExtra("prayer", 0);
        // The five turn a TV in standby on (the user asked); Tahajjud, at night, plays only on a TV already on.
        // Nothing long after its time, as when an alarm was held back, and nothing while the time is not known.
        if (Waqt.known(ctx) && late < 5 * 60_000 && late > -60_000 && (prayer != Salah.TAHAJJUD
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
