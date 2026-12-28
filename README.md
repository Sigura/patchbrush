# Patchbrush

A raster image editor for Android with layers, brushes, selections, crop and Smart Patch: paint over a wire, a scratch or a logo and it is rebuilt from its surroundings. One APK runs on phones, tablets, foldables, Chromebooks, Samsung DeX and Android TV, with touch, pen, mouse, keyboard or a TV remote.

![The editor in a wide window, with a wire marked for Smart Patch](docs/images/editor-desktop.png)

On a phone, the bars fade while you draw, Brush and Wet take their colour from the image first, and the start screen lists the images opened last:

<img src="docs/images/phone-tour.gif" alt="A tour of the editor on a phone: start screen, Heal, picking a colour, brush options, drawing, a selection, layers, the menu and full screen" width="320">

Smart Patch with the Heal options on a phone, then a selection and the crop frame on a tablet:

<a href="docs/guide/smart-patch.md"><img src="docs/images/smart-patch.png" alt="A wire marked with the Heal tool on a phone, with its options open" height="360"></a>
<a href="docs/guide/editor.md"><img src="docs/images/selection.png" alt="A rectangle selection on a tablet" height="360"></a>
<a href="docs/guide/editor.md"><img src="docs/images/crop.png" alt="The crop frame at 16:9 on a tablet" height="360"></a>

## Contents

- [The editor](docs/guide/editor.md): screen layouts, tools, layers, opening images
- [Smart Patch](docs/guide/smart-patch.md): removing objects with the Heal tool or a selection
- [Touch, pen, mouse and keyboard](docs/guide/input.md): gestures and shortcuts
- [Saving and recovery](docs/guide/saving.md): where files go, formats, unsaved changes, the crash screen
- [Android TV](docs/guide/tv.md): the TV start screen, viewer and folder review
- [Testing on a device](docs/TESTING.md) and the [project brief](docs/BRIEF.md) with the milestones

## Install

There is no store release yet. Build the APK yourself (below) and install it with a USB or Wi-Fi debugging connection:

```bash
adb install -r release/patchbrush-debug.apk
```

`./build-apk.sh --install` builds and installs in one step.

## Build

You need JDK 17 or newer (JDK 21 for the app tests) and an Android SDK with platform 37 (`ANDROID_HOME` set, or the SDK in a usual place).

```bash
./build-apk.sh                       # debug APK in release/patchbrush-debug.apk
./build-apk.sh --variant release     # minified APK, signed with keystore.properties or the shared key (see --help)
./build-apk.sh --help                # all options
```

`keystore.properties` sits in the project root, outside git, with `storeFile` (a path from the root), `storePassword`, `keyAlias` and `keyPassword`.

`build-apk.sh` finds Java and the SDK on its own and says how to install them when they are missing.

## Develop

```bash
scripts/check.sh               # core tests, app tests and lint: run before calling work done
scripts/core-tests.sh          # core tests with only a JDK and curl, no Android SDK
./gradlew :core:test --tests '*InpaintTest'   # one test class
scripts/docs-screenshots.sh    # renders the pictures in docs/images
./gradlew :app:testDebugUnitTest --tests '*PhoneScreenshotTest' -Proborazzi=record   # phone screens in app/build/outputs/roborazzi
```

The code is in three modules:

- `core`: pure Kotlin with no Android imports: Smart Patch, masks, brush dabs, layer maths, the document model and undo. Tested on the JVM.
- `app`: the Compose UI and Android input and output.
- `migan`: optional neural fill and tap-to-select models, used only by test screens in debug builds.

The pictures in `docs/images` are rendered by `DocsScreenshotTest` and `TvModeTest` in Robolectric, so they show the current UI without a device. `phone-tour.gif` joins the `PhoneScreenshotTest` screens with ffmpeg, 1.8 s each, 320 px wide.

## Licence

GPL-3.0-or-later, see [LICENSE](LICENSE).
