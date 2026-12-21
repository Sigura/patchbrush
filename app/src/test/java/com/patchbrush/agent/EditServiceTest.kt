package com.patchbrush.agent

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.appfunctions.AppFunctionData
import androidx.appfunctions.AppFunctionDeniedException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionException
import androidx.appfunctions.AppFunctionSearchSpec
import androidx.appfunctions.ExecuteAppFunctionRequest
import androidx.appfunctions.ExecuteAppFunctionResponse
import androidx.appfunctions.testing.AppFunctionTestRule
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.editor.bitmap
import com.patchbrush.editor.testImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EditServiceTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val photo = "content://photos/1"
    private val copy = "content://photos/2"
    private val files = mutableMapOf<String, ByteArray>()
    private val grants = mutableSetOf<Pair<String, Int>>()

    private val context = object : ContextWrapper(app) {
        override fun checkUriPermission(uri: Uri?, pid: Int, uid: Int, modeFlags: Int) =
            if (uri.toString() to modeFlags in grants) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    @get:Rule
    val functions = AppFunctionTestRule(app)

    @Before
    fun useTestFiles() = AgentEditor.use(AgentEditor(context, CoroutineScope(SupervisorJob() + Dispatchers.Default)))

    @After
    fun forgetTestFiles() = AgentEditor.use(null)

    private fun put(uri: String, content: ByteArray) {
        files[uri] = content
        shadowOf(app.contentResolver).registerInputStreamSupplier(Uri.parse(uri)) { files.getValue(uri).inputStream() }
        shadowOf(app.contentResolver).registerOutputStreamSupplier(Uri.parse(uri)) {
            object : ByteArrayOutputStream() {
                override fun close() {
                    files[uri] = toByteArray()
                }
            }
        }
    }

    private fun allow(uri: String, vararg flags: Int) = flags.forEach { grants += uri to it }

    private fun call(function: String, vararg parameters: Pair<String, String>): ExecuteAppFunctionResponse = runBlocking {
        val manager = functions.getAppFunctionManager()
        val id = "com.patchbrush.agent.BaseEditService#$function"
        val metadata = manager.searchAppFunctions(AppFunctionSearchSpec(setOf(app.packageName))).single { it.id == id }
        val data = AppFunctionData.Builder(metadata.parameters, metadata.components).apply {
            parameters.forEach { (name, value) -> setString(name, value) }
        }.build()
        manager.executeAppFunction(ExecuteAppFunctionRequest(app.packageName, id, data))
    }

    private fun result(response: ExecuteAppFunctionResponse): AppFunctionData {
        if (response is ExecuteAppFunctionResponse.Error) throw AssertionError(response.error.errorMessage, response.error)
        return (response as ExecuteAppFunctionResponse.Success).returnValue
            .getAppFunctionData(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE).let(::checkNotNull)
    }

    private fun error(response: ExecuteAppFunctionResponse): AppFunctionException = (response as ExecuteAppFunctionResponse.Error).error

    private fun pixels(bitmap: Bitmap) = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }

    @Test
    fun anAgentOpensDescribesAndSavesACopy() {
        val original = ByteArrayOutputStream().also { testImage().bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        put(photo, original)
        put(copy, ByteArray(0))
        allow(photo, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        allow(copy, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

        val opened = result(call("openImage", "uri" to photo))
        val id = checkNotNull(opened.getString("documentId"))
        assertEquals(listOf(400, 300, "image/png"), listOf(opened.getInt("width"), opened.getInt("height"), opened.getString("format")))
        assertFalse(opened.getBoolean("canOverwrite"))

        val described = result(call("describeDocument", "documentId" to id))
        assertEquals(400, described.getInt("width"))
        assertEquals(emptyList<String>(), described.getStringList("edits"))
        assertFalse(described.getBoolean("hasUnsavedChanges"))

        val denied = error(call("save", "documentId" to id))
        assertTrue(denied is AppFunctionDeniedException)
        assertTrue(denied.errorMessage.orEmpty(), denied.errorMessage.orEmpty().contains("write access"))
        assertArrayEquals("the photo is untouched", original, files[photo])

        val saved = result(call("save", "documentId" to id, "targetUri" to copy))
        assertEquals(copy, saved.getString("uri"))
        assertEquals(files.getValue(copy).size.toLong(), saved.getLong("bytes"))
        val written = files.getValue(copy).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertArrayEquals(pixels(testImage().bitmap), pixels(written))
    }

    @Test
    fun anUnknownIdNamesWhatToDo() {
        val error = error(call("describeDocument", "documentId" to "gone"))
        assertTrue(error is AppFunctionElementNotFoundException)
        assertTrue(error.errorMessage.orEmpty(), error.errorMessage.orEmpty().contains("Open the image again"))
    }

    @Test
    fun anImageWithoutAGrantDoesNotOpen() {
        put(photo, ByteArray(1))
        assertTrue(error(call("openImage", "uri" to photo)) is AppFunctionDeniedException)
    }
}
