# Holdfast

A multi-warehouse order platform that stays correct under pressure. Send 3,000 buyers after 200 items at the same moment, and exactly 200 are sold: none twice, none forgotten, and every number can be traced.

Built with Java 21, Spring Boot 4.2, PostgreSQL 16 and Apache Kafka, with a live shop and control room in plain JavaScript.

![The control room during a flash sale](docs/control.png)

## What it does

- **Plans every shipment.** Each order is packed into as few parcels as possible, from the warehouses closest to the customer.
- **Never oversells.** Stock is held the moment an order is placed and returns by itself if the order isn't paid in time.
- **Never moves money twice.** Repeated clicks, lost connections and crashes in the middle of a payment or refund all end in one correct result.
- **Shows everything live.** Stock, orders and revenue update in every open browser within a second.
- **Proves it.** The flash-sale simulator sends up to 10,000 buyers through the real checkout and then checks the books.

![The shop, with live stock on every shelf label](docs/shop.png)

## Try it

You need only a JDK, version 21 to 24:

```bash
./gradlew bootTestRun     # on Windows, double-click run-demo.bat
```

The shop opens at http://localhost:8090 with sample products and a temporary database. The password is `demo-password` for both accounts:

- `asha@example.com`, a customer
- `ravi@example.com`, an administrator

**A good first tour:** open the shop in one window and the control room in another. Choose the LED torch in the control room, send 3,000 buyers and watch both. Orders are held for three minutes here, so the unpaid ones come back on sale while you look.

## How it works

```mermaid
flowchart LR
    browser([Browsers]) -->|orders| orders[Orders]
    orders --> planner[Shipping planner]
    orders --> stock[Stock]
    orders <--> payments[Payments] <--> provider([Payment provider])
    orders & stock & payments -->|same transaction| db[(PostgreSQL<br/>data and outbox)]
    db --> relay[Event relay] --> kafka{{Kafka}}
    kafka -->|one server handles each event| sales[Sales figures]
    kafka -->|every server gets each event| live[Live feed]
    live -->|server-sent events| browser
```

```mermaid
stateDiagram-v2
    [*] --> HELD: stock is held
    HELD --> PAYING: pay
    PAYING --> PAID: accepted
    PAYING --> HELD: declined
    PAID --> SHIPPED: last parcel leaves
    PAID --> REFUNDING: return, stock is released
    REFUNDING --> REFUNDED
    HELD --> CANCELLED: stock is released
    HELD --> EXPIRED: stock is released
```

The reasons for each decision, and what was left out, are in [docs/DESIGN.md](docs/DESIGN.md).

```text
src/main/java/com/eshwarakhilesh/holdfast
├── orders      placing, splitting, shipping, expiring
├── shipping    distances and the planner
├── stock       products, shelves and the movement log
├── payments    charges, refunds and the provider interface
├── events      outbox, relay, Kafka, handlers
├── live        connections to open browsers
├── analytics   sales figures and the control room
├── simulation  the flash sale
├── accounts    sign-in and security rules
└── shared      errors and paging
```

## Run it with Kafka

```bash
cp .env.example .env      # then choose a password
docker compose up --build
```

The shop is then at http://localhost:8080. Without Docker, start PostgreSQL 16, set the variables below and run `./gradlew bootRun`.

| Variable | Default | Meaning |
|---|---|---|
| `DB_PASSWORD` | required | Database password |
| `DB_URL` | `jdbc:postgresql://localhost:5432/holdfast` | Database address |
| `DB_USERNAME` | `holdfast` | Database user |
| `EVENT_TRANSPORT` | `local` | `kafka` sends events through a broker |
| `KAFKA_SERVERS` | `localhost:9092` | Broker address |
| `HOLD_TIME` | `15m` | How long an unpaid order keeps its stock |
| `SIMULATIONS_ENABLED` | `false` | Allows flash sales; never in a real shop |
| `COOKIE_SECURE` | `false` | Set to `true` when served over HTTPS |

There is no public way to become an administrator. Register normally, then run `update accounts set is_admin = true where email = '...'` in the database and sign in again.

## API

Interactive documentation is at `/swagger-ui.html`. Sign-in uses a session cookie, and requests that change something need the `X-XSRF-TOKEN` header with the value of the `XSRF-TOKEN` cookie. Errors follow RFC 9457.

| Request | Who | Purpose |
|---|---|---|
| `POST /api/accounts` | anyone | Register |
| `POST`, `GET`, `DELETE /api/session` | anyone | Sign in, see who you are, sign out |
| `GET /api/products`, `/api/categories`, `/api/places` | anyone | Browse, filter, sort; cities and delivery times |
| `GET /api/live` | anyone | Live stock (server-sent events) |
| `POST /api/orders` | customer | Place an order; needs an `Idempotency-Key` header |
| `GET /api/orders`, `/api/orders/{id}` | customer | Your orders |
| `POST /api/orders/{id}/payment`, `/cancellation`, `/refund` | customer | Pay, cancel or return |
| `GET /api/admin/control-room`, `/api/admin/live` | administrator | Figures and all events, live |
| `GET /api/admin/orders` | administrator | All orders, by `status` |
| `POST /api/admin/orders/{id}/parcels/{warehouse}/shipment` | administrator | Ship one parcel |
| `POST`, `PUT /api/admin/products` | administrator | Add or change products |
| `POST /api/admin/products/{id}/stock` | administrator | Receive or correct stock |
| `GET /api/admin/products/{id}/movements` | administrator | Stock history |
| `POST`, `GET /api/admin/flash-sale` | administrator | Start a simulation, see the latest |
| `GET /actuator/prometheus` | administrator | Metrics |

## Tests

```bash
./gradlew build
```

39 tests run against a real PostgreSQL server, and one of them against a real Kafka broker. They start both themselves. Among them:

- 100 buyers for 10 items, and 1,000 buyers over five warehouses
- 20 copies of one order, 10 payments and 8 refunds of the same order at once
- a connection lost in the middle of a payment and of a refund
- paying while the order expires, and refunding while it ships
- 2,000 random stock situations for the shipping planner
- events delivered twice, and an event that can't be handled

After every test of the shop rules, the movement log is added up and compared with the stock.

## Known limits

- Payments are simulated. `PaymentGateway` is the place to connect a real provider.
- Sessions are kept in memory, so several servers need a load balancer with sticky sessions.
- Delivery times are estimated from the straight-line distance.
- An order is refunded completely or not at all, and only before the first parcel leaves.

## License

MIT, see [LICENSE](LICENSE). The Archivo font is under the SIL Open Font License; its text is next to the font file. The product drawings are part of this project.
