package com.eshwarakhilesh.holdfast;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import com.eshwarakhilesh.holdfast.shipping.ShippingPlanner;
import com.eshwarakhilesh.holdfast.shipping.ShippingPlanner.Pick;
import com.eshwarakhilesh.holdfast.shipping.ShippingPlanner.Shelf;

class ShippingPlannerTest {
  private static final UUID DRILL = new UUID(0, 1);
  private static final UUID SAW = new UUID(0, 2);
  private static final Map<String, Double> DISTANCES = Map.of("NEAR", 10., "MID", 50., "FAR", 90.);

  @Test
  void oneFarParcelBeatsTwoNearOnes() {
    List<Shelf> shelves =
        List.of(
            new Shelf(DRILL, "NEAR", 1),
            new Shelf(SAW, "MID", 1),
            new Shelf(DRILL, "FAR", 1),
            new Shelf(SAW, "FAR", 1));

    assertThat(plan(Map.of(DRILL, 1, SAW, 1), shelves))
        .hasValueSatisfying(
            picks -> assertThat(picks).extracting(Pick::warehouse).containsOnly("FAR"));
  }

  @Test
  void amongEquallyFewParcelsTheNearestWins() {
    List<Shelf> shelves =
        List.of(new Shelf(DRILL, "FAR", 9), new Shelf(DRILL, "MID", 9), new Shelf(SAW, "NEAR", 9));

    assertThat(plan(Map.of(DRILL, 2), shelves)).contains(List.of(new Pick(DRILL, "MID", 2)));
  }

  @Test
  void tooLittleStockGivesNoPlan() {
    assertThat(plan(Map.of(DRILL, 3), List.of(new Shelf(DRILL, "NEAR", 2)))).isEmpty();
  }

  /** Random situations: whatever the plan is, it must be complete, possible and minimal. */
  @Test
  void everyPlanIsValid() {
    Random random = new Random(42);
    for (int round = 0; round < 2_000; round++) {
      Map<String, Double> distances = new LinkedHashMap<>();
      List<Shelf> shelves = new ArrayList<>();
      for (int w = 0; w < 5; w++) {
        distances.put("W" + w, random.nextDouble() * 1000);
        shelves.add(new Shelf(DRILL, "W" + w, random.nextInt(4)));
        shelves.add(new Shelf(SAW, "W" + w, random.nextInt(4)));
      }
      Map<UUID, Integer> wanted = Map.of(DRILL, 1 + random.nextInt(9), SAW, 1 + random.nextInt(9));

      Optional<List<Pick>> plan = ShippingPlanner.plan(wanted, shelves, distances);

      Map<UUID, Integer> available =
          shelves.stream()
              .collect(
                  Collectors.groupingBy(
                      Shelf::productId, Collectors.summingInt(Shelf::available)));
      boolean possible =
          wanted.entrySet().stream().allMatch(e -> available.get(e.getKey()) >= e.getValue());
      assertThat(plan.isPresent()).isEqualTo(possible);
      plan.ifPresent(
          picks -> {
            assertThat(
                    picks.stream()
                        .collect(
                            Collectors.groupingBy(
                                Pick::productId, Collectors.summingInt(Pick::quantity))))
                .isEqualTo(wanted);
            for (Pick pick : picks) {
              assertThat(shelves)
                  .anyMatch(
                      shelf ->
                          shelf.productId().equals(pick.productId())
                              && shelf.warehouse().equals(pick.warehouse())
                              && shelf.available() >= pick.quantity());
            }
            // Leaving out any one of the warehouses must make the order impossible.
            List<String> used = picks.stream().map(Pick::warehouse).distinct().toList();
            for (String left : used) {
              List<Shelf> fewer =
                  shelves.stream()
                      .filter(s -> used.contains(s.warehouse()) && !s.warehouse().equals(left))
                      .toList();
              assertThat(ShippingPlanner.plan(wanted, fewer, distances)).isEmpty();
            }
          });
    }
  }

  private static Optional<List<Pick>> plan(Map<UUID, Integer> wanted, List<Shelf> shelves) {
    return ShippingPlanner.plan(wanted, shelves, DISTANCES);
  }
}
