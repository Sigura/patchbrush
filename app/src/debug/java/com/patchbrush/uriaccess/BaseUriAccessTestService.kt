package com.patchbrush.uriaccess

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Spike for docs/AI_INTEGRATION.md: which access to a URI does the app have when an agent passes it in? */
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
@AppFunctionServiceEntryPoint(serviceName = "UriAccessTestService", appFunctionXmlFileName = "uri_access_test")
abstract class BaseUriAccessTestService : AppFunctionService() {
    /**
     * Reports whether this app can read and write an image. Changes nothing in the file.
     *
     * @param uri Content URI of the image.
     * @return The access that was granted for this URI, and whether opening it worked.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun checkUriAccess(uri: String): String = withContext(Dispatchers.IO) {
        val target = Uri.parse(uri)
        "read granted: ${granted(target, Intent.FLAG_GRANT_READ_URI_PERMISSION)}, " +
            "write granted: ${granted(target, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)}, " +
            "open to read: ${open(target, "r")}, open to write: ${open(target, "rw")}"
    }

    private fun granted(uri: Uri, flag: Int): Boolean =
        checkUriPermission(uri, Process.myPid(), Process.myUid(), flag) == PackageManager.PERMISSION_GRANTED

    private fun open(uri: Uri, mode: String): String = try {
        contentResolver.openFileDescriptor(uri, mode).use { if (it == null) "no file" else "yes" }
    } catch (e: IOException) {
        e.toString()
    } catch (e: SecurityException) {
        e.toString()
    }
}
