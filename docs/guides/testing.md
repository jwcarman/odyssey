---
description: Test a Spring Boot SSE endpoint built on Odyssey over real HTTP, without a backend.
---
# Testing

With no Substrate backend on the test class path, Odyssey runs in memory, so a test needs no Redis
and no containers.

The easiest way to test a stream is to finish it. Publish, complete the stream, then read the whole
response as text: it ends by itself, so the test never waits.

```java
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import org.junit.jupiter.api.Test;
import org.jwcarman.odyssey.core.Odyssey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class OrderStreamTest {

  @Autowired private Odyssey odyssey;

  @LocalServerPort private int port;

  @Test
  void resumes_after_the_last_event_the_client_saw() throws Exception {
    var orders = odyssey.stream("orders", OrderEvent.class);
    String seen = orders.publish("order", new OrderEvent("o-1", "created"));
    orders.publish("order", new OrderEvent("o-1", "shipped"));
    orders.complete();

    try (HttpClient client = HttpClient.newHttpClient()) {
      var request =
          HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/orders/stream"))
              .header("Last-Event-ID", seen)
              .build();
      String body = client.send(request, BodyHandlers.ofString()).body();

      assertThat(body).contains("shipped").doesNotContain("created");
    }
  }
}
```

It uses `spring-boot-starter-webmvc-test`, and tests the controller from [Getting
Started](getting-started.md).

A stream lives as long as the application context, which Spring shares between tests, and a
completed stream takes no more events. Give each test its own stream name, or delete the stream
afterwards.

If your application has a backend module on its class path, the tests use that backend. Test against
it with Testcontainers.
