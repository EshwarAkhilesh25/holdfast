package com.eshwarakhilesh.holdfast.stock;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.eshwarakhilesh.holdfast.events.EventLog;
import com.eshwarakhilesh.holdfast.shared.PageOf;
import com.eshwarakhilesh.holdfast.shared.PageRequest;
import com.eshwarakhilesh.holdfast.shared.ShopException;
import com.eshwarakhilesh.holdfast.shipping.Places;
import com.eshwarakhilesh.holdfast.shipping.ShippingPlanner.Pick;
import com.eshwarakhilesh.holdfast.shipping.ShippingPlanner.Shelf;

/**
 * The only class that changes stock. Every change also writes the movement log and an event, all in
 * one transaction.
 */
@Service
public class StockService {
  private static final int MAX_PER_SHELF = 1_000_000;

  public record Filter(String search, String category, boolean inStock, Sort sort) {}

  public enum Sort {
    NAME("p.name, p.id"),
    CHEAPEST("p.price_minor, p.id"),
    DEAREST("p.price_minor desc, p.id"),
    BESTSELLING("coalesce(s.units, 0) desc, p.name, p.id");

    private final String sql;

    Sort(String sql) {
      this.sql = sql;
    }
  }

  private final JdbcClient db;
  private final EventLog events;
  private final Places places;

  StockService(JdbcClient db, EventLog events, Places places) {
    this.db = db;
    this.events = events;
    this.places = places;
  }

  public PageOf<Product> list(Filter filter, PageRequest page) {
    // strpos instead of LIKE, so % and _ in the search text have no special meaning.
    String where =
        """
         from products p left join sales_by_product s on s.product_id = p.id
        where (:text = '' or strpos(lower(p.name || ' ' || p.sku), lower(:text)) > 0)
          and (:category = '' or p.category = :category)
          and (not :inStock or exists (
            select 1 from stock k where k.product_id = p.id and k.on_hand > k.held))
        """;
    Map<String, Object> parameters =
        Map.of(
            "text", filter.search().strip(),
            "category", filter.category(),
            "inStock", filter.inStock());
    List<Product> items =
        load(
            db.sql(
                    "select p.id"
                        + where
                        + " order by "
                        + filter.sort().sql
                        + " limit :size offset :offset")
                .params(parameters)
                .param("size", page.size())
                .param("offset", page.offset())
                .query(UUID.class)
                .list());
    long total = db.sql("select count(*)" + where).params(parameters).query(Long.class).single();
    return new PageOf<>(items, total);
  }

  public List<String> categories() {
    return db.sql("select distinct category from products order by category")
        .query(String.class)
        .list();
  }

  public Product get(UUID id) {
    return load(List.of(id)).stream()
        .findFirst()
        .orElseThrow(() -> ShopException.notFound("Product"));
  }

  /** Products in the sequence of the ids. Unknown ids are left out. */
  public List<Product> load(Collection<UUID> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    record Level(UUID productId, String warehouse, int onHand, int held) {}
    Map<UUID, List<Product.Level>> levels =
        db.sql(
                """
                select product_id, warehouse, on_hand, held from stock
                where product_id in (:ids) order by warehouse
                """)
            .param("ids", ids)
            .query(Level.class)
            .list()
            .stream()
            .collect(
                Collectors.groupingBy(
                    Level::productId,
                    Collectors.mapping(
                        level -> new Product.Level(level.warehouse(), level.onHand(), level.held()),
                        Collectors.toList())));
    Map<UUID, Product> products =
        db.sql(
                """
                select id, sku, name, description, category, price_minor from products
                where id in (:ids)
                """)
            .param("ids", ids)
            .query(
                (row, n) -> {
                  UUID id = row.getObject("id", UUID.class);
                  return new Product(
                      id,
                      row.getString("sku"),
                      row.getString("name"),
                      row.getString("description"),
                      row.getString("category"),
                      row.getLong("price_minor"),
                      levels.getOrDefault(id, List.of()));
                })
            .list()
            .stream()
            .collect(Collectors.toMap(Product::id, product -> product));
    return ids.stream().filter(products::containsKey).map(products::get).toList();
  }

  public List<Movement> movements(UUID productId) {
    get(productId);
    return db.sql(
            """
            select kind, warehouse, on_hand_change, held_change, order_id, note, created_at
            from stock_movements where product_id = :id order by id desc limit 50
            """)
        .param("id", productId)
        .query(Movement.class)
        .list();
  }

  /** Adds a product with an empty shelf in every warehouse. */
  @Transactional
  public Product add(
      String sku, String name, String description, String category, long priceMinor) {
    UUID id = UUID.randomUUID();
    try {
      db.sql(
              """
              insert into products (id, sku, name, description, category, price_minor)
              values (:id, :sku, :name, :description, :category, :price)
              """)
          .param("id", id)
          .param("sku", sku.strip().toUpperCase())
          .param("name", name.strip())
          .param("description", description.strip())
          .param("category", category.strip())
          .param("price", priceMinor)
          .update();
    } catch (DuplicateKeyException e) {
      throw ShopException.conflict("Another product already uses this SKU");
    }
    db.sql("insert into stock (product_id, warehouse) select :id, code from warehouses")
        .param("id", id)
        .update();
    return get(id);
  }

  @Transactional
  public Product edit(
      UUID id, String name, String description, String category, long priceMinor) {
    int changed =
        db.sql(
                """
                update products set name = :name, description = :description,
                  category = :category, price_minor = :price
                where id = :id
                """)
            .param("id", id)
            .param("name", name.strip())
            .param("description", description.strip())
            .param("category", category.strip())
            .param("price", priceMinor)
            .update();
    if (changed == 0) {
      throw ShopException.notFound("Product");
    }
    return get(id);
  }

  /** A delivery (positive) or a correction such as breakage (negative). */
  @Transactional
  public Product change(UUID id, String warehouse, int difference, String note) {
    if (places.warehouses().stream().noneMatch(known -> known.code().equals(warehouse))) {
      throw new ShopException(HttpStatus.UNPROCESSABLE_CONTENT, "There is no such warehouse");
    }
    int changed =
        db.sql(
                """
                update stock set on_hand = on_hand + :difference
                where product_id = :id and warehouse = :warehouse
                  and on_hand + :difference >= held
                  and on_hand::bigint + :difference <= :max
                """)
            .param("id", id)
            .param("warehouse", warehouse)
            .param("difference", difference)
            .param("max", MAX_PER_SHELF)
            .update();
    if (changed == 0) {
      int available =
          get(id).stock().stream()
              .filter(level -> level.warehouse().equals(warehouse))
              .mapToInt(Product.Level::getAvailable)
              .sum();
      throw ShopException.conflict(
          difference < 0
              ? "Only %d can be removed, the rest is held for orders".formatted(available)
              : "A shelf holds at most 1,000,000");
    }
    log(id, warehouse, difference > 0 ? "RECEIVED" : "CORRECTED", difference, 0, null, note);
    announce(id);
    return get(id);
  }

  /** A quick look without locks. Good enough to say no early, never good enough to say yes. */
  int glance(UUID productId) {
    return db.sql(
            "select coalesce(sum(on_hand - held), 0)::int from stock where product_id = :id")
        .param("id", productId)
        .query(Integer.class)
        .single();
  }

  public void requireEnough(Product product, int quantity) {
    int available = glance(product.id());
    if (available < quantity) {
      throw ShopException.conflict(
          available == 0
              ? product.name() + " is sold out"
              : "Only %d of %s left".formatted(available, product.name()));
    }
  }

  /**
   * Locks the shelves of these products until the transaction ends and returns what they hold. The
   * locks are always taken in the same sequence, so two orders can never wait for each other in a
   * circle.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public List<Shelf> lockShelves(Collection<UUID> productIds) {
    return db.sql(
            """
            select product_id, warehouse, on_hand - held as available from stock
            where product_id in (:ids)
            order by product_id, warehouse
            for update
            """)
        .param("ids", productIds)
        .query(Shelf.class)
        .list();
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void hold(List<Pick> picks, UUID orderId) {
    move(picks, orderId, "HELD", 0, 1, null);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void release(List<Pick> picks, UUID orderId, String why) {
    move(picks, orderId, "RELEASED", 0, -1, why);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void ship(List<Pick> picks, UUID orderId) {
    move(picks, orderId, "SHIPPED", -1, -1, null);
  }

  private void move(
      List<Pick> picks, UUID orderId, String kind, int onHandSign, int heldSign, String note) {
    lockShelves(picks.stream().map(Pick::productId).distinct().toList());
    for (Pick pick : picks) {
      int onHand = onHandSign * pick.quantity();
      int held = heldSign * pick.quantity();
      db.sql(
              """
              update stock set on_hand = on_hand + :onHand, held = held + :held
              where product_id = :product and warehouse = :warehouse
              """)
          .param("onHand", onHand)
          .param("held", held)
          .param("product", pick.productId())
          .param("warehouse", pick.warehouse())
          .update();
      log(pick.productId(), pick.warehouse(), kind, onHand, held, orderId, note);
    }
    picks.stream().map(Pick::productId).distinct().forEach(this::announce);
  }

  private void announce(UUID productId) {
    events.append("stock.changed", productId, Map.of());
  }

  private void log(
      UUID productId,
      String warehouse,
      String kind,
      int onHandChange,
      int heldChange,
      UUID orderId,
      String note) {
    db.sql(
            """
            insert into stock_movements
              (product_id, warehouse, kind, on_hand_change, held_change, order_id, note)
            values (:product, :warehouse, :kind, :onHand, :held, :order, :note)
            """)
        .param("product", productId)
        .param("warehouse", warehouse)
        .param("kind", kind)
        .param("onHand", onHandChange)
        .param("held", heldChange)
        .param("order", orderId, java.sql.Types.OTHER)
        .param("note", note, java.sql.Types.VARCHAR)
        .update();
  }
}
