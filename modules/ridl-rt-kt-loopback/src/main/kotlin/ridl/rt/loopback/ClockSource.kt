package ridl.rt.loopback

import ridl.rt.port.Clock
import ridl.rt.sample.Duration
import ridl.rt.sample.Timestamp
import java.time.Instant

/** The TAI offset from UTC in force since 2017-01-01. `ridl_loopback::TAI_MINUS_UTC`. */
public val TAI_MINUS_UTC: Duration = Duration(37_000_000)

/** The source of a loopback runtime's time. `ridl_loopback::ClockSource`. */
public sealed class ClockSource(internal val description: String) {
    /** A counter that starts at zero and moves only when [Loopback.advance] is called. */
    public data object Manual : ClockSource("the manual clock")

    /** The system clock, converted from UTC to TAI with [TAI_MINUS_UTC]. */
    public data object System : ClockSource("the system clock")

    /**
     * A supplied clock. [Clock.now] must be cheap, must not block or throw,
     * and must not call back into the runtime because the store calls it under
     * its lock. An exception is a programming error that can leave the loopback
     * in an unusable state.
     */
    public class Supplied(public val clock: Clock) : ClockSource("a supplied clock")

    internal fun read(): Timestamp? = when (this) {
        Manual -> null
        System -> systemTai()
        is Supplied -> clock.now()
    }
}

private fun systemTai(): Timestamp {
    val now = Instant.now()
    if (now.epochSecond < 0) return Timestamp(TAI_MINUS_UTC.micros)
    val subsecondAndOffset = now.nano / 1_000 + TAI_MINUS_UTC.micros
    val seconds = now.epochSecond
    val micros = if (seconds > (Long.MAX_VALUE - subsecondAndOffset) / 1_000_000) {
        Long.MAX_VALUE
    } else {
        seconds * 1_000_000 + subsecondAndOffset
    }
    return Timestamp(micros)
}
