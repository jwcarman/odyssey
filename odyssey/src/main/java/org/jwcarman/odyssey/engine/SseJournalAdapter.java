/*
 * Copyright © 2026 James Carman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.jwcarman.odyssey.engine;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jwcarman.odyssey.core.DeliveredEvent;
import org.jwcarman.odyssey.core.SseEventMapper.TerminalState;
import org.jwcarman.substrate.BlockingSubscription;
import org.jwcarman.substrate.NextResult;
import org.jwcarman.substrate.journal.JournalEntry;
import org.jwcarman.substrate.journal.JournalExpiredException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

class SseJournalAdapter<T> {

  private static final Logger log = LoggerFactory.getLogger(SseJournalAdapter.class);

  private final BlockingSubscription<JournalEntry<StoredEvent>> source;
  private final SseEmitter emitter;
  private final String streamName;
  private final DefaultSubscriberConfig<T> config;
  private final ObjectMapper objectMapper;
  private final Class<T> type;
  private final AtomicBoolean closed = new AtomicBoolean(false);

  SseJournalAdapter(
      BlockingSubscription<JournalEntry<StoredEvent>> source,
      SseEmitter emitter,
      String streamName,
      DefaultSubscriberConfig<T> config,
      ObjectMapper objectMapper,
      Class<T> type) {
    this.source = source;
    this.emitter = emitter;
    this.streamName = streamName;
    this.config = config;
    this.objectMapper = objectMapper;
    this.type = type;
  }

  /**
   * Establish the subscription on the caller's thread and start an adapter that drives the emitter
   * on a virtual writer thread. If the subscription throws {@link JournalExpiredException} during
   * creation, fire the terminal-expired path inline and complete the emitter without spawning a
   * writer thread. This keeps {@link #source} final and non-null for every adapter instance.
   */
  static <T> void launch(
      Supplier<BlockingSubscription<JournalEntry<StoredEvent>>> sourceSupplier,
      SseEmitter emitter,
      String streamName,
      DefaultSubscriberConfig<T> config,
      ObjectMapper objectMapper,
      Class<T> type) {
    BlockingSubscription<JournalEntry<StoredEvent>> source;
    try {
      source = sourceSupplier.get();
    } catch (JournalExpiredException _) {
      log.debug("[{}] Journal expired on subscribe", streamName);
      fireTerminalExpired(emitter, config, streamName);
      return;
    }
    new SseJournalAdapter<>(source, emitter, streamName, config, objectMapper, type).begin();
  }

  void begin() {
    emitter.onCompletion(() -> {
      log.debug("[{}] SseEmitter completed", streamName);
      close();
    });
    emitter.onError(_ -> {
      log.debug("[{}] SseEmitter error", streamName);
      close();
    });
    emitter.onTimeout(() -> {
      log.debug("[{}] SseEmitter timed out", streamName);
      close();
    });
    Thread.ofVirtual().name("odyssey-writer-" + streamName).start(this::writerLoop);
  }

  /** Called when the connection has ended, whatever the state of the stream. */
  void close() {
    if (closed.compareAndSet(false, true)) {
      log.debug("[{}] Closing adapter", streamName);
      source.cancel();
    }
  }

  private void writerLoop() {
    log.debug("[{}] Writer thread started", streamName);
    Throwable unreportedError = null;
    try {
      sendComment("connected");
      config.onSubscribe().accept(emitter);

      boolean running = true;
      while (running && source.isActive()) {
        NextResult<JournalEntry<StoredEvent>> result = source.next(config.keepAliveInterval());
        switch (result) {
          case NextResult.Value<JournalEntry<StoredEvent>>(JournalEntry<StoredEvent> entry) -> {
            log.debug("[{}] Sending event id={}", streamName, entry.id());
            sendEvent(entry);
          }
          case NextResult.Timeout<JournalEntry<StoredEvent>>() -> {
            log.trace("[{}] Sending keep-alive", streamName);
            sendComment("keep-alive");
          }
          case NextResult.Completed<JournalEntry<StoredEvent>>() -> {
            log.debug("[{}] Source completed", streamName);
            endWith(new TerminalState.Completed(), config.onCompleted());
            running = false;
          }
          case NextResult.Expired<JournalEntry<StoredEvent>>() -> {
            log.debug("[{}] Source expired", streamName);
            endWith(new TerminalState.Expired(), config.onExpired());
            running = false;
          }
          case NextResult.Deleted<JournalEntry<StoredEvent>>() -> {
            log.debug("[{}] Source deleted", streamName);
            endWith(new TerminalState.Deleted(), config.onDeleted());
            running = false;
          }
          case NextResult.Errored<JournalEntry<StoredEvent>>(Throwable cause) -> {
            log.debug("[{}] Source errored", streamName, cause);
            unreportedError = endWithError(cause);
            running = false;
          }
          case NextResult.Cancelled<JournalEntry<StoredEvent>>() -> {
            log.debug("[{}] Source cancelled", streamName);
            endCancelled();
            running = false;
          }
        }
      }
      if (running) {
        // Cancelled while this thread was busy, so next() never got to say so.
        endCancelled();
      }
    } catch (JournalExpiredException _) {
      log.debug("[{}] Journal expired mid-stream", streamName);
      endWith(new TerminalState.Expired(), config.onExpired());
    } catch (IOException _) {
      log.debug("[{}] Client disconnected", streamName);
      close();
    } catch (RuntimeException failure) {
      if (closed.get()) {
        log.debug("[{}] Connection ended while sending", streamName, failure);
      } else {
        log.debug("[{}] Failed to deliver to the subscriber", streamName, failure);
        unreportedError = endWithError(failure);
      }
      close();
    }

    try {
      if (unreportedError != null) {
        emitter.completeWithError(unreportedError);
      } else {
        emitter.complete();
      }
    } catch (RuntimeException e) {
      log.debug("[{}] Emitter already closed by container", streamName, e);
    }
  }

  private void endWith(TerminalState state, Runnable callback) {
    trySendTerminal(emitter, config, streamName, state);
    runQuietly(callback, streamName);
  }

  /**
   * End the subscription because of an error.
   *
   * @return the error, or null if the mapper has already told the client about it in-band
   */
  private Throwable endWithError(Throwable cause) {
    boolean reported =
        trySendTerminal(emitter, config, streamName, new TerminalState.Errored(cause));
    runQuietly(() -> config.onErrored().accept(cause), streamName);
    return reported ? null : cause;
  }

  /**
   * End the subscription because its source was cancelled. If {@link #close()} did that, the
   * connection was already gone: there is nobody to send a frame to, and the client leaving is not
   * a terminal state.
   */
  private void endCancelled() {
    if (!closed.get()) {
      endWith(new TerminalState.Cancelled(), config.onCancelled());
    }
  }

  private void sendEvent(JournalEntry<StoredEvent> entry) throws IOException {
    StoredEvent stored = entry.data();
    T data = objectMapper.readValue(stored.data(), type);
    // streamName comes from the name the caller supplied to odyssey.subscribe(name, ...),
    // NOT from JournalEntry.key() -- that field carries Substrate's internal prefixed
    // form, which is not the identifier callers should see or round-trip through the API.
    DeliveredEvent<T> event =
        new DeliveredEvent<>(
            entry.id(), streamName, entry.timestamp(), stored.eventType(), data, stored.metadata());
    send(config.mapper().map(event));
  }

  private void sendComment(String comment) throws IOException {
    send(SseEmitter.event().comment(comment));
  }

  /**
   * Send a frame, reporting an emitter that Spring has already completed as the disconnect it is.
   * Spring marks the emitter complete before it runs the callbacks that lead to {@link #close()},
   * and a send in between fails with an {@link IllegalStateException}. That one has no cause; one
   * that wraps a failure to write the frame does.
   */
  private void send(SseEmitter.SseEventBuilder frame) throws IOException {
    try {
      emitter.send(frame);
    } catch (IllegalStateException e) {
      if (e.getCause() == null) {
        throw new IOException("The connection has already ended", e);
      }
      throw e;
    }
  }

  /**
   * Invoke the user's {@code terminal(TerminalState)} hook and, if it returns a frame, try to send
   * it. Returns {@code true} if a frame was successfully written to the emitter.
   */
  private static <T> boolean trySendTerminal(
      SseEmitter emitter,
      DefaultSubscriberConfig<T> config,
      String streamName,
      TerminalState state) {
    try {
      Optional<SseEmitter.SseEventBuilder> frame = config.mapper().terminal(state);
      if (frame.isEmpty()) {
        return false;
      }
      emitter.send(frame.get());
      return true;
    } catch (IOException | RuntimeException e) {
      log.debug("[{}] Failed to send terminal event for {}", streamName, state, e);
      return false;
    }
  }

  /** A callback only observes the end of the subscription, so its failure must not change it. */
  private static void runQuietly(Runnable callback, String streamName) {
    try {
      callback.run();
    } catch (RuntimeException e) {
      log.warn("[{}] Subscriber callback threw", streamName, e);
    }
  }

  /**
   * Static path for the "journal expired at subscribe time" case where no adapter instance exists.
   * Fires the terminal hook, runs the onExpired callback, and completes the emitter.
   */
  private static <T> void fireTerminalExpired(
      SseEmitter emitter, DefaultSubscriberConfig<T> config, String streamName) {
    trySendTerminal(emitter, config, streamName, new TerminalState.Expired());
    runQuietly(config.onExpired(), streamName);
    emitter.complete();
  }
}
