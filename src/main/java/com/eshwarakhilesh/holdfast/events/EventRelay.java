package com.eshwarakhilesh.holdfast.events;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends the events in the outbox, oldest first. If sending fails they stay in the outbox, so every
 * event arrives at least once.
 */
@Component
public class EventRelay {
  private static final int BATCH = 500;
  private static final long LOCK = 7_402_118;

  private final JdbcClient db;
  private final JsonMapper json;
  private final EventTransport transport;
  private final TransactionTemplate transaction;
  private final AtomicLong waiting = new AtomicLong();

  EventRelay(
      JdbcClient db,
      JsonMapper json,
      EventTransport transport,
      PlatformTransactionManager transactions,
      MeterRegistry metrics) {
    this.db = db;
    this.json = json;
    this.transport = transport;
    this.transaction = new TransactionTemplate(transactions);
    Gauge.builder("holdfast.events.waiting", waiting, AtomicLong::get)
        .description("Events in the last batch that was picked up")
        .register(metrics);
  }

  public int sendPending() {
    int total = 0;
    int sent;
    do {
      sent = transaction.execute(status -> sendBatch());
      total += sent;
    } while (sent == BATCH);
    return total;
  }

  private int sendBatch() {
    // One sender at a time across all servers. Two would mix up the order of events.
    boolean mine =
        db.sql("select pg_try_advisory_xact_lock(:lock)")
            .param("lock", LOCK)
            .query(Boolean.class)
            .single();
    if (!mine) {
      return 0;
    }
    List<Event> events =
        db.sql(
                """
                select id, type, key, data::text as data, created_at from outbox
                where sent_at is null order by id limit :limit
                """)
            .param("limit", BATCH)
            .query(
                (row, n) ->
                    new Event(
                        row.getLong("id"),
                        row.getString("type"),
                        row.getString("key"),
                        json.readValue(
                            row.getString("data"), new TypeReference<Map<String, Object>>() {}),
                        row.getObject("created_at", OffsetDateTime.class)))
            .list();
    waiting.set(events.size());
    if (events.isEmpty()) {
      return 0;
    }
    transport.deliver(events);
    db.sql("update outbox set sent_at = now() where id in (:ids)")
        .param("ids", events.stream().map(Event::id).toList())
        .update();
    return events.size();
  }

  public void deleteOld() {
    db.sql("delete from outbox where sent_at < now() - interval '7 days'").update();
    // Kept longer than any event can still be on its way.
    db.sql("delete from handled_events where handled_at < now() - interval '14 days'").update();
  }
}
