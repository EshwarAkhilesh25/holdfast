package com.eshwarakhilesh.holdfast.shipping;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import com.eshwarakhilesh.holdfast.shared.ShopException;

/** Where things are and how far apart. Loaded once, because it only changes with a migration. */
@Component
public class Places {
  private static final double EARTH_RADIUS_KM = 6371;
  private static final double KM_PER_DAY = 650;

  public record City(String name, double lat, double lon) {}

  public record Warehouse(String code, String city, double lat, double lon) {}

  private final List<City> cities;
  private final List<Warehouse> warehouses;
  private final Map<String, Map<String, Double>> kilometres = new HashMap<>();

  Places(JdbcClient db) {
    cities = db.sql("select name, lat, lon from cities order by name").query(City.class).list();
    warehouses =
        db.sql(
                """
                select w.code, w.city, c.lat, c.lon from warehouses w
                join cities c on c.name = w.city order by w.code
                """)
            .query(Warehouse.class)
            .list();
    for (City city : cities) {
      kilometres.put(
          city.name(),
          warehouses.stream()
              .collect(Collectors.toMap(Warehouse::code, warehouse -> distance(city, warehouse))));
    }
  }

  public List<City> cities() {
    return cities;
  }

  public List<Warehouse> warehouses() {
    return warehouses;
  }

  /** Warehouse codes and distances in km, nearest first. */
  public LinkedHashMap<String, Double> nearest(String city) {
    Map<String, Double> distances = kilometres.get(city);
    if (distances == null) {
      throw new ShopException(HttpStatus.UNPROCESSABLE_CONTENT, "We don't deliver to " + city);
    }
    return distances.entrySet().stream()
        .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.naturalOrder()))
        .collect(
            Collectors.toMap(
                Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
  }

  public int deliveryDays(String warehouse, String city) {
    return 1 + (int) Math.ceil(kilometres.get(city).get(warehouse) / KM_PER_DAY);
  }

  /** Great-circle distance (haversine formula). */
  private static double distance(City a, Warehouse b) {
    double dLat = Math.toRadians(b.lat() - a.lat());
    double dLon = Math.toRadians(b.lon() - a.lon());
    double h =
        Math.pow(Math.sin(dLat / 2), 2)
            + Math.cos(Math.toRadians(a.lat()))
                * Math.cos(Math.toRadians(b.lat()))
                * Math.pow(Math.sin(dLon / 2), 2);
    return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(h));
  }
}
