package com.eshwarakhilesh.holdfast.events;

import java.util.List;

/** Reacts to events. Each event is handled once, in the transaction that records it as handled. */
public interface EventHandler {
  String name();

  void handle(List<Event> events);
}
