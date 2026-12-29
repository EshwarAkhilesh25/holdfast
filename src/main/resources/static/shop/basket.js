/**
 * The basket lives in this browser until the order is placed. Its key travels with the order and
 * changes only when the basket does, so pressing "Place order" twice still makes one order.
 */
const STORE = "holdfast.basket";
const newKey = () => Array.from(crypto.getRandomValues(new Uint8Array(16)), (n) => n.toString(16).padStart(2, "0")).join("");

export function basket() {
  try {
    return JSON.parse(localStorage.getItem(STORE)) ?? { key: newKey(), lines: {} };
  } catch {
    return { key: newKey(), lines: {} };
  }
}

export function put(productId, quantity) {
  const { lines } = basket();
  if (quantity > 0) lines[productId] = quantity;
  else delete lines[productId];
  localStorage.setItem(STORE, JSON.stringify({ key: newKey(), lines }));
}

export const empty = () => localStorage.removeItem(STORE);
export const count = () => Object.values(basket().lines).reduce((sum, quantity) => sum + quantity, 0);

const CITY = "holdfast.city";
export const city = () => localStorage.getItem(CITY) ?? "Pune";
export const deliverTo = (name) => localStorage.setItem(CITY, name);
