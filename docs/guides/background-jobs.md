---
description: Stream a background job's progress or an LLM's answer to the browser, without losing the events published before it connects.
---
# Background Jobs

A job starts in one request, and the browser opens its stream in the next. By then the job may have
published events already. `subscribe()` would miss them: it delivers only what is published after
it. For a stream that belongs to one job, use `replay` on the first connection and `resume` on a
reconnection.

## Stream a job's progress

Here `ReportBuilder` stands for your own work. It reports how far it is, and throws if it fails.

```java
import java.util.UUID;
import java.util.function.IntConsumer;
import org.jwcarman.odyssey.core.Odyssey;
import org.jwcarman.odyssey.core.OdysseyStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

record Progress(int percent, String message) {}

interface ReportBuilder {
  void build(IntConsumer percentDone);
}

@RestController
@RequestMapping("/reports")
class ReportController {

  private static final Logger log = LoggerFactory.getLogger(ReportController.class);

  /** More events than one report ever publishes. */
  private static final int ALL_EVENTS = 10_000;

  private final Odyssey odyssey;
  private final ReportBuilder builder;

  ReportController(Odyssey odyssey, ReportBuilder builder) {
    this.odyssey = odyssey;
    this.builder = builder;
  }

  private OdysseyStream<Progress> report(String id) {
    return odyssey.stream("report:" + id, Progress.class);
  }

  @PostMapping
  String start() {
    String id = UUID.randomUUID().toString();
    Thread.ofVirtual().start(() -> run(report(id)));
    return id;
  }

  private void run(OdysseyStream<Progress> report) {
    try {
      builder.build(percent -> report.publish("progress", new Progress(percent, "Working")));
      report.publish("done", new Progress(100, "Ready"));
    } catch (RuntimeException e) {
      log.error("{} failed", report.name(), e);
      report.publish("failed", new Progress(0, "The report could not be built"));
    } finally {
      report.complete();
    }
  }

  @GetMapping(path = "/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter stream(
      @PathVariable String id,
      @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
    // replay, not subscribe: the job may have published before the browser connected.
    return lastEventId == null ? report(id).replay(ALL_EVENTS) : report(id).resume(lastEventId);
  }
}
```

- The stream is completed in `finally`, so it also ends when the job fails. On most backends [an
  idle stream never ends by itself](lifetimes.md#what-your-backend-enforces).
- The last event says how the job went. `complete()` alone only closes the connection, and the
  browser would open it again.
- If users may only see their own reports, [check that before you open the
  stream](streams.md#control-who-can-read-a-stream).

In the browser, close the source on either of the last events:

```js
const id = await (await fetch('/reports', { method: 'POST' })).text();
const source = new EventSource(`/reports/${id}/stream`);
source.addEventListener('progress', (e) => console.log(JSON.parse(e.data).percent));
source.addEventListener('done', () => source.close());
source.addEventListener('failed', () => source.close());
```

An `@Async` method or a queue consumer works the same way. Any instance can publish: pass the id to
the job, and open the stream by name there.

## Stream an LLM's answer

An answer is a job too: publish each piece as it arrives, then a last event, then complete the
stream. Call this on a thread of its own, and serve the stream with `replay` and `resume` as above.

```java
import java.util.stream.Stream;
import org.jwcarman.odyssey.core.OdysseyStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

record Token(String text) {}

class AnswerPublisher {

  private static final Logger log = LoggerFactory.getLogger(AnswerPublisher.class);

  void publish(OdysseyStream<Token> answer, Stream<String> tokens) {
    try (tokens) {
      tokens.forEach(text -> answer.publish("token", new Token(text)));
      answer.publish("done", new Token(""));
    } catch (RuntimeException e) {
      log.error("{} failed", answer.name(), e);
      answer.publish("failed", new Token(""));
    } finally {
      answer.complete();
    }
  }
}
```

If your LLM client returns a Reactor `Flux<String>`, pass `flux.toStream()`. Each publish is a write
to the backend, so join very small pieces before you publish them.
