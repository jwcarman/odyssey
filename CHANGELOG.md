# Changelog

All notable changes to this project will be documented in this file.

## [Unreleased]

### Added

- A documentation site at <https://jwcarman.org/odyssey/>, and `llms.txt` for coding agents.
- Each release now carries a CycloneDX SBOM and SLSA build provenance.
- The configuration properties' defaults now show up in IDE completion.

### Changed

- The build inherits `org.jwcarman:oss-parent`. The published pom therefore has a parent again, and
  now declares `substrate-api`, `spring-boot`, `spring-context` and `spring-core`, which Odyssey
  uses directly. The dependencies and versions you get are the same.
- A keep-alive that is zero or negative, and a negative timeout, are rejected: as a property when the
  application starts, on a subscriber when it is set. A zero keep-alive used to send keep-alives
  without pause.
- A null passed to a `SubscriberConfig` setter is rejected there, rather than failing later.

### Fixed

- The documentation says which TTLs each backend enforces. It used to promise all of them on every
  backend, which only PostgreSQL and the in-memory backend deliver.
- The README's quick start left out `codec-autoconfigure`, without which an application does not
  start.
- An exception thrown by a subscriber callback such as `onCompleted` is logged, as documented. It
  used to turn a stream that ended normally into an error.
- A stored event that cannot be read, and a mapper or `onSubscribe` hook that throws, now reach the
  `Errored` state: the mapper can send a closing event, and `onErrored` runs. Both were skipped.
- `onCancelled` no longer fires when the client goes away or the emitter times out, and the mapper
  is no longer asked for a closing event it could not send. It now does fire when the instance shuts
  down while the subscriber is busy.

### Requirements

- Spring Boot 4.2.1 (was 4.1.1), which codec 0.12.0 and substrate 0.13.0 are built with.
- codec 0.12.0 (was 0.10.0) and substrate 0.13.0 (was 0.10.0). These move together:
  codec 0.11.0 replaced its own `TypeRef` with Specular's, which substrate's factories
  expose, so substrate 0.12.0 and earlier do not work with it. Odyssey's own API and
  sources did not change. To upgrade:
  - Move your substrate backend module to 0.13.0, and any `codec-bom` import of your own
    to 0.12.0.
  - On `substrate-postgresql`, follow substrate 0.12.0's upgrade notes: the schema now
    comes from a Liquibase changelog, so your application needs
    `spring-boot-starter-liquibase`, and the `auto-create-schema` properties are gone.
  - On `substrate-rabbitmq`, add another backend module, such as `substrate-redis` or
    `substrate-postgresql`: RabbitMQ no longer stores events, only carries notifications.
    **Without another backend, events are kept in memory on each instance**, and only a
    warning in the log says so. Remove the `substrate.rabbitmq.journal.*` properties, or the
    application does not start. Events already in RabbitMQ are not moved.
  - If you also use codec or substrate directly, see their changelogs for the changes to
    `TypeRef`, the `CodecFactory` beans and substrate's callback `subscribe` methods.

## [0.11.0] - 2026-09-22

### Changed

- Odyssey no longer inherits from `spring-boot-starter-parent`; it imports
  `spring-boot-dependencies` as a BOM instead, which is Spring Boot's documented
  alternative. The published pom therefore no longer carries that parent, so
  resolving odyssey does not drag Boot's parent chain along with it. Consumers pin
  their own Boot version as before.

### Requirements

- Spring Boot 4.1.1 (was 4.0.5), matching substrate 0.10.0. Odyssey's own surface is
  small -- `spring-webmvc` for SSE emitters and Jackson for the wire envelope -- and
  needed no changes; the full suite passes unchanged.
- codec 0.10.0 (was 0.9.0) and substrate 0.10.0 (was 0.9.0). These move together by
  necessity: codec 0.10.0 drops the `spi` package segment, and substrate 0.9.0's
  bytecode carries 73 references to `org/jwcarman/codec/spi`, so codec 0.10.0 against
  substrate 0.9.0 fails at class-load time with
  `NoClassDefFoundError: org/jwcarman/codec/spi/CodecFactory`. Odyssey's own sources
  needed no change — the one codec type it uses, `JacksonCodecFactory`, is in
  `org.jwcarman.codec.jackson`, which did not move.
- substrate 0.10.0 also stops `substrate-bom` re-exporting Spring Boot's managed
  versions. Odyssey imports `codec-bom` before `substrate-bom` to keep codec-core and
  codec-jackson on one version; that ordering is no longer load-bearing, since the
  substrate BOM now manages only substrate's own modules. It is harmless to keep.

## [0.10.0] - 2026-04-16

### Added

- GraalVM native-image hints. `OdysseyRuntimeHints` registers binding reflection hints for the internal `StoredEvent` wire envelope, wired via `META-INF/spring/aot.factories`. Applications that native-compile against odyssey no longer see `MissingReflectionRegistrationError` on SSE emit or consume. User event payload types continue to flow through Spring's Jackson hints and do not need to be registered with odyssey.

### Documentation

- Added `docs/native-image-hints.md` covering AOT coverage analysis (Spring AOT vs. explicit hints), the package-placement trade-off for the registrar, and verification steps for native-image builds.

### Requirements

- Bumped `substrate.version` to `0.7.0`, which ships its own native-image hints for substrate's internal types.

## [0.9.0] - 2026-04-15

### Breaking changes

**Replaced the `Odyssey` facade's publisher/subscriber methods with a single `stream(...)` factory returning `OdysseyStream<T>`.**

Name and TTL are now properties of the stream itself, carried on an `OdysseyStream<T>` handle instead of being restated at every call site. Publish, subscribe, resume, replay, complete, and delete are methods on the handle.

The following are removed from `Odyssey`: `publisher(String, Class)`, `publisher(String, Class, PublisherCustomizer)`, `subscribe(String, Class)`, `subscribe(String, Class, SubscriberCustomizer)`, `resume(String, Class, String)`, `resume(String, Class, String, SubscriberCustomizer)`, `replay(String, Class, int)`, `replay(String, Class, int, SubscriberCustomizer)`.

Also deleted: `OdysseyPublisher`, `PublisherCustomizer`, `PublisherConfig`.

Migration:

```java
// Old
OdysseyPublisher<Announcement> pub =
    odyssey.publisher("announcements", Announcement.class, cfg -> cfg.ttl(BROADCAST));
pub.publish("message", new Announcement("hi"));
SseEmitter e = odyssey.subscribe("announcements", Announcement.class);

// New
OdysseyStream<Announcement> s =
    odyssey.stream("announcements", Announcement.class, BROADCAST);
s.publish("message", new Announcement("hi"));
SseEmitter e = s.subscribe();
```

### Added

- `SubscriberConfig.onSubscribe(SubscribeHook)` — hook invoked once per subscription after the SSE connection opens and before any journal events flow. Callers can emit a synthetic first event (e.g., an instance-identifier header in a multi-host deployment). `SubscribeHook.accept(SseEmitter)` is allowed to throw `IOException` so `emitter.send(...)` doesn't need a try/catch.
- IDE property completion for `odyssey.default-ttl.*` and `odyssey.sse.*` via `@NestedConfigurationProperty` on `OdysseyProperties`'s record components. The configuration-metadata JSON now exposes the five leaf keys with their types and descriptions.
- Example application cluster mode: `docker-compose.yml` ships a `cluster` profile with Traefik as a reverse proxy and scaled example instances. `docker compose --profile cluster up --scale example=N` brings up Redis plus N stateless instances behind a single load-balanced endpoint, with per-stream "served by" badges on the demo page that make cross-instance publish/subscribe visible.
- Example application now depends on `substrate-crypto`, so enabling AES-GCM encryption-at-rest for journal payloads is a two-property change in `application.properties` with no code edits.

### Changed

- **Broker-style stream creation.** `stream(...)` is get-or-create. First caller establishes the stream's TTL at the backend; later callers (same process or otherwise) silently adopt the existing stream and their TTL argument is ignored. Matches Kafka / ActiveMQ / NATS JetStream conventions.
- Example application `application.yml` converted to `application.properties` (flat keys).

### Requirements

- Bumped `substrate.version` to `0.6.0`, which brings the strict `create` / `connect` / `*NotFoundException` contract. Odyssey's get-or-create semantics on top of that contract mean callers never see `JournalNotFoundException` — streams always exist by the time any publish or subscribe operation runs.

## [0.7.0] - 2026-04-11

Packaging simplification: Odyssey is now a single published artifact, `odyssey`, that
auto-configures itself on the classpath. The separate per-backend starter modules are
gone — use Substrate's own platform modules directly.

### Breaking changes

**Renamed `odyssey-core` → `odyssey`.**

The Maven coordinates change from `org.jwcarman.odyssey:odyssey-core` to
`org.jwcarman.odyssey:odyssey`. The `-core` suffix implied sibling artifacts (`odyssey-redis`,
etc.) that no longer exist; the base jar is the entire library. Update your dependency:

```xml
<!-- Old (0.6.0) -->
<dependency>
    <groupId>org.jwcarman.odyssey</groupId>
    <artifactId>odyssey-core</artifactId>
    <version>0.6.0</version>
</dependency>

<!-- New (0.7.0) -->
<dependency>
    <groupId>org.jwcarman.odyssey</groupId>
    <artifactId>odyssey</artifactId>
    <version>0.7.0</version>
</dependency>
```

No Java package names change -- `org.jwcarman.odyssey.core.*`,
`org.jwcarman.odyssey.autoconfigure.*`, etc. all stay where they are. Only the Maven
artifactId is different.

**Removed all per-backend starter modules.**

The following artifacts are gone and will not be republished:

- `odyssey-redis-spring-boot-starter`
- `odyssey-postgresql-spring-boot-starter`
- `odyssey-hazelcast-spring-boot-starter`
- `odyssey-nats-spring-boot-starter`
- `odyssey-inmemory-spring-boot-starter`

Each was a pom-only shell aggregating `odyssey-core` + `substrate-<backend>` +
`codec-jackson` + `spring-boot-starter-data-<backend>`. [Substrate's own platform modules
(`substrate-redis`, `substrate-postgresql`, etc.)](https://github.com/jwcarman/substrate)
already provide full Spring Boot auto-configuration — including per-primitive disable
flags — so the Odyssey-side starter became a redundant wrapper. Depend on the Substrate
module directly:

```xml
<dependency>
    <groupId>org.jwcarman.odyssey</groupId>
    <artifactId>odyssey</artifactId>
    <version>0.7.0</version>
</dependency>
<dependency>
    <groupId>org.jwcarman.substrate</groupId>
    <artifactId>substrate-redis</artifactId>
    <version>0.2.0</version>
</dependency>
```

The release surface drops from 6 artifacts (`odyssey-core` + 5 starters) to 1 (`odyssey`).

### Documentation

- README Quick Start rewritten around the two-dependency pattern with a per-backend
  table pointing at Substrate artifacts.
- `OdysseyAutoConfiguration` javadoc updated to reference the `odyssey` jar and
  Substrate's platform auto-config modules instead of the now-gone Odyssey starters.

## [0.6.0] - 2026-04-11

This release is a focused simplification of the Odyssey API. The headline: Odyssey does
one thing and one thing only — it makes `SseEmitter` handling ergonomic in Spring Boot.
Everything in the previous API that wasn't in service of that goal has been removed.

> **Note:** 0.5.0 was tagged but never published to Maven Central (the release workflow
> failed in the javadoc stage). 0.6.0 is the first release shipped with this API.

### Breaking changes

**Removed sugared category methods (`ephemeral` / `channel` / `broadcast`).**

Previous releases offered three creation methods that differed only in which default TTL
policy they applied and whether they prefixed the stream name. Both halves of that were
footguns: the prefixes caused round-trip reconnect bugs (name passed in ≠ name stored in
backend), and the three-way split imposed Odyssey's opinions about stream lifetimes on
every user even when those categories didn't fit their domain.

The entire surface is now:

```java
public interface Odyssey {
  <T> OdysseyPublisher<T> publisher(String name, Class<T> type);
  <T> OdysseyPublisher<T> publisher(String name, Class<T> type, PublisherCustomizer customizer);
  <T> SseEmitter subscribe(String name, Class<T> type);
  <T> SseEmitter subscribe(String name, Class<T> type, SubscriberCustomizer<T> customizer);
  <T> SseEmitter resume(String name, Class<T> type, String lastEventId);
  <T> SseEmitter resume(String name, Class<T> type, String lastEventId, SubscriberCustomizer<T> customizer);
  <T> SseEmitter replay(String name, Class<T> type, int count);
  <T> SseEmitter replay(String name, Class<T> type, int count, SubscriberCustomizer<T> customizer);
}
```

`PublisherCustomizer` and `SubscriberCustomizer<T>` are named `@FunctionalInterface` types
that each extend the obvious `Consumer<...>` — lambdas written for prior drafts
(`cfg -> cfg.ttl(...)`) still compile unchanged; the named types exist purely to make the
method signatures self-documenting.

Removed: `ephemeral(...)`, `channel(...)`, `broadcast(...)` in all their overloads.
Removed: the matching `OdysseyProperties.ephemeral` / `.channel` / `.broadcast` nested
properties.

**Removed global `PublisherCustomizer` / `SubscriberCustomizer` bean mechanism.**

Prior drafts wired `ObjectProvider<PublisherCustomizer>` and
`ObjectProvider<SubscriberCustomizer>` through `OdysseyAutoConfiguration`, letting apps
declare `@Bean PublisherCustomizer` for app-wide defaults. That mechanism is gone:

- `OdysseyAutoConfiguration.odyssey(...)` now takes 3 parameters (`JournalFactory`,
  `ObjectMapper`, `OdysseyProperties`) instead of 5; no `ObjectProvider<...>` wiring.
- `DefaultOdyssey` constructor is now 3 args (no customizer lists).
- `PublisherCustomizer` and `SubscriberCustomizer<T>` are still public types, but only
  as the typed parameter shape in per-call method signatures. Declaring them as Spring
  beans does nothing.

Rationale: for publishers, the mechanism was entirely redundant with
`odyssey.default-ttl.*` (TTL is the only thing on `PublisherConfig`). For subscribers,
only the wildcard-typed form (`SubscriberCustomizer<?>`) could be a global bean, which
forced an awkward `Consumer<SubscriberConfig<?>>` definition and kept the per-call type
from being cleanly parameterized. Killing globals lets
`SubscriberCustomizer<T> extends Consumer<SubscriberConfig<T>>` be fully typed with no
wildcards or unchecked casts anywhere.

If you had app-wide customizer logic, wrap it in a helper method you call at every
publisher/subscribe site.

If you want the "ephemeral / channel / broadcast" tiering, define your own `TtlPolicy`
constants in your app and pass them via the per-call customizer:

```java
public final class TtlPolicies {
  public static final TtlPolicy EPHEMERAL = new TtlPolicy(ofMinutes(5), ofMinutes(5), ofMinutes(5));
  public static final TtlPolicy CHANNEL   = new TtlPolicy(ofHours(1),   ofHours(1),   ofHours(1));
  public static final TtlPolicy BROADCAST = new TtlPolicy(ofHours(24),  ofHours(24),  ofHours(24));
}

var pub = odyssey.publisher("orders:" + id, OrderEvent.class, cfg -> cfg.ttl(TtlPolicies.CHANNEL));
```

Ephemeral stream names (e.g. per-request UUIDs) are generated by the caller:

```java
String streamName = UUID.randomUUID().toString();
var pub = odyssey.publisher(streamName, TaskProgress.class, cfg -> cfg.ttl(TtlPolicies.EPHEMERAL));
```

**`OdysseyPublisher` is no longer `AutoCloseable`.**

The previous `close()` / `close(Duration)` methods were destructive — they called
`journal.complete(retentionTtl)`, which terminates the stream for every subscriber. Pairing
that with `AutoCloseable` was a footgun: try-with-resources looks idiomatic, but for
long-lived streams it would terminate the stream after a single publish, forcing every
subscriber into a tight reconnect loop. Publishers hold no local resources — no threads,
no locks, no sockets — so there is nothing to "close" in the Java sense.

Replace:

```java
try (var pub = odyssey.channel("orders", OrderEvent.class)) {   // WRONG for long-lived
    pub.publish("created", new OrderEvent(...));
}
```

With (long-lived):

```java
var pub = odyssey.publisher("orders", OrderEvent.class, cfg -> cfg.ttl(TtlPolicies.CHANNEL));
pub.publish("created", new OrderEvent(...));
// publisher stays open for the lifetime of the app; no close call
```

Or (short-lived / per-request):

```java
var pub = odyssey.publisher(UUID.randomUUID().toString(), TaskProgress.class,
    cfg -> cfg.ttl(TtlPolicies.EPHEMERAL));
try {
    pub.publish("progress", new TaskProgress(25));
    pub.publish("done",     new TaskProgress(100));
} finally {
    pub.complete();    // explicit finalization, uses retention TTL from PublisherConfig
}
```

Specifically:

- `OdysseyPublisher` no longer extends `AutoCloseable`.
- Removed: `close()`, `close(Duration retentionTtl)`.
- Added: `complete()` — finalizes the stream using the retention TTL from
  `PublisherConfig`. No `Duration` override — retention is a stream-level setting
  configured once via `PublisherConfig`.
- `delete()` unchanged.
- `OdysseyPublisher.key()` **renamed to `OdysseyPublisher.name()`**.

**Stream identifiers are flat names — no category prefixes.**

The name you pass to `odyssey.publisher(name, ...)` is the name that lives in the backend
journal, verbatim. Round-trip reconnect via `odyssey.subscribe(pub.name(), ...)` just works
without any prefix mangling. Prior releases prefixed names under the hood
(`"channel:user:alice"`, `"broadcast:announcements"`, `"ephemeral:<UUID>"`) which caused
round-trip bugs when callers tried to reattach.

`DeliveredEvent.streamKey` → renamed to `DeliveredEvent.streamName`, and now carries the
user-supplied name instead of Substrate's internal backend key.

**Wire-level note:** backend journals created by 0.4.x are not readable by 0.5.0 at the
same logical names — the on-disk keys changed from `substrate:journal:channel:user:alice`
to `substrate:journal:user:alice`. There is no migration script; drop and recreate or run
0.4.x alongside 0.6.0 until your old streams have expired.

**`OdysseyProperties` restructured into `defaultTtl` + `sse` nested records.**

Old:
```yaml
odyssey:
  keep-alive-interval: 30s
  sse-timeout: 0
  ephemeral:
    inactivity-ttl: 5m
    entry-ttl: 5m
    retention-ttl: 5m
  channel:
    inactivity-ttl: 1h
    entry-ttl: 1h
    retention-ttl: 1h
  broadcast:
    inactivity-ttl: 24h
    entry-ttl: 24h
    retention-ttl: 24h
```

New:
```yaml
odyssey:
  default-ttl:
    inactivity-ttl: 1h
    entry-ttl: 1h
    retention-ttl: 5m
  sse:
    keep-alive: 30s
    timeout: 0
```

`OdysseyProperties` is now `record OdysseyProperties(TtlPolicy defaultTtl, SseProperties sse) {}`
where `SseProperties` is a new nested record `(Duration timeout, Duration keepAlive)`.
There is exactly one default TTL policy; per-stream TTL tiering is the caller's job.

### Added

- **`TtlPolicy`** public record in `org.jwcarman.odyssey.core` grouping the three TTL
  durations, with `withInactivityTtl` / `withEntryTtl` / `withRetentionTtl` copy-with
  methods. (Renamed from `StreamTtl` during 0.5.0 development — never shipped under the
  old name.)
- **`PublisherConfig.ttl(TtlPolicy)`** default method — applies all three TTL fields from
  a policy record in one call.
- **`SseProperties`** public record `(Duration timeout, Duration keepAlive)` — nested
  inside `OdysseyProperties` under the `odyssey.sse` prefix.

### Fixed

- **Example app `BroadcastController` / `NotifyController` reconnect loop.** The previous
  implementation wrapped each publish in `try-with-resources`, which terminated the
  long-lived stream after every POST and put every subscriber into a rapid reconnect
  loop. Removed the try-with-resources; publishers now stay open for the application
  lifetime.
- **Example app `TaskController`** explicitly calls `pub.complete()` in a `finally` block
  at the end of the background task.
- **Ephemeral stream round-trip bug.** `OdysseyPublisher.name()` now returns exactly the
  name passed to `odyssey.publisher(name, ...)`, not Substrate's internal backend key.
  Previously, `journalFactory.connect(pub.name(), ...)` could land on a different journal
  than the publisher was writing to because the publisher returned a prefixed form.

## [0.4.0] - 2026-04-11

### Breaking changes

**Complete API redesign around typed events, customizers, and producer/consumer split.**
This is a breaking change with no migration path -- journals written by the old API
cannot be read by the new API.

#### Removed types

- `OdysseyStream` -- replaced by `Odyssey` facade + `OdysseyPublisher<T>`
- `OdysseyStreamRegistry` -- replaced by `Odyssey` facade
- `OdysseyEvent` -- replaced by typed domain events (`T`)
- `StreamSubscriberBuilder` -- replaced by `Consumer<SubscriberConfig<T>>` customizers
- `SseEventMapper` (old non-generic) -- replaced by generic `SseEventMapper<T>` with terminal hooks
- `DefaultOdysseyStream` -- replaced by `DefaultOdyssey` + `DefaultOdysseyPublisher<T>`
- `DefaultOdysseyStreamRegistry` -- replaced by `DefaultOdyssey`
- `StreamSubscription` -- replaced by `SseJournalAdapter<T>`

#### Removed methods

- `publishRaw(String)`, `publishRaw(String, String)` -- use `publisher.publish(T)` or `publisher.publish(String, T)` with `String.class`
- `publishJson(Object)`, `publishJson(String, Object)` -- use typed publishers directly

### Added

- **`Odyssey` facade** -- single top-level interface with publisher and subscriber methods
- **`OdysseyPublisher<T>`** -- typed publisher with `AutoCloseable` support
- **`PublisherConfig` / `SubscriberConfig<T>`** -- customizer-based configuration
  following Spring Boot's `RestClientCustomizer` pattern
- **`DeliveredEvent<T>`** -- typed event record delivered to `SseEventMapper`
- **`SseEventMapper<T>`** -- generic mapper with a `terminal(TerminalState)` hook.
  `TerminalState` is a sealed type with `Completed` / `Expired` / `Deleted` / `Errored(Throwable)`
  records. The default terminal implementation returns `Optional.empty()` -- no opinionated
  SSE frames are injected on termination. When a stream terminates via `Errored` and the mapper
  emits no in-band frame, the adapter closes the emitter via `completeWithError(cause)` so
  Spring MVC's error handling fires; otherwise the emitter is closed via `complete()`.
- **`PublisherCustomizer` / `SubscriberCustomizer`** -- global bean-based customizers
- **`createOrConnect` pattern** -- cluster-safe journal provisioning that handles
  `JournalAlreadyExistsException` race conditions
- **Terminal state callbacks** -- `onCompleted`, `onExpired`, `onDeleted`, `onErrored`
  on `SubscriberConfig`

### Changed

- **Substrate dependency bumped to 0.2.0** (released to Maven Central). Odyssey no longer
  depends on any local SNAPSHOT build of Substrate.

### Fixed

- `SseJournalAdapter` close-before-subscribe race: the subscription is now created in a
  static `launch()` factory, then passed as a `final` constructor argument to the adapter
  itself. Callbacks are wired only after the field is assigned, eliminating the
  null-source-during-close window that previously leaked a `BlockingSubscription` when a
  client disconnected before the writer thread ran. `launch()` handles
  `JournalExpiredException` on initial subscribe inline and routes it through the
  terminal-expired path without ever spawning a writer thread.
- `java:S3077` reliability bug: `SseJournalAdapter.source` was a volatile reference type.
  The refactor above makes it a `final` field with no volatile and no null check in
  `close()`.

### Documentation

- Every public API type now has class-level javadoc. Package-level overview in
  `package-info.java` explains the producer/consumer split and customizer-based
  configuration model.
- `README.md` Terminal State Handling section rewritten to describe the current
  empty-by-default behavior and the `TerminalState` sealed type.

### Quality

- **100% test coverage** across `odyssey-core` (1475 NCLOC, 80 unit tests; all
  instructions, branches, lines, methods, and classes fully covered per JaCoCo)
- Zero open SonarCloud issues (0 bugs, 0 vulnerabilities, 0 code smells)
- Reliability, security, and maintainability ratings all **A** (1.0)
- Duplication 0%
- Zero `@SuppressWarnings` annotations in `odyssey-core`
- Quality gate green on SonarCloud

## [0.3.0] - 2026-04-07

### Added

- **`SseEventMapper`** -- interface for custom `OdysseyEvent` → SSE mapping. Lets
  callers override how events are rendered on the wire.
- **`StreamSubscriberBuilder`** -- fluent API for configuring SSE subscriptions.
  Terminal methods: `subscribe()`, `resumeAfter(String)`, `replayLast(int)`. Accessed
  via `OdysseyStream.subscriber()`. Existing convenience methods on `OdysseyStream`
  delegate to the builder with defaults.
- `StreamSubscription` now uses `SseEventMapper` instead of hardcoded SSE building,
  so custom mappers are applied consistently across all subscription paths.

### Fixed

- README architecture diagram updated to reflect the Substrate-based design.

## [0.2.0] - 2026-04-07

### Added

- **Per-type TTL configuration**: `odyssey.ephemeral-ttl`, `odyssey.channel-ttl`,
  `odyssey.broadcast-ttl` control event retention per stream type (defaults: 5m, 1h, 24h)
- **Starters as jars**: convenience starters are now proper jar artifacts -- no
  `<type>pom</type>` needed in dependency declarations
- Comprehensive debug logging across all lifecycle events
- `comment("connected")` sent immediately on subscribe for fast client detection
- CodeQL badge in README

### Fixed

- Subscription race condition: cleanup is wired before writer thread starts
- Exception handling in writer loop simplified (no more `instanceof` check)
- Removed false TTL claims from README -- TTLs are now actually enforced

### Changed

- `SseStreamEventHandler` and `StreamEventHandler` merged into `StreamSubscription`
  for simplicity -- one class handles cursor polling, SSE writing, and cleanup

## [0.1.1] - 2026-04-07

### Fixed

- Starters now use `jar` packaging instead of `pom`

## [0.1.0] - 2026-04-07

### Initial Release

Odyssey provides clustered, persistent, resumable Server-Sent Events for Spring Boot,
built on [Substrate](https://github.com/jwcarman/substrate) for pluggable infrastructure.

#### Features

- **Three stream types**: `ephemeral()`, `channel(name)`, `broadcast(name)` -- all
  behind a unified `OdysseyStream` API
- **Automatic reconnection**: `resumeAfter(lastEventId)` and `replayLast(count)`
  for seamless client reconnect via SSE `Last-Event-ID`
- **Two publishing styles**: `publishRaw()` for string payloads, `publishJson()` for
  automatic Jackson serialization
- **Nullable event type**: SSE `event:` field is optional -- supports MCP Streamable
  HTTP and other protocols that omit it
- **Keep-alive heartbeats**: automatic SSE comments sent on configurable intervals
  to detect disconnects and keep connections alive through proxies
- **Instant connection detection**: SSE `comment("connected")` sent immediately on
  subscribe so clients know the connection is established
- **Stream lifecycle**: `close()` for graceful drain, `delete()` for immediate cleanup
- **Stream lookup**: `registry.stream(streamKey)` for reconnect by key

#### Spring Boot Starters

One dependency for each infrastructure stack:

- `odyssey-redis-spring-boot-starter` -- Redis (Streams + Pub/Sub)
- `odyssey-postgresql-spring-boot-starter` -- PostgreSQL (table + LISTEN/NOTIFY)
- `odyssey-hazelcast-spring-boot-starter` -- Hazelcast (Ringbuffer + ITopic)
- `odyssey-nats-spring-boot-starter` -- NATS (JetStream + Core)
- `odyssey-inmemory-spring-boot-starter` -- In-memory (no infrastructure)

#### Architecture

- Built on [Substrate](https://github.com/jwcarman/substrate) `Journal` and `Notifier` SPIs
- One writer virtual thread per subscriber -- polls `JournalCursor`, sends to `SseEmitter`
- No reader thread in Odyssey -- Substrate's cursor handles storage reads internally
- Clean shutdown: `AtomicBoolean` guards ensure idempotent cleanup on disconnect,
  timeout, or error

#### Requirements

- Java 25+
- Spring Boot 4.x
- [Substrate](https://github.com/jwcarman/substrate) 0.1.0+
- [Codec](https://github.com/jwcarman/codec) 0.1.0+ (included in starters)
