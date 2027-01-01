---
description: Set timeouts and keep-alives, change the SSE frames Odyssey sends, and react when a stream ends.
---
# Subscribers

`subscribe`, `resume` and `replay` all take a function that configures that one subscriber:

```java
SseEmitter emitter =
    task.replay(
        10,
        cfg ->
            cfg.timeout(Duration.ofMinutes(30))
                .keepAliveInterval(Duration.ofSeconds(15))
                .mapper(new ClosingMapper<>(objectMapper))
                .onCompleted(() -> log.info("task {} finished", id)));
```

## Timeout and keep-alive

`timeout` is the `SseEmitter` timeout. Zero, the default, means none. It cannot be negative.

When no event arrives for `keepAliveInterval`, Odyssey sends a comment, which clients ignore. It
keeps proxies from closing a quiet connection, and it is how Odyssey notices that a client has gone.
Keep it shorter than your proxy's idle timeout. The default is 30 seconds. It must be longer than
zero: keep-alives cannot be turned off. Odyssey 0.11.0 does not reject zero, but sends keep-alives
without pause.

Both defaults are [configuration properties](../reference/configuration.md).

## Send something first

`onSubscribe` runs once, when the connection opens and before any event:

```java
cfg.onSubscribe(emitter -> emitter.send(SseEmitter.event().name("hello").data(hostname)))
```

## Send a closing event

An `SseEventMapper` turns each event into an SSE frame. By default that is the id, the event type
if there is one, and the payload as JSON, and nothing is sent when the stream ends. This mapper
keeps Odyssey's own frames and adds a closing one:

```java
import java.util.Optional;
import org.jwcarman.odyssey.core.DeliveredEvent;
import org.jwcarman.odyssey.core.SseEventMapper;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;
import tools.jackson.databind.ObjectMapper;

/** Odyssey's own mapping, plus an event that says how the stream ended. */
class ClosingMapper<T> implements SseEventMapper<T> {

  private final SseEventMapper<T> events;

  ClosingMapper(ObjectMapper objectMapper) {
    this.events = SseEventMapper.defaultMapper(objectMapper);
  }

  @Override
  public SseEventBuilder map(DeliveredEvent<T> event) {
    return events.map(event);
  }

  @Override
  public Optional<SseEventBuilder> terminal(TerminalState state) {
    return switch (state) {
      case TerminalState.Completed() -> closing("completed");
      case TerminalState.Expired() -> closing("expired");
      case TerminalState.Deleted() -> closing("deleted");
      // Not the end of the stream: let the client reconnect and resume.
      case TerminalState.Cancelled() -> Optional.empty();
      case TerminalState.Errored(Throwable _) -> Optional.empty();
    };
  }

  private static Optional<SseEventBuilder> closing(String reason) {
    return Optional.of(SseEmitter.event().name("closed").data(reason));
  }
}
```

Keep `id(event.id())` in any mapper you write from scratch. Without it a client has nothing to
resume from.

## Add metadata, a retry time or response headers

**Metadata on an event.** `publish` takes an event type and a payload, nothing else, and
`DeliveredEvent.metadata()` is always empty. Put what you need in the payload:

```java
record OrderEvent(String orderId, String status, String changedBy) {}
```

**Other SSE fields.** An SSE frame has an id, an event type, data, a `retry` time and comments. SSE
has no custom fields. A mapper can add the last two to Odyssey's own frames:

```java
import org.jwcarman.odyssey.core.DeliveredEvent;
import org.jwcarman.odyssey.core.SseEventMapper;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;
import tools.jackson.databind.ObjectMapper;

/** Odyssey's own mapping, plus how long a browser waits before it reconnects. */
class RetryMapper<T> implements SseEventMapper<T> {

  private static final long RETRY_MILLIS = 5_000;

  private final SseEventMapper<T> events;

  RetryMapper(ObjectMapper objectMapper) {
    this.events = SseEventMapper.defaultMapper(objectMapper);
  }

  @Override
  public SseEventBuilder map(DeliveredEvent<T> event) {
    return events.map(event).reconnectTime(RETRY_MILLIS);
  }
}
```

Use it with `orders.subscribe(cfg -> cfg.mapper(new RetryMapper<>(objectMapper)))`.

**HTTP response headers.** They belong to the connection, not to an event, so the controller sets
them. Return the emitter in a `ResponseEntity`. This one asks nginx not to buffer the stream:

```java
import org.jwcarman.odyssey.core.Odyssey;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

record PriceChange(String product, long cents) {}

@RestController
class PriceController {

  private final Odyssey odyssey;

  PriceController(Odyssey odyssey) {
    this.odyssey = odyssey;
  }

  @GetMapping(path = "/prices/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  ResponseEntity<SseEmitter> stream(
      @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
    var prices = odyssey.stream("prices", PriceChange.class);
    SseEmitter emitter = lastEventId == null ? prices.subscribe() : prices.resume(lastEventId);
    return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(emitter);
  }
}
```

## Send only some events

Odyssey cannot filter a stream for one subscriber. A mapper must return a frame for every event:
returning `null` is an error, and breaks the connection. Instead:

- **Use separate streams**, such as `orders:eu` and `orders:us`, when subscribers want different
  events, and always when they may not see each other's. Publish to each stream an event belongs to.
- **Ignore them in the browser.** `EventSource` only calls the listeners you add, so give events a
  type, and listen for the types you want. The others are still sent, so this hides nothing.

## How a subscription ends

| State | What happened | Callback |
|---|---|---|
| `Completed` | the stream was completed and every event delivered | `onCompleted` |
| `Expired` | the stream's time ran out while this subscriber was connected ([PostgreSQL and in-memory only](lifetimes.md#what-your-backend-enforces)) | `onExpired` |
| `Deleted` | the stream was deleted | `onDeleted` |
| `Errored` | the backend failed; from Odyssey 0.12.0 also when an event could not be read, or your mapper threw | `onErrored` |
| `Cancelled` | this instance is shutting down; the stream lives on | `onCancelled` |

The callbacks are for logging and metrics. They run after the closing event, if there is one, and
before the connection closes. A client that simply goes away, or a timeout, reaches none of these
states, so there is no callback for it.

!!! note "In Odyssey 0.11.0"

    - An event that cannot be read, or a mapper that throws, closes the connection without reaching
      `Errored`: no closing event, and no `onErrored`.
    - `onCancelled` can also run when a client goes away or times out.
    - An exception from a callback ends the connection with an error. From 0.12.0 it is only logged.

If your mapper sends no frame for `Errored`, Odyssey closes the connection with
`completeWithError`, so Spring MVC's own error handling sees it.

!!! warning "An event that cannot be read stops every reconnect too"

    A browser reconnects after an error and resumes from the last event it received, so it meets the
    same unreadable event again. If the shape of your payload can change while streams are open, send
    a closing event for `Errored` and have the client stop when it gets one. This needs Odyssey
    0.12.0.

There is no application-wide customizer. Set the common defaults as properties, and put anything
else you repeat in a method of your own.
