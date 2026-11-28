package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

/**
 * Tahajjud: the Prophet's ﷺ night prayer supplication (Sahih al-Bukhari, from Ibn Abbas) part by part, in
 * Arabic with its Urdu meaning, over a night sky, while the family's recording of it plays from AUDIO. Opened by the
 * Tahajjud alarm (Salah.schedule) or from the Masjid Times screen; Back stops it.
 */
public class DuaActivity extends Activity {

    /** The recording, kept on the TV only, outside the azan list. */
    static final File AUDIO = new File(Salah.AZAN_DIR, "Dua/Tahajjud.ogg");

    /** The parts as the recording recites them (the narration with "nur" first), its words written as heard. */
    private static final String[] ARABIC = {
            "اللَّهُمَّ لَكَ الْحَمْدُ، أَنْتَ نُورُ السَّمَاوَاتِ وَالْأَرْضِ وَمَنْ فِيهِنَّ",
            "وَلَكَ الْحَمْدُ، أَنْتَ قَيِّمُ السَّمَاوَاتِ وَالْأَرْضِ وَمَنْ فِيهِنَّ",
            "وَلَكَ الْحَمْدُ، أَنْتَ الْحَقُّ، وَوَعْدُكَ الْحَقُّ، وَقَوْلُكَ الْحَقُّ",
            "وَلِقَاؤُكَ حَقٌّ، وَالْجَنَّةُ حَقٌّ، وَالنَّارُ حَقٌّ، وَالسَّاعَةُ حَقٌّ",
            "وَالنَّبِيُّونَ حَقٌّ، وَمُحَمَّدٌ ﷺ حَقٌّ",
            "اللَّهُمَّ لَكَ أَسْلَمْتُ، وَعَلَيْكَ تَوَكَّلْتُ، وَبِكَ آمَنْتُ",
            "وَإِلَيْكَ أَنَبْتُ، وَبِكَ خَاصَمْتُ، وَإِلَيْكَ حَاكَمْتُ",
            "فَاغْفِرْ لِي مَا قَدَّمْتُ وَمَا أَخَّرْتُ، وَمَا أَسْرَرْتُ وَمَا أَعْلَنْتُ",
            "أَنْتَ الْمُقَدِّمُ وَأَنْتَ الْمُؤَخِّرُ، لَا إِلَهَ إِلَّا أَنْتَ",
    };
    private static final String[] URDU = {
            "اے اللہ! تمام تعریفیں تیرے ہی لیے ہیں، تو آسمانوں، زمین اور ان میں رہنے والوں کا نور ہے۔",
            "اور تیرے ہی لیے تعریف ہے، تو آسمانوں، زمین اور ان میں رہنے والوں کو قائم رکھنے والا ہے۔",
            "اور تیرے ہی لیے تعریف ہے، تو حق ہے، تیرا وعدہ حق ہے اور تیری بات حق ہے۔",
            "تجھ سے ملنا حق ہے، جنت حق ہے، دوزخ حق ہے اور قیامت حق ہے۔",
            "انبیاء حق ہیں اور محمد ﷺ حق ہیں۔",
            "اے اللہ! میں تیرا فرمانبردار ہوا، تجھ پر بھروسہ کیا اور تجھ پر ایمان لایا۔",
            "تیری طرف رجوع کیا، تیری مدد سے جھگڑا کیا اور تجھی کو فیصلہ کرنے والا بنایا۔",
            "پس میرے اگلے اور پچھلے، چھپے اور کھلے سب گناہ معاف فرما دے۔",
            "تو ہی آگے کرنے والا اور تو ہی پیچھے کرنے والا ہے، تیرے سوا کوئی معبود نہیں۔",
    };

    /** One recitation's length and where each part starts in it; the recording may repeat it. */
    private int periodMs = 0;
    private int[] starts = new int[ARABIC.length];
    private TextView arabic, urdu, count;
    private final Runnable follow = this::follow;
    private int shown = -1;
    private MediaPlayer player;
    private AudioManager audio;
    private AudioFocusRequest focus;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setBackground(AdhanActivity.photo(this, R.drawable.azan_tahajjud, 0.5f));
        double at = Salah.nextTahajjud(this, java.util.Calendar.getInstance());
        page.addView(AdhanActivity.header(this, "التهجد", "TAHAJJUD", "Dua  ·  " + Dashboard.clock(at)));
        LinearLayout side = AdhanActivity.textSide(this, page);   // the words on the left, the masjid on the right
        line(side, "Nafl 2 to 12 rakat (8 is common), in twos   ·   No Farz", 15, 0xE6FFFFFF, R.string.font_regular)
                .setPadding(0, dp(10), 0, dp(4));
        count = line(side, "", 13, 0x99FFFFFF, R.string.font_regular);
        LinearLayout middle = new LinearLayout(this);
        middle.setOrientation(LinearLayout.VERTICAL);
        middle.setGravity(Gravity.CENTER);
        middle.setPadding(dp(24), 0, dp(16), 0);
        side.addView(middle, new LinearLayout.LayoutParams(-1, 0, 1f));
        arabic = line(middle, "", 28, 0xFFFFFFFF, R.string.font_regular);
        arabic.setLineSpacing(dp(8), 1f);
        urdu = line(middle, "", 22, 0xFFF0DFA8, R.string.font_regular);
        urdu.setLineSpacing(dp(6), 1f);
        ((LinearLayout.LayoutParams) urdu.getLayoutParams()).topMargin = dp(22);
        line(side, "Sahih al-Bukhari   ·   " + AdhanActivity.CREDIT[5], 12, 0x99FFFFFF,
                R.string.font_regular);
        line(side, "Press Back to stop", 12, 0x99FFFFFF, R.string.font_regular).setPadding(0, dp(4), 0, dp(12));
        setContentView(page);
        show(0);

        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).build();
        audio.requestAudioFocus(focus);
        player = new MediaPlayer();
        try {
            player.setAudioAttributes(attrs);
            player.setDataSource(AUDIO.getPath());
            player.prepare();
        } catch (IOException | RuntimeException e) {
            player.release();
            player = null;   // no recording: the words stay, a part a minute is not worth guessing
            return;
        }
        timings(player.getDuration());
        player.setOnCompletionListener(mp -> finish());
        player.start();
        follow();
    }

    /**
     * From "<recitation ms>,<a start per part>" in this app's own Dua folder, written when the recording is added;
     * without it, the parts share the whole recording evenly.
     */
    private void timings(int duration) {
        File file = new File(getExternalFilesDir("Dua"), AUDIO.getName() + ".txt");
        try (BufferedReader r = new BufferedReader(new FileReader(file))) {
            String[] ms = r.readLine().trim().split("[,\\s]+");
            periodMs = Integer.parseInt(ms[0]);
            for (int k = 0; k < starts.length; k++) starts[k] = Integer.parseInt(ms[k + 1]);
        } catch (IOException | RuntimeException e) {
            periodMs = duration;
            for (int k = 0; k < starts.length; k++) starts[k] = duration / starts.length * k;
        }
    }

    /** Shows the part the recording is at, five times a second. */
    private void follow() {
        if (player == null) return;
        int pos = player.getCurrentPosition() % Math.max(1, periodMs), k = 0;
        while (k + 1 < starts.length && starts[k + 1] <= pos) k++;
        show(k);
        arabic.postDelayed(follow, 200);
    }

    private void show(int k) {
        if (k == shown) return;
        shown = k;
        arabic.setAlpha(0f);
        urdu.setAlpha(0f);
        arabic.setText(ARABIC[k]);
        urdu.setText(URDU[k]);
        arabic.animate().alpha(1f).setDuration(600).start();
        urdu.animate().alpha(1f).setDuration(600).setStartDelay(200).start();
        count.setText((k + 1) + " / " + ARABIC.length);
    }

    private TextView line(LinearLayout parent, String text, int sp, int color, int font) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setTypeface(UiFont.get(this, font));
        t.setShadowLayer(dp(4), 0, dp(1), 0xCC000000);
        parent.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Set once the page has had the focus: resumed alone, it may still be under the screensaver. */
    private boolean inFront;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) inFront = true;
    }

    /** Home, another app or Back: the recording stops and the page goes. */
    @Override
    protected void onStop() {
        super.onStop();
        if (!inFront) return;   // the screensaver still closing over the page as it opened, not a leave
        arabic.removeCallbacks(follow);
        if (player != null) {
            player.release();
            player = null;
        }
        audio.abandonAudioFocusRequest(focus);
        finish();
    }
}
