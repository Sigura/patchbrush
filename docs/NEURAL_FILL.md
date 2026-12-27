# Neural fill on phones

Question: is an on-device inpainting model worth offering as an optional download on phones, and which one?

Sources were read on 2026-12-20. "Estimate" marks numbers that no source gives.

## Answer

If M8 is built, use MI-GAN in its LiteRT build, on the GPU only, with the standalone LiteRT runtime. LaMa is out: the licence of its weights is unclear and the download is 174 MB.

Do not start M8 yet. Two things are missing:

1. A case where Smart Patch fails. The results table in `docs/TESTING.md` is empty, so nothing shows what a model would have to improve.
2. A memory figure for MI-GAN on a phone. None is published, so the 300 MB limit is neither passed nor failed.

## Candidates

| | MI-GAN 512 Places2, LiteRT | LaMa-Dilated, Qualcomm |
| --- | --- | --- |
| Source | [model card](https://huggingface.co/litert-community/MI-GAN-512-Places2-LiteRT), [upstream](https://github.com/Picsart-AI-Research/MI-GAN) | [model card](https://huggingface.co/qualcomm/LaMa-Dilated), [upstream](https://github.com/advimman/lama) |
| Code licence | MIT | Apache-2.0 |
| Weights licence | MIT, in a separate file | Unclear |
| Download | 16.3 MB, fp16 | "Model size (float): 174 MB" |
| Input | 512 × 512 | 512 × 512 |
| Trained on | Places2 | "Model checkpoint: Dilated CelebAHQ" |
| Runtime | LiteRT | LiteRT, ONNX Runtime or QNN |

### MI-GAN

Licences:

- Code: ["MIT License / Copyright (c) 2024 Picsart AI Research (PAIR)"](https://github.com/Picsart-AI-Research/MI-GAN/blob/main/LICENSE). Compatible with GPL-3.0-or-later.
- Weights: [LICENSE-WEIGHTS](https://github.com/Picsart-AI-Research/MI-GAN/blob/main/LICENSE-WEIGHTS) has the same MIT text. Compatible.
- Training data: Places2. Its own [download page](http://places2.csail.mit.edu/download.html) did not load, so its terms are unconfirmed. The [TensorFlow catalogue](https://www.tensorflow.org/datasets/catalog/placesfull) describes the data as being for academic research and education. The authors still released the weights under MIT. Whether limits on the data reach the weights is an open legal question.

Speed, from the model card:

| Device | Runs on | Time |
| --- | --- | --- |
| Pixel 8a | GPU, LiteRT `CompiledModel` | "~6 ms (512×512)" |
| Pixel 8a | GPU, older TFLite delegate | 68.1 ms |
| Galaxy S26 | GPU | 26.64 ms |
| Galaxy S26 | NPU | 30.85 ms, after 35 s of compiling on the first load |
| Raspberry Pi 5, not a phone | CPU, 4 threads | 1788 ms, 393 MB peak |

The card says that XNNPACK, the fast CPU path of LiteRT, declines this fp16 file on Android, and that the slow fallback took about 20 times as long as the GPU. So a phone needs a working GPU path. Others keep Smart Patch.

The upstream README also warns: "when inpainting high resolution images the best results can be achieved with small, incremental brush strokes".

### LaMa-Dilated

- Code: [Apache-2.0](https://github.com/advimman/lama/blob/main/LICENSE), compatible with GPL-3.0-or-later.
- Weights: the model card is tagged `apache-2.0`, but its text points only to "the license for the original implementation", which is the code. The upstream README gives no licence for the weights. This is where the review of LaMa's licence stops.
- The checkpoint was trained on faces (CelebA-HQ), which does not match walls, sky, grass and fabric.
- Published times are for Snapdragon NPUs, for example "TFLITE 108.088 ms" with "4 - 448 MB" peak on Snapdragon 8 Gen 1. There is no figure for a mid-range phone.

I looked for no further candidates, because MI-GAN already fits the size limit by a factor of six.

## Runtime

| | Licence | Size for a phone (arm64) |
| --- | --- | --- |
| LiteRT 2.5.0 (`litert` and `litert-gpu`) | Apache-2.0, compatible | 2.6 MB + 2.0 MB compressed, 6.2 MB + 4.2 MB unpacked |
| LiteRT in Google Play services | ["subject to the Google APIs Terms of Service"](https://developers.google.com/edge/litert/android/play_services) | Saves up to about 8 MB, according to Google |

The sizes of the first row were measured from the packages on Google's Maven repository. An APK for all three processor types in them (arm64, armv7, x86_64) grows by about 14 MB compressed. The debug APK is 18.5 MB today.

Use the standalone packages. The Play services version has proprietary terms, sends usage metrics to Google and does not work without Play services.

The app has no `INTERNET` permission today and does not need it for the model, which is part of the APK (see stage 8.4).

## Phone suitability

Reference phone: mid-range, 2023, 6 GB RAM.

| | MI-GAN | LaMa-Dilated |
| --- | --- | --- |
| Runs offline | Pass, when its GPU can run the model. Not tested on such a phone | Not shown: published phone times are for Snapdragon 8 NPUs |
| One 512 px fill under 2 s | Pass by estimate: 0.1 to 1 s on the GPU, if that GPU is 10 to 15 times slower than the 6 to 68 ms of a Pixel 8a | Not shown |
| Under 300 MB of extra memory | Not shown. The only figure is 393 MB on a Raspberry Pi CPU | Fail: peaks of 372 to 448 MB on the phones listed |
| Download under 100 MB | Pass: 16.3 MB | Fail: 174 MB |

## What the model has to do better than PatchMatch

No failed case is recorded. The table below is what to expect from how both methods work. Fill in the table in `docs/TESTING.md` before relying on it.

| Case in `docs/TESTING.md` | What PatchMatch has to work with | Can a model help? |
| --- | --- | --- |
| Scratch on a wall, wire across sky, small object on grass | Plenty of matching texture nearby | Unlikely. The model can only lose detail |
| Logo on fabric | A repeating pattern | Unlikely, unless the folds matter |
| Object across a straight edge | Has to continue the edge through the hole | Yes, this is the main reason to have one |
| Hole at the image border | Texture on some sides only | Yes |
| 200 px hole on a 12 MP photo | Enough texture | Little. Speed is the question here |

PatchMatch copies pixels from around the hole. It cannot make up something that is not there, such as the hidden part of a window frame. That is where a model has to win.

## Large photos

The model always sees 512 × 512 px, so the photo is never passed whole:

1. Crop a square around the hole. Smart Patch already takes 0.75 times the longer side of the hole as a margin on each side, so the crop is 2.5 times the hole. Near the border, shift the crop instead of shrinking it.
2. Scale the crop to 512 × 512 and run the model.
3. Scale the result back and write only the pixels of the hole, with a soft edge of a few pixels inside it. Pixels outside the hole stay as they are, as `docs/BRIEF.md` requires.

Holes of up to about 200 px (512 / 2.5) keep their full detail. Larger ones get softer:

| The same object | Hole | Crop | Scaled down by |
| --- | --- | --- | --- |
| Small, 12 MP photo (4000 × 3000) | 200 px | 500 px | Not at all |
| Small, 50 MP photo (8160 × 6120) | 400 px | 1000 px | 2 |
| Large, 12 MP photo | 800 px | 2000 px | 3.9 |
| Large, 50 MP photo | 1600 px | 4000 px | 7.8 |

From a factor of about 2 the fill will look blurred next to the photo. One way out uses both methods: the model fills the small version, and PatchMatch then adds detail from the surroundings. This is an idea and has not been tried.

## Open risks

- The terms of Places2, and whether they affect the weights. This matters more now that the APK distributes the weights.
- Memory on a phone is unknown.
- A GPU driver may run only part of the model, or run it wrongly. No source covers mid-range phones. The app has to check a test fill once, and keep Smart Patch when the result is wrong.
- The sources describe the mask in different ways. The LiteRT card uses 1 for pixels to keep. The upstream demo inverts some masks. A wrong mask repaints everything except the hole.
- The LiteRT build comes from a third party. Use a fixed version and check its hash in the build.

## Measurements for stage 8.2

On a mid-range phone from 2023 with 6 GB RAM, and on one newer phone:

1. Fill the table in `docs/TESTING.md` with Smart Patch, then run the failed cases with the model. Compare by eye, without knowing which is which.
2. Time of the first fill, including loading the model, and the median of ten more.
3. Peak memory of the app during a fill, less its memory before the model was loaded.
4. Whether the whole model runs on the GPU, and what happens when it cannot.
5. The four hole sizes from "Large photos", with and without the PatchMatch step.
6. The size of the release APK before and after adding LiteRT.

Stop M8 if the model wins fewer than half of the failed cases, if a fill takes 2 s or longer, or if it needs 300 MB or more.

## Stage 8.3: tap to select an object

The research was done on 2026-12-20. On the same day the owner chose MagicTouch v1 and accepted the gate. The prototype is a debug screen, "Tap to select test", in the pull request of stage 8.2.

### Models

Recommendation: MagicTouch v1. It is the smallest, its licence fits, and it is the only one with a published CPU time short enough for a tap. It needs no new dependency if LiteRT is added in stage 8.4. How good its masks are on our photos is not known, so the prototype has to show it.

| | MagicTouch v1 | MagicTouch v2 | SAM 2.1 Tiny | EdgeTAM | MobileSAM |
| --- | --- | --- | --- | --- | --- |
| Source | [file](https://storage.googleapis.com/mediapipe-models/interactive_segmenter/magic_touch/float32/1/magic_touch.tflite), [code](https://github.com/google-ai-edge/mediapipe/blob/v0.10.21/mediapipe/tasks/cc/vision/interactive_segmenter/interactive_segmenter_graph.cc) | [model card](https://huggingface.co/litert-community/MediaPipe-InteractiveSegmenter-MagicTouch) | [encoder](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Image-Encoder), [decoder](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder) | [upstream](https://github.com/facebookresearch/EdgeTAM), [Qualcomm](https://huggingface.co/qualcomm/EdgeTAM) | [upstream](https://github.com/ChaoningZhang/MobileSAM), [Qualcomm](https://huggingface.co/qualcomm/MobileSam) |
| Code and weights licence | Apache-2.0 | Apache-2.0 | Apache-2.0 | Apache-2.0 | Apache-2.0 in the repository, weights not named separately |
| Fits GPL-3.0-or-later | Yes | Model yes, library no (see below) | Yes | Yes | Yes |
| Download | 6.2 MB | 30.5 MB | 97 MB | 57 MB | 50 MB |
| Input | 512 × 512 | 768 × 768 | 1024 × 1024 | 1024 × 1024 | 720 × 1280 |
| Runtime | LiteRT | MediaPipe Tasks | LiteRT, GPU only in practice | Qualcomm's TFLite files, measured on NPUs | Qualcomm's TFLite files, measured on NPUs |
| Published time | Pixel 6: 130 ms CPU, 67 ms GPU | Pixel 10: 208 ms CPU, 581 ms GPU | Pixel 8a GPU: 577 ms per photo and 31 ms per tap. CPU: 10.5 s per photo | Snapdragon 8 Gen 1: 88 ms per photo, 8 ms per tap | Snapdragon 8 Gen 1: 195 ms per photo, 7 ms per tap |
| Published peak memory | None | None | None | 391 MB | 1345 MB |
| 2023 mid-range phone | Estimate: 0.3 to 0.5 s on the CPU | Estimate: 0.5 to 1 s on the CPU | Estimate: over 2 s per photo on the GPU | Not shown | Not shown |

- MagicTouch v1: the licence comes from the v2 model card, which quotes Google's PDF card for v1. The Pixel 6 times are from an older version of [Google's guide](https://developers.google.com/edge/mediapipe/solutions/vision/interactive_segmenter), seen only in a search result. The live page now lists v2.
- The v1 file uses only standard LiteRT operations, so it should run without MediaPipe. This was read from the file and has not been run. It takes the photo and a fourth channel with a dot where the user tapped. The code that draws the dot is public.
- MagicTouch v2 needs the MediaPipe Tasks library, because the code that turns taps into its input is not in the public repository. The library ["send[s] metrics about the performance and utilization of the APIs in your app to Google"](https://developers.google.com/edge/mediapipe/solutions/privacy). That rules it out for the same reason as LiteRT in Play services.
- SAM 2.1 is the fallback if v1 masks are too poor. It can be refined with further taps, but it is too slow without a GPU and would add 97 MB to the APK. An early conversion of its decoder gave wrong masks on the Pixel 8a GPU, so only the v2 files are usable.
- EdgeSAM is out: its [S-Lab licence](https://github.com/chongzhou96/EdgeSAM/blob/master/LICENSE) allows only non-commercial use, which the GPL does not permit.

A 512 × 512 mask of a whole 12 MP photo is about 8 px coarse. The prototype should run the model on the whole photo, then again on a crop around the object it found. This has not been tried.

### Gate

On 20 photos without people, on the 2023 mid-range phone:

- In at least 15 of them, at most three taps give a mask that covers the object and can be filled as it is.
- A tap shows its mask in under 1 s, with the model already loaded.
- The app needs less than 300 MB of extra memory.
- Without a usable GPU, the CPU path gives the same masks.

JVM tests in `core` cover the tap channel, the crop, scaling the mask back and growing it. The pull request gives the size of the release APK before and after, and `scripts/check.sh` passes.

### Prototype

The test screen does the first two points below, and fills the selection with Smart Patch. The other two follow in the editor if the gate is met. The owner approves each new dependency before it is added.

- A tap shows the proposed mask in magenta, and another tap adds to it.
- The mask grows by a few pixels to cover the edges of the object.
- Apply runs the selected engine through the existing selection Fill.
- In TV mode, the proposed objects are targets that take the focus.

## Stage 8.4: MI-GAN as a second fill engine

Starts after stage 8.2, and only if its results do not stop M8. It uses the crop and feather code that stage 8.2 adds to `core`. The branch starts from master.

The Linux app gets the Neural engine first, decided by the owner on 2026-12-27: the 2 s and 300 MB limits are for phones. It runs `migan-512-generator.onnx`, the generator of the official `migan_pipeline_v2.onnx`, on ONNX Runtime on the processor. With the same input, its fill differs from the official pipeline's by at most 1 of 255. `NeuralInpainter` and the Engine option ("Fill with") are in `:ui`, so Android needs only a `FillModel` on LiteRT once stage 8.2 lets it.

The model is part of the APK, decided by the owner on 2026-12-20. The app needs no download, no `INTERNET` permission and no model setting.

The release has one APK for each processor type (arm64, armv7 and x86_64), and one that installs on all three for people who do not know their type. Decided by the owner on 2026-12-20. Measured in stage 8.2, the APK for all three grows from 2.4 MB to 50.6 MB: 16.3 MB for the model and 31.8 MB for LiteRT. The APK for arm64 is about 29 MB (estimate).

Scope:

- `NeuralInpainter` is a second implementation of `core.inpaint.Inpainter`, built on the pipeline of stage 8.2.
- The build takes a fixed version of the model file and fails if its SHA-256 is not the pinned one.
- The app shows the MIT licence texts of the MI-GAN code and weights.
- On first use, a test fill on a synthetic image checks the GPU result. If it is wrong, or the GPU cannot run the whole model, the Neural option stays hidden on that phone and Smart Patch is used.
- The Heal options get an Engine option: Texture (Smart Patch, the default) and Neural. It is shown only when the model has passed the check.
- Cancel, progress, the check that drops outdated results, and undo work as they do for Smart Patch.

Gate:

- A Robolectric test with a stand-in model covers the Engine option when the model has passed the check and when it has failed. It also shows that pixels outside the hole are unchanged.
- The pull request gives the size of each release APK before and after.
- `scripts/check.sh` passes.
