/** Builds an element. Strings always become text, never markup. */
export function h(name, props = {}, ...children) {
  const element = document.createElement(name);
  for (const [key, value] of Object.entries(props)) {
    if (value == null || value === false) continue;
    if (typeof value === "function") element.addEventListener(key, value);
    else element.setAttribute(key, value === true ? "" : value);
  }
  element.append(...children.flat(9).filter((child) => child != null && child !== false));
  return element;
}

const rupees = (digits) => new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", minimumFractionDigits: digits });
const [whole, exact] = [rupees(0), rupees(2)];
export const money = (minor) => (minor % 100 ? exact : whole).format(minor / 100);
const moment = new Intl.DateTimeFormat("en-IN", { dateStyle: "medium", timeStyle: "short" });
export const when = (text) => moment.format(new Date(text));

let hiding;
export function say(message) {
  const toast = document.getElementById("toast");
  toast.textContent = message;
  clearTimeout(hiding);
  hiding = setTimeout(() => (toast.textContent = ""), 5000);
}

export class Problem extends Error {
  constructor(status, body) {
    super(body?.detail ?? `The shop answered with error ${status}`);
    this.status = status;
    this.fields = body?.fields ?? {};
  }
}

const antiForgeryToken = () =>
  document.cookie.split("; ").find((part) => part.startsWith("XSRF-TOKEN="))?.slice(11) ?? "";

export async function ask(method, path, body, headers = {}) {
  let response;
  try {
    response = await fetch(`/api${path}`, {
      method,
      headers: {
        ...(body && { "Content-Type": "application/json" }),
        ...(method !== "GET" && { "X-XSRF-TOKEN": antiForgeryToken() }),
        ...headers,
      },
      body: body && JSON.stringify(body),
    });
  } catch {
    throw new Problem(0, { detail: "The shop can't be reached. Check that it is running." });
  }
  const text = await response.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { /* an answer without JSON */ }
  if (!response.ok) throw new Problem(response.status, data);
  return data;
}

/** A button that can't be pressed again while its work is running. */
export function button(text, work, props = {}) {
  const element = h("button", {
    type: "button", class: "button", ...props,
    click: async () => {
      element.disabled = true;
      try { await work(); } catch (problem) { say(problem.message); } finally { element.disabled = props.disabled ?? false; }
    },
  }, text);
  return element;
}

/** `inputs` maps field names to [label, attributes, options]. Problems appear below their field. */
export function form(inputs, action, work, wide) {
  const general = h("p", { class: "wrong", role: "alert" });
  const submit = h("button", { class: "button" }, action);
  const element = h("form", {
    class: wide ? "stack wide" : "stack", novalidate: true,
    submit: async (event) => {
      event.preventDefault();
      element.querySelectorAll("label .wrong").forEach((old) => old.remove());
      element.querySelectorAll("[aria-invalid]").forEach((old) => old.removeAttribute("aria-invalid"));
      general.textContent = "";
      submit.disabled = true;
      try {
        await work(Object.fromEntries(new FormData(element)));
      } catch (problem) {
        for (const [name, message] of Object.entries(problem.fields ?? {})) {
          const input = element.elements[name];
          if (!input) { general.textContent = message; continue; }
          input.setAttribute("aria-invalid", "true");
          input.after(h("span", { class: "wrong" }, message));
        }
        if (Object.keys(problem.fields ?? {}).length === 0) general.textContent = problem.message;
        element.querySelector("[aria-invalid]")?.focus();
      } finally { submit.disabled = false; }
    },
  },
  Object.entries(inputs).map(([name, [label, props = {}, options]]) => h("label", {}, label,
    options ? h("select", { name, ...props }, options.map(([value, text]) => h("option", { value }, text))) : h("input", { name, ...props }))),
  general, h("div", {}, submit));
  return element;
}

/** Opens content on top of the page. The browser handles focus and the Escape key. */
export function dialog(title, content, props = {}) {
  const element = h("dialog", { ...props, close: () => element.remove(), click: (event) => event.target === element && element.close() },
    h("div", { class: "row between" }, h("h2", {}, title), h("button", { type: "button", class: "close", "aria-label": "Close", click: () => element.close() }, "\u00d7")),
    content);
  document.body.append(element);
  element.showModal();
  return element;
}
