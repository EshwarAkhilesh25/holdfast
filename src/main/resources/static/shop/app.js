import { ask, button, form, h, money, say, when } from "./kit.js";
import * as basket from "./basket.js";

let me = null;
let visit = 0;
let onLeave = () => {};
const STATUS = {
  HELD: "Waiting for payment", PAYING: "Payment being confirmed", PAID: "Paid, to be shipped",
  SHIPPED: "Shipped", CANCELLED: "Cancelled", EXPIRED: "Not paid in time",
};
const status = (order) => h("span", { class: `status ${order.status}` }, STATUS[order.status]);
const title = (text) => h("h1", {}, text);
const go = (path) => { location.hash = path; };

function header(path) {
  const link = (to, text) => h("a", { href: `#${to}`, "aria-current": to === path && "page" }, text);
  const items = basket.count();
  document.getElementById("top").replaceChildren(h("nav", { class: "bar" },
    h("a", { class: "name", href: "#/" }, "Holdfast"),
    link("/", "Shop"),
    link("/basket", items ? `Basket (${items})` : "Basket"),
    me && link("/orders", "My orders"),
    me?.admin && link("/office", "Back office"),
    me
      ? h("button", { click: async () => { await ask("DELETE", "/session"); me = null; go("/"); show(); } }, `Sign out ${me.name}`)
      : link("/sign-in", "Sign in")));
}

function gauge(product) {
  const share = (part) => `width:${product.onHand ? (100 * part) / product.onHand : 0}%`;
  return h("div", {},
    h("div", { class: "gauge", "aria-hidden": "true" },
      h("i", { class: "free", style: share(product.available) }),
      h("i", { class: "held", style: share(product.held) })),
    h("p", { class: "count" }, product.available ? `${product.available} available` : "Sold out",
      product.held > 0 && h("span", { class: "soft" }, `, ${product.held} held for orders`)));
}

async function shop(query) {
  const text = query.get("search") ?? "";
  const page = Number(query.get("page")) || 0;
  const { items, total } = await ask("GET", `/products?size=24&page=${page}&search=${encodeURIComponent(text)}`);
  const at = (number) => `#/?page=${number}&search=${encodeURIComponent(text)}`;
  const input = h("input", { type: "search", "aria-label": "Search products", placeholder: "Name or SKU", value: text });
  return h("div", {},
    h("div", { class: "row between" }, title("Tools and workwear"),
      h("form", { class: "row", style: "flex-wrap:nowrap", submit: (event) => { event.preventDefault(); go(`/?search=${encodeURIComponent(input.value.trim())}`); } },
        input, h("button", { class: "button quiet" }, "Search"))),
    items.length === 0 && h("p", { style: "margin-top:2rem" }, text ? `Nothing matches "${text}".` : "The shelves are empty."),
    h("ul", { class: "shelf" }, items.map((product) => h("li", { class: "product" },
      h("div", { class: "about" }, h("h3", {}, product.name), h("p", { class: "soft" }, product.description)),
      h("div", { class: "label" }, h("span", { class: "price" }, money(product.priceMinor)), h("span", { class: "sku" }, product.sku)),
      h("div", { class: "buy" }, gauge(product),
        button("Add to basket", () => {
          const already = basket.basket().lines[product.id] ?? 0;
          if (already >= product.available) return say(`All ${product.available} available are already in your basket.`);
          basket.put(product.id, already + 1);
          header("/");
          say(`${product.name} is in your basket.`);
        }, { disabled: product.available === 0 }))))),
    total > 24 && h("p", { class: "row", style: "margin-top:1.5rem" },
      page > 0 && h("a", { href: at(page - 1) }, "Previous"),
      (page + 1) * 24 < total && h("a", { href: at(page + 1) }, "Next")));
}

async function basketPage() {
  const { key, lines } = basket.basket();
  const products = (await Promise.all(Object.keys(lines).map((id) =>
    ask("GET", `/products/${id}`).catch((problem) => {
      if (problem.status !== 404) throw problem;
      basket.put(id, 0);
      return null;
    })))).filter(Boolean);
  if (products.length === 0) {
    return h("div", {}, title("Your basket is empty"), h("p", { style: "margin:1rem 0" }, "Add something from the shop first."), h("a", { class: "button", href: "#/" }, "Go to the shop"));
  }
  const total = products.reduce((sum, product) => sum + product.priceMinor * lines[product.id], 0);
  const place = async () => {
    if (!me) return go("/sign-in");
    const body = { lines: products.map((product) => ({ productId: product.id, quantity: lines[product.id] })) };
    const order = await ask("POST", "/orders", body, { "Idempotency-Key": key });
    basket.empty();
    go(`/orders/${order.id}`);
  };
  return h("div", {}, title("Your basket"),
    h("div", { class: "scroll", style: "margin-top:1.3rem" }, h("table", {},
      h("tr", {}, h("th", {}, "Product"), h("th", {}, "Quantity"), h("th", { class: "number" }, "Price")),
      products.map((product) => h("tr", {},
        h("td", {}, product.name, product.available < lines[product.id] && h("p", { class: "wrong" }, product.available ? `Only ${product.available} left` : "Sold out")),
        h("td", {}, h("input", {
          type: "number", min: 0, max: 1000, style: "width:5.5rem", value: lines[product.id], "aria-label": `Quantity of ${product.name}`,
          change: (event) => { basket.put(product.id, Math.min(1000, Math.max(0, Math.floor(Number(event.target.value)) || 0))); show(); },
        })),
        h("td", { class: "number" }, money(product.priceMinor * lines[product.id])))),
      h("tr", {}, h("th", {}, "Total"), h("td", {}), h("td", { class: "number" }, h("b", {}, money(total)))))),
    h("p", { class: "row", style: "margin-top:1.3rem" }, button(me ? "Place order" : "Sign in to order", place),
      h("span", { class: "soft" }, "Placing the order holds the items for you while you pay.")));
}

const orderTable = (orders, extra) => h("div", { class: "scroll", style: "margin-top:1.3rem" }, h("table", {},
  h("tr", {}, h("th", {}, "Placed"), h("th", {}, "Items"), h("th", {}, "Status"), h("th", { class: "number" }, "Total"), extra && h("th", {})),
  orders.map((order) => h("tr", {},
    h("td", {}, extra ? when(order.createdAt) : h("a", { href: `#/orders/${order.id}` }, when(order.createdAt)), extra && h("p", { class: "soft" }, order.customer)),
    h("td", {}, order.lines.map((line) => `${line.quantity} × ${line.productName}`).join(", ")),
    h("td", {}, status(order)),
    h("td", { class: "number" }, money(order.totalMinor)),
    extra && h("td", {}, extra(order))))));

async function orders(query) {
  const page = Number(query.get("page")) || 0;
  const { items, total } = await ask("GET", `/orders?page=${page}`);
  if (total === 0) return h("div", {}, title("No orders yet"), h("p", { style: "margin:1rem 0" }, "Orders you place appear here."), h("a", { class: "button", href: "#/" }, "Go to the shop"));
  return h("div", {}, title("My orders"), orderTable(items),
    h("p", { class: "row", style: "margin-top:1rem" }, page > 0 && h("a", { href: `#/orders?page=${page - 1}` }, "Newer"),
      (page + 1) * 20 < total && h("a", { href: `#/orders?page=${page + 1}` }, "Older")));
}

async function order(query, id) {
  const current = await ask("GET", `/orders/${id}`);
  const open = current.status === "HELD";
  const time = h("b", {});
  if (open || current.status === "PAYING") {
    const end = new Date(current.heldUntil).getTime();
    let reloading = false;
    const tick = () => {
      const left = Math.max(0, Math.ceil((end - Date.now()) / 1000));
      time.textContent = `${Math.floor(left / 60)}:${String(left % 60).padStart(2, "0")}`;
      if ((left === 0 || !open) && !reloading) { reloading = true; setTimeout(show, 2000); }
    };
    tick();
    const timer = setInterval(tick, 500);
    onLeave = () => clearInterval(timer);
  }
  const pay = (method) => async () => {
    try {
      const result = await ask("POST", `/orders/${id}/payment`, { method });
      say(result.status === "PAID" ? "Paid. Thank you!" : "The payment is being confirmed.");
    } finally { show(); }
  };
  return h("div", {}, title("Your order"),
    h("p", { class: "row", style: "margin-top:.6rem" }, status(current), h("span", { class: "soft" }, `Placed ${when(current.createdAt)}`)),
    open && h("div", { class: "timer" }, time, h("span", {}, "left to pay. The items are held for you until then.")),
    h("div", { class: "scroll", style: "margin-top:1.3rem" }, h("table", {},
      h("tr", {}, h("th", {}, "Product"), h("th", { class: "number" }, "Quantity"), h("th", { class: "number" }, "Price")),
      current.lines.map((line) => h("tr", {}, h("td", {}, line.productName), h("td", { class: "number" }, line.quantity), h("td", { class: "number" }, money(line.unitPriceMinor * line.quantity)))),
      h("tr", {}, h("th", {}, "Total"), h("td", {}), h("td", { class: "number" }, h("b", {}, money(current.totalMinor)))))),
    open && h("section", {}, h("h2", {}, "Pay"), h("p", { class: "soft", style: "margin-bottom:.8rem" }, "This is a demonstration. No money moves."),
      h("div", { class: "row" }, button("Pay with a card", pay("card")), button("Try a card that is declined", pay("declined-card"), { class: "button quiet" }),
        button("Cancel order", async () => { await ask("POST", `/orders/${id}/cancellation`); say("Cancelled. The items are back on the shelf."); show(); }, { class: "button quiet" }))));
}

async function office() {
  if (!me?.admin) return null;
  const [summary, waiting, { items: products }] = await Promise.all([
    ask("GET", "/admin/summary"), ask("GET", "/admin/orders?status=PAID&size=50"), ask("GET", "/products?size=100"),
  ]);
  const { totals, lowStock } = summary;
  const history = h("div", {});
  const showHistory = async (product) => {
    const movements = await ask("GET", `/admin/products/${product.id}/movements`);
    const KIND = { RECEIVED: "Received", CORRECTED: "Corrected", HELD: "Held for an order", RELEASED: "Released", SHIPPED: "Shipped" };
    const signed = (number) => (number > 0 ? `+${number}` : String(number || ""));
    history.replaceChildren(h("h2", {}, `Stock history of ${product.name}`), h("div", { class: "scroll" }, h("table", {},
      h("tr", {}, h("th", {}, "When"), h("th", {}, "What"), h("th", { class: "number" }, "On the shelf"), h("th", { class: "number" }, "Held")),
      movements.map((move) => h("tr", {}, h("td", {}, when(move.createdAt)), h("td", {}, KIND[move.kind], move.note && h("p", { class: "soft" }, move.note)),
        h("td", { class: "number" }, signed(move.onHandChange)), h("td", { class: "number" }, signed(move.heldChange)))))));
    history.scrollIntoView({ block: "nearest" });
  };
  const adjust = async (product) => {
    const answer = prompt(`How many of "${product.name}" to add? Use a minus sign to remove.`);
    if (!answer) return;
    const difference = Number(answer);
    if (!Number.isInteger(difference)) return say("Enter a whole number.");
    await ask("POST", `/admin/products/${product.id}/stock`, { difference, note: difference > 0 ? "Delivery" : "Correction" });
    say("Stock updated.");
    show();
  };
  return h("div", {}, title("Back office"),
    h("dl", { class: "totals" },
      h("div", {}, h("dt", { class: "soft" }, "Paid in the last 24 hours"), h("dd", {}, money(totals.paidLastDayMinor))),
      h("div", {}, h("dt", { class: "soft" }, "Orders to ship"), h("dd", {}, totals.toShip)),
      h("div", {}, h("dt", { class: "soft" }, "Waiting for payment"), h("dd", {}, totals.waitingForPayment)),
      h("div", {}, h("dt", { class: "soft" }, "Low on stock"), h("dd", {}, lowStock.length), h("p", { class: "soft" }, lowStock.map((item) => item.name).join(", ")))),
    h("h2", {}, "To ship"),
    waiting.total === 0 ? h("p", {}, "Every paid order has been shipped.") : orderTable(waiting.items, (item) =>
      button("Mark as shipped", async () => { await ask("POST", `/admin/orders/${item.id}/shipment`); say("Marked as shipped."); show(); })),
    h("h2", {}, "Products"),
    h("div", { class: "scroll" }, h("table", {},
      h("tr", {}, h("th", {}, "Product"), h("th", { class: "number" }, "Price"), h("th", { style: "min-width:11rem" }, "Stock"), h("th", {})),
      products.map((product) => h("tr", {}, h("td", {}, product.name, h("p", { class: "soft" }, product.sku)), h("td", { class: "number" }, money(product.priceMinor)), h("td", {}, gauge(product)),
        h("td", {}, h("div", { class: "row" }, button("Change stock", () => adjust(product), { class: "button quiet" }), button("History", () => showHistory(product), { class: "button quiet" }))))))),
    history,
    h("h2", {}, "Add a product"),
    h("div", { class: "panel" }, form({
      sku: ["SKU"], name: ["Name"], description: ["Description"],
      priceMinor: ["Price in rupees", { inputmode: "decimal" }], quantity: ["Quantity", { type: "number", min: 0, value: 0 }],
    }, "Add product", async (data) => {
      const product = await ask("POST", "/admin/products", { ...data, priceMinor: Math.round(Number(data.priceMinor) * 100) || null, quantity: Number(data.quantity) });
      say(`${product.name} is on the shelf.`);
      show();
    }, true)));
}

const entered = (user) => { me = user; go(basket.count() ? "/basket" : user.admin ? "/office" : "/"); };

const signIn = () => h("div", {}, title("Sign in"),
  form({ email: ["Email", { type: "email", autocomplete: "email" }], password: ["Password", { type: "password", autocomplete: "current-password" }] },
    "Sign in", async (data) => entered(await ask("POST", "/session", data))),
  h("p", { style: "margin-top:1.5rem" }, "New here? ", h("a", { href: "#/register" }, "Create an account")));

const register = () => h("div", {}, title("Create an account"),
  form({ name: ["Name", { autocomplete: "name" }], email: ["Email", { type: "email", autocomplete: "email" }], password: ["Password, at least 8 characters", { type: "password", autocomplete: "new-password" }] },
    "Create account", async (data) => entered(await ask("POST", "/accounts", data))),
  h("p", { style: "margin-top:1.5rem" }, "Already have one? ", h("a", { href: "#/sign-in" }, "Sign in")));

const PAGES = [
  [/^\/$/, shop, "Shop"], [/^\/basket$/, basketPage, "Basket"], [/^\/orders$/, orders, "My orders"],
  [/^\/orders\/([\w-]+)$/, order, "Order"], [/^\/office$/, office, "Back office"],
  [/^\/sign-in$/, signIn, "Sign in"], [/^\/register$/, register, "Create an account"],
];

async function show() {
  const mine = ++visit;
  onLeave();
  onLeave = () => {};
  const [path, query] = (location.hash.slice(1) || "/").split("?");
  const [pattern, page, name] = PAGES.find(([candidate]) => candidate.test(path)) ?? [];
  let content;
  try {
    content = page ? await page(new URLSearchParams(query), ...path.match(pattern).slice(1)) : null;
  } catch (problem) {
    if (mine !== visit) return;
    if (problem.status === 401) { me = null; go("/sign-in"); return; }
    content = h("div", {}, title(problem.status === 404 ? "Not found" : "This page didn't load"), h("p", { style: "margin:1rem 0" }, problem.message), h("a", { class: "button", href: "#/" }, "Go to the shop"));
  }
  if (mine !== visit) return;
  content ??= h("div", {}, title("Not found"), h("p", { style: "margin:1rem 0" }, "There is no page at this address."), h("a", { class: "button", href: "#/" }, "Go to the shop"));
  document.title = `${name ?? "Not found"} - Holdfast`;
  header(path);
  document.getElementById("page").replaceChildren(content);
}

addEventListener("hashchange", async () => { await show(); scrollTo(0, 0); document.getElementById("page").focus({ preventScroll: true }); });
me = await ask("GET", "/session").catch(() => null);
show();
