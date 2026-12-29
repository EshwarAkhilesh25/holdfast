package com.eshwarakhilesh.holdfast.events;

import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import com.eshwarakhilesh.holdfast.live.LiveFeed;

/** Hands events over inside this application. Enough for one server. */
@Component
@ConditionalOnProperty(name = "holdfast.event-transport", havingValue = "local")
class LocalTransport implements EventTransport {
  private final HandlerRunner handlers;
  private final LiveFeed live;

  LocalTransport(HandlerRunner handlers, LiveFeed live) {
    this.handlers = handlers;
    this.live = live;
  }

  @Override
  public void deliver(List<Event> events) {
    handlers.run(events);
    live.accept(events);
  }
}
