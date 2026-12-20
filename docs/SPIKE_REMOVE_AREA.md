# Spike: Smart Patch with a TV remote

Question: can a person remove a small object from a photo with only a remote, in under 30 seconds?

## Answer

Not known yet: nobody has timed it on a TV. The prototype is in the debug build, and the steps are below.

If the median is 30 seconds or more, or the result often needs a second try, leave Smart Patch out of TV mode until stage 8.3 can suggest objects. Choosing a suggestion would replace the slow part, which is placing the rectangle.

## How it works

"Remove area" in the action row shows a rectangle in the middle of the image. Its sides are a fifth of the shorter side of the image.

| Key | Effect |
| --- | --- |
| Arrow, short press | Moves the rectangle by a quarter of its own size, so a small one moves in small steps |
| Arrow, held | Right: wider. Left: narrower. Down: taller. Up: lower. Each repeat changes the side by 5%, around the centre |
| OK | Fills the rectangle with the same fill as a selection in the editor. One undo step |
| Back | Cancels, also while the fill runs |

A fill that fails, for example without enough surrounding pixels, shows the message and keeps the rectangle.

## What the numbers suggest

On a photo of 4000 x 3000 pixels, the rectangle starts at 600 x 600 and moves 150 pixels per press. An object 1500 pixels to the left of the centre and 900 above it is 10 + 6 = 16 presses away. An object of 300 x 300 pixels needs about 14 repeats on each of two sides to fit, and a smaller rectangle then needs twice as many presses for the same way. It is faster to move first and shrink later.

This counts presses only. How fast a person presses, how often they overshoot and how long the fill takes on a TV are what the test has to show.

## Device test

You need a TV or a TV box without a mouse, a stopwatch, and three photos of about 12 megapixels, each with one small object (about 5 to 10% of the width) on a plain or textured background: one near the middle, one near an edge, one in a corner.

1. Install the debug build: `adb install -r <apk>`.
2. Start "Remove area test" from the launcher of the TV. If it is not there: `adb shell am start -n com.patchbrush/.removearea.RemoveAreaActivity`.
3. Open a photo, press OK and move to "Remove area".
4. Start the stopwatch when you press OK on "Remove area".
5. Move the rectangle over the object, change its size and press OK.
6. Stop the stopwatch when the object is gone and the action row is back. Write down the time, the part of it spent on the fill, and whether the result is good enough to keep.
7. Do each photo three times. Leave the viewer with Back and "Discard" in between.
8. If possible, repeat it with a person who has not seen it before. Give them only the hint on the screen.

| Photo | Try 1 | Try 2 | Try 3 | Of that, fill | Good enough |
| --- | --- | --- | --- | --- | --- |
| Middle | | | | | |
| Edge | | | | | |
| Corner | | | | | |

Also note whether holding an arrow to resize is found without help, and whether the dashed outline can be seen from the sofa.

## Missing for a real version

TV mode has no Undo. After a bad fill, the only way back is to leave the image and discard every change.
