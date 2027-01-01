<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo/lockup-dark.svg">
    <img alt="Odyssey" src="docs/assets/logo/lockup.svg" width="420">
  </picture>
</h1>

[![CI](https://github.com/jwcarman/odyssey/actions/workflows/maven.yml/badge.svg)](https://github.com/jwcarman/odyssey/actions/workflows/maven.yml)
[![Maven Central](https://img.shields.io/maven-central/v/org.jwcarman.odyssey/odyssey)](https://central.sonatype.com/namespace/org.jwcarman.odyssey)
[![Javadoc](https://img.shields.io/badge/javadoc-API-blue)](https://jwcarman.org/odyssey/api/latest/)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Java](https://img.shields.io/badge/dynamic/xml?url=https://raw.githubusercontent.com/jwcarman/odyssey/main/pom.xml&query=//*[local-name()='java.release']/text()&label=Java&color=orange)](https://github.com/jwcarman/odyssey/blob/main/pom.xml)
[![CodeQL](https://github.com/jwcarman/odyssey/actions/workflows/codeql.yml/badge.svg)](https://github.com/jwcarman/odyssey/actions/workflows/codeql.yml)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/jwcarman/odyssey/badge)](https://scorecard.dev/viewer/?uri=github.com/jwcarman/odyssey)

[![Maintainability Rating](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_odyssey&metric=sqale_rating)](https://sonarcloud.io/summary/new_code?id=jwcarman_odyssey)
[![Reliability Rating](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_odyssey&metric=reliability_rating)](https://sonarcloud.io/summary/new_code?id=jwcarman_odyssey)
[![Security Rating](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_odyssey&metric=security_rating)](https://sonarcloud.io/summary/new_code?id=jwcarman_odyssey)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_odyssey&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=jwcarman_odyssey)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=jwcarman_odyssey&metric=coverage)](https://sonarcloud.io/summary/new_code?id=jwcarman_odyssey)

Clustered, persistent, resumable Server-Sent Events for Spring Boot. Odyssey stores each event
before it is delivered, so any instance can publish, any instance can serve the stream, and a
client that reconnects continues after the last event it saw.

**[Read the documentation](https://jwcarman.org/odyssey/)**

## What's in a name?

The name **Odyssey** is a nod to **SSE** (**S**erver-**S**ent **E**vents) hidden inside
"Ody**SSE**y": a long journey of events, reliably delivered.

## Quick start

You need Java 25 and Spring Boot 4, with Spring MVC.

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

That runs in memory, on one instance. For more, add a
[Substrate](https://github.com/jwcarman/substrate) backend, such as Redis:

```xml
<dependency>
    <groupId>org.jwcarman.substrate</groupId>
    <artifactId>substrate-redis</artifactId>
    <version>0.10.0</version>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-data-redis</artifactId>
</dependency>
```

PostgreSQL, Hazelcast, NATS, Cassandra, MongoDB and DynamoDB work the same way; see
[Clustering](https://jwcarman.org/odyssey/guides/clustering/).

Then open a stream by name, publish to it, and return it from a controller:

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

That is all: Odyssey creates the stream, writes to each subscriber on a virtual thread, sends
keep-alives, and cleans up when a client leaves.

## Learn more

- [Getting Started](https://jwcarman.org/odyssey/guides/getting-started/)
- [Streams](https://jwcarman.org/odyssey/guides/streams/): publish, subscribe, resume and replay
- [Background Jobs](https://jwcarman.org/odyssey/guides/background-jobs/): stream a job's progress or an LLM's answer
- [Lifetimes](https://jwcarman.org/odyssey/guides/lifetimes/): how long events are kept, and how a stream ends
- [Subscribers](https://jwcarman.org/odyssey/guides/subscribers/): timeouts, custom frames and closing events
- [Testing](https://jwcarman.org/odyssey/guides/testing/)
- [Configuration](https://jwcarman.org/odyssey/reference/configuration/)

## Example Application

The [`odyssey-example`](odyssey-example) module is a complete Spring Boot application
with a static HTML page demonstrating three TTL tiers (ephemeral tasks, per-user
notifications, and broadcast announcements) all built on `odyssey.stream(name, type, ttl)`.
It ships in two runnable shapes: a single-instance dev mode for local iteration, and a
multi-instance cluster mode that shows Odyssey's real payoff — any instance can publish,
any instance can subscribe, no sticky sessions required.

### Dev mode (single instance)

Just run the app -- Spring Boot's `spring-boot-docker-compose` integration reads
`odyssey-example/docker-compose.yml` and starts Redis for you, then binds
`spring.data.redis.*` to the running container:

```bash
# Install odyssey itself, so the example can find it
./mvnw install -DskipTests
./mvnw -pl odyssey-example spring-boot:run
```

Open http://localhost:8080 to interact with broadcast, channel, and ephemeral streams.
Redis shuts down automatically when the app stops.

### Cluster mode (multiple instances behind Traefik)

This mode spins up Redis plus Traefik (reverse proxy) plus any number of example
instances. Traefik auto-discovers instances as they come up via Docker labels, so you
can scale up and down at will.

```bash
# Install odyssey itself, so the example can find it
./mvnw install -DskipTests

# Build the app image (uses Spring Boot buildpacks — no Dockerfile)
./mvnw -pl odyssey-example spring-boot:build-image

# Bring up Redis, Traefik, and three example instances
cd odyssey-example
docker compose --profile cluster up --scale example=3
```

- Open http://localhost/ — Traefik round-robins requests across the instances.
- Open http://localhost:8080/ — Traefik dashboard showing the routing table and health.

Each section of the demo page shows:

- **served by** — which instance is handling that SSE stream (delivered as a `whoami`
  event right after the connection opens; differs per stream because each GET may land
  on a different instance).
- **started by** (ephemeral tasks only) — which instance received the `POST /api/task`
  and is running the progress-publisher loop.
- **published via X** (broadcast / notify logs) — which instance handled each `POST`.

You can watch `started by` and `served by` differ on a single task: one instance kicked
off the publisher loop, a different instance is tailing the SSE stream. The journal lives
in Redis, so neither instance needs to know about the other. That's the multi-host story.

Scale up or down at runtime:

```bash
docker compose --profile cluster up --scale example=5   # now five
docker compose --profile cluster up --scale example=1   # back to one
```

Traefik picks up the change from Docker's event stream.

### Encryption at rest

The example depends on `substrate-crypto`, so turning on AES-GCM encryption of journal
payloads is a two-line property change (no code):

```properties
substrate.crypto.shared-key=<base64-encoded 16- or 32-byte key>
substrate.crypto.shared-kid=example-v1
```

See the commented block in `odyssey-example/src/main/resources/application.properties`
for details and how to generate a key. In production, source the key from a secret
manager via Spring's property layering -- don't commit it to source control.

## Building

```bash
./mvnw clean verify          # compile, format check and tests
./mvnw -Pci clean verify     # what CI runs: adds coverage, license headers and dependency checks
./mvnw spotless:apply        # fix formatting
```

See the [contributing guide](https://github.com/jwcarman/.github/blob/main/CONTRIBUTING.md) before
you open a pull request.

## Acknowledgements

Mutation testing runs on [PIT](https://pitest.org) with [Arcmutate](https://www.arcmutate.com),
which reports surviving mutants on every pull request. Arcmutate provides Odyssey's licence free
of charge. Thank you.

## License

[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)
