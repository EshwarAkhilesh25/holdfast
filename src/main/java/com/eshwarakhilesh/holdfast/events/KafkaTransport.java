package com.eshwarakhilesh.holdfast.events;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import com.eshwarakhilesh.holdfast.live.LiveFeed;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends events through Kafka and receives them in two ways. The handlers share one consumer group,
 * so each event is handled by one server. The live feed uses a group of its own per server, because
 * every server has to tell the browsers connected to it.
 */
@Configuration
@ConditionalOnProperty(name = "holdfast.event-transport", havingValue = "kafka")
class KafkaTransport implements EventTransport {
  static final String TOPIC = "holdfast.events";

  private final KafkaTemplate<String, String> kafka;
  private final JsonMapper json;
  private final HandlerRunner handlers;
  private final LiveFeed live;

  KafkaTransport(
      KafkaTemplate<String, String> kafka,
      JsonMapper json,
      HandlerRunner handlers,
      LiveFeed live) {
    this.kafka = kafka;
    this.json = json;
    this.handlers = handlers;
    this.live = live;
  }

  @Bean
  static NewTopic eventTopic() {
    return TopicBuilder.name(TOPIC).partitions(6).build();
  }

  /** The key keeps all events of one order, or one product, in sequence. */
  @Override
  public void deliver(List<Event> events) {
    CompletableFuture<?>[] sent =
        events.stream()
            .map(event -> kafka.send(TOPIC, event.key(), json.writeValueAsString(event)))
            .toArray(CompletableFuture[]::new);
    CompletableFuture.allOf(sent).orTimeout(10, TimeUnit.SECONDS).join();
  }

  @KafkaListener(
      topics = TOPIC,
      groupId = "holdfast-handlers",
      properties = "auto.offset.reset=earliest")
  void handle(List<String> messages) {
    handlers.run(read(messages));
  }

  @KafkaListener(
      topics = TOPIC,
      groupId = "holdfast-live-#{T(java.util.UUID).randomUUID()}",
      properties = "auto.offset.reset=latest")
  void show(List<String> messages) {
    live.accept(read(messages));
  }

  private List<Event> read(List<String> messages) {
    return messages.stream().map(message -> json.readValue(message, Event.class)).toList();
  }
}
