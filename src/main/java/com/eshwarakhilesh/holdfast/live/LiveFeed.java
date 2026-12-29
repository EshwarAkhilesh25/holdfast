package com.eshwarakhilesh.holdfast.live;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.eshwarakhilesh.holdfast.events.Event;
import com.eshwarakhilesh.holdfast.shared.ShopException;

/**
 * Keeps open browser pages up to date with server-sent events.
 *
 * <p>Changes are collected and sent a few times per second. During a flash sale a product can
 * change a thousand times per second, and nobody needs to receive every step.
 */
@Component
public class LiveFeed {
  private static final int MAX_CONNECTIONS = 2_000;
  private static final int RECENT = 30;
  private static final long LIFETIME = 10 * 60 * 1000;

  private record Message(String name, Object data) {}

  private record Level(UUID id, int available, int held) {}

  private final JdbcClient db;
  private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
  private final Set<UUID> changedProducts = new HashSet<>();
  private final Deque<Event> recent = new ArrayDeque<>();

  LiveFeed(JdbcClient db) {
    this.db = db;
  }

  /** {@code everything} is for administrators; others only learn how much stock is left. */
  public SseEmitter connect(boolean everything) {
    if (connections.size() >= MAX_CONNECTIONS) {
      throw new ShopException(HttpStatus.SERVICE_UNAVAILABLE, "Too many live connections");
    }
    Connection connection = new Connection(everything);
    connections.add(connection);
    connection.send(new Message("ready", Map.of()));
    Thread.startVirtualThread(connection);
    return connection.emitter;
  }

  public void accept(List<Event> events) {
    synchronized (this) {
      for (Event event : events) {
        if (event.type().equals("stock.changed")) {
          changedProducts.add(UUID.fromString(event.key()));
        } else {
          recent.addLast(event);
          if (recent.size() > RECENT) {
            recent.removeFirst();
          }
        }
      }
    }
  }

  public void flush() {
    Collection<UUID> products;
    List<Event> events;
    synchronized (this) {
      products = List.copyOf(changedProducts);
      events = new ArrayList<>(recent);
      changedProducts.clear();
      recent.clear();
    }
    if (connections.isEmpty()) {
      return;
    }
    if (!products.isEmpty()) {
      List<Level> levels =
          db.sql(
                  """
                  select product_id as id, sum(on_hand - held)::int as available,
                    sum(held)::int as held
                  from stock where product_id in (:ids) group by product_id
                  """)
              .param("ids", products)
              .query(Level.class)
              .list();
      connections.forEach(connection -> connection.send(new Message("stock", levels)));
    }
    if (!events.isEmpty()) {
      toAdministrators("events", events);
    }
  }

  public void toAdministrators(String name, Object data) {
    connections.stream()
        .filter(connection -> connection.everything)
        .forEach(connection -> connection.send(new Message(name, data)));
  }

  /** A slow browser fills its own queue and is disconnected. It never holds up the others. */
  private class Connection implements Runnable {
    private final SseEmitter emitter = new SseEmitter(LIFETIME);
    private final BlockingQueue<Message> queue = new ArrayBlockingQueue<>(100);
    private final boolean everything;
    private volatile Thread thread;
    private volatile boolean closed;

    Connection(boolean everything) {
      this.everything = everything;
      emitter.onCompletion(this::close);
      emitter.onTimeout(this::close);
      emitter.onError(error -> close());
    }

    void send(Message message) {
      if (!queue.offer(message)) {
        close();
      }
    }

    @Override
    public void run() {
      thread = Thread.currentThread();
      try {
        while (!closed) {
          Message message = queue.poll(20, java.util.concurrent.TimeUnit.SECONDS);
          emitter.send(
              message == null
                  ? SseEmitter.event().comment("still here")
                  : SseEmitter.event().name(message.name()).data(message.data()));
        }
      } catch (Exception e) {
        // The browser went away. It reconnects by itself if the page is still open.
      } finally {
        close();
        emitter.complete();
      }
    }

    private void close() {
      closed = true;
      connections.remove(this);
      Thread sender = thread;
      if (sender != null) {
        sender.interrupt();
      }
    }
  }
}
