# Etesian Launcher

The home screen of [Etesian](https://github.com/Etesian-design), in a look inspired by the Nokia N9's Swipe UI: no home
button and no back button, just swipes.

- **Three home views.** Events, Applications and your open apps, side by side. Swipe between them.
- **Events.** Notifications, today's calendar and your feeds in one list, with the weather.
- **Widgets.** An optional fourth view with Belle-style clocks, mail, feeds and toggles.
- **Standby screen.** The time and what you missed, on a dark screen.

It is the home app of the Etesian ROM, where it also draws the edge swipes, the open-apps view, the lock screen and
the status menu. Those need access only a system app has. Installed on another phone (Android 12 or later) it is a home
app without them: Android does not give them to an app you install.

## Installing

Download the latest `EtesianLauncher-<version>.apk` from
[Releases](https://github.com/Etesian-design/launcher/releases) and open it. Each release lists the APK's SHA-256.
Then press Home and choose Etesian, or pick it in Android's Settings under Apps, Default apps, Home app.

On the Etesian ROM the launcher is part of the system and arrives with the ROM's updates.

## Building

```
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest
```

The launcher uses Etesian's shared UI libraries ([android-ui](https://github.com/Etesian-design/android-ui)). With a
checkout of that repository in `../etesian-android-ui` (or anywhere, with `-PuiDir=<path>`) they are built from source.
Without one, Gradle takes the published packages from GitHub Packages, which needs a token even for public packages:
set `GITHUB_PACKAGES_TOKEN` (classic, `read:packages`) in your environment. `-PpublishedUi` forces the published
packages.

The repository also has an `Android.bp`, for building the launcher inside an Android (LineageOS) tree as a system app,
together with Etesian settings. Only that build includes `app/src/platform`, the parts that use Android's internal
APIs.

## Contributing

Commits follow [Conventional Commits](https://www.conventionalcommits.org) (`npm install` adds the local check).
`feat` and `fix` commits make a release.

## Licence

AGPL-3.0-only with additional terms: see `LICENSE`, `ADDITIONAL-TERMS.md`, `NOTICE` and `TRADEMARKS.md`.
