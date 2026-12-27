# Touch, pen, mouse and keyboard

[Back to the README](../../README.md)

Every action works by touch, by mouse and keyboard, and by TV remote.

## Touch

| Gesture | What it does |
| --- | --- |
| Two fingers: pinch or drag | Zoom and move the image, with any tool |
| Second finger during a stroke | Cancels the stroke and zooms instead |
| Two-finger tap | Undo |
| Three-finger tap | Redo |
| Four-finger tap | Full screen on and off |
| Double tap | Switches between fitting the image and 100%, for tools that do nothing on a tap (Pan, Crop, Move, Rectangle and Lasso select) |
| Long press with Brush, Eraser, Wet or Clone | Cancels the stroke and picks the colour under the finger |
| Hold Compare in the top bar | Shows the image as it was opened |

## Pen

- Under "More settings" in the tool options, "Pen pressure sets the size" and "Pen pressure sets the flow" let the pen pressure set the brush size and flow. For Heal, "Pen pressure sets the mask width".
- "Draw with the pen only": once a pen has touched the screen, fingers only move and zoom the image.
- A palm resting on the screen does not paint, and fingers are ignored for a moment after the pen lifts.
- The side button held picks a colour, like Ctrl + click. The eraser end of a pen erases.

## Mouse and trackpad

| Input | What it does |
| --- | --- |
| Wheel, or Ctrl + wheel | Zooms at the pointer |
| Alt + wheel, Shift + wheel | Moves the image up and down, or sideways |
| Middle button drag, or Space + drag | Moves the image with any tool. The pointer turns into a hand |
| Right-click | A menu with Undo, Redo, Cut, Copy, Paste as layer and the selection actions |
| Alt + click with Clone | Sets the source |
| Shift + click with a brush-sized tool | Draws a straight line from where the last stroke ended |
| Shift + drag with a brush-sized tool | Changes the brush size instead of painting: right is larger, left is smaller |
| Ctrl + click or Alt + click with Brush, Wet or Eyedropper | Picks a colour |
| Shift or Alt with a selection tool | Adds to or subtracts from the selection |
| Two-finger swipe on a trackpad | Moves the image. On Linux most trackpads scroll like a wheel and zoom instead |
| Pinch on a trackpad (Android 14 and later) | Zooms the image |

With a brush-sized tool the pointer shows the brush outline.

## Keyboard

Press `?` or choose "Gestures and shortcuts" in the menu (⋮) to see the list, with the touch gestures first. Android's own shortcut list (Meta + /) shows it too.

![The keyboard shortcuts dialog](../images/shortcuts.png)

| Keys | Action |
| --- | --- |
| H, B, E, R, S, J, I, C, V, M, L, W | Pan, Brush, Eraser, Wet, Clone, Heal, Eyedropper, Crop, Move, Rectangle select, Lasso, Wand |
| `[` and `]` | Smaller and larger brush |
| Ctrl + Z | Undo |
| Ctrl + Shift + Z or Ctrl + Y | Redo |
| Ctrl + S, Ctrl + Shift + S | Save, Save as |
| Ctrl + X, Ctrl + C, Ctrl + V | Cut, copy, paste as a layer |
| Ctrl + A, Ctrl + Shift + I | Select all, invert the selection |
| Ctrl + D or Esc | Deselect |
| Delete or Backspace | Erase the selection to transparent |
| Shift + Backspace | Remove the object in the selection with Smart Patch |
| Enter, Esc | Apply or cancel a crop |
| Esc | Cancel the current stroke or the running fill, or keep the colour instead of picking one |
| Arrows, Shift + arrows | Move the layer by 1 or 10 px with Move |
| Ctrl + 0 | Fit the image |
| Ctrl + 1 or 1 | Zoom to 100% |
| Ctrl + `+` or `+`, Ctrl + `-` or `-` | Zoom in and out |
| F11 | Full screen on and off; Esc leaves it too |
| `\` | Compare with the original |
| Ctrl + O | Open an image |
| Ctrl + N | Open in a new window, where windows are possible |
| Ctrl + W, Ctrl + Q | Close the window, close all windows (Linux app) |

## TV remote in the editor

When the editor runs on a TV with a remote, OK shows a pointer on the image. The arrows move it, faster while held. OK uses the tool at the pointer: the arrows then draw or drag, OK finishes and Back cancels. Hold OK for the menu, and press Back to stop. With Pan, the arrows move the image and OK switches between fit and 100%. A hint at the bottom names the keys. See also [Android TV](tv.md).
