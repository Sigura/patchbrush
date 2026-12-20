package core.session

/** Why a call to [EditSession] failed. The message tells the caller what to change. */
sealed class EditError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class UnknownDocument(id: String) :
        EditError("No document with the ID \"$id\" is open. Documents close after $IDLE_MINUTES minutes without a call. Open the image again.")

    class TooManyDocuments(limit: Int) :
        EditError("$limit documents are already open. A document closes after $IDLE_MINUTES minutes without a call.")

    class NoReadAccess : EditError("This app has no read access to the image. Pass a content URI and grant read access to it.")

    class NotAnImage(cause: Throwable? = null) : EditError("The file could not be read as an image. Pass the URI of an existing image.", cause)

    class TooLarge(val pixels: Long, val limit: Long) :
        EditError("The image has ${(pixels + MILLION - 1) / MILLION} million pixels. This phone can edit up to ${limit / MILLION} million now.")

    class OutOfMemory(cause: Throwable) : EditError("The phone has too little free memory for this. Use a smaller image.", cause)

    class InvalidRatio : EditError("ratioWidth and ratioHeight must be whole numbers from 1 to $MAX_RATIO.")

    class PointOutside(width: Int, height: Int) :
        EditError("The center is outside the image. centerX must be from 0 to ${width - 1} and centerY from 0 to ${height - 1}.")

    class NoWriteAccess(cause: Throwable? = null) :
        EditError("This app has no write access to the target. Pass a content URI and grant write access to it.", cause)

    class NotReplaceable : EditError("The original cannot be overwritten without losing its format or its animation. Pass a targetUri.")

    class WriteFailed(cause: Throwable) : EditError("The image could not be written. Check the free storage and that the target still exists.", cause)

    private companion object {
        const val MILLION = 1_000_000L
    }
}
