package com.eshwarakhilesh.holdfast;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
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
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.transaction.support.TransactionTemplate;
import com.eshwarakhilesh.holdfast.events.Event;
import com.eshwarakhilesh.holdfast.events.EventHandler;
import com.eshwarakhilesh.holdfast.events.EventLog;
import com.eshwarakhilesh.holdfast.events.EventRelay;

/** The same guarantees with a real Kafka broker in between, started by the test. */
@SpringBootTest(properties = "holdfast.event-transport=kafka")
@EmbeddedKafka(
    partitions = 6,
    topics = "holdfast.events",
    bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class KafkaTest {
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
  void eventsTravelThroughKafkaAndAreHandledOnce() throws Exception {
    for (int i = 0; i < 300; i++) {
      append("key-" + i);
    }
    append("poison");
    assertThat(relay.sendPending()).isEqualTo(301);
    waitUntil(301);
    db.sql("update outbox set sent_at = null").update();
    relay.sendPending();
    append("last");
    relay.sendPending();
    waitUntil(302);

    assertThat(recorder.seen).hasSize(301).doesNotHaveDuplicates().contains("last");
    assertThat(db.sql("select count(*) from failed_events").query(Integer.class).single())
        .isEqualTo(1);
  }

  /** Waits until this many events were either handled or set aside. */
  private void waitUntil(int count) throws InterruptedException {
    long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
    while (recorder.seen.size()
            + db.sql("select count(*) from failed_events").query(Integer.class).single()
        < count) {
      assertThat(System.nanoTime()).as("waiting for %d events", count).isLessThan(end);
      Thread.sleep(50);
    }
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
