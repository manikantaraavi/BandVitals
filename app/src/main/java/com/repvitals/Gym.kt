package com.repvitals

/** One gym session: sets, the rests between them, and when your pulse says you can go again. Times are milliseconds. */
data class Gym(val rest: Int, val began: Long, val exercises: List<Int> = listOf(0), val restFrom: Long? = null, val top: Int? = null, val rests: List<Long> = emptyList(), val told: Boolean = false, val over: Long? = null, val touched: Long = began) {
    enum class State { LIFTING, RESTING, READY, OVER }
    val sets get() = exercises.sum()
    fun setDone(now: Long, bpm: Int?) = if (restFrom != null || over != null) this else copy(exercises = exercises.dropLast(1) + (exercises.last() + 1), restFrom = now, top = bpm, told = false, touched = now)
    fun startSet(now: Long) = if (restFrom == null) this else copy(restFrom = null, top = null, rests = rests + (now - restFrom), told = false, touched = now)
    /** Ends the rest too: walking to the next machine is part of it. */
    fun nextExercise(now: Long) = if (exercises.last() == 0) this else startSet(now).copy(exercises = exercises + 0, touched = now)
    /** The pulse keeps climbing for some seconds after a set, so the top is taken while resting. */
    fun beat(bpm: Int?) = if (restFrom == null || bpm == null || bpm <= (top ?: 0)) this else copy(top = bpm)
    fun finish(now: Long) = copy(over = now, restFrom = null, exercises = exercises.filterIndexed { i, n -> n > 0 || i == 0 })
    /** An hour without a tap: you went home. */
    fun forgotten(now: Long) = over == null && now - touched > 3_600_000L
    fun rested(now: Long) = restFrom?.let { ((now - it) / 1000).coerceAtLeast(0) }

    /**
     * Ready when your chosen rest is over and the pulse has come down to [calm]. A pulse that stays up can hold you back for at most
     * twice your rest, and without a pulse only the time counts. [bpm] is null when the band gives none, or an old one.
     */
    fun state(now: Long, bpm: Int?, calm: Int): State {
        val s = rested(now) ?: return if (over != null) State.OVER else State.LIFTING
        return if (s >= rest && (bpm == null || bpm <= calm || s >= rest * 2)) State.READY else State.RESTING
    }
    companion object {
        /** 45% of the way from your resting to your highest heart rate: easy breathing again. A rule of thumb, not a measured limit. */
        fun calm(rest: Double, max: Double) = Math.round(rest + .45 * (max - rest)).toInt()
        fun time(s: Long) = "%d:%02d".format(java.util.Locale.US, s / 60, s % 60)
    }
}
