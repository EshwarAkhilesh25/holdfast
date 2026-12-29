package com.eshwarakhilesh.holdfast.shipping;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import com.eshwarakhilesh.holdfast.shipping.Places.City;
import com.eshwarakhilesh.holdfast.shipping.Places.Warehouse;

@RestController
class PlaceController {
  /** {@code days} gives the delivery time by city and then by warehouse. */
  record Network(
      List<City> cities, List<Warehouse> warehouses, Map<String, Map<String, Integer>> days) {}

  private final Network places;

  PlaceController(Places places) {
    this.places =
        new Network(
            places.cities(),
            places.warehouses(),
            places.cities().stream()
                .collect(
                    Collectors.toMap(
                        City::name,
                        city ->
                            places.warehouses().stream()
                                .collect(
                                    Collectors.toMap(
                                        Warehouse::code,
                                        w -> places.deliveryDays(w.code(), city.name()))))));
  }

  @GetMapping("/api/places")
  Network places() {
    return places;
  }
}
