package com.eshwarakhilesh.holdfast.events;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs every handler exactly once per event, although events may be delivered several times.
 *
 * <p>A batch is handled in one transaction. If that fails, its events are tried one by one, and
 * one that keeps failing is set aside in failed_events so that it cannot block the others.
 */
@Component
class HandlerRunner {
  private static final Logger log = LoggerFactory.getLogger(HandlerRunner.class);
  private static final int TRIES = 3;

  private final List<EventHandler> handlers;
  private final JdbcClient db;
  private final JsonMapper json;
  private final TransactionTemplate transaction;

  HandlerRunner(
      List<EventHandler> handlers,
      JdbcClient db,
      JsonMapper json,
      PlatformTransactionManager transactions) {
    this.handlers = handlers;
    this.db = db;
    this.json = json;
    this.transaction = new TransactionTemplate(transactions);
    this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  void run(List<Event> events) {
    for (EventHandler handler : handlers) {
      try {
        handleOnce(handler, events);
      } catch (RuntimeException e) {
        log.warn("{} failed on a batch, trying its events one by one", handler.name(), e);
        events.forEach(event -> handleAlone(handler, event));
      }
    }
  }

  private void handleOnce(EventHandler handler, List<Event> events) {
    transaction.executeWithoutResult(
        status -> {
          Set<Long> fresh =
              new HashSet<>(
                  db.sql(
                          """
                          insert into handled_events (handler, event_id)
                          select :handler, id from unnest(:ids::bigint[]) as id
                          on conflict do nothing returning event_id
                          """)
                      .param("handler", handler.name())
                      .param("ids", events.stream().map(Event::id).toArray(Long[]::new))
                      .query(Long.class)
                      .list());
          List<Event> todo = events.stream().filter(event -> fresh.remove(event.id())).toList();
          if (!todo.isEmpty()) {
            handler.handle(todo);
          }
        });
  }

  private void handleAlone(EventHandler handler, Event event) {
    for (int attempt = 1; ; attempt++) {
      try {
        handleOnce(handler, List.of(event));
        return;
      } catch (RuntimeException e) {
        if (attempt < TRIES) {
          continue;
        }
        log.error("{} gave up on event {}", handler.name(), event.id(), e);
        db.sql(
                """
                insert into failed_events (handler, event_id, event, error)
                values (:handler, :id, :event, :error) on conflict do nothing
                """)
            .param("handler", handler.name())
            .param("id", event.id())
            .param("event", json.writeValueAsString(event))
            .param("error", String.valueOf(e.getMessage()))
            .update();
        return;
      }
    }
  }
}
