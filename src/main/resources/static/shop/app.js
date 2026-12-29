import { ask, button, dialog, form, h, money, say, when } from "./kit.js";
import { art } from "./art.js";
import { bars, crowd, network } from "./network.js";
import * as basket from "./basket.js";

let me = null, places = null, visit = 0, onLeave = [];
const page = document.getElementById("page");
const STATUS = {
  HELD: "Waiting for payment", PAYING: "Payment being confirmed", PAID: "Paid", SHIPPED: "Shipped",
  CANCELLED: "Cancelled", EXPIRED: "Not paid in time", REFUNDING: "Refund on its way", REFUNDED: "Refunded",
};
const status = (order) => h("span", { class: `status ${order.status}` }, STATUS[order.status]);
const title = (text) => h("h1", {}, text);
const go = (path) => { location.hash = path; };
const arrival = (days) => new Intl.DateTimeFormat("en-IN", { weekday: "short", day: "numeric", month: "short" }).format(Date.now() + days * 86_400_000);
const warehouseCity = (code) => places.warehouses.find((item) => item.code === code)?.city ?? code;

/** Listens to live updates until the page is left. The browser reconnects by itself. */
function listen(path, handlers) {
  const source = new EventSource(`/api${path}`);
  for (const [name, handler] of Object.entries(handlers)) source.addEventListener(name, (event) => handler(JSON.parse(event.data)));
  onLeave.push(() => source.close());
}

function header(path) {
  const link = (to, text) => h("a", { href: `#${to}`, "aria-current": to === path && "page" }, text);
  const items = basket.count();
  document.getElementById("top").replaceChildren(h("nav", { class: "bar" },
    h("a", { class: "name", href: "#/" }, "Holdfast"),
    h("label", { class: "city" }, "Deliver to", h("select", { change: (event) => { basket.deliverTo(event.target.value); show(); } },
      places.cities.map(({ name }) => h("option", { value: name, selected: name === basket.city() }, name)))),
    link("/", "Shop"), me && link("/orders", "My orders"),
    me?.admin && [link("/control", "Control room"), link("/stock", "Stock")],
    me ? h("button", { click: async () => { await ask("DELETE", "/session"); me = null; go("/"); show(); } }, `Sign out ${me.name}`) : link("/sign-in", "Sign in"),
    h("button", { class: "basket-button", click: openBasket }, items ? `Basket, ${items}` : "Basket")));
}

/* ---------- shop ---------- */

/** The nearest warehouse that still has it, for the chosen city. */
function nearest(product) {
  const days = places.days[basket.city()];
  return product.stock.filter((level) => level.available > 0).map((level) => ({ ...level, days: days[level.warehouse] })).sort((a, b) => a.days - b.days)[0];
}

function gauge(available, held) {
  const all = available + held || 1;
  return [h("div", { class: "gauge", "aria-hidden": "true" }, h("i", { class: "free", style: `width:${(100 * available) / all}%` }), h("i", { class: "held", style: `width:${(100 * held) / all}%` })),
    h("p", { class: "count" }, available ? `${available} available` : "Sold out", held > 0 && h("span", { class: "soft" }, `, ${held} held`))];
}

function add(product, quantity = 1) {
  const already = basket.basket().lines[product.id] ?? 0;
  if (already + quantity > product.available) return say(`All ${product.available} available are already in your basket.`);
  basket.put(product.id, already + quantity);
  header(location.hash.slice(1) || "/");
  openBasket();
}

async function shop(query) {
  const filter = { search: query.get("search") ?? "", category: query.get("category") ?? "", sort: query.get("sort") ?? "NAME", inStock: query.get("inStock") === "true", page: Number(query.get("page")) || 0 };
  const address = (change) => `#/?${new URLSearchParams({ ...filter, page: 0, ...change })}`;
  const [{ items, total }, categories] = await Promise.all([ask("GET", `/products?size=24&${new URLSearchParams(filter)}`), ask("GET", "/categories")]);
  const search = h("input", { type: "search", "aria-label": "Search products", placeholder: "Search by name or SKU", value: filter.search });
  const gauges = new Map();
  const tiles = items.map((product) => {
    const near = nearest(product);
    const stock = h("div", {}, gauge(product.available, product.held));
    const buy = button("Add to basket", () => add(product), { disabled: product.available === 0 });
    gauges.set(product.id, ({ available, held }) => {
      if (available !== product.available) { stock.classList.remove("changed"); void stock.offsetWidth; stock.classList.add("changed"); }
      Object.assign(product, { available, held });
      stock.replaceChildren(...gauge(available, held).flat());
      buy.disabled = available === 0;
    });
    return h("li", { class: `product${product.available ? "" : " gone"}` },
      h("a", { class: "picture", href: `#/products/${product.id}`, tabindex: -1 }, art(product.sku)),
      h("div", { class: "about" }, h("h3", {}, h("a", { href: `#/products/${product.id}` }, product.name)), h("p", { class: "soft" }, product.description)),
      h("div", { class: "label" }, h("span", { class: "price" }, money(product.priceMinor)), h("span", { class: "sku" }, product.sku)),
      h("div", { class: "buy" }, stock, h("p", { class: "arrival" }, near ? `Arrives ${arrival(near.days)}` : "Back soon"), buy));
  });
  listen("/live", { stock: (levels) => levels.forEach((level) => gauges.get(level.id)?.(level)) });
  return h("div", {},
    h("section", { class: "intro" },
      h("div", {}, title("Everything for the job, held for you while you pay"),
        h("p", {}, `Stock updates live from ${places.warehouses.length} warehouses. What you see is what is there.`),
        h("form", { class: "search", submit: (event) => { event.preventDefault(); go(address({ search: search.value.trim() }).slice(1)); } }, search, h("button", { class: "button" }, "Search"))),
      h("div", { class: "still", "aria-hidden": "true" }, ["HL-YL", "DR-18", "TP-05"].map(art))),
    h("div", { class: "filters" },
      h("nav", { class: "chips", "aria-label": "Categories" }, ["", ...categories].map((name) => h("a", { href: address({ category: name }), "aria-current": name === filter.category && "true" }, name || "All"))),
      h("div", { class: "row" },
        h("label", { class: "tick" }, h("input", { type: "checkbox", checked: filter.inStock, change: (event) => go(address({ inStock: event.target.checked }).slice(1)) }), "In stock only"),
        h("label", { class: "sort" }, "Sort", h("select", { change: (event) => go(address({ sort: event.target.value }).slice(1)) },
          [["NAME", "Name"], ["BESTSELLING", "Bestselling"], ["CHEAPEST", "Price, low to high"], ["DEAREST", "Price, high to low"]].map(([value, text]) => h("option", { value, selected: value === filter.sort }, text)))))),
    items.length === 0 ? h("div", { class: "panel" }, h("p", {}, "Nothing matches these filters."), h("p", { style: "margin-top:.8rem" }, h("a", { class: "button quiet", href: "#/" }, "Show everything"))) : h("ul", { class: "shelf" }, tiles),
    total > 24 && h("p", { class: "row", style: "margin-top:1.5rem" }, filter.page > 0 && h("a", { href: address({ page: filter.page - 1 }) }, "Previous"), (filter.page + 1) * 24 < total && h("a", { href: address({ page: filter.page + 1 }) }, "Next")));
}

async function productPage(query, id) {
  const product = await ask("GET", `/products/${id}`);
  const near = nearest(product), days = places.days[basket.city()];
  const amount = h("input", { type: "number", min: 1, max: 1000, value: 1, "aria-label": "Quantity", style: "width:5.5rem" });
  const stock = h("div", {}, gauge(product.available, product.held));
  listen("/live", { stock: (levels) => { const level = levels.find((item) => item.id === id); if (level) { Object.assign(product, { available: level.available }); stock.replaceChildren(...gauge(level.available, level.held).flat()); } } });
  return h("div", {}, h("p", {}, h("a", { href: "#/" }, "Back to the shop")),
    h("div", { class: "detail" }, h("div", { class: "picture big" }, art(product.sku)),
      h("div", {}, h("p", { class: "soft" }, `${product.category}, ${product.sku}`), title(product.name), h("p", { class: "lead" }, product.description),
        h("p", { class: "tagprice" }, money(product.priceMinor)), stock,
        h("div", { class: "row", style: "margin:1.2rem 0" }, amount, button("Add to basket", () => add(product, Math.max(1, Math.floor(Number(amount.value)) || 1)), { disabled: product.available === 0 })),
        near && h("p", {}, `Order now and it arrives in ${basket.city()} on ${arrival(near.days)}.`))),
    h("h2", {}, "Where it is"),
    h("div", { class: "scroll" }, h("table", {}, h("tr", {}, h("th", {}, "Warehouse"), h("th", { class: "number" }, "Available"), h("th", { class: "number" }, "Held"), h("th", {}, `To ${basket.city()}`)),
      product.stock.map((level) => h("tr", {}, h("td", {}, warehouseCity(level.warehouse)), h("td", { class: "number" }, level.available), h("td", { class: "number" }, level.held), h("td", {}, `${days[level.warehouse]} ${days[level.warehouse] === 1 ? "day" : "days"}`))))));
}

let drawer = null;
async function openBasket() {
  drawer?.close();
  const body = h("div", { class: "drawer-body" }, h("p", { class: "soft" }, "Loading"));
  drawer = dialog("Your basket", body, { class: "drawer" });
  const fill = async () => {
    const { key, lines } = basket.basket();
    const products = (await Promise.all(Object.keys(lines).map((id) => ask("GET", `/products/${id}`).catch((problem) => {
      if (problem.status !== 404) throw problem;
      basket.put(id, 0);
      return null;
    })))).filter(Boolean);
    header(location.hash.slice(1).split("?")[0] || "/");
    if (products.length === 0) return body.replaceChildren(h("p", {}, "Nothing in it yet."), h("p", { style: "margin-top:1rem" }, button("Keep looking", () => drawer.close(), { class: "button quiet" })));
    const change = (id, quantity) => { basket.put(id, Math.min(1000, quantity)); return fill(); };
    const total = products.reduce((sum, product) => sum + product.priceMinor * lines[product.id], 0);
    body.replaceChildren(
      h("ul", { class: "lines" }, products.map((product) => h("li", {}, h("div", { class: "thumb" }, art(product.sku)),
        h("div", {}, h("b", {}, product.name), product.available < lines[product.id] && h("p", { class: "wrong" }, product.available ? `Only ${product.available} left` : "Sold out"),
          h("div", { class: "stepper" }, h("button", { "aria-label": `One ${product.name} less`, click: () => change(product.id, lines[product.id] - 1) }, "\u2212"), h("span", {}, lines[product.id]),
            h("button", { "aria-label": `One ${product.name} more`, click: () => change(product.id, lines[product.id] + 1) }, "+"))),
        h("span", { class: "number" }, money(product.priceMinor * lines[product.id]))))),
      h("p", { class: "row between total" }, h("span", {}, "Total"), h("b", {}, money(total))),
      h("p", { class: "soft", style: "margin-bottom:1rem" }, `Delivery to ${basket.city()}. Placing the order holds these items while you pay.`),
      button(me ? "Place order" : "Sign in to order", async () => {
        if (!me) { drawer.close(); return go("/sign-in"); }
        const order = await ask("POST", "/orders", { city: basket.city(), lines: products.map((product) => ({ productId: product.id, quantity: lines[product.id] })) }, { "Idempotency-Key": key });
        basket.empty();
        drawer.close();
        go(`/orders/${order.id}`);
      }, { class: "button wide" }));
  };
  await fill().catch((problem) => body.replaceChildren(h("p", { class: "wrong" }, problem.message)));
}

/* ---------- orders ---------- */

async function orders(query) {
  const number = Number(query.get("page")) || 0;
  const { items, total } = await ask("GET", `/orders?page=${number}`);
  if (total === 0) return h("div", {}, title("No orders yet"), h("p", { style: "margin:1rem 0" }, "Orders you place appear here."), h("a", { class: "button", href: "#/" }, "Go to the shop"));
  return h("div", {}, title("My orders"),
    h("ul", { class: "order-list" }, items.map((order) => h("li", {}, h("a", { href: `#/orders/${order.id}` },
      h("span", {}, h("b", {}, order.lines.map((line) => `${line.quantity} \u00d7 ${line.productName}`).join(", ")), h("span", { class: "soft" }, `${when(order.createdAt)}, to ${order.city}`)),
      status(order), h("b", { class: "number" }, money(order.totalMinor)))))),
    h("p", { class: "row", style: "margin-top:1rem" }, number > 0 && h("a", { href: `#/orders?page=${number - 1}` }, "Newer"), (number + 1) * 20 < total && h("a", { href: `#/orders?page=${number + 1}` }, "Older")));
}

function countdown(order) {
  const end = new Date(order.heldUntil).getTime(), whole = end - new Date(order.createdAt).getTime();
  const time = h("b", {}), ring = h("div", { class: "ring" }, time);
  let done = false;
  const tick = () => {
    const left = Math.max(0, end - Date.now()), seconds = Math.ceil(left / 1000);
    time.textContent = `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
    ring.style.setProperty("--share", `${(100 * left) / whole}%`);
    if (left === 0 && !done) { done = true; setTimeout(show, 1500); }
  };
  tick();
  const timer = setInterval(tick, 250);
  onLeave.push(() => clearInterval(timer));
  return ring;
}

async function order(query, id) {
  const current = await ask("GET", `/orders/${id}`);
  const act = (path, body, message) => async () => {
    try { await ask("POST", `/orders/${id}/${path}`, body); say(message); } finally { show(); }
  };
  const ended = ["CANCELLED", "EXPIRED", "REFUNDING", "REFUNDED"].includes(current.status);
  const step = { HELD: 0, PAYING: 1, PAID: 2, SHIPPED: 3 }[current.status];
  const shipped = current.parcels.some((parcel) => parcel.shippedAt);
  if (["PAYING", "REFUNDING"].includes(current.status)) { const timer = setTimeout(show, 2500); onLeave.push(() => clearTimeout(timer)); }
  const names = Object.fromEntries(current.lines.map((line) => [line.productId, line.productName]));
  return h("div", {}, h("div", { class: "row between" }, title(`Order for ${current.city}`), status(current)),
    h("p", { class: "soft" }, `Placed ${when(current.createdAt)}`),
    !ended && h("ol", { class: "steps" }, ["Items held", "Payment", "Packed", "Shipped"].map((text, i) => h("li", { class: i < step || step === 3 ? "done" : i === step ? "now" : "" }, text))),
    current.status === "HELD" && h("section", { class: "pay" }, countdown(current),
      h("div", {}, h("h2", {}, `Pay ${money(current.totalMinor)}`), h("p", {}, "Your items are off the shelf and held for you until the time runs out. This is a demonstration, so no money moves."),
        h("div", { class: "row" }, button("Pay with a card", act("payment", { method: "card" }, "Thank you. Your order is on its way to the packers.")),
          button("Try a card that is declined", act("payment", { method: "declined-card" }, "Paid."), { class: "button quiet" }),
          button("Cancel order", act("cancellation", null, "Cancelled. The items are back on the shelf."), { class: "button quiet" })))),
    h("div", { class: "two" },
      h("section", {}, h("h2", {}, current.parcels.length === 1 ? "One parcel" : `${current.parcels.length} parcels`),
        current.parcels.map((parcel) => h("div", { class: "panel parcel" }, h("div", { class: "row between" }, h("b", {}, `From ${warehouseCity(parcel.warehouse)}`), h("span", { class: "soft" }, parcel.shippedAt ? `Left ${when(parcel.shippedAt)}` : ended ? "Not sent" : `${parcel.deliveryDays} ${parcel.deliveryDays === 1 ? "day" : "days"} on the road`)),
          h("p", {}, parcel.contents.map((item) => `${item.quantity} \u00d7 ${names[item.productId]}`).join(", ")))),
        h("div", { class: "panel" }, h("table", {}, current.lines.map((line) => h("tr", {}, h("td", {}, `${line.quantity} \u00d7 ${line.productName}`), h("td", { class: "number" }, money(line.unitPriceMinor * line.quantity)))),
          h("tr", {}, h("th", {}, "Total"), h("td", { class: "number" }, h("b", {}, money(current.totalMinor)))))),
        current.status === "PAID" && !shipped && h("p", { style: "margin-top:1rem" }, button("Return for a refund", act("refund", null, "Refunded."), { class: "button quiet" }))),
      h("section", { class: "map" }, network(places, current.parcels.map((parcel) => [parcel.warehouse, current.city])).element)));
}

/* ---------- control room ---------- */

const FEED = {
  "order.placed": ["placed", (data) => `Order from ${data.city}, ${money(data.totalMinor)}`],
  "order.paid": ["paid", (data) => `${money(data.totalMinor)} paid, ${data.warehouses.join(" and ")} to ${data.city}`],
  "order.expired": ["lost", (data) => `Order from ${data.city} was not paid in time`],
  "order.cancelled": ["lost", (data) => `Order from ${data.city} was cancelled`],
  "order.refunded": ["lost", (data) => `${money(data.totalMinor)} refunded to ${data.city}`],
  "parcel.shipped": ["paid", (data) => `Parcel left ${data.warehouse} for ${data.city}`],
};
const pieces = (parcel) => { const count = parcel.contents.reduce((sum, content) => sum + content.quantity, 0); return `${count} ${count === 1 ? "item" : "items"}`; };
const clock = new Intl.DateTimeFormat("en-IN", { hour: "2-digit", minute: "2-digit", hour12: false });

async function control() {
  if (!me?.admin) return null;
  const [first, waiting, lastSale, { items: products }] = await Promise.all([ask("GET", "/admin/control-room"), ask("GET", "/admin/orders?status=PAID&size=8"), ask("GET", "/admin/flash-sale").catch(() => null), ask("GET", "/products?size=100&inStock=true")]);
  const figures = h("dl", { class: "figures" }), chart = h("div", {}), best = h("div", {}), loads = h("div", {}), low = h("div", {}), feed = h("ol", { class: "feed" }), toShip = h("div", {});
  const map = network(places);
  const draw = (room) => {
    const { totals } = room;
    figures.replaceChildren(...[["Revenue, 24 hours", money(totals.revenueMinor)], ["Paid orders", totals.orders], ["Waiting for payment", totals.waitingForPayment], ["Parcels to ship", totals.parcelsToShip], ["Events on their way", totals.unsentEvents]].map(([name, value]) => h("div", {}, h("dt", {}, name), h("dd", {}, value))));
    chart.replaceChildren(bars(room.minutes.map((item) => ({ value: item.revenueMinor, orders: item.orders, label: clock.format(new Date(item.minute)) })), (point) => `${point.label}: ${money(point.value)} from ${point.orders} ${point.orders === 1 ? "order" : "orders"}`));
    const most = Math.max(1, ...room.bestsellers.map((item) => item.units));
    best.replaceChildren(room.bestsellers.length ? h("ul", { class: "meters" }, room.bestsellers.map((item) => h("li", {}, h("span", {}, item.name), h("span", { class: "number" }, item.units), h("i", { style: `width:${(100 * item.units) / most}%` })))) : h("p", {}, "No sales yet."));
    const full = Math.max(1, ...room.warehouses.map((item) => item.onHand));
    loads.replaceChildren(h("ul", { class: "meters" }, room.warehouses.map((item) => h("li", {}, h("span", {}, warehouseCity(item.warehouse), item.parcelsToShip > 0 && h("small", {}, ` ${item.parcelsToShip} to ship`)), h("span", { class: "number" }, item.onHand), h("i", { style: `width:${(100 * item.onHand) / full}%` })))));
    low.replaceChildren(room.lowStock.length ? h("ul", { class: "plain" }, room.lowStock.map((item) => h("li", {}, h("span", {}, item.name), h("b", {}, item.available || "Sold out")))) : h("p", {}, "Every shelf is well filled."));
  };
  const drawWaiting = ({ items, total }) => toShip.replaceChildren(total === 0 ? h("p", {}, "Every paid order has been shipped.") : h("div", {}, h("ul", { class: "plain" }, items.flatMap((item) => item.parcels.filter((parcel) => !parcel.shippedAt).map((parcel) =>
    h("li", {}, h("span", {}, h("b", {}, `${parcel.warehouse} to ${item.city}`), h("small", {}, ` ${pieces(parcel)} for ${item.customer}`)),
      button("Ship", async () => { await ask("POST", `/admin/orders/${item.id}/parcels/${parcel.warehouse}/shipment`); map.send(parcel.warehouse, item.city); refresh(); }, { class: "button small" }))))), total > items.length && h("p", { class: "soft" }, `and ${total - items.length} more orders`)));
  draw(first);
  drawWaiting(waiting);
  let queued = null;
  const refresh = () => { queued ??= setTimeout(async () => { queued = null; try { draw(await ask("GET", "/admin/control-room")); drawWaiting(await ask("GET", "/admin/orders?status=PAID&size=8")); } catch { /* the next event tries again */ } }, 700); };
  onLeave.push(() => clearTimeout(queued));
  const sale = saleDesk(products, lastSale);
  listen("/admin/live", {
    events: (events) => {
      for (const event of events) {
        const [kind, text] = FEED[event.type] ?? [];
        if (!kind) continue;
        feed.prepend(h("li", { class: kind }, h("time", {}, clock.format(new Date(event.createdAt))), text(event.data)));
        if (event.type === "order.paid") event.data.warehouses.forEach((code) => map.send(code, event.data.city));
      }
      while (feed.children.length > 11) feed.lastChild.remove();
      refresh();
    },
    simulation: (progress) => { sale.draw(progress); if (progress.verdict) refresh(); },
  });
  return h("div", { class: "control" }, h("div", { class: "row between" }, title("Control room"), h("p", { class: "beat" }, "Live")), figures,
    h("div", { class: "grid" },
      h("section", { class: "wide" }, h("h2", {}, "Revenue per minute"), chart),
      h("section", { class: "tall" }, h("h2", {}, "Parcels on the move"), map.element, h("h2", {}, "As it happens"), feed, h("p", { class: "hint" }, "New orders appear here.")),
      h("section", { class: "wide" }, first.simulationsEnabled ? sale.element : h("div", {}, h("h2", {}, "Bestsellers"), best)),
      h("section", {}, h("h2", {}, "To ship"), toShip),
      h("section", {}, h("h2", {}, "Items per warehouse"), loads),
      first.simulationsEnabled && h("section", {}, h("h2", {}, "Bestsellers"), best),
      h("section", {}, h("h2", {}, "Running low"), low)));
}

function saleDesk(products, last) {
  const people = crowd();
  const numbers = h("dl", { class: "sale-numbers" }), verdict = h("div", {});
  const start = form({
    productId: ["Product", {}, products.map((product) => [product.id, `${product.name} (${product.available})`])],
    buyers: ["Buyers", { type: "number", min: 1, max: 10000, value: 2000 }],
  }, "Start the rush", async (data) => { verdict.replaceChildren(); draw(await ask("POST", "/admin/flash-sale", { productId: data.productId, buyers: Number(data.buyers) })); }, true);
  const milliseconds = (value) => `${value < 10 ? value.toFixed(1) : Math.round(value)} ms`;
  function draw(sale) {
    people.draw(sale);
    const seconds = Math.max(0.001, sale.milliseconds / 1000);
    numbers.replaceChildren(...[["ordered", "Got one", sale.ordered], ["refused", "Sold out", sale.soldOut], ["", "Requests per second", Math.round(sale.arrived / seconds)], ["", "Half were served within", milliseconds(sale.p50)], ["", "99% within", milliseconds(sale.p99)]]
      .map(([kind, name, value]) => h("div", { class: kind }, h("dt", {}, name), h("dd", {}, value))));
    if (!sale.verdict) return;
    const good = sale.verdict.oversold === 0 && sale.verdict.ledgerErrors === 0 && sale.failed === 0;
    verdict.replaceChildren(h("p", { class: good ? "verdict" : "verdict bad" }, good
      ? `${sale.buyers.toLocaleString("en-IN")} buyers wanted ${sale.product}. There were ${sale.stockBefore}, and ${sale.verdict.unitsOrdered} were sold. None twice, and the stock log adds up.`
      : `Something went wrong: ${sale.verdict.oversold} oversold, ${sale.verdict.ledgerErrors} stock errors, ${sale.failed} failed requests.`),
      h("p", { class: "hint" }, `${sale.paid} paid, ${sale.declined} had a bad card and ${sale.walkedAway} left without paying. Unpaid items return to the shelf when their time runs out.`));
  }
  if (last) requestAnimationFrame(() => draw(last));
  return { draw, element: h("div", {}, h("h2", {}, "Flash sale"), h("p", { class: "hint" }, "Sends a crowd after one product at the same moment, through the same code as real orders."), start, people.element, numbers, verdict) };
}

/* ---------- stock ---------- */

async function stockPage() {
  if (!me?.admin) return null;
  const { items } = await ask("GET", "/products?size=100");
  const warehouses = places.warehouses.map((item) => item.code);
  const KIND = { RECEIVED: "Received", CORRECTED: "Corrected", HELD: "Held for an order", RELEASED: "Released", SHIPPED: "Shipped" };
  const signed = (number) => (number > 0 ? `+${number}` : String(number || ""));
  const change = (product) => {
    const box = dialog(`Change stock of ${product.name}`, form({
      warehouse: ["Warehouse", {}, places.warehouses.map((item) => [item.code, `${item.city}, ${product.stock.find((level) => level.warehouse === item.code)?.onHand ?? 0} on the shelf`])],
      difference: ["Add this many, or remove with a minus sign", { type: "number", value: 10 }], note: ["Reason", { value: "Delivery" }],
    }, "Save", async (data) => { await ask("POST", `/admin/products/${product.id}/stock`, { ...data, difference: Number(data.difference) }); box.close(); say("Stock updated."); show(); }));
  };
  const history = async (product) => {
    const moves = await ask("GET", `/admin/products/${product.id}/movements`);
    dialog(`Stock history of ${product.name}`, h("div", { class: "scroll" }, h("table", {}, h("tr", {}, ["When", "What", "Where", "Shelf", "Held"].map((text, i) => h("th", { class: i > 2 && "number" }, text))),
      moves.map((move) => h("tr", {}, h("td", {}, when(move.createdAt)), h("td", {}, KIND[move.kind], move.note && h("p", { class: "soft" }, move.note)), h("td", {}, move.warehouse), h("td", { class: "number" }, signed(move.onHandChange)), h("td", { class: "number" }, signed(move.heldChange)))))), { class: "large" });
  };
  const create = () => {
    const box = dialog("Add a product", form({ sku: ["SKU"], name: ["Name"], description: ["Description"], category: ["Category"], priceMinor: ["Price in rupees", { inputmode: "decimal" }] }, "Add product", async (data) => {
      const product = await ask("POST", "/admin/products", { ...data, priceMinor: Math.round(Number(data.priceMinor) * 100) || null });
      box.close(); say(`${product.name} was added. Its shelves are still empty.`); show();
    }));
  };
  return h("div", {}, h("div", { class: "row between" }, title("Stock"), button("Add a product", create)),
    h("p", { class: "soft", style: "margin-top:.4rem" }, "Each cell shows what can be sold. The small number is held for orders."),
    h("div", { class: "scroll", style: "margin-top:1.3rem" }, h("table", { class: "matrix" }, h("tr", {}, h("th", {}, "Product"), h("th", { class: "number" }, "Price"), warehouses.map((code) => h("th", { class: "number" }, code)), h("th", { class: "number" }, "All"), h("th", {})),
      items.map((product) => h("tr", {}, h("td", {}, h("div", { class: "row", style: "flex-wrap:nowrap" }, h("div", { class: "thumb" }, art(product.sku)), h("span", {}, h("b", {}, product.name), h("small", { class: "soft" }, ` ${product.sku}`)))), h("td", { class: "number" }, money(product.priceMinor)),
        warehouses.map((code) => { const level = product.stock.find((item) => item.warehouse === code) ?? { available: 0, held: 0 }; return h("td", { class: `number${level.available === 0 ? " none" : level.available < 5 ? " few" : ""}` }, level.available, level.held > 0 && h("small", {}, ` ${level.held}`)); }),
        h("td", { class: "number" }, h("b", {}, product.available)), h("td", {}, h("div", { class: "row", style: "flex-wrap:nowrap" }, button("Change", () => change(product), { class: "button quiet small" }), button("History", () => history(product), { class: "button quiet small" }))))))));
}

/* ---------- accounts ---------- */

const entered = (user) => { me = user; go(user.admin ? "/control" : "/"); if (basket.count() && !user.admin) setTimeout(openBasket, 300); };
const account = (name, intro, fields, action, path, other) => () => h("div", { class: "narrow" }, title(name), intro,
  form(fields, action, async (data) => entered(await ask("POST", path, data))), h("p", { style: "margin-top:1.5rem" }, other));
const EMAIL = ["Email", { type: "email", autocomplete: "email" }];
const signIn = account("Sign in", null, { email: EMAIL, password: ["Password", { type: "password", autocomplete: "current-password" }] }, "Sign in", "/session", ["New here? ", h("a", { href: "#/register" }, "Create an account")]);
const register = account("Create an account", null, { name: ["Name", { autocomplete: "name" }], email: EMAIL, password: ["Password, at least 8 characters", { type: "password", autocomplete: "new-password" }] }, "Create account", "/accounts", ["Already have one? ", h("a", { href: "#/sign-in" }, "Sign in")]);

/* ---------- pages ---------- */

const PAGES = [
  [/^\/$/, shop, "Shop"], [/^\/products\/([\w-]+)$/, productPage, "Product"], [/^\/orders$/, orders, "My orders"], [/^\/orders\/([\w-]+)$/, order, "Order"],
  [/^\/control$/, control, "Control room"], [/^\/stock$/, stockPage, "Stock"], [/^\/sign-in$/, signIn, "Sign in"], [/^\/register$/, register, "Create an account"],
];

async function show() {
  const mine = ++visit;
  onLeave.forEach((leave) => leave());
  onLeave = [];
  const [path, query] = (location.hash.slice(1) || "/").split("?");
  const [pattern, build, name] = PAGES.find(([candidate]) => candidate.test(path)) ?? [];
  let content;
  try {
    content = build ? await build(new URLSearchParams(query), ...path.match(pattern).slice(1)) : null;
  } catch (problem) {
    if (mine !== visit) return;
    if (problem.status === 401) { me = null; go("/sign-in"); return; }
    content = h("div", {}, title(problem.status === 404 ? "Not found" : "This page didn't load"), h("p", { style: "margin:1rem 0" }, problem.message), h("a", { class: "button", href: "#/" }, "Go to the shop"));
  }
  if (mine !== visit) return;
  content ??= h("div", {}, title("Not found"), h("p", { style: "margin:1rem 0" }, "There is no page at this address."), h("a", { class: "button", href: "#/" }, "Go to the shop"));
  document.title = `${name ?? "Not found"} - Holdfast`;
  document.body.classList.toggle("dark", path === "/control");
  header(path);
  page.replaceChildren(content);
}

addEventListener("hashchange", async (event) => {
  const moved = new URL(event.oldURL).hash.split("?")[0] !== new URL(event.newURL).hash.split("?")[0];
  await show();
  if (moved) { scrollTo(0, 0); page.focus({ preventScroll: true }); }
});
[me, places] = await Promise.all([ask("GET", "/session").catch(() => null), ask("GET", "/places")]);
show();
