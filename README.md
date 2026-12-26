# Overhead

An Android TV / Google TV app that shows the aircraft flying above your TV, live.

## Displays

| Display | What it shows |
| --- | --- |
| Radar | A sweeping scope centred on your TV, with trails, nearby airports and a list of traffic |
| Map | The same traffic over a dark street map |
| Sky | The view straight up: the middle is overhead, the rim is the horizon. The background follows the real sun |
| Spotlight | One aircraft, very large: airline, type, route, and which way to look to see it |
| Board | An airport-style board with letters that riffle into place |

## Remote

- Left and right: change display
- Up and down: change range (in Spotlight, step through aircraft)
- OK: menu, for units, the direction you face, automatic rotation, demo traffic and location
- Back: close the menu, or leave the app

Set "Direction you face when watching" to have Sky and Spotlight describe directions relative to your sofa
("Look behind you, to the left, 40° up").

## Install on a TV

GitHub builds the APK on every push to `main`: open the latest run under Actions > Build APK and download
`overhead-tv-apk` (a zip containing `app-release.apk`).

To let new builds update an installed app, create a permanent signing key once, on your own computer:

    ./scripts/create-signing-key.sh

It needs `openssl`, and saves the key as GitHub secrets if `gh` is signed in; otherwise it says what to paste where.
Keep a private backup of the key. Until the secrets exist, each build has a temporary key, and replacing an installed
app means running `adb uninstall tv.overhead` first, which clears its settings.

1. On the TV, open Settings > System > About and press OK on the build number seven times.
2. In Developer options, turn on USB debugging (or Wireless debugging).
3. From a computer on the same network:

       adb connect <TV address>
       adb install app-release.apk

The app then appears in the TV's app list. Android 6.0 or later.

## Build

Needs JDK 17 or later and the Android SDK (platform 36).

    ./gradlew :app:assembleRelease      # APK
    ./gradlew :app:testDebugUnitTest    # tests; pictures of each display go to app/build/screens

Set `OVERHEAD_LIVE=1` to also run a test against the real services.

A local release build uses the debug key unless `SIGNING_KEY_FILE` (the `.p12` file) and `SIGNING_KEY_PASSWORD` are set.

## Data

| Used for | Service |
| --- | --- |
| Aircraft positions | adsb.lol, falling back to adsb.fi |
| Origin and destination | adsbdb |
| Place search | Open-Meteo |
| Map | OpenStreetMap |
| Airports on the radar | OurAirports (bundled, public domain) |

None needs a key. They are run for personal, non-commercial use, so check each one's terms before publishing or
selling the app. Positions come from volunteers' receivers, so coverage varies, and some aircraft are not shown.
Routes come from a callsign database: ones that do not fit the aircraft's position are hidden, but the rest can
still be out of date.

The position sent to the flight-data services is rounded to two decimals (about 1 km). Place searches go to
Open-Meteo, and map requests show OpenStreetMap roughly which area is on screen.

The typeface is B612, under the SIL Open Font License (`licenses/B612-OFL.txt`).
