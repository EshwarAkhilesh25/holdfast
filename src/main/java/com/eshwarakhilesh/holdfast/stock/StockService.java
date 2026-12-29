package com.eshwarakhilesh.holdfast.stock;

import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.eshwarakhilesh.holdfast.shared.PageOf;
import com.eshwarakhilesh.holdfast.shared.PageRequest;
import com.eshwarakhilesh.holdfast.shared.ShopException;

/**
 * The only class that changes stock. Each change is one conditional UPDATE plus one row in the
 * movement log, in the same transaction.
 */
@Service
public class StockService {
  private static final String PRODUCT_COLUMNS =
      "id, sku, name, description, price_minor, on_hand, held";

  private final JdbcClient db;

  StockService(JdbcClient db) {
    this.db = db;
  }

  public PageOf<Product> list(String search, PageRequest page) {
    String text = search == null ? "" : search.strip();
    // strpos instead of LIKE, so % and _ in the search text have no special meaning.
    String where =
        " from products where strpos(lower(name || ' ' || sku), lower(:text)) > 0 or :text = ''";
    List<Product> items =
        db.sql(
                "select "
                    + PRODUCT_COLUMNS
                    + where
                    + " order by name, id limit :size offset :offset")
            .param("text", text)
            .param("size", page.size())
            .param("offset", page.offset())
            .query(Product.class)
            .list();
    long total = db.sql("select count(*)" + where).param("text", text).query(Long.class).single();
    return new PageOf<>(items, total);
  }

  public Product get(UUID id) {
    return db.sql("select " + PRODUCT_COLUMNS + " from products where id = :id")
        .param("id", id)
        .query(Product.class)
        .optional()
        .orElseThrow(() -> ShopException.notFound("Product"));
  }

  public List<Movement> movements(UUID productId) {
    get(productId);
    return db.sql(
            """
            select kind, on_hand_change, held_change, order_id, note, created_at
            from stock_movements where product_id = :id order by id desc limit 50
            """)
        .param("id", productId)
        .query(Movement.class)
        .list();
  }

  @Transactional
  public Product add(String sku, String name, String description, long priceMinor, int quantity) {
    UUID id = UUID.randomUUID();
    try {
      db.sql(
              """
              insert into products (id, sku, name, description, price_minor)
              values (:id, :sku, :name, :description, :price)
              """)
          .param("id", id)
          .param("sku", sku.strip().toUpperCase())
          .param("name", name.strip())
          .param("description", description.strip())
          .param("price", priceMinor)
          .update();
    } catch (DuplicateKeyException e) {
      throw ShopException.conflict("Another product already uses this SKU");
    }
    if (quantity > 0) {
      change(id, quantity, "First delivery");
    }
    return get(id);
  }

  @Transactional
  public Product edit(UUID id, String name, String description, long priceMinor) {
    int changed =
        db.sql(
                """
                update products set name = :name, description = :description, price_minor = :price
                where id = :id
                """)
            .param("id", id)
            .param("name", name.strip())
            .param("description", description.strip())
            .param("price", priceMinor)
            .update();
    if (changed == 0) {
      throw ShopException.notFound("Product");
    }
    return get(id);
  }

  /** A delivery (positive) or a correction such as breakage (negative). */
  @Transactional
  public Product change(UUID id, int difference, String note) {
    int changed =
        db.sql(
                """
                update products set on_hand = on_hand + :difference
                where id = :id and on_hand + :difference >= held
                  and on_hand::bigint + :difference <= 1000000
                """)
            .param("id", id)
            .param("difference", difference)
            .update();
    if (changed == 0) {
      Product product = get(id);
      throw ShopException.conflict(
          difference < 0
              ? "Only %d can be removed, the rest is held for orders"
                  .formatted(product.getAvailable())
              : "A product can have at most 1,000,000 in stock");
    }
    log(id, difference > 0 ? "RECEIVED" : "CORRECTED", difference, 0, null, note);
    return get(id);
  }

  /**
   * Sets stock aside for an order. The condition and the change are one statement, so two buyers
   * can never both get the last item.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void hold(UUID productId, int quantity, UUID orderId) {
    int changed =
        db.sql(
                """
                update products set held = held + :quantity
                where id = :id and on_hand - held >= :quantity
                """)
            .param("id", productId)
            .param("quantity", quantity)
            .update();
    if (changed == 0) {
      Product product = get(productId);
      throw ShopException.conflict(
          product.getAvailable() == 0
              ? product.name() + " is sold out"
              : "Only %d of %s left".formatted(product.getAvailable(), product.name()));
    }
    log(productId, "HELD", 0, quantity, orderId, null);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void release(UUID productId, int quantity, UUID orderId, String why) {
    db.sql("update products set held = held - :quantity where id = :id")
        .param("id", productId)
        .param("quantity", quantity)
        .update();
    log(productId, "RELEASED", 0, -quantity, orderId, why);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void ship(UUID productId, int quantity, UUID orderId) {
    db.sql(
            """
            update products set on_hand = on_hand - :quantity, held = held - :quantity
            where id = :id
            """)
        .param("id", productId)
        .param("quantity", quantity)
        .update();
    log(productId, "SHIPPED", -quantity, -quantity, orderId, null);
  }

  private void log(
      UUID productId, String kind, int onHandChange, int heldChange, UUID orderId, String note) {
    db.sql(
            """
            insert into stock_movements
              (product_id, kind, on_hand_change, held_change, order_id, note)
            values (:product, :kind, :onHand, :held, :order, :note)
            """)
        .param("product", productId)
        .param("kind", kind)
        .param("onHand", onHandChange)
        .param("held", heldChange)
        .param("order", orderId, java.sql.Types.OTHER)
        .param("note", note, java.sql.Types.VARCHAR)
        .update();
  }
}
