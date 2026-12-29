# Design

## Stock

A product has two numbers: `on_hand`, what lies on the shelf, and `held`, the part set aside for orders. What can be sold is the difference.

Holding stock is one statement:

```sql
update products set held = held + :quantity
where id = :id and on_hand - held >= :quantity
```

PostgreSQL locks the row for the update and checks the condition again if another buyer changed it first. Reading the stock, comparing in Java and then writing would leave a gap in which two people could buy the same item. A check constraint in the database is the second line of defence.

**Deadlocks.** Two orders with the same products in opposite sequence could wait for each other forever. Products are therefore always locked sorted by id.

**History.** Every change also writes a row to `stock_movements` in the same transaction. After every test, the sum of the movements is compared with the stock.

## One order per click

The browser sends an `Idempotency-Key` with each order. The first step of placing an order is to insert that key. If a copy of the request arrives meanwhile, its insert waits for the first transaction, finds the key taken and returns the first order. If the first attempt fails, the key disappears with it and can be used again. Reusing a key for different items is an error.

## Payments

Paying has three steps:

1. **Claim:** move the order from HELD to PAYING. Only one caller can.
2. **Charge:** call the provider. No transaction is open, because a slow provider would otherwise tie up database connections.
3. **Settle:** record PAID, or go back to HELD if declined.

If the application stops between the steps, the order stays in PAYING. After two minutes a job repeats the charge with the same order and attempt number. A provider recognizes the repeated pair and returns the first result instead of charging again. A new try after a declined card gets a new attempt number.

An order in PAYING can't expire, so its stock can't be sold to someone else while its payment is unclear.

## Background jobs

Expiring orders and finishing payments both select their rows with `for update skip locked`. Several servers can run the same job: each takes different rows, and none waits.

## Sign-in

The shop is a web page on the same address as the API, so a session cookie that scripts can't read is simpler and safer than keeping tokens in the browser. Cookies need protection against forged requests from other sites, which is what the `XSRF-TOKEN` pair is for. The session id changes at sign-in.

## Not used, on purpose

- **Kafka:** one application with one database has nobody to send events to.
- **Redis:** stock must be exact at every moment, so a cached copy would only get in the way.
- **An ORM:** the important parts are a handful of precise SQL statements, and they are easier to check when they are visible.
