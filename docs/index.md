---
description: Resumable Server-Sent Events for Spring Boot, stored in the backend you already run and served by any instance.
---
<div class="jw-hero" markdown>

<p class="jw-hero__logo">
  <img src="assets/logo/galley.svg#only-light" alt="" width="112" height="112">
  <img src="assets/logo/galley-dark.svg#only-dark" alt="" width="112" height="112">
</p>

# odyssey

<p class="jw-hero__tagline">Resumable SSE for Spring Boot</p>

</div>

Spring's `SseEmitter` holds one connection, on one server, in memory. When that connection drops,
whatever was sent while the client was away is gone, and another server never knew about it.
Odyssey stores each event before it is delivered. Any instance can publish, any instance can serve
the stream, and a client that reconnects continues after the last event it saw.

```java
@PostMapping("/orders")
String publish(@RequestBody OrderEvent event) {
  return odyssey.stream("orders", OrderEvent.class).publish("order", event);
}

@GetMapping(path = "/orders/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
SseEmitter stream(
    @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
  var orders = odyssey.stream("orders", OrderEvent.class);
  return lastEventId == null ? orders.subscribe() : orders.resume(lastEventId);
}
```

- **Your own types.** Publish and subscribe with a record or class of yours; Jackson does the rest.
- **No reactive types.** Each subscriber has a virtual thread and a plain `SseEmitter`.
- **The storage you already run.** Redis, PostgreSQL, Hazelcast, NATS, Cassandra, MongoDB, DynamoDB
  or RabbitMQ, through [Substrate](https://github.com/jwcarman/substrate).

Odyssey needs Java 25 and Spring Boot 4, on Spring MVC.

!!! warning "Odyssey is young"
    Until 1.0, a new minor version may change the API. The
    [changelog](https://github.com/jwcarman/odyssey/blob/main/CHANGELOG.md) says what has changed.

Start with [Getting Started](guides/getting-started.md).
