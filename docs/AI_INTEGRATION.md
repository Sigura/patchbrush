# AI integration on Android

Question: which ways for an AI agent to use this editor are worth building for phones, and what should an agent be able to call?

Sources were read on 2026-12-20. "Unconfirmed" marks what the official pages do not say.

## Answer

- Build AppFunctions. It is the only entry point where an agent can edit an image without opening the app. Expect few users at first: it needs Android 16, and Gemini can use it only through a developer preview.
- Skip the ML Kit GenAI Agent API and the other ML Kit GenAI APIs. Their terms are proprietary and add restrictions that the GPL does not allow.
- Ship first: `openImage`, `describeDocument`, `rotate`, `cropToRatio`, `removeArea` and `save`.

The build already uses what this needs: `compileSdk` 37 and Android Gradle Plugin 9.1.

## Part 1: what the official pages say

### AppFunctions

| | |
| --- | --- |
| Stable version | 1.0.0, released on 18 November 2026. Newest: 1.1.0-alpha02, 16 December 2026 ([release notes](https://developer.android.com/jetpack/androidx/releases/appfunctions)) |
| Android version | ["AppFunctions is available on devices running Android 16 or higher."](https://developer.android.com/ai/appfunctions) |
| Build | ["your project `compileSdk` be set to API level 37 or higher. Your project must use Android Gradle Plugin 9.1.0 or higher."](https://developer.android.com/ai/appfunctions/add-appfunctions) |
| Library licence | Apache-2.0, according to the package metadata on Google's Maven repository. Compatible with GPL-3.0-or-later |

The pages disagree about how finished it is. The release notes list 1.0.0 as released, while the overview says: ["AppFunctions is in an experimental preview as we refine the API surface, and is subject to change."](https://developer.android.com/ai/appfunctions) The guide still shows 1.0.0-rc01.

Declaring functions ([guide](https://developer.android.com/ai/appfunctions/add-appfunctions)):

- A service class annotated with `@AppFunctionServiceEntryPoint`, with a `suspend` function annotated with `@AppFunctionDeclaration` for each action. A KSP compiler generates the rest, so KSP is a new build plugin.
- Parameters and results are simple types or classes annotated with `@AppFunctionSerializable`. The agent reads the KDoc comments as descriptions.
- "By default, an AppFunction implementation runs in the Android UI thread." Pixel work has to move off it.
- A function can be switched on and off at run time with `setAppFunctionEnabled`.

Experimental in the library, according to the release notes: registering functions at run time, text resources in results, and `@AppFunctionSignature`. None of them is needed here.

Testing without Gemini:

- `adb shell cmd app_function list-app-functions --package <package>` lists the functions, and `execute-app-function` calls one.
- Google's [testing agent](https://github.com/android/appfunctions) (Apache-2.0) runs on "Android 16 (API 36) or higher" and is installed by a script "with elevated privileges".
- The library has a testing package, `appfunctions-testing`.

### How an agent gets access

- The caller needs `EXECUTE_APP_FUNCTIONS`. The [overview](https://developer.android.com/ai/appfunctions) calls it "a privileged permission, which Android grants only to authorized system assistants." An ordinary app from a store cannot call the functions of another app.
- Gemini is not open to every developer: ["To test and publish your AppFunctions with Gemini, apply for the Connected Apps Platform developer preview."](https://developer.android.com/ai/appfunctions) Who gets accepted is unconfirmed.
- Gemini also needs a "connected app" of the type Android MCP, [linked to the app on Google Play](https://developer.android.com/ai/appfunctions/create-manage-connected-apps). It is made in Google's connected apps console. Before it is published, "only the testers on your connected app's tester list can use it."
- So a copy of this app that does not come from Google Play can be tested with adb and the testing agent. Gemini support for it is not described.

### ML Kit GenAI Agent API

Here the app itself would run an agent with Gemini Nano.

- State: ["This API is offered in preview, and is not subject to any SLA or deprecation policy."](https://developers.google.com/ml-kit/genai/agent/android) The version is 1.0.0-alpha2.
- Devices: Android 14 or higher and ["enrolled in the AICore Developer Preview program"](https://developer.android.com/ai/gemini-nano/mlkit-agent-api), or devices sold with Gemini Nano 4.
- Tools: a limit on their number is unconfirmed. The examples use text and whole numbers as arguments. The page warns: "Gemini Nano generates tool call names without strict schema constraints". A run stops after 10 turns by default.
- Licence: see below.

### ML Kit GenAI APIs

The page named in the task, `developer.android.com/ai/gemini-nano/ml-kit-genai`, returns 404. These facts come from the [ML Kit overview](https://developers.google.com/ml-kit/genai) and the pages of each feature.

| API | State | Languages |
| --- | --- | --- |
| Image description | Beta | English |
| Summarization | Beta | English, Japanese, Korean |
| Proofreading, rewriting | Beta | English, Japanese, French, German, Italian, Spanish, Korean |
| Prompt | Released, with some parts experimental | Unconfirmed |

- None of them edits pixels. Only image description relates to this app, and captions are out of scope in `docs/BRIEF.md`.
- Devices: the overview lists about 110 models by name. The four features in beta do not work "on devices with an unlocked bootloader".
- Availability: `checkFeatureStatus()` returns `UNAVAILABLE`, `DOWNLOADABLE`, `DOWNLOADING` or `AVAILABLE`.
- They work only while the app is in the foreground, and each app has a quota.

### ML Kit terms and the GPL

The packages name the "ML Kit Terms of Service" as their licence. The [terms](https://developers.google.com/ml-kit/terms) say "you may not reverse engineer or attempt to extract the source code", and the [GenAI terms](https://developers.google.com/ml-kit/genai-terms) add "You may not use the Services to develop models or products that compete with the Services" and an age limit of 18.

The GPL does not allow extra restrictions like these on a program that is passed on as a whole. My reading is that ML Kit cannot be part of this app as it is licensed now. The owner could add an exception to their own code, but not to GPL code by others that is added later. This is not legal advice.

## Phone suitability

| | AppFunctions | ML Kit GenAI Agent API | ML Kit GenAI APIs |
| --- | --- | --- | --- |
| Phones today | Android 16 or higher | Android 14 or higher with the AICore preview or Gemini Nano 4 | About 110 listed models |
| Share of phones | About 26%: [press reports](https://digg.com/tech/beiog9l1) of Google's figures for October 2026 give 25.4% for Android 16 and 1% for Android 17. Phones where Gemini may call the app: unconfirmed, far fewer | No figure found | No figure found |
| Offline | The functions are. Whether Gemini can call them offline is unconfirmed | Yes, once the model is there | Yes, once the model is there |
| Download | None for this app | Gemini Nano, through AICore. Size unconfirmed | The same, plus a part for each feature |
| On other phones | Nothing. Android never calls the service, and the app shows no trace of it | The app would have to hide the feature | The same |

To leave no trace on phones without AppFunctions, show the "Agent activity" entry only after a first call.

## Part 2: functions

An agent opens an image, gets a `documentId`, edits, and saves. All of it works without a window. Coordinates and sizes are document pixels with the origin at the top left, after the photo is turned upright.

| Function | Description for the model | Parameters | Result | Fails when |
| --- | --- | --- | --- | --- |
| `openImage` | Opens an image for editing and returns an ID for the other functions. Changes nothing in the file. | `uri`: content URI the caller has access to | `documentId`, width and height in px, format, `canOverwrite` | No access; not an image; too large; too many open documents |
| `describeDocument` | Returns the size, format and unsaved edits of an open image. Does not describe what the image shows. | `documentId` | Width and height in px, format, list of edits, `hasUnsavedChanges` | Unknown ID |
| `rotate` | Turns the image by a quarter or half turn. | `documentId`; `degreesClockwise`: 90, 180 or 270 | New width and height in px | Unknown ID; other angle |
| `flip` | Mirrors the image. | `documentId`; `direction`: `horizontal` swaps left and right, `vertical` swaps top and bottom | `documentId` | Unknown ID; other direction |
| `cropToRatio` | Cuts the image to a width-to-height ratio, as large as possible. | `documentId`; `ratioWidth` and `ratioHeight`: whole numbers from 1 to 100; `centerX`, `centerY`: px, optional, default is the middle | New width and height in px, the area that was kept | Unknown ID; ratio or point out of range |
| `resize` | Scales the image down so that its longer side has the given length. Never enlarges it. | `documentId`; `longSide`: px, at least 16 | New width and height in px | Unknown ID; longer than now |
| `removeArea` | Removes what is inside an area and fills it from the surroundings. Works best for small objects on an even background. Takes several seconds. | `documentId`; `points`: 3 to 200 corners of a polygon in px, or two opposite corners of a rectangle | Filled area in px, seconds taken | Unknown ID; area outside the image; more than a quarter of the image; not enough surroundings; out of memory |
| `removeColorRegion` | Removes a connected region of similar color around a point and fills it from the surroundings. | `documentId`; `x`, `y`: px; `tolerance`: 0 to 255 for each color channel, default 32 | Filled area in px, share of the image in percent | As `removeArea`; point outside the image |
| `save` | Writes the image to a file. Without `targetUri`, overwrites the original. No backup is kept and it cannot be undone. | `documentId`; `targetUri`: content URI with write access, optional | URI that was written, size in bytes | Unknown ID; no write access; file cannot be replaced; storage full |

`rotate`, `flip`, `removeArea` and `removeColorRegion` use what `core` already has. `resize` needs new code there. The defaults and limits in the table are proposals.

### Rules

- **Overwriting.** `save` without `targetUri` replaces the original, as decided, and its description says so. Google's [guidelines](https://developer.android.com/ai/appfunctions/quality-guidelines) say "Perform only safe, non-destructive tasks", so a review may object. The app can write to the original only when the caller passes on write access. The dialog that Android shows otherwise needs a window.
- **Access.** Only `content` URIs that the caller has granted. No file paths, no search, no list of images. The app holds the gallery permission itself, so it must check the caller's own access. Otherwise an agent could reach any photo through it.
- **Size.** `openImage` uses `imageLimits` from `ImageLoader.kt`, which is at least 25 million pixels and more on phones with more memory. The editor opens a larger image at a reduced size. For an agent that would lead to a silent loss when it saves, so `openImage` fails and names both numbers, for example "The image has 50 million pixels. This phone can edit up to 32 million."
- **Open documents.** Two at most, sharing the memory budget. A document closes after 10 minutes without a call, and its unsaved edits are lost. Later calls get the error for an unknown ID.
- **Errors.** Each failure uses the matching `AppFunctionException` with a sentence that says what to change. The guidelines ask for this: "Don't let other exceptions escape your function."
- **Agent activity.** Every call is listed in the app with the time, the calling app, the function, the file and the result, also when it failed. The list stays on the phone and can be cleared.

## Which to ship first

1. `openImage`, `describeDocument` and `save`. Nothing works without them.
2. `rotate` and `cropToRatio`. They are quick and easy to check.
3. `removeArea`. It is the reason to use this editor and not another one.

Later: `flip`, `resize` and `removeColorRegion`. The last one can fill far more than the agent meant, so it needs the activity list and some experience first.

## Stages

Milestone M9 in [BRIEF.md](BRIEF.md). Each stage is a pull request of its own, branched from master after the one before it is merged. The functions, their failures and the rules are those of Part 2.

### 9.1 Open, describe and save

The owner approves the dependencies first: AppFunctions 1.0.0, its KSP compiler, the KSP plugin, and `appfunctions-testing` for tests.

Spike: find out how an agent grants this app access to a URI it passes in, with Google's testing agent and with `adb shell cmd app_function execute-app-function`. Record under "Passing images in" what works: the access granted, whether opening the URI worked, and the Android version. If no caller can pass in a URI that the app can read, stop and tell the owner what that means for M9.

On 2026-12-20 the owner decided to build `EditSession` before the spike has run on a phone. On 2026-12-21 the owner decided to build the three functions as well, in a draft pull request that stays a draft until the spike's result is recorded here.

Then:

- `EditSession` in `core` with an Android implementation: open from a URI, apply operations, save. It depends on neither Compose nor an Activity, and uses `EditDocument` and the existing code for loading and saving. Operations are a sealed class, and their validation returns typed errors.
- `openImage`, `describeDocument` and `save`, each a thin wrapper over `EditSession`.
- When the caller granted read access only, `save` fails with a sentence that says write access is missing. It shows no dialog.
- `checkUriAccess` stays in debug builds only.

Gate:

- Core tests cover the validation, and a session that opens, describes and saves a synthetic image.
- A test with `appfunctions-testing` calls the three functions and checks the saved file.
- The pull request shows the output of `list-app-functions` from a device and says what could not be tested without access to Gemini.
- The pull request lists the added dependencies with their licences.
- `scripts/check.sh` passes.

### 9.2 Rotate, crop, remove an area, and the activity list

- `rotate`, `cropToRatio` and `removeArea`. `removeArea` runs Smart Patch through the existing fill code, reports progress and can be cancelled.
- `removeArea` rejects an area outside the image or larger than a quarter of it.
- "Agent activity", as in the rules. Its entry appears only after a first call and is reachable by touch, keyboard and remote.
- Find out whether Android stops a function that runs for several seconds, with a long `removeArea` on a 12 MP image, and record it in this document.

Gate:

- Core tests cover the validation of the three operations.
- A test with `appfunctions-testing` runs open, rotate, `removeArea` and save, and checks that the pixels outside the area are unchanged.
- A Robolectric test shows the "Agent activity" entry after a call and not before.
- `scripts/check.sh` passes.

### 9.3 Flip, resize and remove a color region

Starts only after the owner has used 9.2 with an agent and the activity list shows how agents call `removeArea`.

- `flip`, `resize` and `removeColorRegion`. `resize` needs new scaling code in `core`. It only scales down and keeps the aspect ratio.
- `removeColorRegion` fails when the region is larger than a quarter of the image. The activity list shows its area in percent.

Gate:

- Core tests cover `resize` and the limit on the region.
- A test with `appfunctions-testing` runs each function and checks the result.
- `scripts/check.sh` passes.

## Open risks

- **Passing images in.** The code of AppFunctions 1.0.0 and of the testing agent (commit `171e0e0`) was read on 2026-12-20. Nothing has run on a device yet.
  - A request has no field for access to a URI. `AppFunctionUriGrant` covers only URIs that a function returns. The agent has to call `Context.grantUriPermission` for this app before it calls the function.
  - The testing agent does that for each `content` URI in the parameters, also when the parameter is a string. It grants read access only, so `save` over the original or to a `targetUri` is expected to fail with it.
  - Android gives `AppFunctionService` the package name of the caller, but the library does not pass it on to the functions. `checkUriPermission` for this app's own UID may replace the check of the caller, because an app can only grant what it can access itself. Whether the result ignores the gallery permission has to be seen on a device.
  - The debug build has a function for this, `checkUriAccess`. It reports the access that was granted and whether opening the URI works.
- **Finding the object.** The agent has to give pixel coordinates. Whether Gemini can do that well enough for `removeArea` is unknown.
- **Time.** Whether Android stops a function that runs for several seconds is unconfirmed.
- **Access to Gemini.** Google can turn down the application, and the rules of the preview can change.
- **Build.** Android Gradle Plugin 9 is a major update and needs its own pull request, before this work.
- **Process death.** Open documents are lost when Android ends the app between two calls.
