# Islamic TV Launcher

A home screen for Android TV that turns the TV into a masjid display for the family: prayer times, a masjid
prayer board as the screensaver, and the azan full screen at every prayer, with the Arabic followed word by
word as it is called.

It is built on [cleanyourtv](https://github.com/Gathin23/cleanyourtv), whose launcher, tools and debloat lists
are all still here. This repository adds the Islamic theme on top.

## What it does

- **Islamic Home.** Clock with the Hijri date, today's prayer times with the next one counted down, the Qibla
  direction, a verse of the day, and tiles for Quran, Live Makkah, Islamic kids' stories, documentaries and duas.
  The background is a photo of a masjid that changes with the prayer of the hour.
- **Masjid board screensaver.** A live clock, the next prayer inside a mihrab arch with its countdown, a month
  calendar with Islamic occasions and Indian holidays, and all prayers with their rakat, each over its own
  animated scene (dawn, noon sun, Asr birds, sunset, Isha lantern, Tahajjud moon).
- **Azan, full screen.** At each prayer the azan plays over whatever is on, and turns the TV on from standby.
  The page shows the whole azan, lights the phrase being called, and lights each Arabic word as it is said,
  with its meaning in Hinglish under it. A Fajr azan shows "as-salatu khairun min an-nawm" too. Back stops it.
- **Tahajjud.** A dua page at Tahajjud time, with its recitation.
- **Your own azans.** Any MP3 or OGG in the TV's `Azan` folder can be chosen per prayer from the remote, and
  each prayer's time can be moved a few minutes earlier or later to match your masjid.
- **One switch** in the side menu turns every azan off.

## Set it up for your home

Edit `launcher/app/src/main/res/values/config.xml` before you build:

| Key | What to put |
|---|---|
| `latitude`, `longitude` | Your location, for prayer times and the Qibla (the default is Makkah) |
| `asr_shadow_factor` | `2` for Hanafi Asr, `1` for Shafi'i, Maliki and Hanbali |
| `hijri_offset_days` | Days added to the Umm al-Qura date where the moon is sighted later (India: `-1`) |
| `greeting_name` | Your name, shown on the home screen and as "by …" on the masjid board; empty shows neither |
| `weather_city` | The city name shown with the weather |
| `islamic_theme` | `true` for everything above; `false` gives the plain cleanyourtv launcher |

Prayer times use the Karachi method (Fajr and Isha at 18°).

## Build and install

You need JDK 17 and the Android SDK (platform 34). With ADB enabled on the TV:

```bash
cd launcher
TV_HOST=192.168.1.50 ./build-and-install.sh      # Windows: build-and-install.ps1
```

Then, once, over ADB:

```bash
adb shell pm grant com.gathin.tvhome android.permission.READ_EXTERNAL_STORAGE      # your own azans
adb shell appops set com.gathin.tvhome SYSTEM_ALERT_WINDOW allow                   # azan over other apps
adb shell pm grant com.gathin.tvhome android.permission.WRITE_SECURE_SETTINGS      # back to standby after an azan
adb shell settings put secure screensaver_components com.gathin.tvhome/.ClockDream # masjid board screensaver
```

Read [`docs/launcher.md`](docs/launcher.md) before installing: it explains the Home guard and how to go back
to the TV's own launcher.

## Adding azans

Copy audio files to the TV's `Azan` folder; the file name is what the list shows:

```bash
adb push "Mishary Alafasy.mp3" /sdcard/Azan/
```

For the word-by-word highlight, each azan needs a timing file:
`/sdcard/Android/data/com.gathin.tvhome/files/Azan/<file name>.txt`. Line one holds where each phrase starts
(12 numbers in ms, or 14 for a Fajr azan); line two, optional, where each word starts. Without the file the
phrases follow an estimate. [`tools/azan_align.py`](tools/azan_align.py) writes these files: it listens to the
azan with Whisper and places every phrase on the breath before it. Check a new azan once on the TV.

## If the TV does not wake for Fajr

Some TVs, Sony among them, restart now and then while in standby and stay fully off afterwards, and then no
app can wake them. Set the TV's own on-timer a few minutes before Fajr (Sony: Settings, Timers & Clock), and
move it with the season.

## Credits

- Launcher, tools and debloat lists: [cleanyourtv](https://github.com/Gathin23/cleanyourtv), MIT licence.
- Masjid photos: Wikimedia Commons; each page shows its photo's credit and licence.
- Built-in azan: a CC0 recording. Font: Outfit (SIL Open Font Licence).

Unlike cleanyourtv's launcher, this one uses the network: for the satellite pictures, the weather and online
photos.

Released under the MIT licence; see [LICENSE](LICENSE).
