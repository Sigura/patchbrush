package com.patchbrush.agent

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import com.patchbrush.editor.EditorImage
import com.patchbrush.editor.ImageLimits
import com.patchbrush.editor.ImageSurface
import com.patchbrush.editor.ToolSettings
import com.patchbrush.editor.canAskToReplaceSource
import com.patchbrush.editor.format
import com.patchbrush.editor.loadImage
import com.patchbrush.editor.render
import com.patchbrush.editor.saveImage
import core.session.EditError
import core.session.ImageFile
import core.session.SavedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** An image that another app passed in by URI, for an [core.session.EditSession]. */
class AgentImage private constructor(private val context: Context, private val uri: Uri, private val image: EditorImage) : ImageFile<ImageSurface> {
    override val document get() = image.document
    override val mimeType = image.source?.mimeType ?: image.format.mimeType
    override val canOverwrite get() = image.canAskToReplaceSource && context.isGranted(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    override val losesHdr get() = image.isUltraHdr

    override suspend fun save(target: String?): SavedFile {
        val to = target?.let(Uri::parse) ?: uri
        if (!context.isGranted(to, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) throw EditError.NoWriteAccess()
        if (to == uri && !image.canAskToReplaceSource) throw EditError.NotReplaceable()
        val rendering = withContext(Dispatchers.Default) { image.render(ToolSettings().quality) }
        try {
            return SavedFile(to.toString(), rendering.format.mimeType, saveImage(context.contentResolver, context.cacheDir, rendering, to))
        } catch (e: IOException) {
            throw EditError.WriteFailed(e)
        } catch (e: SecurityException) {
            throw EditError.NoWriteAccess(e)
        }
    }

    companion object {
        /** Never opens the image at a reduced size: saving it would lose detail without a word. */
        suspend fun open(context: Context, uri: String, limits: ImageLimits): AgentImage {
            val from = Uri.parse(uri)
            if (!context.isGranted(from, Intent.FLAG_GRANT_READ_URI_PERMISSION)) throw EditError.NoReadAccess()
            val image = try {
                // Write access is checked when saving, so this only finds out whether the file is an animation.
                loadImage(context.contentResolver, from, mayAsk = true, limits = limits)
            } catch (e: IOException) {
                throw EditError.NotAnImage(e)
            } catch (_: SecurityException) {
                throw EditError.NoReadAccess()
            }
            if (image.isReduced) throw EditError.TooLarge(image.width.toLong() * image.height, limits.pixels)
            return AgentImage(context, from, image)
        }
    }
}

/** The app can have access to the whole gallery. Only what the caller has granted counts here. */
private fun Context.isGranted(uri: Uri, flag: Int) = uri.scheme == ContentResolver.SCHEME_CONTENT &&
    checkUriPermission(uri, Process.myPid(), Process.myUid(), flag) == PackageManager.PERMISSION_GRANTED
