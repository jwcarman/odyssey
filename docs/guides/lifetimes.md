---
description: How long Odyssey keeps events, whose TTL policy applies, and what subscribers see when a stream ends.
---
# Lifetimes

Every event and every stream expires, so nothing has to be cleaned up. A `TtlPolicy` says when.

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

## Whose policy applies

- `inactivityTtl` belongs to the stream. The caller that creates the stream sets it, and later
  callers' values are ignored.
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
connection closes. Later subscribers can still read the events until `retentionTtl` runs out.
Publishing to a completed stream fails with Substrate's `JournalCompletedException`.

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
