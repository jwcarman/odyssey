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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.jwcarman.codec.jackson.JacksonCodecFactory;
import org.jwcarman.odyssey.autoconfigure.OdysseyProperties;
import org.jwcarman.odyssey.autoconfigure.SseProperties;
import org.jwcarman.odyssey.core.DeliveredEvent;
import org.jwcarman.odyssey.core.Odyssey;
import org.jwcarman.odyssey.core.OdysseyStream;
import org.jwcarman.odyssey.core.SseEventMapper;
import org.jwcarman.odyssey.core.SubscriberConfig;
import org.jwcarman.odyssey.core.TtlPolicy;
import org.jwcarman.substrate.core.journal.DefaultJournalFactory;
import org.jwcarman.substrate.core.journal.JournalLimits;
import org.jwcarman.substrate.core.lifecycle.ShutdownCoordinator;
import org.jwcarman.substrate.core.memory.journal.InMemoryJournalSpi;
import org.jwcarman.substrate.core.memory.notifier.InMemoryNotifier;
import org.jwcarman.substrate.core.notifier.DefaultNotifier;
import org.jwcarman.substrate.core.transform.PayloadTransformer;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.ObjectMapper;

/**
 * Drives subscriptions through Spring MVC, so that the emitter is a real one with a request behind
 * it. {@link SseJournalAdapterTest} covers the same class with a mock emitter, which cannot show
 * what Spring does once a request has ended.
 */
@DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
class SubscriptionOverSpringMvcTest {

  private static final Duration PATIENCE = Duration.ofSeconds(5);

  record Greeting(String text) {}

  record Count(int value) {}

  @RestController
  static class StreamController {
    private final Supplier<SseEmitter> subscription;

    StreamController(Supplier<SseEmitter> subscription) {
      this.subscription = subscription;
    }

    @GetMapping("/stream")
    SseEmitter stream() {
      return subscription.get();
    }
  }

  /** Odyssey's own frames, plus one for every state in which a stream can end. */
  static class ClosingMapper<T> implements SseEventMapper<T> {
    private final SseEventMapper<T> events = SseEventMapper.defaultMapper(new ObjectMapper());

    @Override
    public SseEmitter.SseEventBuilder map(DeliveredEvent<T> event) {
      return events.map(event);
    }

    @Override
    public Optional<SseEmitter.SseEventBuilder> terminal(TerminalState state) {
      return Optional.of(SseEmitter.event().name("closed").data(state.getClass().getSimpleName()));
    }
  }

  private final List<String> callbacks = new CopyOnWriteArrayList<>();
  private final CompletableFuture<Thread> writer = new CompletableFuture<>();
  private final ShutdownCoordinator shutdownCoordinator = new ShutdownCoordinator();
  private Odyssey odyssey;

  @BeforeEach
  void setUp() {
    ObjectMapper objectMapper = new ObjectMapper();
    JacksonCodecFactory codecFactory = new JacksonCodecFactory(objectMapper);
    DefaultJournalFactory journalFactory =
        new DefaultJournalFactory(
            new InMemoryJournalSpi(100),
            codecFactory,
            PayloadTransformer.IDENTITY,
            new DefaultNotifier(new InMemoryNotifier(), codecFactory),
            JournalLimits.defaults(),
            shutdownCoordinator);
    odyssey =
        new DefaultOdyssey(
            journalFactory,
            objectMapper,
            new OdysseyProperties(
                new TtlPolicy(Duration.ofHours(1), Duration.ofHours(1), Duration.ofMinutes(5)),
                new SseProperties(Duration.ZERO, Duration.ofSeconds(30))));
  }

  /** Records every callback, and the thread that writes to the emitter. */
  private <T> void record(SubscriberConfig<T> cfg) {
    cfg.onSubscribe(_ -> writer.complete(Thread.currentThread()))
        .onCompleted(() -> callbacks.add("completed"))
        .onExpired(() -> callbacks.add("expired"))
        .onDeleted(() -> callbacks.add("deleted"))
        .onErrored(cause -> callbacks.add("errored"))
        .onCancelled(() -> callbacks.add("cancelled"));
  }

  private static MvcResult request(Supplier<SseEmitter> subscription) throws Exception {
    MockMvc mvc = MockMvcBuilders.standaloneSetup(new StreamController(subscription)).build();
    return mvc.perform(get("/stream")).andReturn();
  }

  /** What the request ended with: null if it closed normally, otherwise the error. */
  private static Object outcomeOf(MvcResult result) {
    return result.getAsyncResult(PATIENCE.toMillis());
  }

  private static String bodyOf(MvcResult result) throws IOException {
    return result.getResponse().getContentAsString();
  }

  /** Waits until the writer is parked, waiting for the next event. */
  private void awaitWriterIdle() throws Exception {
    Thread thread = writer.get(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
    long deadline = System.nanoTime() + PATIENCE.toNanos();
    while (thread.getState() != Thread.State.TIMED_WAITING) {
      assertThat(System.nanoTime()).as("the writer went idle in time").isLessThan(deadline);
      Thread.onSpinWait();
    }
  }

  private void awaitWriterFinished() throws Exception {
    Thread thread = writer.get(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
    assertThat(thread.join(PATIENCE)).as("the writer thread finished").isTrue();
  }

  @Nested
  class When_the_stream_ends_normally {

    @Test
    void sends_the_events_in_order_then_the_closing_event() throws Exception {
      OdysseyStream<Greeting> stream = odyssey.stream("greetings", Greeting.class);
      stream.publish(new Greeting("one"));
      stream.publish(new Greeting("two"));
      stream.complete();

      MvcResult result =
          request(() ->
              stream.replay(
                  10,
                  cfg -> {
                    record(cfg);
                    cfg.mapper(new ClosingMapper<>());
                  }));

      assertThat(outcomeOf(result)).isNull();
      assertThat(bodyOf(result)).containsSubsequence("one", "two", "event:closed", "Completed");
      assertThat(callbacks).containsExactly("completed");
    }

    @Test
    void closes_normally_even_if_the_callback_throws() throws Exception {
      OdysseyStream<Greeting> stream = odyssey.stream("greetings", Greeting.class);
      stream.publish(new Greeting("one"));
      stream.complete();

      MvcResult result =
          request(() ->
              stream.replay(
                  10,
                  cfg ->
                      cfg.onCompleted(() -> {
                        throw new IllegalStateException("metrics are down");
                      })));

      assertThat(outcomeOf(result)).isNull();
      assertThat(bodyOf(result)).contains("one");
    }
  }

  @Nested
  class When_a_stored_event_does_not_fit_the_type {

    private OdysseyStream<Count> streamWithAnUnreadableEvent() {
      odyssey.stream("counts", Greeting.class).publish(new Greeting("not a count"));
      return odyssey.stream("counts", Count.class);
    }

    @Test
    void reports_the_error_and_closes_the_connection_with_it() throws Exception {
      // Count's int is a primitive and the stored event has no value for it.
      OdysseyStream<Count> stream = streamWithAnUnreadableEvent();

      MvcResult result = request(() -> stream.replay(10, this::recordCallbacks));

      assertThat(outcomeOf(result)).isInstanceOf(DatabindException.class);
      assertThat(callbacks).containsExactly("errored");
    }

    @Test
    void lets_the_mapper_send_a_closing_event_and_closes_normally() throws Exception {
      OdysseyStream<Count> stream = streamWithAnUnreadableEvent();

      MvcResult result =
          request(() ->
              stream.replay(
                  10,
                  cfg -> {
                    record(cfg);
                    cfg.mapper(new ClosingMapper<>());
                  }));

      assertThat(outcomeOf(result)).isNull();
      assertThat(bodyOf(result)).containsSubsequence("event:closed", "Errored");
      assertThat(callbacks).containsExactly("errored");
    }

    private void recordCallbacks(SubscriberConfig<Count> cfg) {
      record(cfg);
    }
  }

  @Nested
  class When_the_mapper_throws {

    @Test
    void reports_the_error() throws Exception {
      OdysseyStream<Greeting> stream = odyssey.stream("greetings", Greeting.class);
      stream.publish(new Greeting("one"));
      IllegalStateException failure = new IllegalStateException("cannot map this");

      MvcResult result =
          request(() ->
              stream.replay(
                  10,
                  cfg -> {
                    record(cfg);
                    cfg.mapper(_ -> {
                      throw failure;
                    });
                  }));

      assertThat(outcomeOf(result)).isSameAs(failure);
      assertThat(callbacks).containsExactly("errored");
    }
  }

  @Nested
  class When_the_connection_ends_first {

    private MvcResult openQuietStream() throws Exception {
      OdysseyStream<Greeting> stream = odyssey.stream("quiet", Greeting.class);
      MvcResult result =
          request(() ->
              stream.subscribe(cfg -> {
                record(cfg);
                cfg.mapper(
                    new ClosingMapper<>() {
                      @Override
                      public Optional<SseEmitter.SseEventBuilder> terminal(TerminalState state) {
                        callbacks.add("closing event for " + state);
                        return super.terminal(state);
                      }
                    });
              }));
      awaitWriterIdle();
      return result;
    }

    @Test
    void a_timeout_reaches_no_callback_and_sends_no_closing_event() throws Exception {
      MvcResult result = openQuietStream();
      MockAsyncContext context = (MockAsyncContext) result.getRequest().getAsyncContext();
      assertThat(context).isNotNull();

      for (AsyncListener listener : context.getListeners()) {
        listener.onTimeout(new AsyncEvent(context));
      }

      awaitWriterFinished();
      assertThat(callbacks).isEmpty();
      assertThat(bodyOf(result)).doesNotContain("event:closed");
    }

    @Test
    void a_client_that_went_away_reaches_no_callback() throws Exception {
      MvcResult result = openQuietStream();
      MockAsyncContext context = (MockAsyncContext) result.getRequest().getAsyncContext();
      assertThat(context).isNotNull();

      for (AsyncListener listener : context.getListeners()) {
        listener.onError(new AsyncEvent(context, new IOException("broken pipe")));
      }

      awaitWriterFinished();
      assertThat(callbacks).isEmpty();
      assertThat(bodyOf(result)).doesNotContain("event:closed");
    }
  }

  @Nested
  class When_the_instance_shuts_down {

    @Test
    void sends_the_closing_event_and_reports_the_cancellation() throws Exception {
      OdysseyStream<Greeting> stream = odyssey.stream("quiet", Greeting.class);
      MvcResult result =
          request(() ->
              stream.subscribe(cfg -> {
                record(cfg);
                cfg.mapper(new ClosingMapper<>());
              }));
      awaitWriterIdle();

      shutdownCoordinator.stop();

      assertThat(outcomeOf(result)).isNull();
      assertThat(bodyOf(result)).containsSubsequence("event:closed", "Cancelled");
      assertThat(callbacks).containsExactly("cancelled");
    }

    @Test
    void reports_the_cancellation_even_if_it_was_not_waiting_for_an_event() throws Exception {
      OdysseyStream<Greeting> stream = odyssey.stream("quiet", Greeting.class);

      MvcResult result =
          request(() ->
              stream.subscribe(cfg -> {
                record(cfg);
                cfg.onSubscribe(_ -> shutdownCoordinator.stop());
              }));

      assertThat(outcomeOf(result)).isNull();
      assertThat(callbacks).containsExactly("cancelled");
    }
  }
}
