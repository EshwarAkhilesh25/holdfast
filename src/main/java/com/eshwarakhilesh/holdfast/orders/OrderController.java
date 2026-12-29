package com.eshwarakhilesh.holdfast.orders;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import com.eshwarakhilesh.holdfast.accounts.SignedIn;
import com.eshwarakhilesh.holdfast.payments.PaymentService;
import com.eshwarakhilesh.holdfast.shared.PageOf;
import com.eshwarakhilesh.holdfast.shared.PageRequest;
import com.eshwarakhilesh.holdfast.shared.ShopException;

@RestController
class OrderController {
  record NewOrder(
      @NotNull(message = "Choose a city") String city,
      @NotEmpty(message = "The basket is empty")
          @Size(max = 50, message = "An order can have at most 50 products")
          List<@Valid @NotNull NewLine> lines) {}

  record NewLine(
      @NotNull(message = "Choose a product") UUID productId,
      @Min(value = 1, message = "Order at least one")
          @Max(value = 1000, message = "Order at most 1000")
          int quantity) {}

  record Payment(@NotNull(message = "Choose how to pay") @Size(max = 50) String method) {}

  private final OrderService orders;
  private final OrderReader reader;
  private final PaymentService payments;

  OrderController(OrderService orders, OrderReader reader, PaymentService payments) {
    this.orders = orders;
    this.reader = reader;
    this.payments = payments;
  }

  @PostMapping("/api/orders")
  @ResponseStatus(HttpStatus.CREATED)
  Order place(
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody NewOrder body,
      @AuthenticationPrincipal SignedIn user) {
    if (key.isBlank() || key.length() > 100) {
      throw new ShopException(
          HttpStatus.BAD_REQUEST, "Idempotency-Key must have 1 to 100 characters");
    }
    return orders.place(
        user.id(),
        key,
        body.city(),
        body.lines().stream()
            .map(line -> new OrderService.Item(line.productId(), line.quantity()))
            .toList());
  }

  @GetMapping("/api/orders")
  PageOf<Order> list(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @AuthenticationPrincipal SignedIn user) {
    return reader.listOwn(user.id(), new PageRequest(page, size));
  }

  @GetMapping("/api/orders/{id}")
  Order get(@PathVariable UUID id, @AuthenticationPrincipal SignedIn user) {
    return reader.getOwn(id, user.id());
  }

  @PostMapping("/api/orders/{id}/payment")
  Order pay(
      @PathVariable UUID id,
      @Valid @RequestBody Payment body,
      @AuthenticationPrincipal SignedIn user) {
    reader.getOwn(id, user.id());
    payments.pay(id, body.method());
    return reader.get(id);
  }

  @PostMapping("/api/orders/{id}/cancellation")
  Order cancel(@PathVariable UUID id, @AuthenticationPrincipal SignedIn user) {
    return orders.cancel(id, user.id());
  }

  @PostMapping("/api/orders/{id}/refund")
  Order refund(@PathVariable UUID id, @AuthenticationPrincipal SignedIn user) {
    reader.getOwn(id, user.id());
    payments.refund(id);
    return reader.get(id);
  }

  @GetMapping("/api/admin/orders")
  PageOf<Order> listAll(
      @RequestParam(required = false) OrderStatus status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    return reader.listAll(status, new PageRequest(page, size));
  }

  @PostMapping("/api/admin/orders/{id}/parcels/{warehouse}/shipment")
  Order ship(@PathVariable UUID id, @PathVariable String warehouse) {
    return orders.ship(id, warehouse);
  }
}
