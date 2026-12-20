package com.patchbrush.agent

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionDeniedException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionLimitExceededException
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.patchbrush.editor.ImageSurface
import core.session.EditError
import core.session.EditSession

/** The functions an agent calls to edit an image without a window. Each one is a thin wrapper over [EditSession]. */
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
@AppFunctionServiceEntryPoint(serviceName = "EditService", appFunctionXmlFileName = "edit_functions")
abstract class BaseEditService : AppFunctionService() {
    /**
     * Opens an image for editing and returns an ID for the other functions. Changes nothing in the file.
     * The image closes 10 minutes after the last call that uses it, and its unsaved edits are lost then.
     *
     * @param uri Content URI of the image. The caller must grant this app read access to it.
     * @return The ID, the size and the format of the image.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openImage(uri: String): OpenedImage = edit {
        open(uri).run { OpenedImage(id, width, height, mimeType, canOverwrite) }
    }

    /**
     * Returns the size, format and unsaved edits of an open image. Does not describe what the image shows.
     *
     * @param documentId The ID that openImage returned.
     * @return The size, the format and the edits since the image was opened.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun describeDocument(documentId: String): DocumentDescription = edit {
        describe(documentId).run {
            DocumentDescription(width, height, mimeType, edits.map { it.toString() }, hasUnsavedChanges, canOverwrite, losesHdr)
        }
    }

    /**
     * Writes the image to a file. Without targetUri, overwrites the original. No backup is kept and it cannot be undone.
     *
     * @param documentId The ID that openImage returned.
     * @param targetUri Content URI to write to, with write access granted to this app. Leave it out to overwrite the original.
     * @return The URI that was written, its format and its size.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun save(documentId: String, targetUri: String? = null): SavedImage = edit {
        save(documentId, targetUri).run { SavedImage(uri, mimeType, bytes) }
    }

    private suspend fun <T> edit(action: suspend EditSession<ImageSurface>.() -> T): T = try {
        AgentEditor.get(this).call(action)
    } catch (e: EditError) {
        throw e.toAppFunction()
    }
}

/**
 * An image that is open for editing.
 *
 * @property documentId Pass it to the other functions.
 * @property width Width in pixels.
 * @property height Height in pixels.
 * @property format MIME type of the file.
 * @property canOverwrite Whether save without targetUri can write over the original.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class OpenedImage(val documentId: String, val width: Int, val height: Int, val format: String, val canOverwrite: Boolean)

/**
 * An open image.
 *
 * @property width Width in pixels.
 * @property height Height in pixels.
 * @property format MIME type of the file.
 * @property edits The edits since the image was opened, oldest first.
 * @property hasUnsavedChanges Whether there are edits that no save has written.
 * @property canOverwrite Whether save without targetUri can write over the original.
 * @property losesHdr The image is an Ultra HDR photo. Saving it keeps standard range only, so bright areas look less bright.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class DocumentDescription(
    val width: Int,
    val height: Int,
    val format: String,
    val edits: List<String>,
    val hasUnsavedChanges: Boolean,
    val canOverwrite: Boolean,
    val losesHdr: Boolean,
)

/**
 * A file that save wrote.
 *
 * @property uri The URI that was written.
 * @property format MIME type that was written. It differs from the original when this app cannot write that format.
 * @property bytes Size of the file in bytes.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class SavedImage(val uri: String, val format: String, val bytes: Long)

internal fun EditError.toAppFunction(): AppFunctionException {
    val text = message.orEmpty()
    return when (this) {
        is EditError.UnknownDocument -> AppFunctionElementNotFoundException(text)
        is EditError.TooManyDocuments, is EditError.TooLarge, is EditError.OutOfMemory -> AppFunctionLimitExceededException(text)
        is EditError.NoReadAccess, is EditError.NoWriteAccess -> AppFunctionDeniedException(text)
        is EditError.NotAnImage, is EditError.InvalidRatio, is EditError.PointOutside, is EditError.NotReplaceable ->
            AppFunctionInvalidArgumentException(text)
        is EditError.WriteFailed -> AppFunctionAppUnknownException(text)
    }
}
