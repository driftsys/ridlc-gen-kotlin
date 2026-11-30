// The grid signal states poll on (#76): one monotonic epoch and a quantum of
// 10 ms. A state polls at the multiples of its period from the epoch, so two
// states of compatible periods wake in the same slot, whenever each started.
package ridl.rt.coroutines

import ridl.rt.contract.Timing
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.TimeSource

/**
 * A shared time grid: an epoch taken once from [timeSource], and a [quantum]
 * every polling period is a multiple of. [Default] is one grid for the whole
 * process, so every state of every client lines up; a test passes its
 * scheduler's `timeSource`.
 */
public class PollGrid(
    /** The granularity of every period on the grid. */
    public val quantum: Duration = 10.milliseconds,
    /** The clock the grid runs on: the epoch's, and the one a state measures its linger with. */
    internal val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) {
    init {
        require(quantum.isPositive()) { "a grid has a positive quantum, not $quantum" }
    }

    private val epoch = timeSource.markNow()

    /**
     * The time from now to the next multiple of [period] since the epoch,
     * strictly after now: a full [period] when now is on a multiple. A poll
     * that overran its slot lands on the next one, not on the missed ones.
     */
    public fun untilNext(period: Duration): Duration {
        val p = period.inWholeNanoseconds
        require(p > 0) { "a period is positive, not $period" }
        val elapsed = epoch.elapsedNow().inWholeNanoseconds
        return (p - Math.floorMod(elapsed, p)).nanoseconds
    }

    /** The time since the epoch, in nanoseconds: how a state stamps its reads without allocating a mark. */
    internal fun nanosNow(): Long = epoch.elapsedNow().inWholeNanoseconds

    public companion object {
        /** The grid of the process: one epoch for every client that does not bring its own. */
        public val Default: PollGrid = PollGrid()
    }
}

/** ridl's default rate floor, `@[100ms..1000ms]` (ridl §9.1): the period of a signal whose timing has no bound. */
private val DEFAULT_PERIOD = 100.milliseconds

/**
 * The period a signal of [timing] is polled at on a grid of [quantum] (#76):
 *
 * - [desired] `null`, the default period: the rate floor, capped at `max`
 *   rounded down, which under a strict period is the period itself and not
 *   the doubled staleness bound; with no floor, half of `max`,
 *   rounded down, so a value is read before it becomes stale; with neither,
 *   ridl's default floor of 100 ms.
 * - [desired] set: [desired], but never faster than the default period, as a
 *   faster update than the rate floor is coalesced (ridl §9) and a faster poll
 *   would only read it again. A [desired] slower than the staleness bound is
 *   kept: the sample's freshness reports the staleness.
 *
 * A period is rounded up to a multiple of [quantum], unless the cap rounds it
 * down, and is never less than one [quantum]. A [desired] too long to count in
 * nanoseconds, `Duration.INFINITE` included, saturates at the longest period.
 */
public fun effectivePeriod(timing: Timing?, desired: Duration?, quantum: Duration): Duration {
    require(quantum.isPositive()) { "a grid has a positive quantum, not $quantum" }
    require(desired == null || desired.isPositive()) { "a desired period is positive, not $desired" }
    val q = quantum.inWholeNanoseconds
    val longest = Long.MAX_VALUE / q
    // Periods as counts of quanta, so every step stays on the grid; a Duration again at the end.
    fun up(d: Duration): Long = d.inWholeNanoseconds.let { minOf(it / q + if (it % q == 0L) 0 else 1, longest) }
    fun down(d: Duration): Long = (d.inWholeNanoseconds / q).coerceAtLeast(1)
    val floor = timing?.min?.micros?.takeIf { it > 0 }?.microseconds
    val bound = timing?.max?.micros?.takeIf { it > 0 }?.microseconds
    val default = when {
        floor != null && bound != null -> minOf(up(floor), down(bound))
        floor != null -> up(floor)
        bound != null -> down(bound / 2)
        else -> up(DEFAULT_PERIOD)
    }
    val slots = desired?.let { up(it).coerceAtLeast(default) } ?: default
    return (q * slots).nanoseconds
}
