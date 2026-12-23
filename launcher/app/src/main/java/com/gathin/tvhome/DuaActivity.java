package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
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

    private static final String[] AZKAR_TITLE = {
            "Subah & Shaam · Protection",
            "Sayyidul Istighfar",
            "Dua After Azan",
            "Ghar se Nikalne ki Dua",
            "Masjid me Dakhil hone ki Dua",
            "Sone se Pehle ki Dua",
    };
    private static final String[] AZKAR_ARABIC = {
            "بِسْمِ اللَّهِ الَّذِي لَا يَضُرُّ مَعَ اسْمِهِ شَيْءٌ فِي الْأَرْضِ وَلَا فِي السَّمَاءِ وَهُوَ السَّمِيعُ الْعَلِيمُ",
            "اللَّهُمَّ أَنْتَ رَبِّي لَا إِلَٰهَ إِلَّا أَنْتَ، خَلَقْتَنِي وَأَنَا عَبْدُكَ، وَأَنَا عَلَىٰ عَهْدِكَ وَوَعْدِكَ مَا اسْتَطَعْتُ، أَعُوذُ بِكَ مِنْ شَرِّ مَا صَنَعْتُ",
            "اللَّهُمَّ رَبَّ هَٰذِهِ الدَّعْوَةِ التَّامَّةِ، وَالصَّلَاةِ الْقَائِمَةِ، آتِ مُحَمَّدًا الْوَسِيلَةَ وَالْفَضِيلَةَ، وَابْعَثْهُ مَقَامًا مَحْمُودًا الَّذِي وَعَدْتَهُ",
            "بِسْمِ اللَّهِ تَوَكَّلْتُ عَلَى اللَّهِ، وَلَا حَوْلَ وَلَا قُوَّةَ إِلَّا بِاللَّهِ",
            "اللَّهُمَّ افْتَحْ لِي أَبْوَابَ رَحْمَتِكَ",
            "بِاسْمِكَ اللَّهُمَّ أَمُوتُ وَأَحْيَا",
    };
    private static final String[] AZKAR_MEANING = {
            "Allah ke naam ke saath jiske naam ke hote hue zameen aur aasmaan me koi cheez nuksan nahi pahuncha sakti, aur Woh sab sunne wala, sab jaanne wala hai. (3x subah-shaam)",
            "Ae Allah! Tu mera Rab hai, Tere siwa koi ma'bood nahi. Tune mujhe paida kiya aur main Tera banda hoon, apni taaqat ke mutabiq Tere ahd par qayam hoon. (Sahih al-Bukhari)",
            "Ae Allah! Is mukammal pukaar aur qayam hone wali namaz ke Rab, Muhammad ﷺ ko Waseela aur Fazeelat ata farma aur Maqam-e-Mahmood par pahuncha.",
            "Allah ke naam se, maine Allah par bharosa kiya; neki karne ki taaqat aur burai se bachne ki himmat sirf Allah hi ki taraf se hai. (Abu Dawud)",
            "Ae Allah! Mere liye apni rehmat ke darwaze khol de. (Sahih Muslim)",
            "Ae Allah! Tere hi naam se main sota hoon (marta hoon) aur Tere hi naam se jaagta hoon. (Sahih al-Bukhari)",
    };

    /** One recitation's length and where each part starts in it; the recording may repeat it. */
    private int periodMs = 0;
    private int[] starts = new int[ARABIC.length];
    private String[] itemsArabic = ARABIC, itemsMeaning = URDU, itemsSubtitle;
    private boolean azkarMode;
    private TextView arabic, urdu, count, subtitleView;
    private final Runnable follow = this::follow;
    private int shown = -1;
    private MediaPlayer player;
    private AudioManager audio;
    private AudioFocusRequest focus;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        azkarMode = "azkar".equals(getIntent().getStringExtra("mode"));
        if (azkarMode) {
            itemsArabic = AZKAR_ARABIC;
            itemsMeaning = AZKAR_MEANING;
            itemsSubtitle = AZKAR_TITLE;
        }
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setBackground(AdhanActivity.photo(this, azkarMode ? R.drawable.azan_fajr : R.drawable.azan_tahajjud, 0.5f));
        if (azkarMode) {
            page.addView(AdhanActivity.header(this, "الأذكار", "DAILY AZKAR", "Masnoon Duas  ·  ◀ ▶ Next"));
        } else {
            double at = Salah.nextTahajjud(this, Waqt.calendar(this));
            page.addView(AdhanActivity.header(this, "التهجد", "TAHAJJUD", "Dua  ·  " + Dashboard.clock(at)));
        }
        LinearLayout side = AdhanActivity.textSide(this, page);   // the words on the left, the masjid on the right
        subtitleView = line(side, azkarMode ? "" : "Nafl 2 to 12 rakat (8 is common), in twos   ·   No Farz",
                15, 0xE6FFFFFF, R.string.font_regular);
        subtitleView.setPadding(0, dp(10), 0, dp(4));
        count = line(side, "", 13, 0x99FFFFFF, R.string.font_regular);
        LinearLayout middle = new LinearLayout(this);
        middle.setOrientation(LinearLayout.VERTICAL);
        middle.setGravity(Gravity.CENTER);
        middle.setPadding(dp(24), 0, dp(16), 0);
        side.addView(middle, new LinearLayout.LayoutParams(-1, 0, 1f));
        arabic = line(middle, "", azkarMode ? 24 : 28, 0xFFFFFFFF, R.string.font_regular);
        arabic.setLineSpacing(dp(8), 1f);
        urdu = line(middle, "", azkarMode ? 18 : 22, 0xFFF0DFA8, R.string.font_regular);
        urdu.setLineSpacing(dp(6), 1f);
        ((LinearLayout.LayoutParams) urdu.getLayoutParams()).topMargin = dp(20);
        line(side, (azkarMode ? "Hisn al-Muslim" : "Sahih al-Bukhari") + "   ·   "
                + AdhanActivity.CREDIT[azkarMode ? 0 : 5], 12, 0x99FFFFFF, R.string.font_regular);
        line(side, "◀ ▶  Next / Previous   ·   Press Back to close", 12, 0x99FFFFFF, R.string.font_regular)
                .setPadding(0, dp(4), 0, dp(12));
        setContentView(page);
        show(0);
        if (azkarMode) return;

        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).build();
        audio.requestAudioFocus(focus);
        File src = AUDIO.canRead() ? AUDIO : new File(getExternalFilesDir("Dua"), AUDIO.getName());
        player = new MediaPlayer();
        try {
            player.setAudioAttributes(attrs);
            player.setDataSource(src.getPath());
            player.prepare();
        } catch (IOException | RuntimeException e) {
            player.release();
            player = null;   // no recording: the words stay, a part a minute is not worth guessing
            return;
        }
        timings(player.getDuration());
        player.setOnCompletionListener(mp -> {
            releaseAudio();
            finish();
        });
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

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (player == null && (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            int delta = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
            int next = (Math.max(0, shown) + delta + itemsArabic.length) % itemsArabic.length;
            show(next);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void show(int k) {
        if (k == shown) return;
        shown = k;
        arabic.setAlpha(0f);
        urdu.setAlpha(0f);
        if (itemsSubtitle != null) subtitleView.setText(itemsSubtitle[k]);
        arabic.setText(itemsArabic[k]);
        urdu.setText(itemsMeaning[k]);
        arabic.animate().alpha(1f).setDuration(450).start();
        urdu.animate().alpha(1f).setDuration(450).setStartDelay(120).start();
        count.setText((k + 1) + " / " + itemsArabic.length);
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
        releaseAudio();
        finish();
    }

    @Override
    protected void onDestroy() {
        releaseAudio();
        super.onDestroy();
    }

    private void releaseAudio() {
        if (arabic != null) arabic.removeCallbacks(follow);
        if (player != null) {
            player.release();
            player = null;
        }
        if (audio != null && focus != null) {
            audio.abandonAudioFocusRequest(focus);
            focus = null;
        }
    }
}
