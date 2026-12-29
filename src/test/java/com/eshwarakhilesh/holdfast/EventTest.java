package com.eshwarakhilesh.holdfast;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import com.eshwarakhilesh.holdfast.events.Event;
import com.eshwarakhilesh.holdfast.events.EventHandler;
import com.eshwarakhilesh.holdfast.events.EventLog;
import com.eshwarakhilesh.holdfast.events.EventRelay;

/** Events must not get lost, must not count twice, and must not block each other. */
@SpringBootTest
class EventTest {
  @Autowired private EventLog events;
  @Autowired private EventRelay relay;
  @Autowired private JdbcClient db;
  @Autowired private TransactionTemplate transaction;
  @Autowired private Recorder recorder;

  @BeforeEach
  void clean() {
    db.sql("truncate outbox, handled_events, failed_events").update();
    recorder.seen.clear();
  }

  @Test
  void eventsOfAFailedTransactionAreNeverSent() {
    transaction.executeWithoutResult(
        status -> {
          events.append("test", "undone", Map.of());
          status.setRollbackOnly();
        });
    append("done");

    assertThat(relay.sendPending()).isEqualTo(1);
    assertThat(recorder.seen).containsExactly("done");
  }

  @Test
  void anEventDeliveredTwiceIsHandledOnce() {
    append("a");
    append("b");
    relay.sendPending();
    // As after a crash between sending and remembering that it was sent.
    db.sql("update outbox set sent_at = null").update();
    append("c");

    assertThat(relay.sendPending()).isEqualTo(3);
    assertThat(recorder.seen).containsExactly("a", "b", "c");
  }

  @Test
  void aBrokenEventIsSetAsideAndTheOthersContinue() {
    append("a");
    append("poison");
    append("b");

    relay.sendPending();

    assertThat(recorder.seen).containsExactly("a", "b");
    assertThat(db.sql("select error from failed_events").query(String.class).single())
        .contains("cannot handle this");
    assertThat(relay.sendPending()).isZero();
  }

  private void append(String key) {
    transaction.executeWithoutResult(status -> events.append("test", key, Map.of("n", 1)));
  }

  /** Fails for good on events with the key "poison". */
  static class Recorder implements EventHandler {
    final List<String> seen = new CopyOnWriteArrayList<>();

    @Override
    public String name() {
      return "recorder";
    }

    @Override
    public void handle(List<Event> events) {
      if (events.stream().anyMatch(event -> event.key().equals("poison"))) {
        throw new IllegalStateException("cannot handle this");
      }
      events.forEach(event -> seen.add(event.key()));
    }
  }

  @TestConfiguration
  static class Doubles {
    @Bean
    Recorder recorder() {
      return new Recorder();
    }
  }
}
