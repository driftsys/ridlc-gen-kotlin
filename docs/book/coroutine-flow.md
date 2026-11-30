# The coroutine flow

`samples/cabin/src/main/kotlin/ridl/sample/cabin/CoroutineDemo.kt` runs the
calls that wait again, with `CabinAsyncClient` and `Cabin.serveAsync`:

<!-- excerpt: src/main/kotlin/ridl/sample/cabin/CoroutineDemo.kt -->

```kotlin
val port = Loopback(Cabin.catalog)
val client = CabinAsyncClient(port)
val service = CabinService(average = 7)
val handler = port.handler()
val provider = launch(Dispatchers.Default) { Cabin.serveAsync(handler, service) }
```

The client's signal states poll in a scope the client owns, on
`Dispatchers.Default`; a state that nothing collects runs nothing, so the scope
needs no cancelling. An application that wants the polling tied to a lifecycle
passes its own on a background dispatcher,
`CabinAsyncClient(port, viewModelScope + Dispatchers.Default)` say: a scope on
the main thread would poll and decode there. The first read a collector starts
the polling with runs on the collector's own thread, as `value` does. Once that
scope ends, every collector ends with an `IllegalStateException`, and so does a
later one: no collector waits on a state nothing polls.

`serveAsync` suspends between claims and never returns normally: it ends by
throwing, or when its coroutine is cancelled. The sample stops it with
`provider.cancelAndJoin()`.

## A signal as a state

The suspending client has each signal as a `SignalState`: a `StateFlow` of its
samples, shared by every collector. Collecting it emits the current sample at
once, then each sample that differs from the last one emitted:

<!-- excerpt: src/main/kotlin/ridl/sample/cabin/CoroutineDemo.kt -->

```kotlin
val temperatures = client.temperature
    .onEach {
        if (it.value == Temperature.of(21)) {
            publisher.temperature(Temperature.of(22))
            publisher.commit()
        }
    }
    .take(2)
    .toList()
```

The state polls the port while it has a collector, and stops 3 s after the last
one left, however slow its period; while nothing collects it, nothing runs. It
reads at the signal's rate floor, the lower bound under which faster updates are
coalesced: every 10 ms for `temperature`, declared `@10ms`. The floor is rounded
up to a multiple of 10 ms and capped at the timing's upper bound, which for a
strict period is the period. A signal with no floor is read at half its upper
bound, and one with no timing at all at ridl's default floor of 100 ms. Every
state polls at the multiples of its period on one grid shared by the process, so
states of compatible periods, 100 ms and 300 ms say, read in the same slot.

A sample is emitted when its value, its provenance or its envelope changes, so
each publication a poll reads is emitted, a `touch` that re-affirms the same
value included. A signal is a last-value state: two publications closer together
than the poll period can be read as the second alone. A sample is also emitted
when its freshness changes between unbounded, fresh and stale, but not when only
the age of a stale sample changes. A publication already decoded is not decoded
again.

To observe these transitions with a standalone `Loopback`, register `Cabin` with
`port.register(Cabin)`. Advance the default manual clock with `advance`, or use
a system clock through `Loopback.withClock`. A `Node` reads the timings from its
deployment descriptor, so its attachments need no registration. The default node
clock is manual and cannot be advanced by its attachments. For wall-clock
transitions, use
`Node.fromDescriptorWithClock(bytes, machine) { ClockSource.System }`. For
deterministic tests, return `ClockSource.Supplied` with a clock the test
controls instead.

The rest of the state:

- `client.temperature.value` is the last sample polled while the state polls and
  that sample is at most one period and one quantum old, and a fresh read of the
  port otherwise, so a poller starved of its thread never hands out an old
  value. `client.temperature.read()` always reads the port.
- `client.temperature.every(1.seconds)` is the same signal polled every second:
  another shared state, which the client keeps while it polls and drops once it
  stopped, so a slider's worth of periods does not pile up. A period faster than
  the default one is the default, so `every(1.milliseconds)` is
  `client.temperature` itself.
- `client.temperature.values` is a `StateFlow` of the values alone, which emits
  only when the value changes, over the same polling.

The blocking `CabinClient` keeps `temperature()`, a read of the port.

## The calls

The calls are the blocking ones, suspended:

<!-- excerpt: src/main/kotlin/ridl/sample/cabin/CoroutineDemo.kt -->

```kotlin
        lines += "coroutine query ok ${client.average(Window.of(10)).value}"
// ...
        client.setLevel(Level.of(42))

        client.subscribeWarning()
        CabinPublisher(port).warning(Warning(Level.of(5), Health.WARN))
        val event = client.nextEvent() as Cabin.Event.Warning
```

The suspending `nextEvent` waits until an occurrence arrives, so it returns
`Cabin.Event`, never `null`.
