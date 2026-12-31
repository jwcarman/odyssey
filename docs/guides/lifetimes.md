---
description: How long Odyssey keeps events, whose TTL policy applies, and what subscribers see when a stream ends.
---
# Lifetimes

A `TtlPolicy` says how long events and streams should last. How much of it is enforced [depends on
your backend](#what-your-backend-enforces): only PostgreSQL and the in-memory backend enforce all of
it.

| Part | How long | Default |
|---|---|---|
| `inactivityTtl` | the stream lives without a new event | 1 hour |
| `entryTtl` | each event can be read | 1 hour |
| `retentionTtl` | the stream can be read after `complete()` | 5 minutes |

The defaults apply to `stream(name, type)` and are [configuration
properties](../reference/configuration.md). To give a stream its own, pass a policy as the third
argument:

```java
import java.time.Duration;
import org.jwcarman.odyssey.core.TtlPolicy;

final class TtlPolicies {

  /** One task's progress: gone soon after the task is. */
  static final TtlPolicy TASK =
      new TtlPolicy(Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(5));

  /** Announcements: people who come back tomorrow still see them. */
  static final TtlPolicy BROADCAST =
      new TtlPolicy(Duration.ofHours(24), Duration.ofHours(24), Duration.ofHours(1));

  private TtlPolicies() {}
}
```

`entryTtl` sets how long a client can be away and still catch up completely. Make it longer than
the longest absence you want to cover.

Substrate also sets upper limits: by default 24 hours for `inactivityTtl`, 7 days for `entryTtl`
and 30 days for `retentionTtl`. It rejects anything longer.

## What your backend enforces

Odyssey hands the policy to Substrate, and the backend applies as much of it as it can:

| Backend | `inactivityTtl` | `entryTtl` | `retentionTtl` |
|---|---|---|---|
| PostgreSQL, in-memory | enforced | per event | enforced |
| Redis | not enforced | each publish resets the expiry of the whole stream | expires the stream |
| MongoDB, Cassandra | not enforced | per event | forgets that the stream was completed |
| DynamoDB | not enforced | stored, not enforced | stored, not enforced |
| Hazelcast | not enforced | ignored: the ring buffer's own limits apply | forgets that the stream was completed |
| NATS, RabbitMQ | not enforced | ignored: the stream's own age and size limits apply | ignored |

On every backend except PostgreSQL and in-memory, this also means:

- **An idle stream does not end.** Its subscribers wait, with keep-alives, and never reach
  `Expired`. Call `complete()` or `delete()` when the work is over, also when it fails.
- **Publishing to a completed stream is accepted**, though subscribers that have already finished
  will not see the event.

!!! warning "On Redis, use one `entryTtl` for a stream"

    The last publish decides when the whole stream goes. An event published with a short `entryTtl`
    takes the older ones with it, however long they were meant to last.

The in-memory backend enforces everything, so a test that relies on expiry can pass there and still
not hold in production. Substrate documents [how its backends
differ](https://jwcarman.org/substrate/primitives/journal/#how-backends-differ) in full.

## Whose policy applies

- `inactivityTtl` belongs to the stream. The caller that creates the stream sets it, and later
  callers' values are ignored. Only PostgreSQL and the in-memory backend use it.
- `entryTtl` belongs to each publish, and `retentionTtl` to the call that completes the stream. Both
  come from the policy of the handle you call.

So publishers that open one stream with different policies store events with different lifetimes.
[Naming streams in one place](streams.md#name-streams-in-one-place) keeps them the same.

## End a stream

```java
task.complete();
task.delete();
```

`complete()` says there is nothing more to come. Subscribers receive what is left, then their
connection closes. Later subscribers can still read the events until `retentionTtl` runs out, where
[the backend enforces it](#what-your-backend-enforces). On PostgreSQL and in memory, publishing to a
completed stream fails with Substrate's `JournalCompletedException`.

`delete()` removes the stream and its events at once, and closes its subscribers.

Both end the stream for everyone, on every instance. They are not a way to release a handle; a
handle needs no closing.

## Tell the browser to stop

When a connection closes, `EventSource` reconnects. It cannot know that the stream is finished, so
after `complete()` a browser keeps coming back until you tell it not to. Send a closing event, and
close the source when it arrives:

```js
source.addEventListener('closed', () => source.close());
```

[Subscribers](subscribers.md#send-a-closing-event) shows how to send it.

## A name can be used again

Once a stream has expired or been deleted, opening its name starts a new, empty stream. If a late
subscriber should see "this is over" instead of silence, give each piece of work its own name, and
check your own record of the work before you open its stream.
