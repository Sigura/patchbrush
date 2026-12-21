# Saving and recovery

[Back to the README](../../README.md)

## Save, Save as and Share

Save is the disk icon in the top bar. The other commands are in the menu (⋮) next to it.

- **Save** (Ctrl + S) writes over the original when Patchbrush may write to it, can write its format and holds it complete. For a photo in the gallery, Android 11 and later ask for permission to change it. Otherwise Save opens the system dialog to save a copy, named like `photo-edited.jpg`. Photos from the Photo Picker are read-only, so they are always saved as a copy. If writing fails, the original is put back.
- **Save as** (Ctrl + Shift + S) always saves a copy.
- **Share** hands the edited image to another app without saving it.
- **Send back to** *app* appears when the image came from another app through Share, and returns the result to that app. An app that opened Patchbrush with Edit gets the saved file back.
- **Quality** sets the JPEG and WebP quality, 95 by default.

Save and Save as are enabled once the image has changes.

## Formats

| Opened as | Saved as |
| --- | --- |
| PNG, JPEG, WebP | The same format |
| Any other format | JPEG, or PNG when the image has transparency |

- A JPEG keeps the camera, date and location data that Android lets the app read. The embedded thumbnail is dropped, because it would still show the unedited image. Transparent pixels become white.
- An edited Ultra HDR photo loses its gain map and is saved in standard range, so bright areas look less bright. The editor says so before the first such save.
- An image that was opened at a smaller size (too large for the memory of the device) can only be saved as a new file at that size.

## Unsaved changes

Back asks "Save your changes?" when there are unsaved changes.

After each edit, the unsaved state is written to the app's private storage. If Android ends the app, or it crashes, opening the same image again brings the changes and the undo history back, with the message "Unsaved changes are back" and a Discard button. The data is removed on save and on discard, and after 30 days. Above 256 MB only the result is kept, without the undo history.

## Error log

Messages about a failed open, save, copy or fill have a Details button. It opens the error log: the last 200 such errors with the time, the image, the message and the technical cause. The log is also in the menu (⋮) under "Error log". Copy puts it on the clipboard for a bug report, and Clear empties it. It stays on the device.

## Crash screen

If Patchbrush stops because of an error, it shows "Patchbrush stopped" with the error report instead of closing. The report names the version, the device, the time and where in the code the error happened.

- **Restart** goes back to work. Unsaved changes come back when the image is opened again.
- **Discard unsaved changes and restart** is for a crash that happens on every start. It removes only the kept unsaved changes; image files are not touched.
- **Copy details** puts the report on the clipboard, for a bug report.

If the error happened while the app was in the background, the screen appears at the next start.
