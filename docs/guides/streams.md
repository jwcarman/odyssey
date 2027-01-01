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

`subscribe()` suits a stream that is always there, such as announcements. For a stream made for one
piece of work, use `replay` on the first connection, or the events published before the client
connected are lost: see [Background Jobs](background-jobs.md).

## When the last event id is old or wrong

- **The event has expired.** `resume` continues with the oldest event that is still kept. Nothing
  tells the client that it missed some. Keep events longer than the longest absence you want to
  cover, with [`entryTtl`](lifetimes.md), or have the client reload its state when it reconnects.
- **The whole stream has expired, or was deleted.** Opening its name has just made [a new, empty
  stream](lifetimes.md#a-name-can-be-used-again), so `resume` succeeds and waits for new events. The
  client gets no error and no `Expired` state, which is for subscribers that are connected when the
  time runs out.
- **The id is not one of this backend's.** The stream fails, and a browser that retries with the
  same id fails again. Each backend has its own id format, so this also happens to clients that
  are still connected when you change the backend. Treat an id as opaque: store it and send it back,
  but never build or parse one.

Odyssey cannot tell a new stream from one that is gone, so keep that in your own records, and check
them before you open the stream. Answer `204 No Content` when it is gone: `EventSource` then stops
reconnecting.

```java
import org.jwcarman.odyssey.core.Odyssey;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

record ExportEvent(String message) {}

/** Your own record of the work. */
interface Exports {
  /** True once the export's stream has expired or been deleted. */
  boolean isGone(String id);
}

@RestController
class ExportController {

  private final Odyssey odyssey;
  private final Exports exports;

  ExportController(Odyssey odyssey, Exports exports) {
    this.odyssey = odyssey;
    this.exports = exports;
  }

  @GetMapping(path = "/exports/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  ResponseEntity<SseEmitter> stream(
      @PathVariable String id,
      @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
    if (exports.isGone(id)) {
      return ResponseEntity.noContent().build();
    }
    var export = odyssey.stream("export:" + id, ExportEvent.class);
    return ResponseEntity.ok(
        lastEventId == null ? export.replay(10_000) : export.resume(lastEventId));
  }
}
```

## Broadcast to many users

Every subscriber of a stream gets every event. To reach many users, have them all subscribe to one
stream, and publish to it once:

```java
import org.jwcarman.odyssey.core.Odyssey;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

record Announcement(String text) {}

@RestController
class AnnouncementController {

  private final Odyssey odyssey;

  AnnouncementController(Odyssey odyssey) {
    this.odyssey = odyssey;
  }

  /** One publish reaches every subscriber, on every instance. */
  @PostMapping("/announcements")
  void announce(@RequestBody Announcement announcement) {
    odyssey.stream("announcements", Announcement.class).publish("announcement", announcement);
  }

  @GetMapping(path = "/announcements/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter stream(
      @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
    var announcements = odyssey.stream("announcements", Announcement.class);
    return lastEventId == null ? announcements.subscribe() : announcements.resume(lastEventId);
  }
}
```

There is no call that publishes to several streams. For messages to one user, give each user a
stream as well, such as `user:42`, and have the page open both.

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

## Control who can read a stream

Odyssey has no access control. Whoever can reach an endpoint can read the stream it opens, and a
name that is hard to guess is not protection. Secure the endpoint with Spring Security like any
other, and check the caller yourself before you open the stream:

```java
import java.security.Principal;
import org.jwcarman.odyssey.core.Odyssey;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

record Message(String text) {}

/** Your own record of who owns what. */
interface Conversations {
  boolean isOwner(String conversationId, String username);
}

@RestController
class SecuredController {

  private final Odyssey odyssey;
  private final Conversations conversations;

  SecuredController(Odyssey odyssey, Conversations conversations) {
    this.odyssey = odyssey;
    this.conversations = conversations;
  }

  /** The name comes from the signed-in user, not from the request: nothing more to check. */
  @GetMapping(path = "/inbox/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter inbox(
      Principal user,
      @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
    var inbox = odyssey.stream("user:" + user.getName(), Message.class);
    return lastEventId == null ? inbox.subscribe() : inbox.resume(lastEventId);
  }

  /** The id comes from the request: check the owner before opening the stream. */
  @GetMapping(
      path = "/conversations/{id}/stream",
      produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter conversation(
      @PathVariable String id,
      Principal user,
      @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
    if (!conversations.isOwner(id, user.getName())) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    var conversation = odyssey.stream("conversation:" + id, Message.class);
    return lastEventId == null ? conversation.subscribe() : conversation.resume(lastEventId);
  }
}
```

The check runs when a client connects, and not again while the connection is open. Set a
[`timeout`](subscribers.md#timeout-and-keep-alive) to have clients reconnect, and be checked again.
A browser's `EventSource` cannot send an `Authorization` header; it does send cookies.

## Keep the type the same

Odyssey does not record a stream's type. If two callers open one name with different types, the
mistake shows up when an event is read, not when the stream is opened.

## Opening a stream is a call to the backend

`stream(...)` creates the stream or finds it, and returns a new handle each time. A handle can be
kept and used from several threads. Open streams that may expire when you need them, though: a kept
handle does not bring back a stream that has expired.

## What a stream cannot do

| Not supported | Instead |
|---|---|
| Receive events from the client, as a WebSocket does | post to an ordinary endpoint, and publish from there |
| List the streams that exist | keep your own record of the ids you use in names |
| Count a stream's subscribers, or say who they are | nothing: Odyssey does not track them across instances |
| Attach metadata or headers to an event | add [fields to the event type](subscribers.md#add-metadata-a-retry-time-or-response-headers); `DeliveredEvent.metadata()` is always empty |
| Send a subscriber only some events | [separate streams](subscribers.md#send-only-some-events), or ignore them in the client |
| Return a `Flux`, or run on WebFlux | return the `SseEmitter` from a Spring MVC controller |
