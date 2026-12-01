# Islamic TV Launcher

**An Android TV home screen that turns the family TV into a masjid display.** It shows the prayer times, uses a
masjid prayer board as the screensaver, and plays the azan full screen at every prayer, with the Arabic lit word
by word as it is called. It runs every day on a Sony Bravia at home.

<p align="center">
  <img src="docs/screenshots/masjid-board.jpg" width="900" alt="The masjid board screensaver: a large clock with the Gregorian and Hijri dates, the next prayer inside a mihrab arch with its countdown, a month calendar with upcoming occasions, and a card for each prayer with its rakat">
</p>

<p align="center"><i>The masjid board, the TV's screensaver, as it looks on the TV</i></p>

It is built on [cleanyourtv](https://github.com/Gathin23/cleanyourtv), an open-source toolkit that removes the
bloat from Android TVs and replaces the home screen. Its launcher, tools and debloat lists are all still here.
This repository adds the Islamic home, the masjid board, the azan and its own clock.

## Screenshots

### Islamic Home

<img src="docs/screenshots/islamic-home.jpg" width="900" alt="Islamic Home: the clock with the Hijri date, the five prayer times with the next one highlighted and the Qibla direction, a verse of the day in Arabic and English, and five tiles: Quran Recitation, Live Makkah, Islamic Kids Stories, Documentaries, and Duas and Supplications">

The home screen shows the clock, the Hijri date and today's five prayers, with the next one highlighted and a
countdown to it. It also shows the Qibla direction and a verse of the day in Arabic and English. One remote press
reaches Quran recitation, Live Makkah, Islamic stories for children, documentaries and duas. The photo behind it
is a masjid that changes with the prayer of the hour: Faisal Masjid at Fajr, Putra Mosque at Dhuhr, Jama Masjid
at Asr, and so on. A banner says when it is time for a prayer, Jumu'ah or Sehri and Iftar in Ramadan.

### Masjid board (screensaver)

The board in the picture at the top comes on after a minute without use. The left column has a large live clock
with seconds and the Gregorian and Hijri dates. The middle column shows the next prayer inside a mihrab arch,
with a countdown to the second and the maker's name at the foot of the arch. The right column has a month calendar with Islamic occasions (gold) and Indian
holidays (coral), and the next three coming up. Along the bottom is a card for every prayer, including Tahajjud
and Sunrise, with its rakat (Sunnah, Farz, Nafl, Witr, Hanafi). Each card has its own animated scene drawn in
code: a dawn glow, the noon sun, birds at Asr, a sunset, a swinging lantern at Isha, a moon at Tahajjud. The board
never moves, so it is calm to look at all day.

## What it does

- **Azan, full screen.** At each prayer the azan plays over whatever is on, and it turns the TV on from standby.
  The page lists the whole azan, lights the phrase being called, and lights each Arabic word as it is said, with
  its meaning in Hinglish under it. A Fajr azan also shows "as-salatu khairun min an-nawm". When the azan has
  turned the TV on by itself, the TV goes back to standby after it ends. Back stops it.
- **Your masjid's times.** Each prayer can be moved a minute at a time from the remote, to match the local masjid
  rather than the calculated time.
- **Your own azans.** Any MP3 or OGG in the TV's `Azan` folder can be chosen for each prayer: Makkah, Madinah,
  Mishary Alafasy, or a recording from your own masjid.
- **Tahajjud.** A dua page at the start of the night's last third, with its recitation.
- **One switch** in the side menu turns every azan off, for example while guests are watching a film.
- **Light on the TV.** Everything is drawn in code or from a few photos. The board uses about a quarter of one
  CPU core, which matters on a TV with 1 to 2 GB of RAM.

## Keeping the right time, even after a power cut

An azan at the wrong minute is worse than none. Many TVs, this Bravia included, have no clock battery: after a
power cut Android starts on 1 January 2018 and gets the right time from the network only later. The launcher
therefore keeps one clock of its own, `Waqt`, and every screen and alarm reads it:

1. **Android's clock is used while it looks right.** If it is earlier than the latest time the launcher has seen,
   it is a reset clock.
2. **The internet is the backup.** At boot, whenever Android's clock changes, and every six hours, the launcher
   asks two well-known servers for the time. If Android's clock is more than a minute off, the internet's time is
   used until the two agree again. The check uses plain HTTP on purpose: HTTPS certificates fail on a clock that
   thinks it is 2018.
3. **No time, no azan.** While neither source is known, the screens show "Time not set" instead of a wrong hour,
   no azan is set, and the launcher tries the internet again every minute.

This was tested on the TV by setting its clock back to 2018. Within two seconds the board showed the right time
and date, and the next azan alarm was moved to the right moment on the wrong clock.

## Themes

With `islamic_theme` set to `false`, the launcher is the plain cleanyourtv home screen, and these themes change
its look without a rebuild (`tools/theme.sh themes/<name>`). All of them come from cleanyourtv and its
contributors. Each screenshot was taken on a real TV.

<table>
<tr>
<td width="33%"><img src="themes/default/screenshot.jpg" alt="default theme"><br><b>default</b>: the built-in look written out, a starting point for your own</td>
<td width="33%"><img src="themes/aurora/screenshot.jpg" alt="aurora theme"><br><b>aurora</b>: a dark aurora wallpaper, teal and violet on navy</td>
<td width="33%"><img src="themes/blocky/screenshot.jpg" alt="blocky theme"><br><b>blocky</b>: eleven pixel-art scenes that follow the time of day</td>
</tr>
<tr>
<td><img src="themes/christmas/screenshot.jpg" alt="christmas theme"><br><b>christmas</b>: a snowy night with Santa's sleigh over a lit cabin, drawn in code</td>
<td><img src="themes/cinematic/screenshot.jpg" alt="cinematic theme"><br><b>cinematic</b>: an OLED look with a frosted-glass dock and no glow</td>
<td><img src="themes/dussehra/screenshot.jpg" alt="dussehra theme"><br><b>dussehra</b>: a marigold toran, a gold rangoli, a diya and a petal shower</td>
</tr>
<tr>
<td><img src="themes/glass/screenshot.jpg" alt="glass theme"><br><b>glass</b>: deep navy with soft light, a frosted-glass dock and icon-only buttons</td>
<td><img src="themes/halloween/screenshot.jpg" alt="halloween theme"><br><b>halloween</b>: an illustrated haunted house and moonlit night photos</td>
<td><img src="themes/minimal/screenshot.jpg" alt="minimal theme"><br><b>minimal</b>: flat graphite with no wallpaper, so the tiles float on their own</td>
</tr>
<tr>
<td><img src="themes/nature-calm/screenshot.jpg" alt="nature-calm theme"><br><b>nature-calm</b>: twelve calm nature photos, a new one every five minutes</td>
<td><img src="themes/red-rain/screenshot.jpg" alt="red-rain theme"><br><b>red-rain</b>: crimson digital code rain on black, drawn in code</td>
<td><img src="themes/retro/screenshot.jpg" alt="retro theme"><br><b>retro</b>: pure black, a rim-only focus and a wallpaper for each part of the day</td>
</tr>
<tr>
<td><img src="themes/ruska/screenshot.jpg" alt="ruska theme"><br><b>ruska</b>: a Finnish autumn dusk over a lake, drawn in code</td>
<td><img src="themes/scenes/screenshot.jpg" alt="scenes theme"><br><b>scenes</b>: fourteen illustrated landscapes, a new one every hour</td>
<td><img src="themes/six-columns/screenshot.jpg" alt="six-columns theme"><br><b>six-columns</b>: six smaller tiles per row</td>
</tr>
<tr>
<td><img src="themes/storm/screenshot.jpg" alt="storm theme"><br><b>storm</b>: four lightning photos, a new one every hour</td>
<td><img src="themes/sweden/screenshot.jpg" alt="sweden theme"><br><b>sweden</b>: the aurora over Abisko and Stockholm evenings</td>
<td></td>
</tr>
</table>

More on each theme, and how to make your own, is in [`themes/README.md`](themes/README.md).

## Set it up for your home

Edit `launcher/app/src/main/res/values/config.xml` before you build:

| Key | What to put |
|---|---|
| `latitude`, `longitude` | Your location, for prayer times and the Qibla (the default is Makkah) |
| `asr_shadow_factor` | `2` for Hanafi Asr, `1` for Shafi'i, Maliki and Hanbali |
| `hijri_offset_days` | Days added to the Umm al-Qura date where the moon is sighted later (India: `-1`) |
| `greeting_name` | Your name, shown on the home screen; empty shows none |
| `maker_name` | The name in "MADE BY …" at the foot of the masjid board's mihrab; empty hides it |
| `weather_city` | The city name shown with the weather |
| `islamic_theme` | `true` for everything above; `false` gives the plain cleanyourtv launcher |

Prayer times use the Karachi method (Fajr and Isha at 18°) and are worked out on the TV, with no prayer-time
service.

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

Copy audio files to the TV's `Azan` folder. The file name is what the list shows:

```bash
adb push "Mishary Alafasy.mp3" /sdcard/Azan/
```

For the word-by-word highlight, each azan needs a timing file:
`/sdcard/Android/data/com.gathin.tvhome/files/Azan/<file name>.txt`. Line one holds where each phrase starts
(12 numbers in ms, or 14 for a Fajr azan). Line two, which is optional, holds where each word starts. Without
the file, the phrases follow an estimate. [`tools/azan_align.py`](tools/azan_align.py) writes these files: it
listens to the azan with Whisper and places every phrase on the breath before it. Check a new azan once on the
TV.

## If the TV does not wake for Fajr

- **Power cut.** With no power, nothing can wake the TV. The Bravia here starts by itself when the power comes
  back; then `Waqt` finds the right time and the next azan is set. To be safe, keep the TV and the Wi-Fi router on an
  inverter or UPS.
- **Deep standby.** Some TVs, Sony among them, restart now and then while in standby and stay fully off
  afterwards, so no app can wake them. Set the TV's own on-timer at least five minutes before Fajr (Sony:
  Settings, Timers & Clock), and move it with the season.

## Credits

- Launcher, tools, themes and debloat lists: [cleanyourtv](https://github.com/Gathin23/cleanyourtv) and its
  contributors, MIT licence.
- Masjid photos: Wikimedia Commons. Each page shows its photo's credit and licence.
- Built-in azan: a CC0 recording. Font: Outfit (SIL Open Font Licence).

Unlike cleanyourtv's launcher, this one uses the network: for the satellite pictures, the weather, online
photos, and the time check.

Released under the MIT licence; see [LICENSE](LICENSE).
