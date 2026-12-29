import { h } from "./kit.js";

const NS = "http://www.w3.org/2000/svg";
const s = (name, props, ...children) => {
  const element = document.createElementNS(NS, name);
  for (const [key, value] of Object.entries(props)) element.setAttribute(key, value);
  element.append(...children);
  return element;
};

/**
 * Cities and warehouses, placed by latitude and longitude. `send` lets a parcel travel along its
 * route; `routes` draws fixed ones.
 */
export function network(places, routes = []) {
  const width = 520, height = 520, edge = 46;
  const lats = places.cities.map((city) => city.lat), lons = places.cities.map((city) => city.lon);
  const [south, north, west, east] = [Math.min(...lats), Math.max(...lats), Math.min(...lons), Math.max(...lons)];
  const at = ({ lat, lon }) => [edge + ((lon - west) / (east - west)) * (width - 2 * edge), edge + ((north - lat) / (north - south)) * (height - 2 * edge)];
  const city = Object.fromEntries(places.cities.map((item) => [item.name, at(item)]));
  const warehouse = Object.fromEntries(places.warehouses.map((item) => [item.code, at(item)]));
  const curve = (code, name) => {
    const [x1, y1] = warehouse[code], [x2, y2] = city[name];
    return `M${x1} ${y1}Q${(x1 + x2) / 2 + (y2 - y1) * 0.18} ${(y1 + y2) / 2 - (x2 - x1) * 0.18} ${x2} ${y2}`;
  };
  const moving = s("g", {});
  const svg = s("svg", { viewBox: `0 0 ${width} ${height}`, class: "network", role: "img", "aria-label": "Warehouses and the cities they deliver to" });
  for (const place of places.cities) {
    const near = Object.entries(places.days[place.name]).sort((a, b) => a[1] - b[1])[0][0];
    if (warehouse[near][0] !== city[place.name][0]) svg.append(s("path", { d: curve(near, place.name), class: "lane" }));
  }
  routes.forEach(([code, name]) => svg.append(s("path", { d: curve(code, name), class: "route" })));
  svg.append(moving);
  const target = new Set(routes.map(([, name]) => name)), source = new Set(routes.map(([code]) => code));
  for (const place of places.cities) {
    const [x, y] = city[place.name], depot = places.warehouses.some((item) => item.city === place.name);
    if (!depot) svg.append(s("circle", { cx: x, cy: y, r: target.has(place.name) ? 7 : 4, class: target.has(place.name) ? "town goal" : "town" }));
    if (!depot || routes.length) {
      const label = s("text", { x: x + (x > width - 90 ? -10 : 10), y: y + 4, "text-anchor": x > width - 90 ? "end" : "start", class: "town-name" });
      label.textContent = depot ? "" : place.name;
      svg.append(label);
    }
  }
  for (const place of places.warehouses) {
    const [x, y] = warehouse[place.code];
    const label = s("text", { x, y: y + 4, "text-anchor": "middle" });
    label.textContent = place.code;
    svg.append(s("g", { class: routes.length === 0 || source.has(place.code) ? "depot" : "depot idle" }, s("rect", { x: x - 21, y: y - 12, width: 42, height: 24, rx: 3 }), label));
  }
  const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
  let travelling = 0;
  function send(code, name) {
    if (calm || document.hidden || travelling > 40 || !warehouse[code] || !city[name]) return;
    travelling++;
    const track = s("path", { d: curve(code, name), class: "track" });
    const parcel = s("circle", { r: 5, class: "parcel" });
    moving.append(track, parcel);
    const length = track.getTotalLength(), start = performance.now(), time = 900 + length * 3;
    const step = (now) => {
      const share = Math.min(1, (now - start) / time);
      const point = track.getPointAtLength(length * share);
      parcel.setAttribute("cx", point.x);
      parcel.setAttribute("cy", point.y);
      track.style.opacity = 1 - share;
      if (share < 1 && svg.isConnected) return requestAnimationFrame(step);
      track.remove();
      parcel.remove();
      travelling--;
    };
    requestAnimationFrame(step);
  }
  return { element: svg, send };
}

/** Bars over time, one series, with the exact value on hover or keyboard focus. */
export function bars(points, describe) {
  const width = 640, height = 190, base = height - 24, gap = 3, step = width / points.length;
  const top = Math.max(1, ...points.map((point) => point.value));
  const reading = h("p", { class: "reading", "aria-live": "off" }, "");
  const svg = s("svg", { viewBox: `0 0 ${width} ${height}`, class: "bars", role: "img", "aria-label": describe(points.at(-1)) });
  [0.5, 1].forEach((share) => svg.append(s("line", { x1: 0, x2: width, y1: base - share * (base - 14), y2: base - share * (base - 14), class: "grid" })));
  svg.append(s("line", { x1: 0, x2: width, y1: base, y2: base, class: "axis" }));
  points.forEach((point, i) => {
    const tall = point.value > 0 ? Math.max(3, (point.value / top) * (base - 14)) : 0;
    const x = i * step + gap / 2, w = step - gap, r = Math.min(4, tall);
    const bar = s("path", { class: "bar-mark", d: tall ? `M${x} ${base}V${base - tall + r}q0-${r} ${r}-${r}h${w - 2 * r}q${r} 0 ${r} ${r}V${base}z` : "" });
    const target = s("rect", { x: i * step, y: 0, width: step, height: base, fill: "transparent" });
    target.addEventListener("pointerenter", () => { reading.textContent = describe(point); bar.classList.add("on"); });
    target.addEventListener("pointerleave", () => { reading.textContent = describe(points.at(-1)); bar.classList.remove("on"); });
    svg.append(bar, target);
    if (i % 10 === 0 || i === points.length - 1) {
      const label = s("text", { x: i === 0 ? 0 : i === points.length - 1 ? width : x + w / 2, y: height - 6, "text-anchor": i === 0 ? "start" : i === points.length - 1 ? "end" : "middle" });
      label.textContent = point.label;
      svg.append(label);
    }
  });
  reading.textContent = describe(points.at(-1));
  return h("div", {}, reading, svg);
}

/** One square per buyer, coloured by what happened to them. */
export function crowd() {
  const canvas = h("canvas", { class: "crowd", role: "img", "aria-label": "Every buyer as one square" });
  return {
    element: canvas,
    draw(sale) {
      const ratio = devicePixelRatio || 1, width = canvas.clientWidth, height = 230;
      if (!width) return;
      let size = Math.floor(Math.sqrt((width * height) / sale.buyers));
      while (size > 1 && Math.floor(width / size) * Math.floor(height / size) < sale.buyers) size--;
      canvas.width = width * ratio;
      canvas.height = height * ratio;
      const context = canvas.getContext("2d"), columns = Math.floor(width / size), style = getComputedStyle(canvas);
      context.scale(ratio, ratio);
      const colour = (name) => style.getPropertyValue(name);
      const groups = [[sale.ordered, colour("--ordered")], [sale.soldOut + sale.failed, colour("--refused")], [sale.buyers, colour("--waiting")]];
      let index = 0, end = 0;
      for (const [count, fill] of groups) {
        end = Math.min(sale.buyers, end + count);
        context.fillStyle = fill;
        for (; index < end; index++) context.fillRect((index % columns) * size, Math.floor(index / columns) * size, size - (size > 4 ? 2 : size > 2 ? 1 : 0), size - (size > 4 ? 2 : size > 2 ? 1 : 0));
      }
    },
  };
}
