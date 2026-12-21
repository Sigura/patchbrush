# Android TV

[Back to the README](../../README.md)

On a TV without a touchscreen or a mouse, Patchbrush opens a screen made for the remote. When a mouse is plugged in, it switches to the normal editor, and back when the mouse is removed. The normal editor also works with the remote alone; see [TV remote in the editor](input.md#tv-remote-in-the-editor).

## Start screen

The first start asks for access to the images on the TV. The start screen then shows the recent images and the folders. The arrows move between them, and OK opens one.

![The TV start screen with recent images and folders](../images/tv-start.png)

## Viewer

Left and right step through the images of the folder. OK opens the actions: rotate left or right, flip, crop to a ratio, compare with the original, save and delete. Back closes the actions, then the viewer.

To crop, left and right choose the ratio, up and down move the frame, and OK crops. Delete asks first.

![The actions of the TV viewer](../images/tv-actions.png)

## Reviewing a folder

"Review this folder" in a folder goes through its images one by one, to clean it up:

| Key | Action |
| --- | --- |
| Right | Keep |
| Up | Mark to delete |
| Down | Skip |
| Left | Back to the previous image |
| OK | The viewer's actions |

Nothing is deleted during the review. At the end a summary counts the kept, marked and skipped images and lists the marked ones; choose one to keep it after all. "Delete marked" deletes the rest. "Show skipped again" goes through the skipped images, "Start over" begins again, and "Not now" keeps the review for "Continue the review" later.

The normal editor can review a folder too: "Browse and review folders" in the save menu.

![A folder review on a TV](../images/review.png)
