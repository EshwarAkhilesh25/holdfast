package com.eshwarakhilesh.holdfast;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import com.eshwarakhilesh.holdfast.accounts.AccountService;
import com.eshwarakhilesh.holdfast.events.EventRelay;
import com.eshwarakhilesh.holdfast.live.LiveFeed;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Uses the running application over HTTP, like a browser with cookies would. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class HttpTest {
  private static final String PASSWORD = "long-enough";

  @Autowired private AccountService accounts;
  @Autowired private EventRelay relay;
  @Autowired private LiveFeed live;
  @Value("${local.server.port}") private int port;

  @Test
  void aCustomerBuysAndAnAdministratorShips() throws Exception {
    Browser admin = admin();
    String product = addProduct(admin, 3);
    Browser customer = customer();

    JsonNode order = customer.order(product, 2, "k1").expect(201);
    String path = "/api/orders/" + order.get("id").asString();
    assertThat(order.get("status").asString()).isEqualTo("HELD");
    assertThat(order.get("totalMinor").asLong()).isEqualTo(20_000);
    assertThat(customer.get("/api/products/" + product).expect(200).get("available").asInt())
        .isEqualTo(1);
    assertThat(customer.order(product, 2, "k1").expect(201).get("id")).isEqualTo(order.get("id"));

    JsonNode declined =
        customer.post(path + "/payment", Map.of("method", "declined-card")).expect(402);
    assertThat(declined.get("detail").asString()).contains("declined");
    customer.post(path + "/payment", Map.of("method", "card")).expect(200);
    customer.post(path + "/payment", Map.of("method", "card")).expect(409);

    admin.post("/api/admin/orders/" + order.get("id").asString() + "/parcels/BLR/shipment", null).expect(200);
    assertThat(customer.get(path).expect(200).get("status").asString()).isEqualTo("SHIPPED");
    JsonNode history = admin.get("/api/admin/products/" + product + "/movements").expect(200);
    assertThat(history.findValuesAsString("kind")).containsExactly("SHIPPED", "HELD", "RECEIVED");
    relay.sendPending();
    JsonNode room = admin.get("/api/admin/control-room").expect(200);
    assertThat(room.at("/totals/revenueMinor").asLong()).isGreaterThanOrEqualTo(20_000);
    assertThat(room.get("minutes").size()).isEqualTo(30);
    assertThat(room.get("bestsellers").findValuesAsString("id")).contains(product);
  }

  @Test
  void peopleOnlyReachWhatIsTheirs() throws Exception {
    String product = addProduct(admin(), 5);
    Browser owner = customer();
    String path =
        "/api/orders/" + owner.order(product, 1, "k").expect(201).get("id").asString();
    Browser other = customer();

    other.get(path).expect(404);
    other.post(path + "/payment", Map.of("method", "card")).expect(404);
    other.post(path + "/cancellation", null).expect(404);
    other.get("/api/admin/orders").expect(403);
    other.post("/api/admin/products", Map.of()).expect(403);
    new Browser().get("/api/orders").expect(401);
    new Browser().get("/api/admin/control-room").expect(401);
    assertThat(owner.get("/api/orders").expect(200).get("total").asInt()).isEqualTo(1);
    assertThat(other.get("/api/orders").expect(200).get("total").asInt()).isZero();
  }

  @Test
  void changesNeedTheAntiForgeryToken() throws Exception {
    Browser customer = customer();
    customer.sendToken = false;

    customer.post("/api/orders", Map.of("lines", List.of())).expect(403);
    customer.delete("/api/session").expect(403);
    customer.get("/api/session").expect(200);
  }

  @Test
  void signingInAndOut() throws Exception {
    Browser browser = customer();
    String email = browser.get("/api/session").expect(200).get("email").asString();
    String before = browser.cookie("JSESSIONID");
    browser
        .post("/api/session", Map.of("email", email.toUpperCase(), "password", PASSWORD))
        .expect(200);
    assertThat(browser.cookie("JSESSIONID")).isNotEqualTo(before);
    browser.delete("/api/session").expect(204);
    browser.get("/api/session").expect(401);

    Browser stranger = new Browser();
    JsonNode wrong =
        stranger.post("/api/session", Map.of("email", email, "password", "wrong")).expect(401);
    JsonNode unknown =
        stranger
            .post("/api/session", Map.of("email", "nobody@example.com", "password", "wrong"))
            .expect(401);
    assertThat(wrong.get("detail")).isEqualTo(unknown.get("detail"));
  }

  @Test
  void badInputIsExplained() throws Exception {
    Browser stranger = new Browser();
    JsonNode problem =
        stranger
            .post("/api/accounts", Map.of("email", "x", "name", " ", "password", "short"))
            .expect(422);
    assertThat(problem.get("fields").propertyNames())
        .containsExactlyInAnyOrder("email", "name", "password");
    stranger
        .post(
            "/api/accounts",
            Map.of("email", "a@example.com", "name", "A", "password", "é".repeat(40)))
        .expect(422);
    stranger.get("/api/products?size=1000").expect(400);
    stranger.get("/api/products/not-an-id").expect(400);
    stranger.get("/api/products/" + UUID.randomUUID()).expect(404);

    Browser customer = customer();
    customer.order(UUID.randomUUID().toString(), 1, "k").expect(404);
    customer.order(UUID.randomUUID().toString(), 0, "k").expect(422);
    customer
        .post(
            "/api/orders",
            Map.of(
                "city", "Pune",
                "lines", List.of(Map.of("productId", UUID.randomUUID(), "quantity", 1))))
        .expect(400); // no key
    String email = customer.get("/api/session").expect(200).get("email").asString();
    stranger
        .post("/api/accounts", Map.of("email", email, "name", "A", "password", PASSWORD))
        .expect(409);
  }

  @Test
  void passwordGuessingIsStopped() throws Exception {
    Browser stranger = new Browser();
    Map<String, String> guess =
        Map.of("email", UUID.randomUUID() + "@example.com", "password", "wrong");
    for (int i = 0; i < 5; i++) {
      stranger.post("/api/session", guess).expect(401);
    }
    stranger.post("/api/session", guess).expect(429);
  }

  @Test
  void openPagesLearnAboutStockAndOnlyAdministratorsAboutOrders() throws Exception {
    Browser admin = admin();
    String product = addProduct(admin, 5);
    relay.sendPending();
    live.flush();
    try (Stream shop = new Browser().listen("/api/live");
        Stream room = admin.listen("/api/admin/live")) {
      customer().order(product, 2, "k").expect(201);
      relay.sendPending();
      live.flush();

      String seen = shop.until("event:stock");
      assertThat(seen + shop.next()).contains(product).contains("\"available\":3");
      assertThat(room.until("event:events") + room.next()).contains("order.placed");
      assertThat(shop.all.toString()).doesNotContain("order.placed");
    }
    customer().get("/api/admin/live").expect(403);
  }

  @Test
  void onlyAdministratorsReadMetrics() throws Exception {
    assertThat(admin().raw("/actuator/prometheus").body()).contains("holdfast_orders_placed");
    customer().get("/actuator/prometheus").expect(403);
  }

  @Test
  void theShopCanBeFiltered() throws Exception {
    Browser admin = admin();
    String full = addProduct(admin, 1);
    JsonNode found =
        admin
            .get("/api/products?category=Lighting&inStock=true&sort=CHEAPEST&size=100")
            .expect(200);
    assertThat(found.get("items").findValuesAsString("id")).contains(full);
    assertThat(admin.get("/api/categories").expect(200).toString()).contains("Lighting");
    admin.get("/api/products?sort=nonsense").expect(400);
    assertThat(admin.get("/api/places").expect(200).at("/days/Mumbai/BOM").asInt()).isEqualTo(1);
  }

  @Test
  void simulationsAreOffUnlessSwitchedOn() throws Exception {
    Browser admin = admin();
    String product = addProduct(admin, 1);
    admin.post("/api/admin/flash-sale", Map.of("productId", product, "buyers", 10)).expect(403);
  }

  @Test
  void searchTreatsSpecialCharactersAsText() throws Exception {
    addProduct(admin(), 1);
    assertThat(new Browser().get("/api/products?search=%25").expect(200).get("total").asInt())
        .isZero();
  }

  @Test
  void shopPageDocumentationAndHealthArePublic() throws Exception {
    Browser stranger = new Browser();
    assertThat(stranger.raw("/").statusCode()).isEqualTo(200);
    stranger.get("/v3/api-docs").expect(200);
    assertThat(stranger.get("/actuator/health").expect(200).get("status").asString())
        .isEqualTo("UP");
    stranger.get("/actuator/env").expect(401);
  }

  private Browser customer() throws Exception {
    Browser browser = new Browser();
    browser
        .post(
            "/api/accounts",
            Map.of("email", UUID.randomUUID() + "@example.com", "name", "Asha", "password", PASSWORD))
        .expect(201);
    return browser;
  }

  private Browser admin() throws Exception {
    String email = UUID.randomUUID() + "@example.com";
    accounts.registerAdmin(email, "Ravi", PASSWORD);
    Browser browser = new Browser();
    browser.post("/api/session", Map.of("email", email, "password", PASSWORD)).expect(200);
    return browser;
  }

  private static String addProduct(Browser admin, int quantity) throws Exception {
    String id =
        admin
        .post(
            "/api/admin/products",
            Map.of(
                "sku", UUID.randomUUID().toString().substring(0, 20),
                "name", "Lamp",
                "description", "",
                "category", "Lighting",
                "priceMinor", 10_000))
        .expect(201)
        .get("id")
        .asString();
    admin
        .post(
            "/api/admin/products/" + id + "/stock",
            Map.of("warehouse", "BLR", "difference", quantity, "note", "Delivery"))
        .expect(200);
    return id;
  }

  private class Browser {
    private final CookieManager cookies = new CookieManager();
    private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
    boolean sendToken = true;

    Answer get(String path) throws Exception {
      return new Answer(raw(path));
    }

    HttpResponse<String> raw(String path) throws Exception {
      return client.send(
          HttpRequest.newBuilder(uri(path)).build(), HttpResponse.BodyHandlers.ofString());
    }

    Stream listen(String path) throws Exception {
      Stream stream =
          new Stream(
              client
                  .send(
                      HttpRequest.newBuilder(uri(path)).build(),
                      HttpResponse.BodyHandlers.ofInputStream())
                  .body());
      stream.until("event:ready");
      return stream;
    }

    Answer post(String path, Object body) throws Exception {
      return send("POST", path, body, null);
    }

    Answer delete(String path) throws Exception {
      return send("DELETE", path, null, null);
    }

    Answer order(String product, int quantity, String key) throws Exception {
      return send(
          "POST",
          "/api/orders",
          Map.of(
              "city", "Pune",
              "lines", List.of(Map.of("productId", product, "quantity", quantity))),
          key);
    }

    private Answer send(String method, String path, Object body, String key) throws Exception {
      if (cookie("XSRF-TOKEN") == null) {
        raw("/api/products");
      }
      HttpRequest.Builder request =
          HttpRequest.newBuilder(uri(path))
              .header("Content-Type", "application/json")
              .method(
                  method,
                  body == null
                      ? HttpRequest.BodyPublishers.noBody()
                      : HttpRequest.BodyPublishers.ofString(
                          JsonMapper.shared().writeValueAsString(body)));
      if (sendToken && cookie("XSRF-TOKEN") != null) {
        request.header("X-XSRF-TOKEN", cookie("XSRF-TOKEN"));
      }
      if (key != null) {
        request.header("Idempotency-Key", key);
      }
      return new Answer(client.send(request.build(), HttpResponse.BodyHandlers.ofString()));
    }

    String cookie(String name) {
      return cookies.getCookieStore().getCookies().stream()
          .filter(cookie -> cookie.getName().equals(name))
          .map(HttpCookie::getValue)
          .findFirst()
          .orElse(null);
    }

    private URI uri(String path) {
      return URI.create("http://localhost:" + port + path);
    }
  }

  /** Reads a live connection line by line. */
  private static class Stream implements AutoCloseable {
    private final java.io.BufferedReader reader;
    final StringBuilder all = new StringBuilder();

    Stream(java.io.InputStream input) {
      reader = new java.io.BufferedReader(new java.io.InputStreamReader(input));
    }

    String next() throws IOException {
      String line = reader.readLine();
      all.append(line).append('\n');
      return line;
    }

    String until(String start) throws IOException {
      String line = next();
      while (!line.startsWith(start)) {
        line = next();
      }
      return line;
    }

    @Override
    public void close() throws IOException {
      reader.close();
    }
  }

  private record Answer(HttpResponse<String> response) {
    JsonNode expect(int status) throws IOException {
      assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
      return response.body().isEmpty() ? null : JsonMapper.shared().readTree(response.body());
    }
  }
}
