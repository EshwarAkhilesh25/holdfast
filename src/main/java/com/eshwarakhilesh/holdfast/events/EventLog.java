package com.eshwarakhilesh.holdfast.events;

import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes events next to the change that caused them, in the same transaction. Sending them to a
 * broker directly could announce an order that was then rolled back, or lose one that was not.
 */
@Component
public class EventLog {
  private final JdbcClient db;
  private final JsonMapper json;

  EventLog(JdbcClient db, JsonMapper json) {
    this.db = db;
    this.json = json;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void append(String type, Object key, Map<String, ?> data) {
    db.sql("insert into outbox (type, key, data) values (:type, :key, :data::jsonb)")
        .param("type", type)
        .param("key", key.toString())
        .param("data", json.writeValueAsString(data))
        .update();
  }
}
