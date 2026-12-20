# Spike: canvas on an external display, tools on the phone

Question: when a phone drives an external display, can the canvas sit on the display while the tool rail, options and layers stay on the phone, both on one document?

## Answer

By the documentation, yes, in two ways. The provisional recommendation is a `Presentation`: a window on the display that belongs to the activity on the phone. It uses the `EditorViewModel` that activity already has, so the document needs no new owner, and the system closes it when the display is unplugged.

A second activity started with `setLaunchDisplayId` is the fallback. It behaves like a normal window on the display's desktop, but it needs a process-wide owner for the document.

Nothing here has run on a device. Statements marked **[device]** mean "verify on a device"; the steps are in [Device tests](#device-tests). The recommendation stays provisional until they are done.

## Comparison

Sources are numbered at the end.

| | `Presentation` | Second activity |
| --- | --- | --- |
| What it is | A `Dialog` with the context, size and density of the target display [1] | A task of its own with its own lifecycle |
| Document | Same activity, same `EditorViewModel` | Needs an owner outside both activities |
| Where it may open | Displays with `FLAG_PRESENTATION`, and not the display that shows the app's own top task. Otherwise `show()` throws `InvalidDisplayException` [1] | Public displays, or displays where the app already has activities. Otherwise the start throws. Devices without `FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS` ignore the display id [2] |
| Place on the display | Hides the other activities there [1]. Whether the taskbar stays is not documented **[device]** | A window on the desktop. Its size and position when it opens are up to the system **[device]** |
| Display unplugged | Cancelled by the system [1] | Moved to the phone, where it can be recreated [4]. It would cover the tools, so it has to notice and finish |
| App leaves the phone screen | The activity stops. Google's sample closes its presentation in `onStop` [1], and the prototype does too, so the canvas goes away | The canvas can stay open |
| Phone screen turns off | The canvas probably closes with the activity **[device]** | The canvas may stay **[device]** |
| Lifecycle | One, the activity's | Two. Activities on different displays can be resumed together since Android 10 [6] |
| Pickers, saving, drop permissions | Stay with the one activity | Have to be assigned to one of the two |
| Code | Prototype in this change, under a day | My estimate is more than a day, mostly for the owner, process death and unplugging |

## Current Android

- With a phone, the display gets its own desktop session and the phone keeps its state. The guide describes them as "two individual systems, with apps specific to each display" [4]. It describes moving windows between screens only for tablets.
- This is generally available since Android 16 QPR3, on Pixel 8 to 10 and several Samsung devices [5].
- Google's guide to connected displays starts an activity with `launchDisplayId` and does not mention `Presentation` [4].
- The `Presentation` reference has new rules for Android 16. If the conditions stop holding while a presentation is visible, the system dismisses it [1].
- The Android 16 QPR2 source shows those rules: one presentation per display, never on the display of the task that started it, and dismissed when that task moves to a display where it is not allowed. They are behind the flag `ENABLE_PRESENTATION_FOR_CONNECTED_DISPLAYS` [3]. I did not find its default value, so phones can differ **[device]**.
- On a phone that only mirrors its screen, a presentation replaces the mirrored picture. This is how the class is commonly used, but I found no sentence in the sources that guarantees it **[device]**.

## Samsung DeX

- Samsung documents using different apps on the phone and on the DeX display at once [7]. One app on both is not mentioned.
- Its example for drawing on the DeX display from the phone uses neither approach. It adds a `TYPE_APPLICATION_OVERLAY` window, which needs `SYSTEM_ALERT_WINDOW` and the user's consent in settings [8]. That permission is a bad trade for an image editor, so I left this way out.
- On `Presentation`, Samsung says it "may not be ideal for Samsung DeX apps, and can be disabled if needed" [9]. It does not say that DeX blocks it. Whether DeX shows one over its desktop is the largest unknown of the recommendation **[device]**.
- None of the five Samsung pages I read covers `setLaunchDisplayId` **[device]**.
- Since One UI 8, apps are no longer dragged to the other screen; "Send to other display" in the "More options" menu replaces that [10]. If the user sends the tools to the display, the presentation is no longer allowed there and the canvas has to return to the tools window **[device]**.
- After the update to One UI 8 some devices mirror the screen until DeX is set to "Extend" [11].
- If the phone screen is used as a touchpad for DeX, it cannot show the tools at the same time **[device]**.

## Keyboard and pointer

AOSP sends keys that belong to no particular display to the focused window of the focused display. It advises against separate focus per display on regular devices [12]. So keys follow the window that was used last:

- Shortcuts have to work in both windows. The prototype handles them in both, through the same `ShortcutKeys`.
- Holding a key on one screen while acting on the other, such as Space to pan, may stop working when the focus moves **[device]**.
- A phone has no pointer on its own screen while the mouse is on the display, so the tools are used by touch **[device]**.

## Where the document would live

**With a `Presentation`:** where it is now. `EditorViewModel` holds the document, `CanvasState` and the running jobs, and both windows belong to its activity.

**With a second activity:** a `ViewModel` is scoped to one `ViewModelStoreOwner` [13], and two activities are two owners. The smallest owner that works is a process-wide registry:

- It maps a session id to a `ViewModelStoreOwner`. The tools activity creates the id and passes it to the canvas activity in the intent. Both get the same `EditorViewModel`.
- The session ends when the last activity is destroyed for good. Configuration changes do not count. The store is cleared then, which also stops fills and strokes.
- "Open in new window" keeps creating a separate session, so its windows stay independent as they are today.
- `SavedStateHandle` now comes from the activity and keeps the file, the tool and the view. With two activities, one of them has to own that state: the tools activity.
- After process death, the system can bring back the canvas activity alone. It then finds no session and should finish.
- Pickers, saving, `setResult` and the clipboard stay in the tools activity. A drop needs `requestDragAndDropPermissions` from the activity that received it, so the canvas activity needs that part of `EditorScreen`.

**In both cases:**

- `CanvasState` mixes the document's state with that of one view: size, zoom, density, cursor. That is fine for one canvas. A second live canvas, such as a small preview on the phone, would need the two split.
- Both screens share one document, so the memory is that of one window. This does not fix the existing problem that each window opened with "Open in new window" plans its memory as if it were alone.

## Prototype

Debug builds install a launcher icon "Two screens test" (`TwoScreensActivity` in `app/src/debug`). It is the normal editor; while a presentation display is connected, the canvas moves there. Release builds do not contain it. The only change to the release code is an optional `canvasWindow` parameter on `EditorShell` and `EditorScreen`, which `MainActivity` leaves empty.

`TwoScreensTest` runs it on Robolectric with a simulated display: the canvas appears in the presentation at the size of the display, a stroke painted there can be undone, and the canvas returns when the display is removed. Robolectric does not enforce the system's window rules, so this says nothing about whether a real device allows the window.

Left out on purpose: the phone shows an empty area where the canvas was, and there is no layout for tools only. Keys work on the display only after the pointer has been over the canvas or pressed it, and the arrow keys move a layer only after that too.

## Device tests

Use a phone with Android 16 and a phone with DeX if you have both. The display takes the USB port, so connect adb over Wi-Fi.

```bash
adb install -r release/patchbrush-debug.apk
adb logcat -s TwoScreens
```

1. Set the display to extend (desktop or DeX). Open "Two screens test" **on the phone** and open a photo. Expected: the canvas on the display, the tools on the phone. The log lists the displays and says where the canvas went, or that the display refused it.
2. Note what happens to the taskbar and to other windows on the display.
3. Paint on the display with the mouse. Then change the tool, the brush size and the active layer on the phone, and paint again. Expected: every change applies to the next stroke.
4. Right-click the canvas, and open the Save menu on the phone. Expected: each menu opens on its own screen.
5. With a keyboard, click the canvas and press B, then Ctrl+Z. Tap the phone and repeat. Expected: both work from both screens. Hold Space and drag on the canvas.
6. Paint with the mouse only for longer than the phone's screen timeout. Does the phone turn off, and does the canvas close?
7. Press Home on the phone, then return. Expected: the canvas closes and comes back with the same document.
8. Unplug the display in the middle of a stroke and plug it in again. Expected: the canvas returns to the phone and back, and no finished edit is lost.
9. DeX: use "Send to other display" on the tools window. Expected: the canvas joins the tools in one window.
10. Set the display to mirror and repeat step 1.
11. For the second activity, take the display id from the log and open a normal editor window on the display:

    ```bash
    adb shell am start --display ID -f 0x18000000 -n com.patchbrush/.MainActivity
    ```

    Note the size of the window and whether it keeps the focus. Unplug the display and see where the window goes. The shell may be allowed more than an app, so this tests the window, not the permission.

### What decides

| Result | Decision |
| --- | --- |
| Steps 1, 3, 5 and 8 pass on Android and DeX | `Presentation` |
| The display refuses the window, or the canvas gets no input | Second activity, if step 11 works |
| Losing the canvas in step 6 or 7, or hiding the desktop in step 2, is not acceptable to you | Second activity, if step 11 works |
| It works on only one of the two | Ship it there, and keep the normal one-window editor on the other |

## Sources

Read on 2026-12-20.

1. [Presentation](https://developer.android.com/reference/android/app/Presentation)
2. [ActivityOptions.setLaunchDisplayId](https://developer.android.com/reference/android/app/ActivityOptions#setLaunchDisplayId(int)); see also [Activity launch policy](https://source.android.com/docs/core/display/multi_display/activity-launch)
3. [PresentationController, Android 16 QPR2](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-qpr2-release/services/core/java/com/android/server/wm/PresentationController.java)
4. [Support connected displays](https://developer.android.com/develop/adaptive-apps/guides/support-connected-displays)
5. [Android devices extend seamlessly to connected displays](https://developer.android.com/blog/posts/android-devices-extend-seamlessly-to-connected-displays)
6. [Multi-resume](https://source.android.com/docs/core/display/multi_display/multi-resume)
7. [How Samsung DeX works](https://developer.samsung.com/samsung-dex/how-it-works)
8. [Samsung DeX: Optimizing your app](https://developer.samsung.com/samsung-dex/modify-optimizing)
9. [Samsung DeX: Optional compatibility features](https://developer.samsung.com/samsung-dex/modify-optional.html)
10. [Samsung DeX FAQ](https://www.samsung.com/us/support/answer/ANS00089744)
11. [External display mirrors the screen instead of launching DeX](https://www.samsung.com/us/support/troubleshoot/TSG10007466/)
12. [AOSP: Displays, "Per-display focus"](https://source.android.com/docs/core/display/multi_display/displays)
13. [ViewModel overview](https://developer.android.com/topic/libraries/architecture/viewmodel)
