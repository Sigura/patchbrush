# Android image editor

Raster editor for phones, tablets, foldables, Chromebooks, DeX and Android TV in one APK.
Scope, tool list and milestones: `docs/BRIEF.md`. Work on one milestone at a time; its gate decides when it is done.

## Commands

```bash
scripts/check.sh                      # the one check to run before calling work done
scripts/core-tests.sh                 # core tests with only a JDK and curl, no Android SDK
./gradlew :core:test                  # core tests through Gradle
./gradlew :core:benchmark             # inpaint timings, not part of the checks
./gradlew :app:compileDebugKotlin     # type-check the app
./build-apk.sh                        # debug APK in release/; --help lists the options
./build-deb.sh                        # Linux .deb of :desktop in release/; --help lists the options
```

One test class: `./gradlew :core:test --tests '*InpaintTest'`.

## Modules

- `core`: pure Kotlin, no `android.*` or `androidx.*` imports. Inpaint, masks, dabs, layer maths, document model and undo.
- `app`: Compose UI and Android I/O. Depends on `core`; `core` never depends on `app`.
- `migan`: the MI-GAN and MagicTouch models and LiteRT behind a Java interface. Java only, because the project's Kotlin cannot read LiteRT. Only debug builds of `app` use it.
- Algorithms live only in `core`. If code in `app` computes pixels, masks or geometry, move it to `core`.
- `core` takes and returns plain arrays and its own types. `app` converts to and from `Bitmap`.

## Conventions

- Every algorithm in `core` has JVM tests. Random steps take a seed so results repeat.
- Coordinates are document pixels unless the name says otherwise (`screenX`, `layerX`).
- Masks are one byte per pixel, row-major.
- Every edit is one undo step, including a Smart Patch fill.
- Pixel work, decoding and saving run off the main thread and can be cancelled.
- Every action is reachable by touch, by mouse and keyboard, and by TV remote.
- Layouts follow the window size, never the device type.
- Behaviour that only a device can show is reported as "verify on a device".

## Guardrails

- No Krita code: do not copy, translate or consult its source. Smart Patch uses the port in `core.inpaint`.
- No orientation lock: no `screenOrientation` and no `requestedOrientation`.
- No new dependencies without asking.
- Out of scope: captions, kohya buckets, tagging, gallery management beyond TV mode (see `docs/BRIEF.md`).
- Licence: GPL-3.0-or-later. New dependencies and copied code must be compatible with it.

## Reference code (read-only)

- `/home/sigura/vscode_img_gallery`: web editor, `src/webview/detail/editor/` and `src/shared/`.
- `/home/sigura/media_viewer`: Android platform handling, `docs/ARCHITECTURE.md` section 3.9.
