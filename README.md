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

Spotlight, Radar and Sky also show a photo of that exact aircraft, when airport-data.com has one, with
the photographer credited. Its terms allow this in non-commercial apps only, so do not sell this app or put
adverts in it while it uses those photos.

If there is no photo, they show a drawing of that type instead, or of one that looks much like it, and say which.
Pictures can be switched off under Aircraft in the menu.

Where the aircraft sends it, the app shows the altitude it is climbing or descending to. Departure and arrival
airports come from two published lists of routes, so private and some other flights have none. For those, the app says where
the selected aircraft took off, if its record goes back that far.

## How often an aircraft has been seen

The app counts separate flights by each airframe that come within the range you have chosen. Every display shows the
count, and it is kept between runs. Losing the signal, or closing the app, does not add one. An aircraft counts again
only if:

- it was heard on the ground, and was not in the air again for at least 10 minutes; or
- it was gone for 20 minutes or more and came back under a different callsign; or
- it was gone for 4 hours or more.

The logbook is made from these counts, so it covers only the time that the app or its screensaver is on screen. It is kept
on the TV. Single flights are kept for a year, counts for good. Demo traffic is not written down.

## Options

Press Menu, or OK while no aircraft is selected:

- **Find a flight:** anywhere in the world, by airline (easyJet), airline and city (British Airways New York, or Delta from
  Paris to Atlanta), flight number (BA178, or British Airways 178), radio callsign (BAW178) or registration (G-VIIH).
  Small typing mistakes are forgiven. Airline searches cover flights in the published lists of routes. Anything else, such
  as an aircraft type, is looked for among the traffic on screen. The flights you chose last stay on this screen, and the
  last results do for 30 minutes
- **Logbook:** what has flown over: totals, the most frequent visitors and airlines, the busiest hours, the 20 most common and
  20 rarest types, and the latest flights. Left and right change page. OK on a type shows the last one seen: its flight,
  route, and how close it came
- **Colors:** six themes, and dimming after sunset
- **Map and radar:** map zoom and style, where the info box goes and its size, radar sweep, airports, and the direction you face
- **Aircraft:** which to show, a minimum altitude, labels, sizes and trails
- **Units:** a ready-made set, or altitude, speed and distance separately
- **Automatic display:** how often to change, and which displays to include
- **General:** clock, location, screensaver, demo traffic and reset

## Remote

- Left and right: change display
- Up and down: select an aircraft, stepping through all those in range from the nearest. A frame marks it, and the lists
  on Radar and Board scroll to it
- OK: follow the selected aircraft, keeping it in the middle of the map. Again: switch between that
  and its whole flight. An option under Map and radar adds all the other aircraft in that part of the world. Hold OK to clear the selection. With none selected, open the menu
- Menu: open the menu
- Back: close the menu, go back from the whole flight to following, or stop following and clear the selection. With none selected, press it twice to leave the app

The range is in the menu. A followed aircraft is tracked wherever it goes. When nobody receives it, as often
happens over oceans, the app says so, carries on along its last course as an estimate, and keeps asking for it until it
is heard again.

Selecting an aircraft also shows its flight so far: its path on the map, colored by altitude, and a graph of its altitude.
Broken lines are stretches that nobody heard.

Set "Direction you face when watching" to have Sky and Spotlight describe directions relative to your sofa
("Look behind you, to the left, 40° up").

## Screensaver

Overhead can come up by itself when the TV is idle, showing the display you choose under General in the menu. Any button
ends it. "Use Overhead as the screensaver" opens the TV's own settings, where you pick it.

Many Google TV models only offer their own screensavers there. On those it can be set from a computer, over the same `adb`
connection as below. First note what is set now, so that you can put it back:

    adb shell settings get secure screensaver_components
    adb shell settings put secure screensaver_components tv.overhead/tv.overhead.OverheadDream
    adb shell settings put secure screensaver_enabled 1

Android starts the screensaver only when nothing is playing, and does not start it over the open app, which keeps the
screen on.

## Install on a TV

Download the newest version, straight on the TV or on a computer:

    https://github.com/ncrouzier/android-tv-plane-tracker-app/releases/latest/download/overhead-tv.apk

**On the TV:** open that link in a browser app such as Downloader, and allow it to install unknown apps when asked.

**From a computer:** turn on USB or wireless debugging in the TV's Developer options (press OK seven times on the build
number under Settings > System > About), then:

    adb connect <TV address>
    adb install -r overhead-tv.apk

Android 6.0 or later.

### Updates

The app looks for a new release when it opens and twice a day while it is on screen. When there is one, choose
"App version" at the bottom of the menu. The first time, Android asks you to let Overhead install unknown apps. It asks
you to confirm every update, then closes the app; open it again to carry on. Settings are kept.

### Releases

GitHub tests, builds and releases every push to `main` that changes more than documentation. Releases are signed with a
permanent key held in the repository's secrets, made once with `./scripts/create-signing-key.sh`. Keep a private backup
of that key: without it, installed apps cannot be updated. If the secrets are missing, the build still produces an APK
under Actions, but no release.

## Build

Needs JDK 17 or later and the Android SDK (platform 36).

    ./gradlew :app:assembleRelease      # APK
    ./gradlew :app:testDebugUnitTest    # tests; pictures of each display go to app/build/screens

Set `OVERHEAD_LIVE=1` to also run a test against the real services.

A local release build uses the debug key unless `SIGNING_KEY_FILE` (the `.p12` file) and `SIGNING_KEY_PASSWORD` are set.

## Data

| Used for | Service |
| --- | --- |
| Aircraft positions and flight search | [adsb.fi](https://adsb.fi), falling back to adsb.lol |
| Flight so far | adsb.lol, which allows 500 requests a day. Each aircraft selected takes two |
| Origin and destination | [Virtual Radar Server standing data](https://github.com/vradarserver/standing-data) (public domain), then adsbdb |
| Place search | Open-Meteo |
| Map | OpenStreetMap |
| Photos of the exact aircraft | airport-data.com, by transponder address, then registration. Photos of a different registration or type are refused |
| Drawings of aircraft types | Plane Watch silhouettes (bundled, CC BY-NC-SA 4.0) |
| Updates | GitHub releases |
| Airports on the radar, and towns in flight search | OurAirports (bundled, public domain) |

None needs a key. They are run for personal, non-commercial use, so check each one's terms before publishing or
selling the app. Positions come from volunteers' receivers, so coverage varies, and some aircraft are not shown.
Routes come from published lists: ones that do not fit where the aircraft is, which way it has been going for a few minutes, or where
it took off are left out, but the rest can still be out of date.

The position sent to the flight-data services is rounded to two decimals (about 1 km). While you follow an aircraft that
is far away, they are also asked about the area around it. Place searches go to
Open-Meteo, and map requests show OpenStreetMap roughly which area is on screen.

The drawings in `app/src/main/assets/drawings.txt` are adapted from
[pw-silhouettes](https://github.com/plane-watch/pw-silhouettes) by Plane Watch Contributors, and stay under
[CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/): credit them, and do not use them commercially.
`scripts/import-drawings.py` makes that file.

The typeface is B612, under the SIL Open Font License (`licenses/B612-OFL.txt`).
