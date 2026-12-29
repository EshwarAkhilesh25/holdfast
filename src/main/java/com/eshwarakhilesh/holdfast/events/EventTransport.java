package com.eshwarakhilesh.holdfast.events;

import java.util.List;

/** Carries events to their handlers. Must not return before they are safely handed over. */
interface EventTransport {
  void deliver(List<Event> events);
}
