---
description: Choose a storage backend for Odyssey and run several instances behind a load balancer, without sticky sessions.
---
# Clustering

Odyssey keeps no stream state in the application. With a shared backend, one instance can publish
while another serves the stream, and a client can reconnect to any of them. You do not need sticky
sessions.

## Add a backend

Backends come from [Substrate](https://github.com/jwcarman/substrate). Add one module beside
Odyssey, with the Spring Boot starter for its connection. For Redis:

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

For PostgreSQL:

```xml
<dependency>
    <groupId>org.jwcarman.substrate</groupId>
    <artifactId>substrate-postgresql</artifactId>
    <version>0.10.0</version>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-jdbc</artifactId>
</dependency>
<dependency>
    <groupId>org.postgresql</groupId>
    <artifactId>postgresql</artifactId>
    <scope>runtime</scope>
</dependency>
```

Point `spring.datasource.url` at the same database on every instance. Substrate 0.10.0 creates its
tables when the application starts. From Substrate 0.12.0 they come from a Liquibase changelog, and
you also need `spring-boot-starter-liquibase`; the [Substrate
changelog](https://github.com/jwcarman/substrate/blob/main/CHANGELOG.md) has the steps.

| Backend | Artifact in `org.jwcarman.substrate` |
|---|---|
| Redis | `substrate-redis` |
| PostgreSQL | `substrate-postgresql` |
| Hazelcast | `substrate-hazelcast` |
| NATS | `substrate-nats` |
| Cassandra | `substrate-cassandra` |
| MongoDB | `substrate-mongodb` |
| DynamoDB | `substrate-dynamodb` |

The backends differ in how they [expire events and streams](lifetimes.md#what-your-backend-enforces).
Only PostgreSQL enforces the whole `TtlPolicy`.

!!! warning "RabbitMQ does not store events"
    From Substrate 0.13.0, `substrate-rabbitmq` only carries notifications between instances. Add
    one of the backends above beside it, or events are kept in memory on each instance.

Odyssey finds the backend by itself. Connection settings are Spring Boot's own, such as
`spring.data.redis.host`, and each module's settings are in the [Substrate
documentation](https://github.com/jwcarman/substrate).

Use versions that belong together: Odyssey 0.11.0 is built with Substrate 0.10.0 and codec 0.10.0.

!!! warning "Check the log for the in-memory fallback"
    With no backend module, Substrate keeps events in memory and logs `No Journal implementation
    found; using in-memory fallback`. The application works on one instance and quietly loses events
    between several.

## Behind a proxy

- Turn off response buffering for the stream's path, or events arrive in bursts.
- Keep the proxy's idle timeout longer than `odyssey.sse.keep-alive`.
- Browsers limit HTTP/1.1 connections to about six for each host, and every open `EventSource`
  uses one. Serve streams over HTTP/2 if a page or its tabs open several.

## See it run

The [example application](https://github.com/jwcarman/odyssey/tree/main/odyssey-example) runs any number of instances behind
Traefik, with Redis. From the repository's root:

```bash
./mvnw install -DskipTests
./mvnw -pl odyssey-example spring-boot:build-image
cd odyssey-example
docker compose --profile cluster up --scale example=3
```

Open <http://localhost/>. Every section of the page shows which instance published and which one is
serving the stream.

## Encrypt what is stored

Add `substrate-crypto` and a key, and events are encrypted before they reach the backend:

```properties
substrate.crypto.shared-key=<a base64 key of 16 or 32 bytes>
substrate.crypto.shared-kid=<a name for the key>
```

`openssl rand -base64 32` makes a key. Keep it in a secret manager, not in the repository.
