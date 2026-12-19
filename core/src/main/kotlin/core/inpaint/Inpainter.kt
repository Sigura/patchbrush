package core.inpaint

/** Fills holes in an image. Cancelling the calling coroutine stops the work. */
interface Inpainter {
    /**
     * `rgba` is w×h with 4 bytes per pixel; `hole` has one byte per pixel, non-zero where the pixel
     * has to be rebuilt. `progress` gets the finished share (0 to 1), on any thread. Returns a new w×h RGBA buffer.
     */
    suspend fun fill(rgba: ByteArray, w: Int, h: Int, hole: ByteArray, progress: (Float) -> Unit = {}): ByteArray
}
