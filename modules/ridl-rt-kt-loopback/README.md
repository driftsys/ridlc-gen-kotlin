# ridl-rt-kt-loopback

## Responsibility

This module is the in-process reference runtime every test runs over: every port
of [`ridl-rt-kt`](../ridl-rt-kt/README.md) over one in-memory store, a map and a
queue, no IO; the Kotlin spelling of `crates/ridl-loopback` (docs/design.md §3,
§6). It is a JVM library in the package `ridl.rt.loopback`, depending on
`ridl-rt-kt`, and on [`ridl-descriptor-kt`](../ridl-descriptor-kt/README.md) for
`Node`. The repository is licensed under the root [MIT License](../../LICENSE).

`Loopback` is the aggregate handle a generated face is built over: it implements
the port interfaces by delegating to six role handles, `ReaderHandle`,
`WriterHandle`, `SourceHandle`, `SinkHandle`, `CallerHandle` and
`HandlerHandle`, which `split()` hands out and `reader()`, `writer()` and the
other factories add; `attach()` adds a second aggregate on the same store.
`advance` drives the clock by hand, `provisionFixed` supplies a `fixed`,
`setLimit` gives a member a limit other than its kind's default ceiling, and
`failNextSettle` injects the one fault the runtime has.

`register(interfaceDescriptor)` records member timings on the shared store and
replaces any previous timings for that interface number. `Node` records them
from each local store's embedded catalog descriptor. Plain and coherent signal
reads measure freshness against the store clock, using twice the period for a
strict period and `max` for a range. Unpublished signals and signals without a
staleness bound read as `Unbounded`. `FreshnessTest` ports the eleven cases in
`crates/ridl-loopback/tests/freshness.rs` and adds a Kotlin-only case that
checks that a coherent read uses the same clock reading for all samples.

`PortsTest` contains the ported clock and event cases from
`crates/ridl-loopback/tests/clock.rs`, including the supplied clock's backward
step and the rejection of `advance` on a system or supplied clock.
`FreshnessTest` contains that file's system-clock signal ageing case. The
remaining `clock.rs` ports are tracked in #222.

Each event source drops expired occurrences from the front of its queue before
reading or registering a waiter. An occurrence expires when the store clock
minus its envelope stamp is greater than the event member's `max`, even for a
strict period. An event without timing or without a `max` does not expire. The
next delivered sequence number can reveal the loss. `EventLifetimeTest` ports
the thirteen cases of `crates/ridl-loopback/tests/event_lifetime.rs` and adds
five Kotlin-only cases: the sequence tracker reports the loss, an occurrence can
expire before a short read is retried, each source checks expiration on its own
queue, the age saturates against the supplied clock, and the maximum time to
live keeps an occurrence whose age saturates.

## Status

Stage K1c. The port contract tests any runtime can run are the suite of
[`ridl-rt-kt-conformance`](../ridl-rt-kt-conformance/README.md), which
`ConformanceTest` runs over this runtime, all 135, the opt-in claim-forget arm
included, because the loopback overrides both claim-forget methods
(driftsys/ridlc-gen-kotlin#167). `PortsTest` is what stays in
`crates/ridl-loopback/tests/ports.rs` on ridl `main`, the tests only this
runtime can express, each for the reason that file gives, plus the JVM-specific
tests below.

ridl 0.24.0 adds `SignalWake` to `ReaderHandle`, `Loopback` and `Attachment`.
The store keeps one registration per task per interface. A commit removes the
registrations for the interfaces it publishes and wakes them after releasing the
store monitor. `SignalWakeTest` ports
`crates/ridl-loopback/tests/signal_wake.rs` and checks stored counts where Rust
checks `Arc` counts. It adds a JVM-only throwing callback case, a regression
test for a payload check that throws, and a test that a callback sees the whole
publication.

ridl 0.24.0 adds `EventRaiseAt` to `SinkHandle`, `Loopback` and `Attachment`.
The store compares stamps before checking the size limit and records the last
accepted stamp per `(iface, ord)` across all sinks. Both raise methods update
that history, while sequence numbers remain per sink and event. A listener
cannot raise events with either method. `ConformanceTest` runs the seven
`raiseAtSuite` cases with the default manual clock and again after advancing it.

The default clock starts at zero and moves only through `advance`.
`Loopback.withClock` builds a FlatBuffers runtime with a manual clock, the
system clock in TAI microseconds (UTC plus 37 seconds), or a supplied `Clock`.
`advance` rejects non-manual sources. Each store clamps readings to its last
time and reads a supplied clock under the store monitor. The supplied clock's
`now()` must be cheap and must not block, throw, or call back into the runtime.
An exception from it is a programming error that can leave the loopback in an
unusable state. `Node.fromDescriptorWithClock` calls a clock factory once per
catalog store. On Android, the system source uses `java.time.Instant`, which
requires API level 26 or core library desugaring.

driftsys/ridlc-gen-kotlin#5 adds the `Wakeable` of ridl `main` (story E11.16, as
c2543c2 left it). Every handle is `Wakeable`, and stores one waker per kind of
key it observes: `SourceHandle` one `Event` waker, `HandlerHandle` one `Claim`
waker, `CallerHandle` an `Outcome` waker with each call and one `Slot` waker;
each open stream of a call also keeps a `Stream` waker for the caller and a
`ClaimStream` waker for the provider. `HandlerHandle` also stores one forget
waker per claim, through `wakeOnClaimForget`, whatever the state of the claim's
streams, and answers `claimForget` for a claim whichever handler holds it
(driftsys/ridl#1298). Any other kind is woken at once. The aggregate routes each
key to the handle that observes it, and `CallerHandle` also carries `Clock`.
Closing a handler returns the claims it held and had not settled to the waiting
calls, in send order, and wakes the handlers that serve them (ADR-0021 decision
5). A claim on which it already moved a stream does not go back, because another
handler would read partial streams: its streams stop and the call settles with
`Transport.Interrupted`.

`attach()`, of ridl 0.5.0 (driftsys/ridl#488), makes a second aggregate on the
same store: six new role handles, opened as `reader()` to `handler()` open one
each, so an application holds several faces over one runtime, each owning its
own. What is in the store is shared — the published signals, the `fixed` values,
the clock and the call table — and what is on a handle is not carried over: the
attached aggregate starts subscribed to nothing, with nothing staged, no call
sent and nothing served. The Kotlin aggregate has no `close`; closing the
handles an attached aggregate splits into is what dropping it does in Rust, and
closes only those. `PortsTest` holds the eight cases of
`crates/ridl-loopback/tests/ports.rs`.

driftsys/ridlc-gen-kotlin#10 adds `ReadError.ShortClaim` of ridl 0.4.0
(driftsys/ridl#569, ADR-0021 decision 5 amended 2026-09-28). A call whose
arguments do not fit `nextClaim`'s buffer is offered rather than taken: its
claim id is minted on the call's entry and kept for every later presentation,
the claim is recorded as the handler's, and the call stays among the waiting
calls. Another handler that serves the member may take it, and the claim moves
to that handler. `settle` accepts the id unread and takes the call out of the
waiting calls. A forgotten offered call stays presentable until its settlement,
or the close of its handler, which withdraws it; the close of a handler that was
only offered a call neither returns it nor wakes anyone.

ridl 0.6.0 (driftsys/ridl#752): the loopback carries the trace context, under
rules 1 and 2 of the delivery contract. A call's entry keeps the context it was
sent with, and its `Claim` and every `ReadError.ShortClaim` that offers it carry
that context; `raise` copies its context into every subscribed source's queue,
and the `RawOccurrence` carries it. `ConformanceTest` runs the suite's trace arm
too.

The call table is `ridl-rt-kt`'s `correlate.Table`, with `Loopback.SLOTS`
(sixteen) slots and no byte budget, as story E11.18 moved the Rust loopback onto
it (ridl `main` at eb41a7a). A send within its limit with every slot taken
throws `SendError.Busy` on every caller and draws no sequence number; arguments
above the limit are refused first, with `TooLarge`. `forget`, or the close of
the caller that sent the call, is what frees a slot, and a freed slot wakes
every caller's `Slot` waker; a `Slot` registration while a slot is free is woken
at once. A forgotten call that no handler has claimed is withdrawn at once (ridl
`main` at 5ac7082): it is never presented, and its slot comes back, so calls to
a member no handler serves do not fill the table for good. A claimed one keeps
its slot until its settlement, and past it while the provider has a stream
parameter to read, and a handler closed while it holds a forgotten call
withdraws that call rather than returning it. The withdrawal is this runtime's
behaviour, not a port contract. A returned claim goes back in send order, which
a reused slot's correlation does not give. `WakeableTest` is the "Waking" and
"The bounded call table" tests of `ports.rs` at 44e59fa, the ones only this
runtime can express, under the same names and in the same order; the 15 that
story E11.20 moved into the suite run from `ConformanceTest`.

`Node` (#139) is `ridl-loopback`'s `node` module: the catalog stores and the
attachment grants of one machine, read from a deployment descriptor.
`Node.fromDescriptor(bytes, machine)` verifies the descriptor, finds the
machine, and makes one store for each catalog an instance placed on it offers
into or maps. `attach(who, catalog)` gives an instance an `Attachment` to one of
its catalogs: the ports of a loopback aggregate on that store, with the identity
reserved until the attachment is closed. A debug twin shares its instance's
grant and excludes it, and the listener attaches to any catalog and can read,
subscribe and call but not publish, raise, serve or take a claim. The refusals
are `NodeError` and `AttachError`, as in Rust. The conformance module's
`NodeTest` is `crates/ridl-loopback/tests/node.rs`, case for case, over the
identity fixture's descriptor, which the pinned `ridl` builds byte for byte as
the Rust tests read it. `NodeInternalTest`, here, ports cases from
`crates/ridl-loopback/src/node.rs` and includes
`missing_embedded_catalog_is_refused`, whose descriptor no `ridl build` writes,
over the value `verify` returns. It includes
`a_node_store_drops_an_event_past_the_max_of_its_descriptor_timing`. The
following `src/node.rs` cases are not in `NodeInternalTest`:

- `node_store_reports_freshness_from_the_embedded_timings` is not ported yet
  (#222). The existing cases cover the timing modes separately, not strict,
  untimed and range members together across two clock advances.
- `a_catalog_used_only_on_another_machine_gets_no_store` is not ported yet
  (#222). The timing fixtures use one machine and do not exercise exclusion of a
  catalog that is used only on a different machine.

`fixture_catalog_constants_match_descriptor` has no Kotlin case:
`ridl-rt-kt-conformance` has no identity constants.

## Where the code departs from the Rust loopback

- **Publish wake callbacks can throw.** A signal commit completes publication
  before invoking callbacks. It attempts every callback, then rethrows the first
  callback failure with later failures suppressed. A callback failure does not
  roll back publication.
- **Threading.** The Rust handles are `Send`, and the reader is also `Sync`,
  proved at compile time. Here every store access is under one monitor, so the
  reader handle is safe from any thread; the other five hold unsynchronized
  state of their own and are driven by one thread at a time, which is a rule of
  use, not something the compiler checks.
- **The `debug` feature of `Node` is a factory.** Rust's `ridl-loopback` has its
  own `debug` feature, apart from `ridl-rt`'s, so that a program that can name a
  twin does not make every node accept one. Here a node from
  `Node.fromDescriptor` refuses a twin and the listener with `UnknownInstance`,
  as a Rust node without the feature does, and `Node.debugFromDescriptor`, which
  needs the `@DebugIdentity` opt-in, makes a node that takes them.
  `Node.debugFromDescriptorWithClock` is the corresponding factory for a
  supplied clock source. A Boolean would not need the opt-in.
- **`Attachment` is `AutoCloseable`.** `close()` is the Rust drop: it closes the
  attachment's handles, which returns its handler's claims and wakes another
  serving handler, then releases the identity, so a waker woken by that close
  still sees it reserved. Unlike Rust drop, it also removes the attachment's
  pending publish wake registrations before closing the other handles.
  `cancelPublishWake` throws after `close()`, so a consumer could not cancel a
  registration otherwise. A registration of the same waker by another handle
  remains. A callback already taken by a concurrent commit may run after
  `close()` returns. If a waker throws during `close()`, the remaining steps
  still run and the identity is still released; `close()` then throws the first
  exception. A second `close()` does nothing. Every port access after `close()`
  throws `IllegalStateException`, including a listener's otherwise inert
  operations. Rust prevents access after drop through ownership; Kotlin checks
  it at runtime. `Node` itself has no `close()` method.
- **`NodeError` and `AttachError` extend `RuntimeException`**, not `RidlError`,
  whose constructor is internal to `ridl-rt-kt`. Like `RidlError`, they capture
  no stack trace.
- **`Node.fromDescriptor` takes a `ByteArray`**, not `&'static [u8]`: the node
  copies what it keeps, so the bytes need not outlive it.
- **`SourceHandle`, `CallerHandle` and `HandlerHandle` are `AutoCloseable`.**
  The Rust handles remove their state from the store on drop — a source its
  queue and waiter, a caller its `Slot` waiter and the calls it did not forget,
  a handler its waiter and the claims it held — and the JVM has no drop, so
  `close()` does it. A source never closed keeps receiving copies while the
  runtime lives, and a caller never closed keeps the slots of the calls it did
  not forget. With no destructor, no JVM handle is closed by dropping a waker,
  so the three `..._drops_without_deadlock` tests of `ports.rs` have no Kotlin
  spelling.
- **`split()` cannot consume the aggregate**, so the aggregate's port methods
  throw `IllegalStateException` after it; the factories and the test controls
  still work.
- **Buffers.** An input buffer is read from its position to its limit and left
  where it was, as a borrowed slice is; the bytes are copied, so the caller may
  reuse the buffer. An output buffer is written from its position, which is
  advanced; on `ReadError.Short` or `ReadError.ShortClaim` nothing is written.
  `ridl-rt-kt`'s port contract now states both.
- **`Handler.settle`** takes a Kotlin `Result`; a failure that is not a
  `CallError` is refused with `IllegalArgumentException`.
- **Wakers run outside the monitor.** As in Rust, a store operation returns the
  wakers to wake and the handle wakes them after leaving the monitor. The JVM
  monitor is reentrant, so what this protects against is a waker that reads the
  runtime from another thread, not one that re-enters on its own.
