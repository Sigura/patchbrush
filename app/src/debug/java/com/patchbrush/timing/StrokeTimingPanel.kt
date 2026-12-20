package com.patchbrush.timing

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewTreeObserver
import com.patchbrush.editor.StrokeTiming

/** Milliseconds from event to frame. */
class FrameTimes {
    private val times = ArrayList<Double>()
    val count get() = times.size
    val newest: List<Double> get() = times.takeLast(SHOWN)

    fun add(time: Double) {
        times += time
    }

    fun clear() = times.clear()

    /** The time that `share` of the frames do not exceed. */
    fun percentile(share: Double): Double = times.sorted()[(Math.ceil(share * times.size).toInt() - 1).coerceIn(times.indices)]

    private companion object {
        const val SHOWN = 100
    }
}

/**
 * Has a surface and a thread of its own: text in the window would draw the window again with every
 * number, and so change what is measured.
 */
class StrokeTimingPanel(context: Context) : SurfaceView(context), StrokeTiming, SurfaceHolder.Callback {
    private val thread = HandlerThread("StrokeTiming").apply { start() }
    private val handler = Handler(thread.looper)
    private val density = resources.displayMetrics.density
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14 * density }
    private val bar = Paint().apply { color = Color.GREEN }

    /** Only used on the thread. */
    private val times = FrameTimes()

    /** The newest event that the next frame of the window will show. */
    private var nextFrame = 0L
    private var isWaiting = false

    @Volatile
    override var usesLayer = true
        private set

    init {
        setZOrderOnTop(true)
        holder.addCallback(this)
        setOnClickListener {
            usesLayer = !usesLayer
            handler.post {
                times.clear()
                draw()
            }
        }
    }

    override fun onWindow(inputTime: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        nextFrame = inputTime
        if (isWaiting) return
        isWaiting = true
        viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                viewTreeObserver.removeOnPreDrawListener(this)
                isWaiting = false
                val shown = nextFrame
                viewTreeObserver.registerFrameCommitCallback { add(System.nanoTime(), shown) }
                return true
            }
        })
    }

    override fun onLayer(inputTime: Long) = add(System.nanoTime(), inputTime)

    /** The uptime clock of events and nanoTime() are the same clock. */
    private fun add(now: Long, inputTime: Long) {
        handler.post {
            times.add(now / 1e6 - inputTime)
            handler.removeCallbacks(drawing)
            handler.post(drawing)
        }
    }

    private val drawing = Runnable { draw() }

    private fun draw() {
        val canvas = holder.lockCanvas() ?: return
        try {
            drawTimes(canvas)
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }

    private fun drawTimes(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val line = 18 * density
        canvas.drawText(if (usesLayer) "Low-latency layer: on (tap: off)" else "Low-latency layer: off (tap: on)", 8 * density, line, text)
        if (times.count == 0) return canvas.drawText("Draw with the pen", 8 * density, 2 * line, text)
        canvas.drawText("last %.1f ms, %d frames".format(times.newest.last(), times.count), 8 * density, 2 * line, text)
        canvas.drawText("median %.1f ms, 95%% %.1f ms".format(times.percentile(0.5), times.percentile(0.95)), 8 * density, 3 * line, text)
        val width = canvas.width / 100f
        times.newest.forEachIndexed { i, time ->
            // 1 dp is 1 ms.
            canvas.drawRect(i * width, canvas.height - (time * density).toFloat().coerceAtMost(60 * density), (i + 1) * width - 1, canvas.height.toFloat(), bar)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        handler.post(drawing)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = Unit

    fun close() {
        thread.quitSafely()
    }
}
