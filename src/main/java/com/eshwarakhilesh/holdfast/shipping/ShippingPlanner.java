package com.eshwarakhilesh.holdfast.shipping;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Decides which warehouses send an order: as few parcels as possible, and among equally few, the
 * shortest total distance.
 *
 * <p>It tries every combination of warehouses, best first. That is exact, and with n warehouses
 * there are only 2^n combinations: 32 for five, about a thousand for ten.
 */
public final class ShippingPlanner {
  public record Shelf(UUID productId, String warehouse, int available) {}

  public record Pick(UUID productId, String warehouse, int quantity) {}

  private ShippingPlanner() {}

  /** Empty if all warehouses together do not have enough. {@code distances} is in km. */
  public static Optional<List<Pick>> plan(
      Map<UUID, Integer> wanted, List<Shelf> shelves, Map<String, Double> distances) {
    List<String> warehouses =
        distances.entrySet().stream()
            .sorted(Map.Entry.comparingByValue())
            .map(Map.Entry::getKey)
            .toList();
    return IntStream.range(1, 1 << warehouses.size())
        .boxed()
        .sorted(
            Comparator.<Integer>comparingInt(Integer::bitCount)
                .thenComparingDouble(set -> totalDistance(set, warehouses, distances)))
        .map(set -> chosen(set, warehouses))
        .filter(set -> covers(set, wanted, shelves))
        .findFirst()
        .map(set -> pick(set, wanted, shelves));
  }

  private static double totalDistance(
      int set, List<String> warehouses, Map<String, Double> distances) {
    return chosen(set, warehouses).stream().mapToDouble(distances::get).sum();
  }

  private static List<String> chosen(int set, List<String> warehouses) {
    return IntStream.range(0, warehouses.size())
        .filter(i -> (set & 1 << i) != 0)
        .mapToObj(warehouses::get)
        .toList();
  }

  private static boolean covers(
      List<String> set, Map<UUID, Integer> wanted, List<Shelf> shelves) {
    return wanted.entrySet().stream()
        .allMatch(
            entry ->
                shelves.stream()
                        .filter(shelf -> shelf.productId().equals(entry.getKey()))
                        .filter(shelf -> set.contains(shelf.warehouse()))
                        .mapToLong(Shelf::available)
                        .sum()
                    >= entry.getValue());
  }

  /** Takes as much as possible from the nearest warehouse first. */
  private static List<Pick> pick(
      List<String> set, Map<UUID, Integer> wanted, List<Shelf> shelves) {
    List<Pick> picks = new ArrayList<>();
    wanted.forEach(
        (productId, quantity) -> {
          int missing = quantity;
          for (String warehouse : set) {
            int available =
                shelves.stream()
                    .filter(shelf -> shelf.productId().equals(productId))
                    .filter(shelf -> shelf.warehouse().equals(warehouse))
                    .mapToInt(Shelf::available)
                    .sum();
            int taken = Math.min(missing, available);
            if (taken > 0) {
              picks.add(new Pick(productId, warehouse, taken));
              missing -= taken;
            }
          }
        });
    return picks;
  }
}
