package com.patchbrush.editor

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** What a window keeps when the platform recreates it, as Android does after a rotation or when it stopped the app. */
interface WindowMemory {
    /** The file that is open, being opened or could not be opened. */
    val opened: StateFlow<PlatformUri?>
    fun setOpened(uri: PlatformUri?)
    var tool: String?
    fun sender(of: PlatformUri): String?
    fun setSender(of: PlatformUri, sender: String?)

    /** The view kept from before the window was made again. */
    val keptView: ViewState?

    /** `view` gives the view to keep from now on. */
    fun keepView(view: () -> ViewState)
}

/** Keeps the tool options between runs and shares them with the other windows. */
interface SettingsStore {
    val settings: Flow<ToolSettings>
    suspend fun load(): ToolSettings
    suspend fun save(s: ToolSettings)
}

/** Unsaved work on disk, so that it survives the app being stopped. */
interface UnsavedWorkStore {
    /** The unsaved work on `uri` that no window has open, or an empty one. */
    suspend fun open(uri: PlatformUri): UnsavedWork
    suspend fun forget(uri: PlatformUri)
}

interface UnsavedWork {
    /** Writes the edits of `image` from now on. True when there was unsaved work, which `image` now shows. */
    suspend fun attach(image: EditorImage): Boolean

    /** The history state `mark` is in the file now. */
    fun saved(mark: Int)

    /** Deletes the work: the user does not want it. */
    fun discard()

    /** Keeps the work for the next time the image is opened. */
    fun close()
}

/** A flat copy of an image to be encoded, apart from the document, so editing can go on. */
class Rendering(val surface: ImageSurface, val name: String, val format: ImageFormat, val quality: Int, val source: ImageOrigin?)

/** The name of an edited copy, in the format it is saved in. */
val EditorImage.copyName: String
    get() = "${source?.name?.substringBeforeLast('.') ?: "image"}-edited.${format.extension}"

fun EditorImage.render(quality: Int): Rendering {
    val flat = document.flatten()
    // With one layer the flat image is that layer's surface.
    val own = if (document.layers.any { it.surface === flat }) surfaces.copy(flat) else flat
    return Rendering(own, copyName, format, quality, source)
}

expect fun logWarning(message: String, cause: Throwable? = null)

expect fun logInfo(message: String)

/** Milliseconds from a fixed point, which never goes back. */
expect fun elapsedMillis(): Long

/** The system tells the user itself that something was copied, as Android does from version 13 on. */
expect val systemShowsCopies: Boolean
