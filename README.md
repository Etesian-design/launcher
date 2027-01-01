# Etesian Launcher

The home screen of [Etesian](https://github.com/Etesian-design), in a look inspired by the Nokia N9's Swipe UI: no home
button and no back button, just swipes.

- **Home views.** Events, Applications and your open apps, side by side. Swipe between them, and put them in the
  order you like.
- **Events.** Notifications, today's calendar and your feeds in one list, with the weather.
- **Applications.** In your own order, or by name, last opened, most used or last installed. The search bar can stay in
  view, and so can one or two rows of the applications you pin, use most or opened last. The task list can have the same search.
  Choose what each of the two finds: applications, what is open now, or everything on the phone with
  [Glance](https://github.com/Etesian-design/glance). Hold a result for what you can do with it.
  The order, the direction (up from the keyboard too) and the icons' size are yours, with a live preview in the settings.
- **Wallpapers.** Black as on the N9, your own pictures, or the phone's wallpaper, live ones too.
- **More views.** Add Widgets (Belle-style clocks, notes, music and more), Home views that hold the applications,
  their shortcuts, folders and widgets where you place them, and the pages of Glance and Smartspacer when those apps are installed.
- **AI workspace.** On a desktop, with [Etesian Messaging](https://github.com/Etesian-design/messaging): a workspace in the
  menu that you fill by dragging. Drop agents, events, applications, files and windows into it, Ctrl + click picks several, and
  ask what you want done. Turned on in Messaging, and not there otherwise.
- **Gestures.** Double tap, pinches and swipes on the home screen open an application or run an action.

It is the home app of the Etesian ROM, and installs on other phones (Android 12 or later) as an ordinary home app.

Some features need access that Android gives only to a system app, so they are only in the Etesian ROM and are not
shown elsewhere: the edge swipes with their actions (back, lock, screenshot and the others), the status menu, the lock
screen and the standby screen, the toolbar, single hand mode, the private space, split view, pop-up and pinning in the
task list, the notification extras (inline reply, snooze), the share sheet, Wi-Fi sharing,
emergency information, workspaces for windows and with them the windows in the AI workspace, and the widgets that switch
Wi-Fi, mobile data, Bluetooth or flight mode. On other phones,
swiping an application away to the task list works once you turn on "Etesian swipe gestures" in Android's
accessibility settings; Etesian settings, under System, lists that and the other permissions you can allow.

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
