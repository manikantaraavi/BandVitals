<p align="center"><img src="docs/images/banner.png" alt="BandVitals. Your band. Your data. Your phone. Three screens of the app: sleep, today in dark colours and today in light colours." width="100%"></p>

# BandVitals

**Your band. Your data. Your phone.**

An Android app that reads a Noise REP fitness band directly over Bluetooth. No account, no ads, no subscription, and your readings never leave the phone.

**[Download the newest version](https://github.com/manikantaraavi/BandVitals/releases/latest/download/BandVitals-arm64.apk)** for nearly every phone since 2017, or [pick another file](#which-file-to-download).

<p align="center">
<img src="docs/images/today.png" width="24%" alt="Today: recovery with the reason, sleep, effort and steps">
<img src="docs/images/sleep.png" width="24%" alt="Sleep: time asleep and what the sleep score is made of">
<img src="docs/images/activity.png" width="24%" alt="Activity: effort against today's target, and gym mode">
<img src="docs/images/trends.png" width="24%" alt="Trends: recovery over 30 days, and biological age">
</p>
<p align="center"><sub>Real screens of the app, with made-up readings.</sub></p>

## What you get

- **Recovery, sleep and naps**, with the reasons behind each score
- **Effort and steps**, with a daily target. The phone can fill in steps while the band is off.
- **Live heart rate** and a gym mode that tells you when your pulse is calm enough for the next set
- **Morning check-in**, to see if the recovery score fits how you feel
- **Silent alarm**: your phone buzzes at the time you pick, light, medium or strong
- **"Not a workout"**, to take a motorbike ride or a stressful hour out of your effort
- **Biological age estimate**, trends, a journal and a weekly story
- **A daily note**, written by fixed rules or by an AI model on your phone
- **Band battery**: days left, use each day, and an estimate of its health after 60 days
- **Backup** to a file you choose, with a password if you like

## Good to know

- **Private.** The app never sends your readings anywhere. They leave the phone only in a backup or log file that you save yourself. It uses the internet for one thing, its own updates, and its [network rule](app/src/main/res/xml/network.xml) trusts GitHub's addresses only.
- **Read only.** It never changes, resets or deletes anything on the band.
- **Not medical.** Scores and the biological age are estimates.
- **Early.** It has been used with one band and one phone so far. Reports from other phones are welcome under Issues.
- **Set up first.** Pair the band in NoiseFit once before you use this app.
- **Not linked to Noise.** This is a personal project.

## Which file to download

Get one file from **Releases**:

| File | For |
|---|---|
| `BandVitals-arm64.apk` | Nearly every phone from 2017 on. Start here. |
| `BandVitals-older-32bit.apk` | Older 32-bit phones |
| `BandVitals-universal.apk` | Any phone, but the largest file. Use it if the others don't install. |

It needs Android 8 or newer. Android asks you to allow installs from your browser or file app the first time.

## Updates

In the app, open **Band > Update** and tap **Check for updates**. The app asks GitHub for the newest version, downloads it, checks its fingerprint and hands it to Android to install over the old one, keeping your data. The first time, Android asks you to allow installs from BandVitals. The app also checks by itself when you open it, every 6 hours at most, and a new version stays on Today until you install it. You can switch that off there. A new release is made when the number in [version.txt](version.txt) changes and the tests pass.

## Backup

In **Band > Backup and data** you save everything to one file, in a place you choose. It can stay on the phone. Copy it to a computer too, in case the phone is lost. The app then updates that file about once a day by itself. You can lock it with a password (AES-256). A forgotten password can't be recovered. Restoring works on a new phone too, and can be undone.

## AI notes

The daily note is written by fixed rules on every phone. On phones with Gemini Nano, that model rewrites it. On other 64-bit phones, **Band > Daily note and AI** shows which model fits the phone's memory. You download the file with your browser and pick it in the app. It runs only on the phone.

The app works fully without a model, and says so when none is downloaded. In the same place you choose who writes the note, or turn AI off.

## Build it yourself

You need JDK 21 and the Android SDK.

```
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

`./release.sh` builds the three files with their checksums into `build/release`.

## Permissions

| Permission | Why |
|---|---|
| Bluetooth | To read the band. The only one the app needs. |
| Location, on Android 11 and older only | Android asks this for Bluetooth there. The app never looks up where you are. |
| Notifications, optional | The daily note and the reminders |
| Physical activity, optional | Phone steps while the band is off |
| Health Connect, optional | Reads health data other apps saved. It never writes. |

The app can also buzz the phone for a silent alarm you set, and start its hourly reading again after a restart. Android doesn't ask about these.

It has internet access only to update itself from GitHub ([Updater.kt](app/src/main/java/com/repvitals/Updater.kt)). It sends no readings and nothing about you. The build stops if the rule that allows only GitHub is missing.

## Credits

The band's Bluetooth format was worked out by others first. This app's reader was written from their public notes. Thank you:

- [OpenNoiseRep](https://github.com/mohammedr3za/OpenNoiseRep)
- [Kaya](https://github.com/AletiAdarsh/kaya-health)
- [NoiseRepOS](https://github.com/vinitgirdhar/NoiseRepOS)

## Licence

MIT, see [LICENSE](LICENSE). The fonts Doto, Figtree, Instrument Sans, Space Grotesk and Space Mono are under the SIL Open Font License.
