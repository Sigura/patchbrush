package core.review

enum class Verdict { KEEP, DELETE, SKIP }

/** A walk through `ids`. The first ones have a verdict; after going back, `at` is one of those. */
data class Review(val ids: List<Long>, val verdicts: List<Verdict> = emptyList(), val at: Int = 0) {
    /** Null at the end. */
    val current: Long? get() = ids.getOrNull(at)

    /** What was decided about the current image before going back. */
    val earlier: Verdict? get() = verdicts.getOrNull(at)

    val marked: List<Long> get() = ids.zip(verdicts).filter { it.second == Verdict.DELETE }.map { it.first }

    fun count(verdict: Verdict) = verdicts.count { it == verdict }

    fun decide(verdict: Verdict) = if (current == null) this else copy(verdicts = verdicts.take(at) + verdict + verdicts.drop(at + 1), at = at + 1)

    fun back() = copy(at = maxOf(0, at - 1))

    /** Takes back the mark of an image. */
    fun keep(id: Long) = copy(verdicts = verdicts.mapIndexed { i, verdict -> if (ids[i] == id) Verdict.KEEP else verdict })

    /** Goes through the skipped images once more. */
    fun repeatSkipped(): Review {
        val (skipped, decided) = ids.zip(verdicts).partition { it.second == Verdict.SKIP }
        return Review((decided + skipped).map { it.first } + ids.drop(verdicts.size), decided.map { it.second }, decided.size)
    }

    fun without(gone: Set<Long>) = resume(save(), ids.filter { it !in gone })

    fun save() = ids.zip(verdicts).joinToString(",", prefix = "$at:") { (id, verdict) -> "${verdict.name[0]}$id" }

    companion object {
        /** Continues what [save] returned. `ids` is the folder as it is now: some images can be new and others gone. */
        fun resume(saved: String?, ids: List<Long>): Review {
            if (saved == null) return Review(ids)
            val present = ids.toSet()
            val at = saved.substringBefore(':').toInt()
            val decided = saved.substringAfter(':').split(',').filter { it.isNotEmpty() }
                .map { entry -> entry.drop(1).toLong() to Verdict.entries.first { it.name[0] == entry[0] } }
            val left = decided.filter { it.first in present }
            val known = left.map { it.first }
            return Review(known + (ids - known.toSet()), left.map { it.second }, decided.take(at).count { it.first in present })
        }
    }
}
