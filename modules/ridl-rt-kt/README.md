# ridl-rt-kt

## Responsibility

This module is the Kotlin spelling of `ridl-rt`: the vocabulary types, the port
interfaces, the payload interface and the error types that generated code and a
runtime agree on, and nothing that runs (docs/design.md §3). It is a JVM library
with no dependency but the Kotlin standard library, in the packages
`ridl.rt.attach`, `ridl.rt.contract`, `ridl.rt.encoding`, `ridl.rt.error`,
`ridl.rt.payload`, `ridl.rt.port`, `ridl.rt.sample`, `ridl.rt.flatbuffers`,
`ridl.rt.podbuf`, `ridl.rt.task` and `ridl.rt.trace`, one per `ridl_rt` module.
The repository is licensed under the root [MIT License](../../LICENSE).

## Status

Stage K1a: the correspondence table of §3 is code, and `CorrespondenceTest` pins
one row per `ridl-rt` item of the pinned release: the Kotlin item exists, lives
in the package of its Rust module, has the Rust name, and has the Rust variants,
fields and methods under their Kotlin spellings.

Stage K1b adds `ridl.rt.flatbuffers`: `Reader`, the bounds-checked reads and
vtable walk a generated `verify` needs, and `Builder`, the back-to-front writer.
It is the spelling of `ridl_rt::flatbuffers`, whose free reading functions are
`Reader`'s methods over a `ByteBuffer`. The spike that decided it is
[`docs/k1b-flatbuffers-spike.md`](../../docs/k1b-flatbuffers-spike.md).

driftsys/ridlc-gen-kotlin#5 adds three items of ridl `main` ahead of the release
that carries them, and `CorrespondenceTest` rows them from `main`: the keyed
`port::Wakeable` and `port::Interest` and `error::Transport::Busy` (story
E11.16, c0fa57c and c2543c2), and `ridl.rt.task`, the spelling of
`ridl_rt::task` `block_on` and `noop_waker` (story E11.17, 3f2cfb3), with
`Waker` standing for `core::task::Waker`. `TaskTest` is
`crates/ridl-rt/tests/task.rs`, case for case. ridl 0.4.0 adds `flag_waker` and
`WakeFlag` (driftsys/ridl#568), spelled `flagWaker`, which returns the waker and
its `WakeFlag` as a `Pair`, and a `ShortClaim` read error (driftsys/ridl#569).

driftsys/ridlc-gen-kotlin#6 adds the runtime helpers of story E11.19 (ridl
`main` at 87de8c6): `Freshness.of`, `EventSeqTracker` with `Continuity` and
`TrackerFull`, and `Member.callDeadline`; and those of story E11.18 (eb41a7a):
`ridl.rt.correlate`, the call `Table` with `Settled` and `Forgotten` and the
`Waiters` registry, and the composed `ClientError` and `ProviderError`.
`FreshnessTest`, `EventSeqTrackerTest`, `CallDeadlineTest` and `CorrelateTest`
are `freshness.rs`, `event_seq.rs`, `call_deadline.rs` and `correlate.rs`, case
for case.

ridl 0.24 makes twice the period the staleness bound of a strict period `@Xms`,
so that a consumer tolerates one lost sample. `Timing.stalenessBound` and
`Freshness.of` follow it, and `FreshnessTest` is `freshness.rs` of
`editor-v0.24.0`, with one change: its saturation case uses a period of
`Long.MAX_VALUE / 2 + 1` in place of `i64::MAX`, so that the case passes only
when doubling saturates. `CallDeadlineTest` also holds three Kotlin-only cases
for the `Timing` and `Member` accessors: they read `min` and `max`, they give no
staleness bound to a member with no timing, and they double the bound of a
strict period.

ridl 0.24.0 adds `port::SignalWake`, an optional `SignalReader` extension that
wakes registered tasks once after the next signal publication on an interface.
Cancellation only removes registrations still in the port. A callback already
taken by a concurrent commit may run after `cancelPublishWake` or a loopback
attachment's `close()` returns.

ridl 0.24.0 also adds `port::EventRaiseAt`, an optional `EventSink` extension.
`raiseAt` takes the occurrence's original stamp. A stamp later than `now` or
earlier than the last stamp on the same event throws `RaiseError.InvalidStamp`
without raising an occurrence or consuming a sequence number. Equal stamps are
accepted. Plain `raise` uses `now` and updates the same stamp history.

ridl 0.24.0 also adds `ridl.rt.attach` for component attach tables and port
sources. `AttachTest` covers the tests in Rust's `attach.rs`; the generated
binds are tested in the conformance module.

ridl-rt 0.10 (driftsys/ridl#851, #887) replaces E11.19's `EncodedSizes`,
`PayloadInfo.maxSize`, `Encoding.maxSize`, `Member.reservation` and `Unsized`
with a size table per codec: `Sizes`, which a generated descriptor gives through
`Interface.sizes(encoding)`, `Interaction.row`, and `reservation` and
`tableBudget`, which no longer fail on a missing size. It adds `port.Encoded`,
the encoding of the bytes a port carries, which a generated face reads from its
port. `SizesTest` is `sizes.rs`, case for case. `Violation.typeName` is
nullable: a violation decoded from a frame carries no type name
(driftsys/ridl#903). `Watermark` has no `seq` (driftsys/ridl#927); each
`Changed` carries its own signal's sequence number.

Rust's fixed-size buffer types have no Kotlin item: `Payload::Buffer` and
`Payload::BUFFER` (ridl-rt 0.9), and `Sizes::ClaimBuffer`, `EventBuffer`,
`CLAIM_BUFFER` and `EVENT_BUFFER`. Each is an array `[u8; N]` so that `no_std`
code can hold a buffer without allocating; a Kotlin caller allocates a
`ByteBuffer` of `maxSize`, `maxBufferSize` or `eventSourceBufferSize`, which is
that array's length. Nor has `impl Encoded for &P`, a borrow Kotlin does not
spell.

ridl 0.15 renames `Encoding.ReprC` to `Encoding.Podbuf` (driftsys/ridl#1097),
and adds `Rule.Utf8`, `Transport.Interrupted`, `EncodeError.Contract`,
`Unaligned` and `Layout`, the proto3 and podbuf `Malformed` variants,
`StreamNo`, `StreamForm`, `StreamInfo`, `Member.streams`, `REPLY_STREAM`, the
`Stream` and `ClaimStream` interests, and the `rateFloor` and `stalenessBound`
accessors. The variants of an encoding Kotlin has no codec for are mirrored all
the same, so a `when` over them stays the Rust one. `ridl_rt::proto3` has a
Kotlin port in the optional `ridl-rt-kt-proto3` module. `ridl_rt::podbuf` is
`ridl.rt.podbuf` since stage K6, below.

`TranscodeError` and `transcode`, the domain-mediated re-encoding a generated
`<Type>Transcode` object calls (driftsys/ridlc-gen-kotlin#136), are in
`ridl.rt.payload`: verify under the source codec, decode, encode under the
target codec. `TranscodeTest` is `payload.rs`'s transcode tests, case for case.

ridl 0.15 adds the stream ports (driftsys/ridl#1154), `StreamCaller` and
`StreamHandler` with `Pull` and `PushError`, and `Table`'s stream wakers,
`wakeOnStream`, `takeStream` and `takeStreams`. `CorrelateTest` carries their
cases.

ridl 0.20 adds the caller's forget as a provider reads it (driftsys/ridl#1298):
`StreamHandler.claimForget` and `StreamHandler.wakeOnClaimForget`, whose
defaults answer `NotForgotten` and never wake, and `ClaimForget`. The Rust enum
is `non_exhaustive`; the Kotlin `enum class` cannot say so, and a `when` over it
keeps an `else` branch.

ridl 0.5.1 adds `Rule.Unique`, a map holding two entries with one key
(driftsys/ridl#654), and the float `step` check generated code calls, `Steps`,
below.

ridl 0.6.0 adds `ridl.rt.trace` (driftsys/ridl#752, #754, ADR-0021 decision 21):
`TraceContext`, the W3C `traceparent` layout without its version byte, carried
unvalidated; and the `Propagation` hook, registered once per process with
`setPropagation` and read with `propagation()`, which no generated code calls
yet. `Caller.command`, `Caller.query` and `EventSink.raise` take a last argument
`trace: TraceContext?`, and `Claim`, `RawOccurrence` and `ReadError.ShortClaim`
carry it, under the delivery contract the port interfaces state. `TraceTest` is
`trace.rs`, where the JVM can spell it, and `PropagationTest` is
`propagation.rs` and `propagation_unset.rs`. The hook cannot be cleared, so
`PropagationTest` runs in a JVM of its own, the `processHookTest` task that
`test` runs first, as each Rust file is a test binary of its own (#52).
`ProcessHookTagTest` fails on a test file that calls `setPropagation` without
the `process-hook` tag (#65).

`InstanceNo`, an instance number (rsdl §7), is in `ridl_rt::contract` at ridl
0.17.0, and here since #138. Its constructor is private, and `InstanceNo.new`
takes only a positive number. The debug instance identities of `ridl-rt`'s
`debug` feature, the listener `InstanceNo.LISTENER` and a twin from `twin()`,
with `isTwin()` and `isListener()`, are in the same class behind
`@DebugIdentity`, a `@RequiresOptIn` at error level: code that names one without
`@OptIn(DebugIdentity::class)` does not compile, as Rust code that names one
without the feature does not, and a consumer that never opts in takes no other
dependency. `InstanceNoTest` is `instance_no.rs`, case for case, and compiles
each of the Rust `compile_fail` examples without the opt-in.

Stage K6 adds `ridl.rt.podbuf` (driftsys/ridlc-gen-kotlin#134), the spelling of
`ridl_rt::podbuf` that a generated podbuf codec calls: `Buffer` and `Preamble`,
`Region`, which reads 0 past the size the producer wrote, `Desc` and
`ArrayDesc`, `tailRange`, `text`, `hasNul` and `scalarCount`, and `Writer`.
Unsigned 32-bit values are `Long`, so no read goes negative. Every load and
store is little-endian whatever the caller's `ByteBuffer.order()`: `Buffer` and
`Writer` work on a little-endian slice. `PodbufTest`, `RegionTest` and
`WriterTest` are the tests of `podbuf.rs`, one for one, with the cases the JVM
adds.

## Compiling against Android

The runtime and the loopback are also built from source against Android's
`android.jar`, with no JDK on the classpath, as an AOSP `java_library` is.
There, Kotlin resolves `ByteBuffer.position(Int)`, `limit(Int)`, `flip()` and
`clear()` to the `java.nio.Buffer` methods, which return a `Buffer`, although
`android.jar` declares the `ByteBuffer` overrides as the JDK does. A chain such
as `buf.duplicate().position(n).put(bytes)`, or a `flip()` passed where a
`ByteBuffer` is expected, compiles on the JVM and fails there. So the code never
uses what one of those methods returns: it calls the method as a statement, then
uses the buffer. CI has no `android.jar`, so nothing checks this rule; the last
check compiled this module, `ridl-rt-kt-loopback`, `ridl-rt-kt-coroutines`,
`ridl-rt-kt-conformance` and the generated code of every corpus package with
`kotlinc -no-jdk` against `android-34/android.jar`.

## Where the code departs from Rust and docs/design.md

- **Component attach types (ridl 0.24).** `PortSource<P>` takes a descriptor
  object for `producer` rather than a Rust interface type parameter. Both
  `producer` and `consumer` return `Result<P>` with a `Throwable` instead of a
  source-specific error type. This departs from design §3 (D-K3), which
  specifies throwing errors. A raw bind forwards the source result, and a typed
  bind maps a successful port to its face without changing the source failure,
  so the caller can decide how to handle it. `CatalogUse.descriptor` is nullable
  because the plugin protocol does not supply catalog descriptor bytes.
  `Component.CATALOGS` is an object property. Kotlin cannot implement the same
  generic interface with multiple type arguments, so `Provides` and `Requires`
  have no runtime types. The generated component instead declares a separate
  bind method for each interface and permitted role.
- **The `debug` feature is an opt-in.** This departs from Rust, not from
  docs/design.md, which describes the opt-in. Kotlin has no compile-time
  features, so the four debug items are always in the class and `@DebugIdentity`
  keeps them out of reach of code that does not opt in (#138).
- **podbuf alignment is the buffer's position.** Rust checks that the address of
  the slice is a multiple of 8, and `Aligned` gives a byte array that address. A
  `ByteBuffer` has no address to read, so `Preamble.read` and
  `Writer.reserveHead` check `position() % 8` of the buffer they are given, and
  `Aligned` has no Kotlin spelling. A `ByteBuffer.allocate` array starts at
  position 0, so it is aligned for the codec's purposes; a buffer that begins
  inside a larger array is aligned only when that position is. A buffer from
  `ByteBuffer.wrap(array, 4, n).slice()` has position 0, so it passes the check
  although its data starts at offset 4 of the backing array. That is correct on
  the JVM, which reads and writes it through the buffer. `Writer` writes to the
  output, so a read-only output throws `ReadOnlyBufferException`, not an
  `EncodeError`: Rust takes the output as `&mut [u8]` and has no such value.
  `Writer.finish` returns the length and advances the output's position where
  Rust returns the written slice, and the debug-build panic at a store outside
  the written bytes has no JVM spelling: `finish` reports it.
- **Errors are exceptions.** §3 spells the error types as `sealed interface`s
  that are thrown, and `Caller.ack` as a Kotlin `Result` carrying a `CallError`.
  Kotlin throws and carries in a `Result` only a `Throwable`, so every error
  type is a sealed class over `RidlError`, a `RuntimeException` that captures no
  stack trace; its data-less variants are `data object`s. `Contract` and
  `Transport` extend `CallError`, so a `when` over a call error names its two
  arms or every variant of both.
- **`RaiseError.InvalidStamp` breaks exhaustive Kotlin `when` expressions.** A
  `when` over `RaiseError` that listed every previous variant without an `else`
  must add a branch for `InvalidStamp` or an `else`. Rust's `RaiseError` is
  `#[non_exhaustive]`, so callers already need a fallback arm.
- **`Cause`, `Detection` and `Freshness` are sealed**, not `enum class`, because
  `Detected`, `InvalidValue` and `Stale` carry data as the Rust variants do.
  `Detection` is an error, so `Occurrence.payload` is a Kotlin `Result`.
- **`Payload<T, V>`** has a second type parameter, the view `verify` returns and
  `decode` takes, and an `encoding` property. Taking the view is how a value is
  decoded only from checked bytes, the guarantee Rust's `Ref` proof gives; `Ref`
  and `Encoded` have no Kotlin spelling.
- **`transcode(source, target, bytes, out)`** takes the two codecs as values,
  where Rust names the type and the two encodings as type parameters
  (`transcode::<T, S, D>`), and returns the number of bytes written, as
  `Payload.encode` does, where Rust returns a `Ref` over them: Kotlin has no
  `Ref`, and the bytes are those from `out`'s position before the call. It
  throws `TranscodeError` where Rust returns it, and `TranscodeError` has no
  `From` conversions, as `ClientError` has none. Rust's enum is
  `non_exhaustive`; a Kotlin sealed class cannot say so, and a variant added
  later breaks a `when` that names both.
- **`Command.require`, `Query.require` and `Query.ensure` return `Boolean`**
  where Rust returns `Result<(), ()>`.
- **`ConstraintViolation`** (§4) is Kotlin's own, with no Rust item.
- **`Steps`** is Kotlin's own, with no Rust item: the floating-point half of the
  float `step` check (driftsys/ridl#654), which the Rust backend inlines into
  every generated check and the plugin's generated code calls here, with the
  constants it computed exactly at generation time. `StepsTest` covers it over a
  decimal lattice; the conformance module's `ConstraintsTest` covers it over
  ridl's extreme lattices, through generated code.
- **`isWellFormedString`** is Kotlin's own, with no Rust item: whether a
  `String` holds no unpaired surrogate (typl §4.4), which a Rust `str` cannot
  hold. A generated named string scalar's constructor, both generated encoders
  and `ridl-rt-kt-coroutines`' `textChunks`, for a value of a `<string>` stream,
  call it, and refuse such a string with `Rule.Utf8` (#157, #160). It is the
  TypeScript runtime's `isWellFormedString` (driftsys/ridl#1322), where
  `ConstraintError` gained the rule `utf8`; Kotlin adds no rule, as `Rule.Utf8`
  is already `ridl_rt::payload::Rule::Utf8`, the rule of a `<string>` stream's
  ill-formed chunk. `Builder.pushString` does not check it again and would write
  `?`: its caller checks first, as a generated encoder does.
- **`Wakeable` is keyed** (`wakeOn(what: Interest, waker: Waker)`), where §3
  gives it one unkeyed `onChange(callback): AutoCloseable` as Kotlin's own
  extension: `ridl-rt` now has the extension itself (ADR-0021 decision 13), and
  this is its spelling. A registration is not closed; a stored waker is woken at
  most once and cleared, and a later registration displaces it.
- **`Waker`** is Kotlin's own, the `fun interface` spelling of
  `core::task::Waker`: two wakers are the same task when they are the same
  object, which is `will_wake`. A Rust future is spelled `(Waker) -> T?`, a poll
  that answers `null` for `Pending`.
- **`blockOn(deadline, poll)`** takes the future last, so it can be a trailing
  lambda, and the deadline as a `TimeSource.Monotonic.ValueTimeMark`, the
  monotonic clock `std::time::Instant` is. The JVM always has what the Rust
  `std` feature adds, so `ridl.rt.task` is not optional. Its waker goes inert
  when the wait returns: Rust drops a waker with its task, while a port may keep
  a finished wait's waker and wake it later, which would otherwise leave a
  permit that ends an unrelated park of the thread at once.
- **The encoding is a value**: `Sizes` carries its `encoding`, an interface's
  table is `iface.sizes(Encoding.FlatBuffers)` where Rust names
  `<Cabin as Sizes<FlatBuffers>>`, and `reservation(x, encoding)` and
  `tableBudget(iface, encoding)` take it as an argument where Rust has
  `reservation::<X, FlatBuffers>()`. An encoding the package carries no codec
  for throws `IllegalArgumentException` from `sizes`, where Rust refuses to
  compile; `reservation` and `tableBudget` are not `const` and have no
  compile-time spelling. `port.Encoded` has `val encoding: Encoding` where Rust
  has the associated type `Encoding`, and it has no forwarding implementations,
  as Kotlin has no references. `TrackerFull` is thrown, as every error type is.
  `EventSeqTracker(capacity)` takes at run time the `N` Rust takes as a const
  generic, so `event_seq.rs`'s const-context case has no spelling here.
- **`correlate.Table(capacity, budget)`** takes at run time the `N` Rust takes
  as a const generic, and refuses more than 65536 slots with an
  `IllegalArgumentException` where Rust refuses to compile. An outcome is a
  Kotlin `Result<Unit>` carrying a `CallError`, as `Caller.ack` is, and
  `Waiters.takeAll` returns a list. `correlate.rs`'s reference-count checks and
  const-context case have no JVM spelling.
- **`ClientError` and `ProviderError` have no `From` conversions**: Kotlin has
  no `?`, so a variant is built from its inner error directly.
- **`TraceContext` is a class over copied arrays**, as `CatalogHash` is: its ids
  are copied in and out, equality and the hash are over the bytes, and `flags`
  is a `UByte`. A wrong id length is an `IllegalArgumentException`, where the
  Rust arrays cannot have one; `trace.rs`'s 25- and 26-byte size test has no JVM
  spelling.
- **The `Propagation` hook is not optional**: Rust puts it behind the `std`
  feature, which the JVM always has. `setPropagation` throws `AlreadySet`, where
  Rust returns it, and the hook is an interface instance, not a
  `&'static dyn Propagation`.
- **`Transport.Busy` breaks an exhaustive `when`.** `Transport` is
  `#[non_exhaustive]` in Rust, so adding `Busy` breaks nothing there; a Kotlin
  sealed class has no such marker, and a `when` over `Transport` or `CallError`
  with no `else` must name it.
