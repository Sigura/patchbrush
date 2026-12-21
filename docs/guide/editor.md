# The editor

[Back to the README](../../README.md)

## Layout

The layout follows the width of the window, not the type of device. A phone turned sideways, a tablet in split screen and a desktop window that is resized all switch layout at the same widths.

| Window width | Tools | Tool options | Layers |
| --- | --- | --- | --- |
| Under 600 dp | Bar at the bottom | Strip above the bar, opened with "Show tool options" | A sheet opened from the strip |
| 600 to 839 dp | Rail on the left | Strip under the image | A pane next to the image, opened from the strip |
| 840 to 1599 dp | Rail on the left | Pane on the right | In the same pane, below the options |
| 1600 dp and wider | Rail on the left | Pane on the right | A pane of its own |

On a foldable that is half open, the image goes on one half and the controls on the other.

In a window under 600 dp, the bars fade out while a finger draws on the image and come back a moment after it is lifted. Full screen (the icon in the top bar, or a tap with four fingers) shows only the image; the icon in the corner, the same tap or Back bring the bars back.

| Phone | Tablet |
| --- | --- |
| ![Brush options on a phone](../images/editor-phone.png) | ![A rectangle selection on a tablet](../images/selection.png) |

The top bar holds Back, Undo, Redo, Compare, Save (the disk icon), Full screen and the menu (⋮) with Save as, Share, opening images, "Gestures and shortcuts", the error log and "About Patchbrush", which shows the version, the licence (GPL 3.0 or later) and where to get the source code. Hold Compare to see the image as it was opened.

## Tools

The tool bar starts with Heal. Rectangle, Lasso and Wand share one Select button, which opens the kind used last; the kind is chosen in the tool options. Pan shows only after a mouse was used, with a keyboard or a TV remote, because fingers pan with two.

| Tool | Key | What it does |
| --- | --- | --- |
| Heal | J | Smart Patch: fills what you paint over. See [Smart Patch](smart-patch.md) |
| Brush | B | Paints with size, hardness, opacity, flow and spacing. Pen pressure can set size and flow |
| Eraser | E | Makes pixels transparent, with the brush options |
| Wet | R | Smudges the colours that are there and mixes in the brush colour (wetness and mix) |
| Clone | S | Copies from a source point. Tap "Set source" or Alt + click to set it |
| Eyedropper | I | Picks a colour from 1, 3 × 3 or 5 × 5 pixels and keeps recent colours |
| Crop | C | Crops to a free frame, the original ratio, 1:1, 4:3, 3:4, 3:2, 2:3, 16:9 or 9:16, with sizes that can snap to multiples of 8 or 64. Also rotates and flips the image |
| Move | V | Moves and scales the active layer. Arrow keys move it by 1 px, Shift + arrows by 10 px |
| Select: Rectangle | M | Selects a rectangle |
| Select: Lasso | L | Selects a freehand shape |
| Select: Wand | W | Selects touching pixels of a similar colour, with a tolerance |
| Pan | H | Moves the image. Any tool pans with two fingers, the middle mouse button or Space + drag |

In a window under 600 dp, Brush and Wet start by picking their colour from the image: the first tap picks it, and the next stroke paints. Skip (or Esc) keeps the colour. This happens once for each image that is opened; the eyedropper button next to the colour in the tool options picks again. The colour dot there opens the options.

Brush size is set "On screen" in dp (the same on screen at any zoom, the default) or "In image" in pixels. A line under the slider gives the size in the other unit at the current zoom. `[` and `]` change it. The tool options show the settings used most; "More settings" opens the rest (flow, spacing, pen pressure, pen only and the size of the colour sample), and the editor remembers whether it is open.

Selections combine with Replace, Add or Subtract; Shift adds and Alt subtracts with a mouse. With a selection, painting stays inside it, and the options offer Remove object (Smart Patch), Erase to transparent, Invert, All and Deselect.

![The crop frame at 16:9 on a tablet](../images/crop.png)

## Layers

A photo opens as one layer named Background. An image pasted from the clipboard or dropped from another app becomes a new layer. The layers list can show or hide each layer. Its icon buttons move the active layer up or down, merge it down, delete it and paste an image from the clipboard as a new layer. Cut and Copy sit with the selection buttons. Dragging a layer out of the list hands it to another app as a PNG.

## Opening images

- With no image open, the editor shows "Open image" (the Photo Picker), "Open from Files", "Paste" (the image on the clipboard) and the last 8 images opened from the picker or Files. Patchbrush keeps the access the picker gave to those, so it needs no permission. An image that was deleted or can no longer be read drops off the list.
- From the menu (⋮): "Open image", "Open from Files" and "Browse and review folders".
- From another app: Patchbrush appears under Open with, Edit with and Share for PNG, JPEG and WebP images. "Open photos with Patchbrush" in the menu explains how to make it the default.
- When an image arrives while another one has unsaved changes, the editor asks whether to save, discard or keep working.
- On a desktop, or in a window wider than 600 dp, "Open in new window" (Ctrl + N) opens another image next to the first.
- An image too large for the memory of the device opens at a smaller size. The original stays as it is, and the result can be saved as a new file.
