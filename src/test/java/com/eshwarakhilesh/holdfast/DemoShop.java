package com.eshwarakhilesh.holdfast;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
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
    System.setProperty("holdfast.simulations-enabled", "true");
    System.setProperty("server.address", "127.0.0.1");
    System.setProperty("server.port", String.valueOf(freePort()));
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

  /** 8090, or any free port if something else is already using it. */
  private static int freePort() throws IOException {
    for (int port : new int[] {8090, 0}) {
      try (ServerSocket socket = new ServerSocket(port)) {
        return socket.getLocalPort();
      } catch (IOException e) {
        if (port == 0) {
          throw e;
        }
      }
    }
    throw new IllegalStateException("unreachable");
  }

  private static void fillShelves(ApplicationContext context) {
    AccountService accounts = context.getBean(AccountService.class);
    StockService stock = context.getBean(StockService.class);
    OrderService orders = context.getBean(OrderService.class);
    PaymentService payments = context.getBean(PaymentService.class);
    var asha = accounts.register("asha@example.com", "Asha", PASSWORD);
    accounts.registerAdmin("ravi@example.com", "Ravi", PASSWORD);

    // SKU, name, description, category, rupees, then the stock in BLR, BOM, DEL, CCU and HYD.
    Object[][] catalogue = {
      {"DR-18", "Cordless drill 18 V", "Two batteries, charger and case.", "Power tools", 5499, 14, 9, 11, 0, 6},
      {"SD-05", "Random orbit sander", "125 mm pad with dust bag.", "Power tools", 3299, 4, 6, 0, 3, 5},
      {"JG-65", "Jigsaw 650 W", "Cuts wood up to 65 mm.", "Power tools", 2899, 0, 7, 5, 2, 0},
      {"HM-16", "Claw hammer 16 oz", "Steel head, ash handle.", "Hand tools", 599, 30, 22, 41, 18, 25},
      {"SW-22", "Hand saw 22 in", "Hardened teeth, soft grip.", "Hand tools", 749, 12, 0, 8, 9, 0},
      {"WR-12", "Combination spanner", "Drop-forged, 12 mm.", "Hand tools", 249, 60, 44, 52, 31, 38},
      {"SC-06", "Screwdriver, cross 2", "Magnetic tip.", "Hand tools", 179, 75, 60, 80, 42, 55},
      {"PL-08", "Combination pliers 8 in", "Insulated to 1000 V.", "Hand tools", 449, 25, 19, 0, 14, 21},
      {"LV-60", "Spirit level 60 cm", "Three vials, magnetic edge.", "Measuring", 899, 8, 5, 12, 0, 7},
      {"TP-05", "Tape measure 5 m", "Locks at any length.", "Measuring", 249, 90, 70, 85, 66, 40},
      {"HL-YL", "Safety helmet", "Six-point suspension.", "Safety", 399, 35, 28, 44, 20, 30},
      {"GL-LG", "Work gloves, large", "Nitrile palm, washable.", "Safety", 199, 120, 95, 130, 80, 70},
      {"GG-CL", "Safety goggles", "Anti-fog, fit over glasses.", "Safety", 299, 3, 2, 4, 0, 1},
      {"TC-LD", "LED torch", "900 lumens, charges by USB-C.", "Lighting", 1199, 40, 60, 50, 20, 30},
      {"PB-18", "Paint brush 2 in", "Natural bristles.", "Painting", 149, 55, 48, 60, 37, 41},
      {"RL-09", "Paint roller 9 in", "With tray and spare sleeve.", "Painting", 449, 0, 0, 0, 0, 0},
    };
    String[] warehouses = {"BLR", "BOM", "DEL", "CCU", "HYD"};
    List<Product> products = new ArrayList<>();
    for (Object[] row : catalogue) {
      Product product =
          stock.add(
              (String) row[0],
              (String) row[1],
              (String) row[2],
              (String) row[3],
              (int) row[4] * 100L);
      for (int i = 0; i < warehouses.length; i++) {
        if ((int) row[5 + i] > 0) {
          stock.change(product.id(), warehouses[i], (int) row[5 + i], "First delivery");
        }
      }
      products.add(product);
    }

    String[] cities = {"Pune", "Chennai", "Jaipur", "Kochi", "Lucknow", "Guwahati", "Nagpur", "Patna"};
    for (int i = 0; i < cities.length; i++) {
      var order =
          orders.place(
              asha,
              "demo-" + i,
              cities[i],
              List.of(
                  new Item(products.get(i * 5 % 14).id(), 1 + i % 3),
                  new Item(products.get((i * 3 + 2) % 14).id(), 1)));
      if (i > 0) {
        payments.pay(order.id(), "card");
      }
      if (i > 5) {
        order.parcels().forEach(parcel -> orders.ship(order.id(), parcel.warehouse()));
      }
    }
  }
}
