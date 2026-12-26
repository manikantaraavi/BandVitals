# BandVitals

An Android app that reads a Noise REP fitness band directly over Bluetooth and shows recovery, sleep, naps, effort, steps, a biological age estimate and more. It is made for personal use and isn't linked to Noise.

- **Private.** The app has no internet permission, so it can't send your readings anywhere. They leave the phone only in a backup or log file that you save yourself.
- **Read only.** It never changes, resets or deletes anything on the band.
- **Not medical.** Scores and the biological age are estimates.

## Which file to download

Get one file from **Releases**:

| File | For |
|---|---|
| `BandVitals-arm64.apk` | Nearly every phone from 2017 on. Start here. |
| `BandVitals-older-32bit.apk` | Older 32-bit phones |
| `BandVitals-universal.apk` | Any phone, but the largest file. Use it if the others don't install. |

It needs Android 8 or newer. Android asks you to allow installs from your browser or file app the first time.

## Updates

In the app, open **Band > Update** and tap **Check for updates**. A page in your browser says whether there is a newer version and downloads it. Android installs it over the old one, keeping your data. Every change to the code that passes the tests becomes a new release.

## AI notes

The daily note is written by fixed rules on every phone. On phones with Gemini Nano, that model rewrites it. On other 64-bit phones, **Band > AI on this phone** shows which model fits the phone's memory. You download the file with your browser and pick it in the app. It runs only on the phone.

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

Internet access isn't on the list, and the build stops if a library adds it.

## Credits

The band's Bluetooth format was worked out by others first. This app's reader was written from their public notes. Thank you:

- [OpenNoiseRep](https://github.com/mohammedr3za/OpenNoiseRep)
- [Kaya](https://github.com/AletiAdarsh/kaya-health)
- [NoiseRepOS](https://github.com/vinitgirdhar/NoiseRepOS)

## Licence

MIT, see [LICENSE](LICENSE). The fonts Figtree and Instrument Sans are under the SIL Open Font License.
