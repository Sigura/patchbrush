# Smart Patch

[Back to the README](../../README.md)

Smart Patch removes something from a photo and rebuilds the area from its surroundings. It works best on wires, scratches, small objects and logos on texture such as sky, grass, sand or a wall. It runs on the device; nothing is uploaded.

![A wire marked with the Heal tool on a phone, with its options open](../images/smart-patch.png)

## With the Heal tool

1. Choose Heal (key J).
2. Paint over what has to go, a little wider than the object. The marked area shows in magenta.
3. When you lift the finger, the fill starts. A chip shows "Filling" with the progress and a Cancel button; Esc cancels too.

Under "More settings", turn off "Fill when you lift the finger" to mark several places first. Apply then fills them all at once, and Clear removes the marks.

A second finger during a stroke cancels it and zooms instead.

## With a selection

Select the area with Rectangle select, Lasso or Wand and press Remove object (Shift + Backspace). The fill uses the Heal options.

## Options

| Option | What it changes |
| --- | --- |
| Strength | How much of the rebuilt pixels one heal mixes in, from 5% to 100% (default 40%). Heal the same spot again to go further: about five heals reach a full fill. Remove object always fills fully |
| Search area | How far around the area Smart Patch looks for material: Near, Normal (the default) or Wide. Wide needs more time and memory |
| Detail size | The size of the squares it compares and copies: a square of 2 × detail size + 1 px, from 2 to 8 (default 3) |
| Fill when you lift the finger | Fills after each stroke. Off: strokes collect until Apply |
| Show mask | Shows the marked area while you paint |
| Pen pressure sets the mask width | With a pen, pressing harder marks a wider stroke |

## Results

Each fill is one undo step. If the image changed while the fill was running, the fill is not applied. When the area has too few pixels around it, or the device runs out of memory, a message suggests a smaller area or a nearer search area.
