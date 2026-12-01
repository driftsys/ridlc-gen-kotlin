# ridl-rt-kt-conformance

## Responsibility

This module is the port contract suite of
[`ridl-rt-kt`](../ridl-rt-kt/README.md): the tests of what `ridl.rt.port` states
a runtime does behind each port, generic over a runtime, so any Kotlin runtime
runs them from its own tests. It is the Kotlin spelling of
`crates/ridl-rt-conformance` (story E11.20), a JVM library in the package
`ridl.rt.conformance` over `ridl-rt-kt` and the JUnit Jupiter API, published as
`org.driftsys.ridl:ridl-rt-kt-conformance` so that a runtime in another
repository runs it. The repository is licensed under the root
[MIT License](../../LICENSE).

A runtime writes one `Factory<R>` — how to build a runtime `R` implementing
every port the suite calls, how to get a second source, caller or handler on it,
and two hooks the ports do not offer, `advance` for the clock and
`failNextSettle` for one injected settlement failure — and runs the suites from
a `@TestFactory`:

```kotlin
@TestFactory fun ports() = suite(MyFactory)
@TestFactory fun scannable() = scannableSuite(MyFactory)
@TestFactory fun coherent() = coherentSuite(MyFactory)
@TestFactory fun signalWake() = signalWakeSuite(MyFactory)
@TestFactory fun raiseAt() = raiseAtSuite(MyFactory)
@TestFactory fun trace() = traceSuite(MyFactory)
@TestFactory fun streams() = streamsSuite(MyFactory)
@TestFactory fun claimForget() = claimForgetSuite(MyFactory)
```

A runtime in another repository takes the suite from Maven Central, which the
book's [Installing](../../docs/book/install.md#the-runtime-libraries) chapter
shows how to declare. `just publish-local` here puts it in the local Maven
repository instead, for a change not yet on `main`. The runtime's build declares
the suite in its test source set, with the JUnit engine that runs it:

```kotlin
dependencies {
    implementation("org.driftsys.ridl:ridl-rt-kt:0.5.0")
    testImplementation("org.driftsys.ridl:ridl-rt-kt-conformance:0.5.0")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }
```

The suite's version follows `ridl-rt-kt`'s: a runtime takes the suite of the
`ridl-rt-kt` it implements, because the suite's surface changes with the port
contract. Run only the suites of the extensions the runtime implements,
including `signalWakeSuite` only when it implements `SignalWake`, `raiseAtSuite`
only when it implements `EventRaiseAt`, `traceSuite` only when it carries the
trace context, and `claimForgetSuite` only when it overrides both
`StreamHandler.claimForget` and `wakeOnClaimForget`.

## Status

driftsys/ridlc-gen-kotlin#8, over story E11.20 (ridl `main` at 44e59fa): the 51
tests of the Rust suite, case for case and under the same names, in one contract
class per Rust module — `AttachedContract`, `ClockContract`, `SignalsContract`,
`EventsContract`, `CallsContract`, `ScannableContract`, `CoherentContract` and
`WakeableContract` — and `Factory.slots`, the size of the runtime's call table,
which the call-table cases fill. `ridl-rt-kt-loopback` runs all 51 from its
`ConformanceTest`. The mutations ridl#531 names turn it red as they turn the
Rust suite: M1, `settle` without its owner check, fails
`a handler
cannot settle another handlers claim`, and M5, a `touch` that
overwrites a staged value, fails the two touch tests; the mutation note F-14
names, a settlement that wakes no outcome waker, fails
`an outcome waker is kept with its
call and woken once by the settlement`.
`SuiteTest` is the Rust crate's own test that every test function is run: a
public test method its contract's `tests` list does not name turns it red.

driftsys/ridlc-gen-kotlin#10, over ridl 0.4.0 (driftsys/ridl#569):
`ReadError.ShortClaim` replaces
`a short buffer leaves the claim for the next call` with the four cases of
`calls.rs` — `an oversized claim is reported with its id and is not
consumed`,
`an unread claim is settled by its id`,
`the calls behind an
oversized claim are presented once it is settled` and
`forget between the offer
and the settlement leaves the settlement valid` —
which makes 54 tests.

ridl 0.6.0 (driftsys/ridl#752, ADR-0021 decision 21): the trace context. The
base arm gains `an event raised without a context arrives without one` and
`a call sent without a context arrives without one`, rule 4, which every runtime
passes, and `an oversized claim is reported with its id and is not consumed`
checks that its `ShortClaim` carries no context. `TraceContract`, run by
`traceSuite`, holds the 18 cases of the `trace` arm, rules 1 and 2, for a
runtime that carries the context: 42 base cases and 74 in all. Over the
loopback, a runtime that delivers `null` fails all 18; one that delivers the
latest call's context on a claim fails the two in-flight cases, and on a
`ShortClaim` fails
`an oversized claims context is the offered calls not the latest`.

ridl 0.10 (driftsys/ridl#927, ADR-0021 decision 10's 2026-10-12 amendment):
`Watermark` has no `seq`.
`scan reports the changes since a mark and moves it
forward` now checks that
each entry carries its own signal's sequence number, not the generation, and the
scannable arm gains `scan stops at the first interface that does not fit`: 5
scannable cases and 75 in all.

ridl 0.15 (driftsys/ridl#1132, ADR-0030 decision 16): the base arm gains
`a value
longer than the signal limit is refused and not staged`,
`an occurrence longer
than the event limit is refused and not raised`,
`arguments longer than the call
limit are refused and not sent` and
`a reply longer than the call limit is
refused and not recorded`: 46 base cases
and 79 in all. The suite attaches to a catalog with no descriptor, so they pin
the default ceiling of each kind; a limit other than that is a runtime's own
API, in the loopback `Loopback.setLimit`.

ridl 0.15 (driftsys/ridl#1237): `SignalReader.checkWith` is required, and the
base arm gains `a payload that fails its check keeps the last good value`,
`a payload
that fails its check before any good value copies nothing`,
`a check registered
over a held value checks it` and
`a touch after a failed check keeps the
detection`: 50 base cases and 83 in all.

ridl 0.15 (ADR-0032, ridl §12): the streams of a call. `StreamsContract`, run by
`streamsSuite`, holds the 33 cases of the `streams` arm, for a runtime that
implements `StreamCaller`, `StreamHandler` and `Wakeable`: 33 streams cases and
116 in all. The suite attaches to a catalog with no descriptor, so a runtime
under test accepts `REPLY_STREAM` on a query and `StreamNo(1)` and `StreamNo(2)`
on any call; a test that needs a full window pushes until a push answers 0, at
most 1,024 times, and a runtime whose window does not fill skips that part.

The case of a forget before any claim accepts either a call still presented and
settled or a withdrawn one, and checks that the runtime then accepts exactly
`slots` further sends, so the forgotten call gave its slot back.

ridl 0.20 (driftsys/ridl#1298, pinned as `editor-v0.20.0`): the caller's forget
as the provider reads it. `ClaimForgetContract`, run by `claimForgetSuite`,
holds the 7 cases of the opt-in `claim_forget` arm, for a runtime that overrides
both `StreamHandler.claimForget` and `wakeOnClaimForget`: 7 claim-forget cases
and 123 in all. It has the bounds of `streamsSuite` and adds no factory hook; a
runtime that keeps the defaults does not run it, and its streams suite is
unchanged. The case of a claim only offered is skipped by a runtime that
presents the call to an empty buffer without a `ShortClaim` offer. Over the
loopback, a `claimForget` that always answers `NotForgotten`, the default, fails
all 7.

What the suite leaves out is the Rust crate's list, unchanged: what the port
contract leaves to a runtime, a handler that has served nothing, two sinks on
one event channel, `FixedReader`, a member's limit other than the default
ceiling of its kind, a stream number beyond the first two stream parameters and
the size of a stream's window, anything reported from a catalog descriptor, the
threading model, a runtime's own API beyond the factory, a wake the contract
allows but does not require, which serving handlers a call wakes, what a forget
does to a call no handler has claimed beyond giving its slot back, and the close
of a handle.

ridl 0.24.0: `SignalWakeContract`, run by `signalWakeSuite`, adds the five cases
of the `signal_wake` arm. `RaiseAtContract`, run by `raiseAtSuite`, adds the
seven cases of the `raise_at` arm. There are 135 cases in all.

## Where the code departs from the Rust crate and docs/design.md

- **Published.** `crates/ridl-rt-conformance` is not published: a Rust runtime
  depends on it by path or git. A JVM build cannot, so this module publishes a
  Maven artifact, as the other three libraries do, for a runtime outside this
  repository.

- **Dynamic tests, not a macro.** `suite!(F; scannable, coherent)` writes one
  `#[test]` per function; here `suite`, `scannableSuite`, `coherentSuite` and
  `signalWakeSuite` return one JUnit `DynamicTest` per test method, named after
  it. A runtime that omits a signal extension does not call that extension's
  suite, where Rust leaves its arm out of the macro.
- **The trace arm is one contract.** Rust keeps the `trace` arm's cases in
  `calls.rs` and `events.rs`; here they are `TraceContract`, in the order of the
  arm, because each Kotlin contract class is one arm's.
- **The claim-forget arm is one contract.** Rust keeps the `claim_forget` arm's
  cases in `streams.rs`, as the `claim_forget_*` functions beside the `streams`
  arm's; here they are `ClaimForgetContract`, in the order of the arm, for the
  same reason, and each case keeps the `claim forget` prefix of its name.
- **Tests are methods of a contract class** over the factory, where Rust has
  free functions generic over `F: Factory`, so the port bounds on `R` are stated
  once per class rather than once per test.
- **The factory is a value**, an `object` a runtime's tests write, where the
  Rust trait has only associated functions; `source`, `caller` and `handler`
  return the port interfaces rather than associated types.
- **`wakeableSuite` checks `Wakeable` at run time.** Rust bounds the factory's
  handles to `Wakeable` at compile time; a Kotlin factory returns the port
  interfaces, so a handle that is not `Wakeable` fails the test that needs it,
  naming the handle.
- **The lock test calls back from another thread.** Rust's
  `every_wake_runs_with_the_runtime_lock_released` has the woken waker call back
  into the port on the waking thread, where a runtime holding its mutex
  deadlocks. A JVM monitor is reentrant, so that call-back would succeed; the
  Kotlin waker calls back from another thread, which a runtime holding its
  monitor blocks, and gives up after a second. It counts only a wake on the
  thread that made the change, which Rust's thread-local probe checks.
- **A refused future stamp is checked further.** Rust's
  `a_stamp_later_than_now_is_refused` checks only that nothing is queued. The
  Kotlin case then raises at `now()` and checks that the occurrence has sequence
  1, so a runtime that draws a sequence number or records the stamp of a refused
  raise fails it.
- docs/design.md §6 lists no conformance suite for the runtime: this module is
  added by lane F (driftsys/ridl's `docs/wip/2026-09-25-lane-f-driver.md`, item
  K5).
