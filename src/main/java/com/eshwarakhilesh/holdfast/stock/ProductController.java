package com.eshwarakhilesh.holdfast.stock;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import com.eshwarakhilesh.holdfast.shared.PageOf;
import com.eshwarakhilesh.holdfast.shared.PageRequest;
import com.eshwarakhilesh.holdfast.shared.ShopException;

@RestController
class ProductController {
  record NewProduct(
      @NotBlank(message = "Enter a SKU")
          @Pattern(regexp = "[A-Za-z0-9-]{0,30}", message = "Use up to 30 letters, digits or -")
          String sku,
      @NotBlank(message = "Enter a name") @Size(max = 120, message = "This is too long")
          String name,
      @NotNull(message = "Enter a description") @Size(max = 1000, message = "This is too long")
          String description,
      @NotBlank(message = "Enter a category") @Size(max = 40, message = "This is too long")
          String category,
      @NotNull(message = "Enter a price")
          @Min(value = 1, message = "The price must be above zero")
          @Max(value = 1_000_000_000, message = "This price is too high")
          Long priceMinor) {}

  record ProductDetails(
      @NotBlank(message = "Enter a name") @Size(max = 120, message = "This is too long")
          String name,
      @NotNull(message = "Enter a description") @Size(max = 1000, message = "This is too long")
          String description,
      @NotBlank(message = "Enter a category") @Size(max = 40, message = "This is too long")
          String category,
      @NotNull(message = "Enter a price")
          @Min(value = 1, message = "The price must be above zero")
          @Max(value = 1_000_000_000, message = "This price is too high")
          Long priceMinor) {}

  record StockChange(
      @NotNull(message = "Choose a warehouse") String warehouse,
      @Min(value = -1_000_000, message = "This is too much")
          @Max(value = 1_000_000, message = "This is too much")
          int difference,
      @NotBlank(message = "Say why") @Size(max = 200, message = "This is too long") String note) {}

  private final StockService stock;

  ProductController(StockService stock) {
    this.stock = stock;
  }

  @GetMapping("/api/products")
  PageOf<Product> list(
      @RequestParam(defaultValue = "") String search,
      @RequestParam(defaultValue = "") String category,
      @RequestParam(defaultValue = "false") boolean inStock,
      @RequestParam(defaultValue = "NAME") StockService.Sort sort,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "24") int size) {
    return stock.list(
        new StockService.Filter(search, category, inStock, sort), new PageRequest(page, size));
  }

  @GetMapping("/api/categories")
  List<String> categories() {
    return stock.categories();
  }

  @GetMapping("/api/products/{id}")
  Product get(@PathVariable UUID id) {
    return stock.get(id);
  }

  @PostMapping("/api/admin/products")
  @ResponseStatus(HttpStatus.CREATED)
  Product add(@Valid @RequestBody NewProduct body) {
    return stock.add(
        body.sku(), body.name(), body.description(), body.category(), body.priceMinor());
  }

  @PutMapping("/api/admin/products/{id}")
  Product edit(@PathVariable UUID id, @Valid @RequestBody ProductDetails body) {
    return stock.edit(
        id, body.name(), body.description(), body.category(), body.priceMinor());
  }

  @PostMapping("/api/admin/products/{id}/stock")
  Product change(@PathVariable UUID id, @Valid @RequestBody StockChange body) {
    if (body.difference() == 0) {
      throw new ShopException(HttpStatus.UNPROCESSABLE_CONTENT, "Enter how many to add or remove");
    }
    return stock.change(id, body.warehouse(), body.difference(), body.note());
  }

  @GetMapping("/api/admin/products/{id}/movements")
  List<Movement> movements(@PathVariable UUID id) {
    return stock.movements(id);
  }
}
