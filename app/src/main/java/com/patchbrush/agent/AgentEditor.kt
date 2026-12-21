package com.patchbrush.agent

import android.content.Context
import android.os.SystemClock
import com.patchbrush.editor.ImageSurface
import com.patchbrush.editor.imageLimits
import core.session.EditSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * The documents an agent has open. Android creates and ends the service for each call,
 * so they live here, for as long as the process does.
 */
class AgentEditor(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val session = EditSession(
        openFile = { uri, held -> AgentImage.open(context, uri, context.imageLimits(held)) },
        newId = { UUID.randomUUID().toString() },
        now = now,
    )

    // EditSession must not be called while another call runs.
    private val lock = Mutex()
    private var closer: Job? = null

    suspend fun <T> call(action: suspend EditSession<ImageSurface>.() -> T): T = lock.withLock {
        try {
            withContext(Dispatchers.Default) { session.action() }
        } finally {
            scheduleClose()
        }
    }

    /** Frees the memory of a document that nobody uses, without waiting for the next call. */
    private fun scheduleClose() {
        closer?.cancel()
        val at = session.nextCloseAt() ?: return
        closer = scope.launch {
            delay(at - now())
            lock.withLock {
                closer = null
                session.closeIdle()
                scheduleClose()
            }
        }
    }

    companion object {
        @Volatile
        private var shared: AgentEditor? = null

        fun get(context: Context): AgentEditor = shared ?: synchronized(this) {
            shared ?: AgentEditor(context.applicationContext).also { shared = it }
        }

        /** For tests: the next calls go to `editor`. */
        internal fun use(editor: AgentEditor?) {
            shared = editor
        }
    }
}
