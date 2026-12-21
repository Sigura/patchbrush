# Project brief: Android image editor

## Product

A raster image editor for Android with layers, brush tools, selections, crop and a Smart Patch Tool (content-aware fill: paint over a spot, scratch or watermark and it is rebuilt from its surroundings).

One APK runs on phones, tablets, foldables, Chromebooks and Android laptops, Samsung DeX and Android TV. Touch, pen, mouse, keyboard and TV remote are all supported inputs.

## Feature source: the web editor

The features come from the image editor in `Sigura/vsgallery` (local checkout `/home/sigura/vscode_img_gallery`, read on branch `claude/smart-patch-tool`). The tool list below is from `README.md` and `src/webview/detail/editor/editorBar.ts`; the code is in `src/webview/detail/editor/` and `src/shared/`.

| Tool | Key | Behaviour and options |
| --- | --- | --- |
| Pan | H | Space + drag or the middle button pans with any tool |
| Brush | B | Size, hardness, opacity, flow, spacing; pen pressure can control size and flow; Shift + click draws a line, Shift + drag resizes, Ctrl or Alt + click, or the pen with its side button held, picks a colour |
| Line | U | Drag from start to end; paints a straight brush stroke with the brush options and colour |
| Eraser | E | Same stroke options as the brush |
| Wet paint | R | Smudges existing colours and mixes in the brush colour; adds wetness and mix (0 = smudge only) |
| Clone stamp | S | Alt + click sets the source; can sample the visible image instead of the active layer |
| Smart Patch | J | Fills the painted area on release, or several areas at once with Apply; search area (Near, Normal, Wide), detail size (patch radius, 2 to 8 px) and a switch for the mask overlay |
| Eyedropper | I | Sample size 1 px, 3×3 or 5×5; recent colours |
| Crop | C | Free, original ratio, 1:1, 4:3, 3:4, 3:2, 2:3, 16:9, 9:16; size can snap to multiples of 8 or 64 |
| Move layer | V | Drag to move, corner handles scale, Shift keeps the ratio, arrow keys nudge |
| Rectangle selection | M | Shift adds, Alt subtracts |
| Lasso | L | Freehand selection; Shift adds, Alt subtracts |
| Magic wand | W | Contiguous selection with a tolerance of 0 to 255 per channel; Shift adds, Alt subtracts |

Brush size can be set in screen pixels (constant at any zoom) or image pixels.

- Selection actions: content-aware fill, clear to transparent, invert, select all, deselect.
- Layer actions: show or hide, reorder, merge down, delete, add from the clipboard or a dropped image file. The web editor has no layer opacity or blend modes.
- Document actions: rotate left or right, flip horizontally or vertically, undo, redo, hold to see the original, save over the original, save as.

## Platform source: android-explorer

Platform handling comes from `Sigura/android-explorer` (local checkout `/home/sigura/media_viewer`), described in its `docs/ARCHITECTURE.md`, section 3.9 "Samsung DeX and desktop windows".

Reuse:

- **Display switches.** `configChanges` covers orientation, size, density, keyboard, navigation and UI mode, so entering or leaving DeX does not recreate the activity. Samsung's `keepalive.density` and `multidisplay.keep_process_alive` meta-data stop older DeX versions from killing the app.
- **Window size.** `dex.launchwidth` and `dex.launchheight` of 0 open the app full screen in DeX. Elsewhere, a `<layout>` with 100% default width and height does the same, with a 400 × 320 dp minimum. `resizeableActivity` is true.
- **Title bar.** Desktop windows report it as a caption-bar inset, so the top bar is padded with `statusBars ∪ captionBar`, or the screen uses `safeDrawing`.
- **Right-click.** DeX can turn an unhandled right-click into Back. `MainActivity` drops a mouse Back that arrives within 500 ms of a right-button press. The source marks this as a heuristic that still needs checking on a DeX device.
- **Focus.** On Android 9 and older, a visible window is paused when it loses focus. Save state on `ON_PAUSE`, but do not cancel running work until `ON_STOP`.
- **Desktop detection.** Samsung's `semDesktopModeEnabled`, read by reflection, for DeX and `FEATURE_PC` for Chromebooks, read again on every configuration change.
- **Drag, drop and clipboard.** Drag out with `startDragAndDrop` and `FileProvider` URIs; take drops with `dragAndDropTarget` and `requestDragAndDropPermissions`; Ctrl + C and Ctrl + V use content URIs. Here a dropped or pasted image becomes a layer.
- **Android TV.** From the manifest: a `LEANBACK_LAUNCHER` entry, with leanback and touchscreen declared as not required.

Leave behind the slideshow taskbar delay, the slideshow window checks and the file move and copy rules for drops, which only serve a file browser.

## Smart Patch source

The Smart Patch Tool uses the fill from `src/shared/inpaint.ts` at vsgallery commit `b590e25`: multi-scale PatchMatch with patch voting, after Wexler et al. 2007. It is ported to `core.inpaint` and checked against golden files from the web editor. No Krita code is used.

The current web editor has a newer fill with an "accuracy" setting. That fill is not part of this port. The area searched is the hole plus a margin of at least 24 px (`contextRect`). The Search area option sets the margin as a share of the hole's longer side: Near 50%, Normal 75% (the default) or Wide 150%.

## Saving

- Save writes over the original only when the app may write to it, can encode its format and holds it complete: at full size and not one frame of an animation. If writing fails, the original is put back. Otherwise it opens the system dialog for a copy. Photos from the Photo Picker are read-only, so they always go that way.
- PNG, JPEG and WebP keep their format. Other formats become JPEG, or PNG when they have transparency.
- JPEG files keep the camera, date and location data that Android lets the app read. The embedded thumbnail is dropped, because it would still show the unedited image. Edited Ultra HDR photos lose their gain map for the same reason and are saved in standard range.

## Modules

- `core`: pure Kotlin with no Android imports. Holds inpainting, selection masks, brush dabs, layer maths and the document model (layers, edits, undo history). It works on plain pixel arrays and is tested on the JVM.
- `app`: the Compose UI and Android I/O (opening, decoding, encoding and saving images, clipboard, drag and drop, input events, settings). Depends on `core`.

The web sources for `core` are `inpaint.ts`, `mask.ts`, `dabs.ts` and `layerMath.ts` in `src/shared/`, and `document.ts` in the editor folder. `document.ts` draws on a browser canvas, so its model has to be separated from its rendering.

## Milestones

Each milestone also has to pass every earlier gate.

| | Scope | Gate |
| --- | --- | --- |
| M0 | Foundations (built): Gradle project with `core` and `app`, `scripts/check.sh` and the GPL-3.0 `LICENSE` file | `scripts/check.sh` passes; the debug APK builds; an Android import in `core` fails the build |
| M1 | Core algorithms (built): inpaint, masks, dabs, layer maths | Kotlin versions of the cases in the web editor's `inpaint.test.ts` and `mask.test.ts` pass; the inpaint output matches the golden files within 1 level per channel |
| M2 | Editor shell and canvas (built): layouts for compact, medium and expanded windows, tool rail, open, zoom and pan | Robolectric tests of the shell, zoom and pan pass |
| M3 | Smart Patch Tool (built): painted areas and content-aware fill of a selection | Fill runs off the main thread, is one undo step and can be cancelled. Owed: time and memory for a 12 MP image are measured on a phone and accepted by the owner |
| M4 | Document model, save, selections, paint tools, crop and layers (built, except full-size editing of large images) | Undo and redo restore identical pixels, strokes and layer operations pass, edits never change pixels outside the selection, and crop sizes match the ratio and snap, all in JVM tests. Owed: images larger than one drawable bitmap are edited and saved at full size; on a phone, a PNG opened and saved unedited keeps the same pixels and every action works by touch |
| M5 | Desktop: DeX, desktop windowing, Chromebooks and laptops, mouse and keyboard, clipboard and drag and drop | Device checklist passes: resizing and the DeX switch keep the document; all tools work with mouse and keyboard; an image pasted with Ctrl + V or dropped from another app becomes a layer |
| M6 | Stylus and foldables, including pen pressure for size and flow | On a tablet with a pen, strokes follow the pen and pressure changes size and flow; folding and unfolding keep the document |
| M7 | Android TV. On a TV without a touchscreen or a mouse: a start screen with recent images and folders, a viewer, and simple edits (rotate, flip, crop to a ratio, compare, save, delete). With a mouse or a touchscreen, the normal editor. Review of a folder, also from the normal editor: keep, mark for deletion or skip each image, and delete the marked ones at the end | Robolectric tests drive every TV screen with remote keys only; on a TV, every control is reachable with the remote |
| M8 | Optional: neural fill (8.2 measurements, 8.4 MI-GAN as a second fill engine), and 8.3: tap to select an object | Set in [NEURAL_FILL.md](NEURAL_FILL.md): [8.2](NEURAL_FILL.md#measurements-for-stage-82), [8.3](NEURAL_FILL.md#stage-83-tap-to-select-an-object), [8.4](NEURAL_FILL.md#stage-84-mi-gan-as-a-second-fill-engine). 8.4 starts only if the results of 8.2 do not stop M8 |
| M9 | Optional: Android AI integration (AppFunctions), in three stages: 9.1 open, describe and save; 9.2 rotate, crop to a ratio, remove an area, and the activity list; 9.3 flip, resize and remove a color region | The gate of each stage in [AI_INTEGRATION.md](AI_INTEGRATION.md#stages) passes. 9.1 starts with a spike and stops there if no caller can pass in a URI that the app can read |
| M10 | Release: recovery after process death ([stage 10.1](#stage-101-recovery-of-unsaved-work)), accessibility, signed build | Unsaved work survives a killed process; the minified release APK passes the device checklists of M5 to M7; the app shows its licence and where to get the source |

### Stage 10.1: recovery of unsaved work

Today the tool, the image URI and the zoom come back after Android ends the process. Edits are lost.

- After each history entry, write the unsaved state of the document to the private storage of the app. This runs off the main thread and does not block the next edit.
- When the app starts with recovery data for the same URI, restore the document and its history mark, and say so in a message with a Discard action.
- Remove the recovery data on save, on discard and when the source image is gone.
- Limit its size. Above the limit, keep the flattened result without the history. Write an image that is made of tiles tile by tile.

Gate: a Robolectric test edits, recreates the ViewModel from its saved state and finds identical pixels. Another shows that the data is gone after a save.

## Out of scope

- Captions
- Kohya buckets, including the SDXL and SD 1.5 bucket presets in the web crop tool
- Tagging
- Gallery management, except what TV mode needs: many TVs have no app to pick a file, so it lists images and folders and can delete the open image. The normal editor opens the same list to review a folder

## Licence

GPL-3.0-or-later, decided by the owner on 2026-12-19. The code ported from the web editor is the owner's own work. There it is under the PolyForm Noncommercial License 1.0.0; here the owner releases it under GPL-3.0-or-later.
