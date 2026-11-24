package de.swovo.opendesk.core.support

/** Wall-clock milliseconds; tests supply their own. */
fun interface Clock { fun nowMs(): Long }

val SystemClock = Clock { System.currentTimeMillis() }
