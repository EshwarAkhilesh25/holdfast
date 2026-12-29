# Holdfast

An order and inventory system that never sells the same item twice, never charges the same order twice, and gives stock back when an order isn't paid in time.

Built with Java 21, Spring Boot 4.2 and PostgreSQL 16, with a small web shop and back office.

![The shop, with stock shown on every shelf label](docs/shop.png)

## What it does

- **Holds stock while you pay.** Placing an order sets the items aside for 15 minutes. If it isn't paid, they go back on the shelf by themselves.
- **Can't oversell.** A hundred people can press "Place order" for the last ten items at once. Ten succeed.
- **Survives double clicks and lost connections.** Repeating a request returns the same order, and an interrupted payment is finished later without a second charge.
- **Explains every number.** Each change to stock is logged, and the tests check that the log always adds up to the stock.
- **Back office.** Ship orders, receive deliveries, correct stock, add products and see what is running low.

![The back office](docs/office.png)

## Try it

You need a JDK, version 21 to 24. This starts the shop with sample products and a temporary database:

```bash
./gradlew bootTestRun     # on Windows, double-click run-demo.bat
```

Open http://localhost:8090 and sign in with the password `demo-password` as `asha@example.com` (customer) or `ravi@example.com` (administrator). Orders are held for three minutes here, so you can watch one expire.

## Run it for real

```bash
cp .env.example .env      # then choose a password
docker compose up --build
```

The shop is then at http://localhost:8080. Without Docker, start PostgreSQL 16 yourself, set the variables below, and run `./gradlew bootRun`.

| Variable | Default | Meaning |
|---|---|---|
| `DB_PASSWORD` | required | Database password |
| `DB_URL` | `jdbc:postgresql://localhost:5432/holdfast` | Database address |
| `DB_USERNAME` | `holdfast` | Database user |
| `HOLD_TIME` | `15m` | How long an unpaid order keeps its stock |
| `COOKIE_SECURE` | `false` | Set to `true` when served over HTTPS |

There is no public way to become an administrator. Register normally, then run `update accounts set is_admin = true where email = '...'` in the database and sign in again.

## How an order moves

```mermaid
stateDiagram-v2
    [*] --> HELD: place order, stock is held
    HELD --> PAYING: pay
    PAYING --> PAID: accepted
    PAYING --> HELD: declined
    PAID --> SHIPPED: ship, stock leaves
    HELD --> CANCELLED: cancel, stock is released
    HELD --> EXPIRED: not paid in time, stock is released
```

The reasoning behind the design is in [docs/DESIGN.md](docs/DESIGN.md).

## Code

```text
src/main/java/com/eshwarakhilesh/holdfast
├── stock      products, and the only class that changes stock
├── orders     placing, expiring, cancelling and shipping orders
├── payments   the payment steps and the provider interface
├── accounts   registration, sign-in and security rules
└── shared     errors and paging
```

## API

Interactive documentation is at `/swagger-ui.html`. Sign-in uses a session cookie, and requests that change something need the `X-XSRF-TOKEN` header with the value of the `XSRF-TOKEN` cookie. Errors follow RFC 9457.

| Request | Who | Purpose |
|---|---|---|
| `POST /api/accounts` | anyone | Register |
| `POST`, `GET`, `DELETE /api/session` | anyone | Sign in, see who you are, sign out |
| `GET /api/products`, `/api/products/{id}` | anyone | Browse and search |
| `POST /api/orders` | customer | Place an order; needs an `Idempotency-Key` header |
| `GET /api/orders`, `/api/orders/{id}` | customer | Your orders |
| `POST /api/orders/{id}/payment` | customer | Pay |
| `POST /api/orders/{id}/cancellation` | customer | Cancel before paying |
| `GET /api/admin/summary` | administrator | Totals and low stock |
| `GET /api/admin/orders` | administrator | All orders, by `status` |
| `POST /api/admin/orders/{id}/shipment` | administrator | Mark as shipped |
| `POST /api/admin/products` | administrator | Add a product |
| `PUT /api/admin/products/{id}` | administrator | Change its details |
| `POST /api/admin/products/{id}/stock` | administrator | Receive or correct stock |
| `GET /api/admin/products/{id}/movements` | administrator | Stock history |

## Tests

```bash
./gradlew build
```

The tests run against a real PostgreSQL server that they start themselves. They include 100 simultaneous buyers for 10 items, 20 copies of one order, 10 simultaneous payments, a lost connection in the middle of a payment, and paying at the moment an order expires.

## Known limits

- Payments are simulated. `PaymentGateway` is the place to connect a real provider.
- Refunds are not supported, so a paid order can't be cancelled.
- Sessions are kept in memory: people have to sign in again after a restart.
- There is no limit on sign-in attempts yet.

## License

MIT, see [LICENSE](LICENSE). The Archivo font is under the SIL Open Font License; its text is next to the font file.
