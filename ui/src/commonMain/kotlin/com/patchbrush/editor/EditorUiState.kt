package com.patchbrush.editor

import core.mask.MaskOp
import org.jetbrains.compose.resources.StringResource
import kotlin.math.min

private val EditorImage?.shorterSide get() = this?.let { min(it.width, it.height) }

fun ToolSettings.sizes(image: EditorImage?) = sizes(image.shorterSide)

fun ToolSettings.sizeIn(image: EditorImage?) = sizeIn(image.shorterSide)

fun ToolSettings.resized(larger: Boolean, image: EditorImage?) = resized(larger, image.shorterSide)

fun ToolSettings.diameterInImage(scale: Double, density: Float, image: EditorImage?) = diameterInImage(scale, density, image.shorterSide)

/** What has to be settled with the user before an image can be saved. */
enum class SaveStep { HDR_NOTICE, REDUCED_SIZE, ASK_ACCESS, CHOOSE_FILE }

/** Not a data class: the same text shown again is a new message. */
enum class MessageAction { UNDO, DISCARD, DETAILS, GESTURES }

class Message(val text: StringResource, val action: MessageAction? = null)

data class EditorUiState(
    val tool: Tool = Tool.PAN,
    val settings: ToolSettings = ToolSettings(),
    val selectionPresent: Boolean = false,
    /** How a new shape combines with the selection. */
    val selectionMode: MaskOp = MaskOp.REPLACE,
    /** The next tap with the clone stamp sets where it copies from. */
    val settingCloneSource: Boolean = false,
    /** The app has a model for [FillEngine.NEURAL]. */
    val neuralFill: Boolean = false,
    val busy: Boolean = false,
    /** Finished share of the running fill; null when none runs. */
    val progress: Float? = null,
    val saving: Boolean = false,
    val saveStep: SaveStep? = null,
    /** The file of the last successful save. */
    val savedTo: PlatformUri? = null,
    /** An image that is ready to be handed to another app. */
    val shared: PlatformUri? = null,
    /** The package of the app that gets it; null lets the user choose. */
    val sharedTo: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val dirty: Boolean = false,
    /** An image another app sent while this one has unsaved changes. */
    val offered: PlatformUri? = null,
    val message: Message? = null,
    /** The window is a phone's, where touch gestures are worth a hint. */
    val compact: Boolean = false,
    /** The next tap on the image picks a colour instead of painting. */
    val pickingColor: Boolean = false,
)
