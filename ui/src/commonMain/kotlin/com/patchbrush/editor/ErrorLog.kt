package com.patchbrush.editor

import org.jetbrains.compose.resources.StringResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/** An error that was shown as a message. `cause` is the exception's class and text. */
class LoggedError(val time: Long, val image: String, val message: String, val cause: String)

/** Where [ErrorLog] keeps its lines. A file that is missing or cannot be read has none; one that cannot be written stays as it was. */
interface LogFile {
    fun readLines(): List<String>
    fun writeText(text: String)
}

/** The current time in milliseconds since 1970. */
expect fun currentTimeMillis(): Long

/** The last [MAX_ERRORS] errors that showed a message, kept in a file so they outlive the app. */
class ErrorLog(
    private val file: LogFile,
    private val text: (StringResource) -> String,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val all = MutableStateFlow<List<LoggedError>>(emptyList())

    /** Oldest first. */
    val entries: StateFlow<List<LoggedError>> = all.asStateFlow()

    private val writing = Mutex()

    /** Keeps what the file held from coming back when the log is cleared before it is read. */
    @Volatile
    private var cleared = false

    private val loaded = scope.launch {
        val read = file.readLines().mapNotNull(::parse)
        all.update { if (cleared) it else (read + it).takeLast(MAX_ERRORS) }
    }

    fun add(message: StringResource, image: String, cause: Throwable, time: Long = currentTimeMillis()) = add(message, image, cause.toString(), time)

    fun add(message: StringResource, image: String, cause: String, time: Long = currentTimeMillis()) {
        val entry = LoggedError(time, image.oneLine(), text(message).oneLine(), cause.oneLine())
        all.update { (it + entry).takeLast(MAX_ERRORS) }
        save()
    }

    fun clear() {
        cleared = true
        all.value = emptyList()
        save()
    }

    private fun save() = scope.launch {
        loaded.join()
        writing.withLock {
            file.writeText(all.value.joinToString("") { "${it.time}\t${it.image}\t${it.message}\t${it.cause}\n" })
        }
    }

    private fun parse(line: String): LoggedError? {
        val parts = line.split('\t')
        val time = parts.firstOrNull()?.toLongOrNull() ?: return null
        return if (parts.size == 4) LoggedError(time, parts[1], parts[2], parts[3]) else null
    }

    private fun String.oneLine() = replace(Regex("[\t\r\n]+"), " ")

    companion object {
        const val MAX_ERRORS = 200
    }
}
