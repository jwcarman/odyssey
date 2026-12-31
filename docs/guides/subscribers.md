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

`timeout` is the `SseEmitter` timeout. Zero, the default, means none.

When no event arrives for `keepAliveInterval`, Odyssey sends a comment, which clients ignore. It
keeps proxies from closing a quiet connection, and it is how Odyssey notices that a client has gone.
Keep it shorter than your proxy's idle timeout. The default is 30 seconds.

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

## How a subscription ends

| State | What happened | Callback |
|---|---|---|
| `Completed` | the stream was completed and every event delivered | `onCompleted` |
| `Expired` | the stream's time ran out | `onExpired` |
| `Deleted` | the stream was deleted | `onDeleted` |
| `Errored` | the backend failed | `onErrored` |
| `Cancelled` | this instance is shutting down; the stream lives on | `onCancelled` |

The callbacks are for logging and metrics. They run after the closing event, if there is one, and
before the connection closes. A client that simply goes away reaches none of these states.

If the backend fails and your mapper sends no frame for `Errored`, Odyssey closes the connection
with `completeWithError`, so Spring MVC's own error handling sees it.

There is no application-wide customizer. Set the common defaults as properties, and put anything
else you repeat in a method of your own.
