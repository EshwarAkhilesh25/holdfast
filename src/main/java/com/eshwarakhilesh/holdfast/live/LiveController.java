package com.eshwarakhilesh.holdfast.live;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class LiveController {
  private final LiveFeed feed;

  LiveController(LiveFeed feed) {
    this.feed = feed;
  }

  @GetMapping(path = "/api/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter stock() {
    return feed.connect(false);
  }

  @GetMapping(path = "/api/admin/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter everything() {
    return feed.connect(true);
  }
}
