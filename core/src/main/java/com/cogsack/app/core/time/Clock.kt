package com.cogsack.app.core.time

/**
 * Wall-clock source, injected so repositories can produce deterministic
 * timestamps in unit tests instead of calling [System.currentTimeMillis].
 */
fun interface Clock {
    fun nowMillis(): Long
}

object WallClock : Clock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}
