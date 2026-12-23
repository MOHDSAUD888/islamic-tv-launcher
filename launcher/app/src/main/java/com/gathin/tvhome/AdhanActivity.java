package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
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
import java.util.Calendar;

/**
 * The azan, full screen as in a masjid: the prayer's name in Arabic and English and its time, over the Islamic
 * backdrop, while the azan plays. It takes the audio focus, so most players pause; Back stops it and goes back.
 */
public class AdhanActivity extends Activity {

    /** The azan's twelve phrases, and where each starts in res/raw/adhan (found from the pauses between them). */
    private static final String[] PHRASES = {
            "اللَّهُ أَكْبَرُ اللَّهُ أَكْبَرُ", "اللَّهُ أَكْبَرُ اللَّهُ أَكْبَرُ",
            "أَشْهَدُ أَنْ لَا إِلَٰهَ إِلَّا اللَّهُ", "أَشْهَدُ أَنْ لَا إِلَٰهَ إِلَّا اللَّهُ",
            "أَشْهَدُ أَنَّ مُحَمَّدًا رَسُولُ اللَّهِ", "أَشْهَدُ أَنَّ مُحَمَّدًا رَسُولُ اللَّهِ",
            "حَيَّ عَلَى الصَّلَاةِ", "حَيَّ عَلَى الصَّلَاةِ",
            "حَيَّ عَلَى الْفَلَاحِ", "حَيَّ عَلَى الْفَلَاحِ",
            "اللَّهُ أَكْبَرُ اللَّهُ أَكْبَرُ", "لَا إِلَٰهَ إِلَّا اللَّهُ"};
    private static final int[] STARTS_MS = {
            850, 18000, 31650, 43700, 58550, 69950, 82750, 91900, 102400, 112600, 123350, 138400};

    /** A Fajr azan's phrase, called twice after the second "hayya 'ala-l-falah". */
    private static final String SLEEP = "الصَّلَاةُ خَيْرٌ مِنَ النَّوْمِ";

    /** Each phrase's words' meanings in Hinglish, word for word in the phrase's order, and the phrase's meaning. */
    private static final String[] TAKBIR = {"Allah", "sabse bada", "Allah", "sabse bada"},
            SHAHADA = {"Main gawahi deta hoon", "ki", "nahin", "koi ma'bood", "siwaye", "Allah ke"},
            RISALAH = {"Main gawahi deta hoon", "ki", "Muhammad ﷺ", "Rasool hain", "Allah ke"},
            SALAH = {"Aao", "ki taraf", "namaz"},
            FALAH = {"Aao", "ki taraf", "kaamyabi"},
            SLEEP_HI = {"Namaz", "behtar hai", "se", "neend"},
            TAWHID = {"nahin", "koi ma'bood", "siwaye", "Allah ke"};
    private static final String[][] WORDS_HI = {TAKBIR, TAKBIR, SHAHADA, SHAHADA, RISALAH, RISALAH, SALAH, SALAH,
            FALAH, FALAH, TAKBIR, TAWHID};
    private static final String[] MEANING_HI = {
            "Allah sabse bada hai, Allah sabse bada hai", "Allah sabse bada hai, Allah sabse bada hai",
            "Main gawahi deta hoon ki Allah ke siwa koi ma'bood nahin",
            "Main gawahi deta hoon ki Allah ke siwa koi ma'bood nahin",
            "Main gawahi deta hoon ki Muhammad ﷺ Allah ke Rasool hain",
            "Main gawahi deta hoon ki Muhammad ﷺ Allah ke Rasool hain",
            "Aao namaz ki taraf", "Aao namaz ki taraf", "Aao kaamyabi ki taraf", "Aao kaamyabi ki taraf",
            "Allah sabse bada hai, Allah sabse bada hai", "Allah ke siwa koi ma'bood nahin"};

    /** This azan's phrases: the twelve, or fourteen for a Fajr azan whose timing file says so. */
    private String[] phrases = PHRASES, meanings = MEANING_HI;
    private String[][] wordsHi = WORDS_HI;
    /** Where each word starts, in ms, all phrases' words in a row: from the timing file's second line, or null. */
    private int[] wordStarts;
    private int[] firstWord;
    private TextView[] arabic = new TextView[0];
    private int lit = -1;
    private TextView[] phrase;
    private int[] starts = STARTS_MS;
    private LinearLayout current, words, columns;
    private TextView meaning;
    private final Runnable follow = this::follow;
    private final Runnable closeDua = this::finishAfterDua;
    private int shown = -1;
    private MediaPlayer player;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private int savedVolume = -1;
    private boolean fadeFajr;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int i = getIntent().getIntExtra("prayer", 0);
        Calendar now = Waqt.calendar(this);
        double[] p = Salah.five(Salah.day(this, now));

        String path = Salah.azan(this, i);
        timing(path);
        phrase = new TextView[phrases.length];

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setBackground(photo(this, PHOTO[i], SUBJECT[i]));

        page.addView(header(this, Salah.arabic(i, now), Salah.name(i, now).toUpperCase(java.util.Locale.US),
                "Azan  ·  " + Dashboard.clock(p[i])));

        // Below, on the left half (the masjid has the right): the phrase being called word by word, each word's
        // Hinglish meaning under it, then the phrase's meaning; under that the whole azan in two columns, read from the
        // right, the phrase being called gold.
        LinearLayout side = textSide(this, page);
        current = new LinearLayout(this);
        current.setOrientation(LinearLayout.VERTICAL);
        current.setGravity(Gravity.CENTER);
        side.addView(current, new LinearLayout.LayoutParams(-1, 0, 1f));
        words = new LinearLayout(this);
        words.setGravity(Gravity.CENTER);
        current.addView(words, new LinearLayout.LayoutParams(-2, -2));
        meaning = line(current, "", 22, 0xFFF0DFA8, 20);
        columns = new LinearLayout(this);
        side.addView(columns, new LinearLayout.LayoutParams(-2, -2));
        int half = phrases.length / 2;
        for (int c = 1; c >= 0; c--) {   // the first half on the right
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setPadding(dp(14), 0, dp(14), 0);
            columns.addView(col);
            for (int k = c * half; k < c * half + half; k++) phrase[k] = line(col, phrases[k], 15, 0x8CFFFFFF, 5);
        }
        line(side, CREDIT[i] + "   ·   Press Back to stop", 12, 0x99FFFFFF, 14).setPadding(0, 0, 0, dp(10));
        setContentView(page);

        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        int targetPct = Salah.azanVolume(this);
        if (targetPct >= 0) {
            try {
                savedVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * targetPct / 100f), 0);
            } catch (SecurityException ignored) {
                savedVolume = -1;
            }
        }
        AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).build();
        audio.requestAudioFocus(focus);
        player = custom(path, attrs);
        if (player == null) player = MediaPlayer.create(this, R.raw.adhan, attrs, audio.generateAudioSessionId());
        if (player == null) {
            releaseAudio();
            finish();
            return;
        }
        if (i == 0 && Salah.fajrFadeIn(this)) {
            fadeFajr = true;
            player.setVolume(0.08f, 0.08f);
        }
        player.setOnCompletionListener(mp -> {
            releaseAudio();
            if (Salah.afterAzanDua(this)) {
                showPostAzanDua();
            } else {
                // Turned on from standby for the azan and left to play out: back to standby. Back on the way keeps it on.
                if (getIntent().getBooleanExtra("standby", false)) Salah.sleepSoon(this);
                finish();
            }
        });
        player.start();
        follow();
    }

    /**
     * The family's azan at path, with where its phrases start: from a file of twelve millisecond counts named after
     * it in this app's own Azan folder, written when the azan is added, else the built-in azan's, stretched to fit.
     * Null when there is none or it cannot be played: the built-in azan rings instead.
     */
    private MediaPlayer custom(String path, AudioAttributes attrs) {
        if (path.isEmpty()) return null;
        MediaPlayer mp = new MediaPlayer();
        try {
            mp.setAudioAttributes(attrs);
            mp.setDataSource(path);
            mp.prepare();
        } catch (IOException | RuntimeException e) {
            mp.release();
            return null;
        }
        if (starts == null) {
            // shortcut: stretched timings are only close for a recitation paced like the built-in one; add a timing file
            starts = new int[PHRASES.length];
            for (int k = 0; k < starts.length; k++) starts[k] = (int) ((long) STARTS_MS[k] * mp.getDuration() / 154_000);
        }
        return mp;
    }

    /**
     * The timing file of the azan at path, in this app's own Azan folder: line one, where each phrase starts (twelve
     * ms counts, or fourteen for a Fajr azan with "as-salatu khairun min an-nawm"); line two, optional, where each
     * word starts. Without one, starts is null and custom() stretches the built-in azan's.
     */
    private void timing(String path) {
        if (path.isEmpty()) return;
        starts = null;
        if (!new File(path).isFile()) return;
        File file = new File(getExternalFilesDir("Azan"), new File(path).getName() + ".txt");
        try (BufferedReader r = new BufferedReader(new FileReader(file))) {
            int[] at = ints(r.readLine());
            if (at.length == PHRASES.length + 2) {   // Fajr: the two "as-salatu khairun" after the second falah
                phrases = new String[at.length];
                meanings = new String[at.length];
                wordsHi = new String[at.length][];
                for (int k = 0, j = 0; k < at.length; k++) {
                    boolean sleep = k == 10 || k == 11;
                    phrases[k] = sleep ? SLEEP : PHRASES[j];
                    meanings[k] = sleep ? "Namaz neend se behtar hai" : MEANING_HI[j];
                    wordsHi[k] = sleep ? SLEEP_HI : WORDS_HI[j];
                    if (!sleep) j++;
                }
            } else if (at.length != PHRASES.length) {
                return;
            }
            starts = at;
            firstWord = new int[phrases.length];
            int words = 0;
            for (int k = 0; k < phrases.length; k++) {
                firstWord[k] = words;
                words += phrases[k].split(" ").length;
            }
            String line = r.readLine();
            if (line != null && !line.trim().isEmpty()) {
                int[] w = ints(line);
                if (w.length == words) wordStarts = w;
            }
        } catch (IOException | RuntimeException e) {
            phrases = PHRASES;
            meanings = MEANING_HI;
            wordsHi = WORDS_HI;
            starts = null;
            wordStarts = null;
        }
    }

    private static int[] ints(String line) {
        String[] ms = line.trim().split("[,\\s]+");
        int[] at = new int[ms.length];
        for (int k = 0; k < at.length; k++) at[k] = Integer.parseInt(ms[k]);
        return at;
    }

    /** Lights the phrase the recording is at, and its word when the timing file has words, every 100-200 ms. */
    private void follow() {
        if (player == null) return;
        int pos = player.getCurrentPosition(), k = 0;
        if (fadeFajr) {
            float v = Math.min(1f, 0.08f + 0.92f * pos / 6000f);
            player.setVolume(v, v);
            if (v >= 1f) fadeFajr = false;
        }
        while (k + 1 < starts.length && starts[k + 1] <= pos) k++;
        if (k != shown) {
            if (shown >= 0) {
                phrase[shown].setTextColor(0x8CFFFFFF);
                phrase[shown].animate().scaleX(1f).scaleY(1f).setDuration(250).start();
            }
            phrase[k].setTextColor(IslamicArt.GOLD);
            phrase[k].animate().scaleX(1.1f).scaleY(1.1f).setDuration(250).start();
            shown = k;
            wordByWord(k);
        }
        if (wordStarts != null) {   // the word being called gold, the others dim
            int w = 0;
            while (w + 1 < arabic.length && wordStarts[firstWord[k] + w + 1] <= pos) w++;
            if (w != lit) {
                for (int j = 0; j < arabic.length; j++) arabic[j].setTextColor(j == w ? IslamicArt.GOLD : 0x66E8C36A);
                lit = w;
            }
        }
        phrase[k].postDelayed(follow, wordStarts != null ? 100 : 200);
    }

    /**
     * Each prayer's masjid, a photo from Wikimedia Commons; where across the photo the masjid stands (0 left, 1
     * right), to keep it in view; and the credit its licence asks for. The sixth, Tahajjud's, is for the home.
     */
    static final int[] PHOTO = {R.drawable.azan_fajr, R.drawable.azan_dhuhr, R.drawable.azan_asr,
            R.drawable.azan_maghrib, R.drawable.azan_isha, R.drawable.azan_tahajjud};
    private static final float[] SUBJECT = {0.5f, 0.5f, 0.55f, 0.42f, 0.5f};
    static final String[] CREDIT = {
            "Faisal Masjid, Islamabad  ·  photo Sannan Tariq, CC BY-SA 3.0",
            "Putra Mosque, Putrajaya  ·  photo Santaria Fi, CC BY 4.0",
            "Jama Masjid, Delhi  ·  photo Muhammad Mahdi Karim, GFDL 1.2",
            "A masjid at sunset, Dubai  ·  photo MarianaSui, CC0",
            "Blue Mosque, Istanbul  ·  photo Benh Lieu Song, CC BY-SA 3.0",
            "Badshahi Mosque, Lahore  ·  photo Muhammad Ashar, CC BY-SA 3.0"};

    /**
     * A page's background: the Islamic pattern of the home screen, with the masjid photo on its right 55%, undimmed,
     * fading in from the left so the two meet softly. subject is where across the photo the masjid stands; the crop
     * keeps it in the part that is fully shown. The words go on the left half (textSide), over the pattern only.
     */
    static Drawable photo(Activity a, int res, float subject) {
        android.util.DisplayMetrics m = a.getResources().getDisplayMetrics();
        int w = m.widthPixels, h = m.heightPixels;
        Bitmap page = IslamicArt.wallpaper(w, h);
        Bitmap pic = IslamicArt.decodeSampled(a.getResources(), res, w, h, false);
        float left = w * 0.45f, fade = w * 0.2f;
        float scale = Math.max((w - left) / pic.getWidth(), (float) h / pic.getHeight());
        float sw = (w - left) / scale, sh = h / scale;
        // The masjid at the middle of the fully shown part, which is 68% of the way across the photo's area.
        float sx = Math.max(0, Math.min(pic.getWidth() - sw, subject * pic.getWidth() - sw * 0.68f));
        float sy = (pic.getHeight() - sh) / 2;
        Bitmap layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(layer);
        c.drawBitmap(pic, new Rect(Math.round(sx), Math.round(sy), Math.round(sx + sw), Math.round(sy + sh)),
                new RectF(left, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
        Paint mask = new Paint();
        mask.setShader(new LinearGradient(left, 0, left + fade, 0, 0x00000000, 0xFF000000, Shader.TileMode.CLAMP));
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        c.drawRect(left, 0, w, h, mask);
        new Canvas(page).drawBitmap(layer, 0, 0, null);
        pic.recycle();
        layer.recycle();
        return new BitmapDrawable(a.getResources(), page);
    }

    /** The column under the header for a page's words: its left half, over the pattern, clear of the photo. */
    static LinearLayout textSide(Activity a, LinearLayout page) {
        LinearLayout side = new LinearLayout(a);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(
                a.getResources().getDisplayMetrics().widthPixels / 2, 0, 1f);
        at.gravity = Gravity.START;
        page.addView(side, at);
        return side;
    }

    /** The header the azan and Tahajjud pages open with, 30% of the screen: the live clock, big, the name beside it. */
    static LinearLayout header(Activity a, String arabic, String english, String sub) {
        android.util.DisplayMetrics m = a.getResources().getDisplayMetrics();
        LinearLayout header = new LinearLayout(a);
        header.setGravity(Gravity.CENTER);
        header.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x00000000}));   // the photo shows through, the clock stays readable
        header.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.round(m.heightPixels * 0.30f)));
        header.addView(clock(a, "h:mm", 104, 0xFFFFFFFF, R.string.font_light));
        TextView sec = clock(a, "ss", 38, IslamicArt.GOLD, R.string.font_regular);
        sec.setPadding(Math.round(6 * m.density), Math.round(30 * m.density), 0, 0);
        header.addView(sec);
        TextView ampm = clock(a, "a", 24, 0xB3FFFFFF, R.string.font_medium);
        ampm.setPadding(Math.round(8 * m.density), Math.round(40 * m.density), 0, 0);
        header.addView(ampm);
        LinearLayout name = new LinearLayout(a);
        name.setOrientation(LinearLayout.VERTICAL);
        name.setGravity(Gravity.CENTER);
        name.setPadding(Math.round(56 * m.density), 0, 0, 0);
        header.addView(name);
        String[] text = {arabic, english, sub};
        int[] sp = {44, 26, 16}, color = {IslamicArt.GOLD, 0xFFFFFFFF, 0xCCFFFFFF};
        for (int k = 0; k < text.length; k++) {
            TextView t = new TextView(a);
            t.setText(text[k]);
            t.setTextSize(sp[k]);
            t.setTextColor(color[k]);
            t.setIncludeFontPadding(false);
            t.setTypeface(UiFont.get(a, R.string.font_medium));
            t.setPadding(0, k == 0 ? 0 : Math.round(6 * m.density), 0, 0);
            t.setShadowLayer(4 * m.density, 0, m.density, 0xCC000000);
            name.addView(t);
        }
        return header;
    }

    /** A live clock of Waqt's time in the 12-hour format given, whatever the TV's 24-hour setting. */
    private static TextView clock(Context c, String format, int sp, int color, int font) {
        TextView t = Waqt.clockView(c, format);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(UiFont.get(c, font));
        float d = c.getResources().getDisplayMetrics().density;
        t.setShadowLayer(4 * d, 0, d, 0xCC000000);
        return t;
    }

    /** Phrase k in the right-hand panel: its words from the right, each over its Hinglish meaning, then the meaning. */
    private void wordByWord(int k) {
        words.removeAllViews();
        String[] ar = phrases[k].split(" "), ur = wordsHi[k];
        arabic = new TextView[ar.length];
        lit = -1;
        for (int w = ar.length - 1; w >= 0; w--) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setPadding(dp(7), 0, dp(7), 0);
            arabic[w] = line(col, ar[w], 30, IslamicArt.GOLD, 0);
            line(col, w < ur.length ? ur[w] : "", 14, 0xE6FFFFFF, 8);
            words.addView(col);
        }
        meaning.setText(meanings[k]);
        current.setAlpha(0f);
        current.animate().alpha(1f).setDuration(400).start();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView line(LinearLayout page, String text, int sp, int color, int topDp) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setTypeface(UiFont.get(this, R.string.font_medium));
        t.setShadowLayer(dp(4), 0, dp(1), 0xCC000000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = dp(topDp);
        page.addView(t, lp);
        return t;
    }

    /** Set once the page has had the focus: resumed alone, it may still be under the screensaver. */
    private boolean inFront;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) inFront = true;
    }

    /** Home, another app or Back: the azan stops and the page goes. */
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

    private void showPostAzanDua() {
        columns.setVisibility(android.view.View.GONE);
        words.removeAllViews();
        words.setOrientation(LinearLayout.VERTICAL);
        line(words, "DUA AFTER AZAN", 13, IslamicArt.GOLD, 0);
        TextView ar = line(words,
                "اللَّهُمَّ رَبَّ هَذِهِ الدَّعْوَةِ التَّامَّةِ، وَالصَّلَاةِ الْقَائِمَةِ،\n"
                        + "آتِ مُحَمَّدًا الْوَسِيلَةَ وَالْفَضِيلَةَ،\n"
                        + "وَابْعَثْهُ مَقَامًا مَحْمُودًا الَّذِي وَعَدْتَهُ",
                24, 0xFFFFFFFF, 14);
        ar.setLineSpacing(dp(6), 1f);
        meaning.setText("Ae Allah! Is mukammal pukaar aur qayam hone wali namaz ke Rab, "
                + "Muhammad ﷺ ko Waseela aur Fazeelat ata farma, aur unhe Maqam-e-Mahmood par pahuncha jiska Tune waada kiya hai.");
        meaning.setTextSize(17);
        current.setAlpha(0f);
        current.animate().alpha(1f).setDuration(500).start();
        meaning.postDelayed(closeDua, 15_000);
    }

    private void finishAfterDua() {
        if (getIntent().getBooleanExtra("standby", false)) Salah.sleepSoon(this);
        finish();
    }

    private void releaseAudio() {
        if (meaning != null) meaning.removeCallbacks(closeDua);
        if (phrase != null) {
            for (TextView t : phrase) if (t != null) t.removeCallbacks(follow);
        }
        if (player != null) {
            player.release();
            player = null;
        }
        if (audio != null) {
            if (savedVolume >= 0) {
                try {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0);
                } catch (SecurityException ignored) {
                }
                savedVolume = -1;
            }
            if (focus != null) {
                audio.abandonAudioFocusRequest(focus);
                focus = null;
            }
        }
    }
}
