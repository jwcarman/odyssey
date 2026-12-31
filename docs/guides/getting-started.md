---
description: Add Odyssey to a Spring Boot application, publish an event, and resume a stream after a dropped connection.
---
# Getting Started

You need Java 25 and a Spring Boot 4 application that uses Spring MVC.

## Add the dependencies

```xml
<dependency>
    <groupId>org.jwcarman.odyssey</groupId>
    <artifactId>odyssey</artifactId>
    <version>0.11.0</version>
</dependency>
<dependency>
    <groupId>org.jwcarman.codec</groupId>
    <artifactId>codec-autoconfigure</artifactId>
    <version>0.10.0</version>
</dependency>
```

`codec-autoconfigure` supplies the codec that turns events into bytes. Without it the application
does not start, and the error names a missing `JournalFactory` bean.

This is enough to try Odyssey on one machine: with no backend on the class path, events are kept in
memory, and Substrate logs a warning that says so. For anything more, [add a
backend](clustering.md).

## Publish and subscribe

An event is any type Jackson can write and read:

```java
public record OrderEvent(String orderId, String status) {}
```

Inject `Odyssey`, open the stream by name, and use it:

```java
import org.jwcarman.odyssey.core.Odyssey;
import org.jwcarman.odyssey.core.OdysseyStream;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/orders")
class OrderController {

  private final Odyssey odyssey;

  OrderController(Odyssey odyssey) {
    this.odyssey = odyssey;
  }

  private OdysseyStream<OrderEvent> orders() {
    return odyssey.stream("orders", OrderEvent.class);
  }

  @PostMapping
  String publish(@RequestBody OrderEvent event) {
    return orders().publish("order", event);
  }

  @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter stream(
      @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
    return lastEventId == null ? orders().subscribe() : orders().resume(lastEventId);
  }
}
```

There is nothing to create beforehand. The first call for a name creates the stream, and later
calls, from any instance, find it.

## Try it

Open the stream in one terminal:

```bash
curl -N localhost:8080/orders/stream
```

Publish from another. The response is the event's id:

```bash
curl localhost:8080/orders -H 'Content-Type: application/json' \
  -d '{"orderId":"o-1","status":"created"}'
```

The first terminal shows the event:

```text
:connected

id:1-0
data:{"orderId":"o-1","status":"created"}
event:order
```

Now stop the first `curl`, publish once more, and connect again with the last id you saw:

```bash
curl -N localhost:8080/orders/stream -H 'Last-Event-ID: 1-0'
```

You get the event you missed, then new ones as they are published. In a browser, `EventSource`
sends that header by itself when it reconnects:

```js
const source = new EventSource('/orders/stream');
source.addEventListener('order', (e) => console.log(JSON.parse(e.data)));
```

`EventSource` calls a listener by the event type you published with, here `order`. An event
published without a type arrives as `message`.

## Next

- [Streams](streams.md): what else a stream can do.
- [Lifetimes](lifetimes.md): how long events are kept, and how a stream ends.
- [Clustering](clustering.md): choose a backend and run more than one instance.
