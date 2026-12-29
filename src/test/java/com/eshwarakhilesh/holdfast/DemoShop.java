package com.eshwarakhilesh.holdfast;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import com.eshwarakhilesh.holdfast.accounts.AccountService;
import com.eshwarakhilesh.holdfast.orders.OrderService;
import com.eshwarakhilesh.holdfast.orders.OrderService.Item;
import com.eshwarakhilesh.holdfast.payments.PaymentService;
import com.eshwarakhilesh.holdfast.stock.Product;
import com.eshwarakhilesh.holdfast.stock.StockService;

/**
 * The whole shop on your own machine, with nothing installed but a JDK: {@code ./gradlew
 * bootTestRun}, or run-demo.bat on Windows. Its database is temporary and starts fresh every time.
 *
 * <p>It lives with the tests, so none of it can end up in the released JAR.
 */
public class DemoShop {
  private static final String PASSWORD = "demo-password";

  public static void main(String[] args) throws Exception {
    System.setProperty("holdfast.jobs-enabled", "true");
    System.setProperty("holdfast.job-interval", "1s");
    System.setProperty("holdfast.hold-time", Duration.ofMinutes(3).toString());
    System.setProperty("server.address", "127.0.0.1");
    System.setProperty("server.port", System.getProperty("server.port", "8090"));
    ApplicationContext context =
        SpringApplication.from(HoldfastApplication::main).run(args).getApplicationContext();
    fillShelves(context);

    String url = "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
    System.out.printf(
        "%n  Holdfast is running at %s%n  Customer:      asha@example.com%n"
            + "  Administrator: ravi@example.com%n  Password:      %s%n%n",
        url, PASSWORD);
    if (System.getProperty("os.name").startsWith("Windows")) {
      new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
    }
  }

  private static void fillShelves(ApplicationContext context) {
    AccountService accounts = context.getBean(AccountService.class);
    StockService stock = context.getBean(StockService.class);
    OrderService orders = context.getBean(OrderService.class);
    var asha = accounts.register("asha@example.com", "Asha", PASSWORD);
    accounts.registerAdmin("ravi@example.com", "Ravi", PASSWORD);

    Product drill = add(stock, "DR-18", "Cordless drill 18 V", "Two batteries and a case.", 5_499, 12);
    Product tape = add(stock, "TP-05", "Tape measure 5 m", "Locks at any length.", 249, 40);
    add(stock, "HM-16", "Claw hammer 16 oz", "Steel head, ash handle.", 599, 18);
    add(stock, "LV-60", "Spirit level 60 cm", "Three vials, magnetic edge.", 899, 7);
    add(stock, "WR-12", "Combination spanner set", "Twelve sizes, 8 to 19 mm.", 1_299, 9);
    add(stock, "SW-22", "Hand saw 22 in", "Hardened teeth, soft grip.", 749, 0);
    Product gloves = add(stock, "GL-L", "Work gloves, large", "Nitrile palm, washable.", 199, 60);
    Product light = add(stock, "LT-HD", "Head torch", "300 lumens, charges by USB-C.", 999, 3);

    var toShip =
        orders.place(asha, "demo-1", List.of(new Item(drill.id(), 1), new Item(gloves.id(), 2)));
    context.getBean(PaymentService.class).pay(toShip.id(), "card");
    orders.place(asha, "demo-2", List.of(new Item(light.id(), 1), new Item(tape.id(), 1)));
  }

  private static Product add(
      StockService stock, String sku, String name, String description, long rupees, int quantity) {
    return stock.add(sku, name, description, rupees * 100, quantity);
  }
}
