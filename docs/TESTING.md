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

Photos above 25 million pixels, or with a side longer than the device can draw, are opened at a reduced size. The screen shows the size that was used.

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
