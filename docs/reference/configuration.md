---
description: Every Odyssey configuration property, with its default.
---
# Configuration

| Property | Default | Meaning |
|---|---|---|
| `odyssey.default-ttl.inactivity-ttl` | `1h` | how long a stream lives without a new event |
| `odyssey.default-ttl.entry-ttl` | `1h` | how long each event can be read |
| `odyssey.default-ttl.retention-ttl` | `5m` | how long a stream can be read after `complete()` |
| `odyssey.sse.keep-alive` | `30s` | how long a subscriber waits for an event before it gets a keep-alive comment; must be longer than zero |
| `odyssey.sse.timeout` | `0` | the `SseEmitter` timeout; `0` means none |

How far these TTLs are enforced [depends on the
backend](../guides/lifetimes.md#what-your-backend-enforces).

The `default-ttl` properties apply to streams opened without a `TtlPolicy`; see
[Lifetimes](../guides/lifetimes.md). A subscriber can override the `sse` properties; see
[Subscribers](../guides/subscribers.md).

These Substrate properties limit what a policy may ask for:

| Property | Default |
|---|---|
| `substrate.journal.max-inactivity-ttl` | `24h` |
| `substrate.journal.max-entry-ttl` | `7d` |
| `substrate.journal.max-retention-ttl` | `30d` |

## Replace the bean

Odyssey's auto-configuration backs off if the application defines its own `Odyssey` bean.
