# Testing Smart Patch on a device

Debug builds install a second launcher icon, "Smart Patch test". It fills a folder of test photos and shows input, mask, result, time and memory for each one. Use it to judge the M3 gate in `docs/BRIEF.md`.

## Test folder

Each case is two files with the same name:

| File | Content |
| --- | --- |
| `name.jpg` | The photo |
| `name.mask.png` | White where the photo has to be filled, black elsewhere |

- The mask has the same width and height as the photo when it is shown upright. If the camera stored the photo on its side, use the upright size.
- Use photos without people.
- Keep the photos out of the repository.

## Running

1. Build with `./build-apk.sh` and install the debug APK.
2. In the editor, set the Smart Patch search area and detail size you want to test. The test screen uses the same settings.
3. Copy the folder to the device, open "Smart Patch test" and choose the folder.
4. The pictures appear when all cases are done. Tap a case to see its pictures at full width. They show the area the fill worked on, scaled down to 1600 px when it is larger.

The time covers the fill and writing it into the image, as in the editor, but not opening the files. Memory is the peak of the whole app during the fill, sampled every 10 ms. Java memory includes garbage that has not been collected yet. Bitmaps count as native memory. The total adds up the times and shows the highest peaks.

Photos that need more memory than the device can give the editor are opened at a reduced size. The screen shows the size that was used.

## Report

Device, Android version, search area and detail size:

| Case | Pass or fail by eye | Seconds | MB Java | MB native |
| --- | --- | --- | --- | --- |
| Scratch on a wall | | | | |
| Wire across sky | | | | |
| Small object on grass | | | | |
| Logo on fabric | | | | |
| Object across a straight edge | | | | |
| Hole at the image border | | | | |
| 200 px hole on a 12 MP photo | | | | |

# Comparing Smart Patch with MI-GAN

Debug builds install another launcher icon, "Neural fill test". It is for stage 8.2 in [NEURAL_FILL.md](NEURAL_FILL.md). The first build downloads the model (16.3 MB) and checks its SHA-256.

1. Close other apps and tap "Measure model". It shows whether the GPU runs the whole model, the time of the first fill and the median of ten more, the extra memory, and the error when it fills a smooth gradient. A large error means that the GPU calculates wrongly.
2. Tap "Choose photo" and paint over what has to go, a little wider than the object.
3. Tap "Fill with both". Fills A and B are in random order. Choose the better one. The engine is named after the choice.
4. Repeat with the cases of the table above, and with larger objects. The list at the bottom keeps the results with the size of the hole and the times. Long-press it to copy it.

Smart Patch uses the search area and detail size that are set in the editor. Pictures larger than 1600 px are shown scaled down, which hides some blur.

The list is gone when the app is closed. Copy it before that.

# Tap to select

Debug builds install another launcher icon, "Tap to select test". It is for stage 8.3 in [NEURAL_FILL.md](NEURAL_FILL.md) and runs MagicTouch. The first build downloads the model (6.2 MB) and checks its SHA-256.

1. Close other apps and tap "Measure model". It shows the time of a tap and the extra memory on the processor and on the graphics chip, and how much of their selections is the same.
2. Tap "Choose photo" and tap the object that has to go. The selection turns magenta. Tap a missing part to add it. "Clear" starts again.
3. Tap "Fill" to see what Smart Patch makes of the selection.
4. Choose "Usable" when the selection covers the object and can be filled as it is, or "Not usable". Do this for 20 photos without people.

The list at the bottom keeps the results with the number of taps and their times. Long-press it to copy it before you close the app.
