package com.eshwarakhilesh.holdfast.simulation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FlashSaleController {
  record Settings(
      @NotNull(message = "Choose a product") UUID productId,
      @Min(value = 1, message = "Send at least one buyer")
          @Max(value = 10_000, message = "Send at most 10,000 buyers")
          int buyers) {}

  private final FlashSale sale;

  FlashSaleController(FlashSale sale) {
    this.sale = sale;
  }

  @PostMapping("/api/admin/flash-sale")
  @ResponseStatus(HttpStatus.ACCEPTED)
  FlashSale.Progress start(@Valid @RequestBody Settings settings) {
    return sale.start(settings.productId(), settings.buyers());
  }

  @GetMapping("/api/admin/flash-sale")
  ResponseEntity<FlashSale.Progress> latest() {
    FlashSale.Progress progress = sale.latest();
    return progress == null
        ? ResponseEntity.noContent().build()
        : ResponseEntity.ok(progress);
  }
}
