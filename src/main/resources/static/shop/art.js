/** Drawings of the products. Plain shapes, drawn for this shop. Unknown products get a crate. */
const wood = "#c98a4b", steel = "#aebbc0", dark = "#24343a", red = "#d6452b", blue = "#2467a8", yellow = "#f4b400", green = "#0b7a55", white = "#fff", light = "#dfe7e8";
const box = (x, y, w, h, fill, r = 0, more = "") => `<rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${r}" fill="${fill}" ${more}/>`;
const path = (d, fill, more = "") => `<path d="${d}" fill="${fill}" ${more}/>`;
const line = (d, colour, width) => path(d, "none", `stroke="${colour}" stroke-width="${width}" stroke-linecap="round" stroke-linejoin="round"`);
const dot = (x, y, r, fill, more = "") => `<circle cx="${x}" cy="${y}" r="${r}" fill="${fill}" ${more}/>`;
const turn = (degrees, inner) => `<g transform="rotate(${degrees} 100 75)">${inner}</g>`;

const ART = {
  "DR-18": () => box(120, 48, 34, 7, steel, 2) + box(108, 40, 16, 23, dark, 3) + path("M48 34h54a8 8 0 0 1 8 8v20a8 8 0 0 1-8 8H82l-7 34H50l5-34h-7a10 10 0 0 1-10-10V44a10 10 0 0 1 10-10z", yellow) + path("M52 34h12v36H52z", dark) + box(42, 102, 46, 20, dark, 4) + path("M82 72h12l-4 14H79z", red),
  "SD-05": () => path("M66 40q0-14 16-14h36q16 0 16 14v34H66z", blue) + box(76, 34, 48, 11, dark, 5) + box(58, 74, 84, 18, dark, 4) + box(50, 92, 100, 9, light, 2) + box(50, 101, 100, 5, wood, 2) + path("M134 52h20q10 0 10 10v18h-14V66h-16z", steel),
  "JG-65": () => path("M46 52q0-20 22-20h54q30 0 30 24v22H46z", green) + path("M74 46h42q8 0 8 8v4H70v-6q0-6 4-6z", light) + box(38, 78, 124, 9, steel, 2) + path("M134 87h9v38l-9 8z", dark) + line("M134 96l-4 4 4 4-4 4 4 4-4 4 4 4", dark, 2),
  "HM-16": () => turn(35, box(94, 40, 13, 96, wood, 5) + box(92, 100, 17, 38, dark, 6) + path("M66 22h54q12 0 12 9v8q0 9-12 9H98q-4 0-6-4-10-10-36-6 8-16 26-16z", steel) + box(126, 20, 12, 30, "#8d9ca2", 3)),
  "SW-22": () => turn(-20, path("M62 56L178 72v10L62 96z", steel) + line("M66 97l5-5 4 4 5-5 4 4 5-5 4 3 5-5 4 3 5-5 4 3 5-5 4 3 5-5 4 3 5-4 4 2 5-4 4 2 5-4", "#8d9ca2", 2) + path("M22 48h34q10 0 10 10v38q0 10-10 10H36q-18 0-18-20V56q0-8 4-8zm14 16v24q0 6 6 6h8V64z", red, 'fill-rule="evenodd"')),
  "WR-12": () => turn(-40, box(48, 67, 104, 16, steel, 6) + dot(156, 75, 20, steel) + dot(156, 75, 10, light) + path("M52 53q-24 0-26 22 2 22 26 22 8 0 12-6l-20-7V66l20-7q-4-6-12-6z", steel) + box(76, 72, 52, 6, "#8d9ca2", 3)),
  "SC-06": () => turn(-35, box(20, 60, 66, 30, red, 12) + box(30, 66, 48, 5, "#f08a72", 2) + box(30, 79, 48, 5, "#a92f1a", 2) + box(84, 65, 10, 20, dark, 2) + box(94, 71, 74, 8, steel) + path("M168 71l14 4-14 4z", dark)),
  "PL-08": () => `<g transform="translate(18 12) scale(.82)">` + turn(20, path("M92 66q-34 16-40 76l16 2q8-42 38-62z", yellow) + path("M108 66q34 16 40 76l-16 2q-8-42-38-62z", yellow) + path("M84 70q-8-26 6-54h8v50zM116 70q8-26-6-54h-8v50z", steel) + dot(100, 68, 14, "#8d9ca2") + dot(100, 68, 5, dark)) + "</g>",
  "LV-60": () => box(14, 52, 172, 46, yellow, 4) + box(14, 88, 172, 10, dark, 2) + box(76, 60, 48, 20, "#c9f0c0", 10) + box(92, 61, 15, 18, white, 8) + line("M88 60v20M112 60v20", dark, 2) + dot(38, 71, 11, "#c9f0c0") + line("M38 61v20", dark, 2) + dot(162, 71, 11, "#c9f0c0") + line("M155 64l14 14", dark, 2),
  "TP-05": () => box(46, 28, 88, 88, yellow, 20) + dot(90, 72, 29, dark) + dot(90, 72, 18, light) + box(126, 98, 60, 15, "#fff3b0") + line("M136 98v7M146 98v10M156 98v7M166 98v10M176 98v7", dark, 2) + box(183, 94, 6, 26, steel, 1),
  "HL-YL": () => path("M42 92q0-62 58-62t58 62z", yellow) + path("M88 32q12-5 24 0v60H88z", "#ffd257") + box(26, 90, 148, 13, "#d99a00", 6) + line("M64 48q-10 14-10 34M136 48q10 14 10 34", "#d99a00", 4),
  "GL-LG": () => path("M64 128V78L52 50q-4-10 4-12 7-2 10 6l8 20V26q0-8 7-8t7 8v32h2V18q0-8 7-8t7 8v40h2V24q0-8 7-8t7 8v38h2V38q0-7 7-7t7 7v50l-8 40z", blue) + path("M74 72h64v20q-2 20-14 20H84q-12-8-10-40z", dark) + box(60, 118, 72, 20, light, 3) + box(60, 125, 72, 5, red),
  "GG-CL": () => line("M20 62q80-34 160 0", dark, 9) + path("M30 56h140q10 0 10 12v18q0 22-24 22h-26q-14 0-20-14-4-8-10-8t-10 8q-6 14-20 14H44q-24 0-24-22V68q0-12 10-12z", "#9fd4e8") + path("M40 66h40l-22 32H46q-12 0-12-12V72q0-6 6-6z", "#d3eff8") + line("M30 56h140q10 0 10 12v18q0 22-24 22h-26q-14 0-20-14-4-8-10-8t-10 8q-6 14-20 14H44q-24 0-24-22V68q0-12 10-12z", dark, 5),
  "TC-LD": () => path("M136 44l54-26v114l-54-26z", "#fff1a8") + path("M106 50h16l16-12v74l-16-12h-16z", dark) + box(22, 54, 86, 42, red, 8) + box(52, 46, 24, 10, dark, 3) + line("M34 64v22M42 64v22M86 64v22M94 64v22", "#a92f1a", 3),
  "PB-18": () => turn(30, path("M88 8h24l4 50H84z", wood) + dot(100, 20, 4, light) + box(74, 56, 52, 26, steel, 2) + line("M74 64h52M74 74h52", "#8d9ca2", 2) + path("M76 82h48l-4 50q-12 8-20 0-8 8-20 0z", "#5b3c22") + path("M77 112h46l-3 20q-12 8-20 0-8 8-20 0z", red)),
  "RL-09": () => box(36, 24, 112, 34, white, 10, `stroke="${light}" stroke-width="2"`) + box(36, 40, 112, 18, blue, 8) + line("M148 40h18v36H98v14", steel, 6) + box(89, 88, 18, 50, dark, 7),
};
const crate = () => box(50, 38, 100, 82, wood, 3) + line("M50 62h100M50 92h100M72 38v82M128 38v82", "#96612c", 4);

/** The drawings are constants from this file, so it is safe to insert them as markup. */
export function art(sku) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 200 150");
  svg.setAttribute("aria-hidden", "true");
  svg.innerHTML = (Object.hasOwn(ART, sku) ? ART[sku] : crate)();
  return svg;
}
