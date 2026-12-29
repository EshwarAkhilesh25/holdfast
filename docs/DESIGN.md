# Design

## Holding stock

A shelf has two numbers: `on_hand`, what lies there, and `held`, the part set aside for orders. What can be sold is the difference.

Placing an order takes three steps in one transaction:

1. **Look.** A read without locks turns away buyers of sold-out products. During a flash sale that is nearly everyone, and they never queue.
2. **Lock.** `select ... for update` locks the shelves of the ordered products in every warehouse.
3. **Plan and hold.** The planner chooses warehouses from numbers that can no longer change.

**Why not one conditional update?** With a single shelf, `update ... where on_hand - held >= :n` is enough. With several warehouses the choice depends on all shelves together, so they have to stand still while it is made.

**Deadlocks.** Shelves are always locked sorted by product and warehouse. The job that expires orders locks the shelves of its whole batch at once for the same reason.

**The last line of defence** is a check constraint in the database: `held >= 0 and on_hand >= held`.

**History.** Every change writes a row to `stock_movements` in the same transaction. The tests and the flash sale compare its sum with the stock.

## Choosing warehouses

The goal is as few parcels as possible and, among equally few, the shortest total distance. The planner tries every combination of warehouses, best first, and takes the first that can fill the order.

That is exponential, but only in the number of warehouses: 32 combinations for five and about a thousand for ten. A faster approximation would be harder to trust and explain, for a gain nobody would notice.

## One order per click

The browser sends an `Idempotency-Key` with each order. Inserting that key is the first step. If a copy of the request arrives meanwhile, its insert waits for the first transaction, finds the key taken and returns the first order. If the first attempt fails, the key disappears with it.

## Money

Payments and refunds have the same three steps:

1. **Claim** the order by moving it to PAYING or REFUNDING. Only one caller can.
2. **Call** the provider, with no transaction open. A slow provider would otherwise tie up database connections.
3. **Settle** the result.

If the application stops in between, a job repeats the call with the same reference, and the provider returns the first result. An order in PAYING can't expire, so its stock can't be sold while its payment is unclear.

A refund and a shipment both lock the order first. A parcel can't leave while the order is being refunded, and the other way round.

## Events

Writing to the database and to Kafka are two separate things, and either can fail alone. Events are therefore first written to an `outbox` table, in the transaction that caused them. A relay sends them afterwards.

- **Nothing is lost.** An event is marked as sent only after the broker confirmed it.
- **Nothing counts twice.** After a crash an event may be sent again. Each handler records the ids it has handled, in the same transaction as its work.
- **Nothing blocks.** An event that keeps failing is set aside in `failed_events` with its error.
- **Order is kept.** One relay sends at a time, guarded by an advisory lock, and events of one order share a Kafka partition.

**What Kafka is for here.** Two consumers need different things. Sales figures must be updated once, by any server. Open browsers must be told by the server they are connected to, so every server needs every event. Consumer groups give exactly that. With a single server neither matters, so the default hands events over directly and the demo needs no broker.

## Live pages

Browsers receive server-sent events. WebSockets would allow messages in both directions, which nothing here needs.

Changes are collected and sent about three times per second, because a flash sale can change one product a thousand times per second. Every connection has its own queue and virtual thread. A slow browser fills its queue and is disconnected, and it reconnects by itself.

## Sales figures

The control room reads small tables that the events keep up to date. Counting orders on every refresh would get slower with every order and would compete with the checkout.

## Sign-in

The shop and the API share an address, so a session cookie that scripts can't read is simpler and safer than tokens in the browser. The `XSRF-TOKEN` pair protects against forged requests from other sites. Attempts are limited per email and counted before the password is checked, so parallel guesses gain nothing.

## Not used, on purpose

- **Redis.** Stock must be exact at every moment, so a cached copy would only get in the way.
- **Microservices.** Holding stock and placing an order belong in one transaction. Splitting them would replace a guarantee with a protocol. The packages are separated so that a part could move out later.
- **An ORM.** The important parts are a handful of precise SQL statements, and they are easier to check when they are visible.
- **A JavaScript framework.** The pages are small, and without a build step anyone can open the files and read them.
