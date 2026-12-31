---
description: The OdysseyStream handle, how streams are named and typed, and where a subscriber starts reading.
---
# Streams

`Odyssey.stream(name, type)` returns an `OdysseyStream<T>`, and everything you do with a stream is a
method on it.

```java
OdysseyStream<OrderEvent> orders = odyssey.stream("orders", OrderEvent.class);
```

## Publish

```java
String id = orders.publish("order", new OrderEvent("o-1", "created"));
orders.publish(new OrderEvent("o-1", "shipped"));
```

The first form sets the SSE `event:` field; the second leaves it out, as protocols such as MCP
Streamable HTTP expect. Both return the stored event's id, which is the value a client sends back
as `Last-Event-ID`.

## Choose where a subscriber starts

| Call | Delivers |
|---|---|
| `subscribe()` | events published from now on |
| `resume(lastEventId)` | everything after that event, then new ones |
| `replay(count)` | the last `count` events still kept, then new ones |

Each returns an `SseEmitter` that Odyssey is already writing to, so a controller only has to return
it. Each also takes a second argument to [configure the subscriber](subscribers.md).

## Name streams in one place

A name is the stream's identity in the backend. Every caller that uses it, on any instance, gets
the same stream. Most applications gather names, types and lifetimes in one component:

```java
import org.jwcarman.odyssey.core.Odyssey;
import org.jwcarman.odyssey.core.OdysseyStream;
import org.springframework.stereotype.Component;

@Component
class Streams {

  private final Odyssey odyssey;

  Streams(Odyssey odyssey) {
    this.odyssey = odyssey;
  }

  OdysseyStream<Announcement> announcements() {
    return odyssey.stream("announcements", Announcement.class, TtlPolicies.BROADCAST);
  }

  OdysseyStream<TaskProgress> task(String taskId) {
    return odyssey.stream("task:" + taskId, TaskProgress.class, TtlPolicies.TASK);
  }
}
```

Controllers then say `streams.task(taskId)` and never repeat a name. The policies are explained in
[Lifetimes](lifetimes.md).

!!! warning "Names are not access control"
    Whoever can reach an endpoint can read the stream it opens. When a name comes from the
    request, check that the caller may see it before you open it.

## Keep the type the same

Odyssey does not record a stream's type. If two callers open one name with different types, the
mistake shows up when an event is read, not when the stream is opened.

## Opening a stream is a call to the backend

`stream(...)` creates the stream or finds it, and returns a new handle each time. A handle can be
kept and used from several threads. Open streams that may expire when you need them, though: a kept
handle does not bring back a stream that has expired.
