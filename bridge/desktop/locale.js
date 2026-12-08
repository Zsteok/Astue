export const languages = [
  ["system", "跟随系统语言"], ["zh-CN", "简体中文"], ["en", "English"], ["zh-TW", "繁體中文"],
  ["ja", "日本語"], ["es", "Español"], ["fr", "Français"], ["de", "Deutsch"],
];
const codes = languages.slice(1).map(([id]) => id);
const response = await fetch("/ui.tsv").catch(() => null);
const rows = response?.ok ? (await response.text()).trimEnd().split(/\r?\n/) : [];
const table = new Map(rows.slice(1).map((row) => {
  const cells = row.split("\t");
  return [cells[0], Object.fromEntries(rows[0].split("\t").map((code, i) => [code, cells[i]]))];
}));
let locale = "zh-CN";

export function chooseLocale(value, preferences = navigator.languages) {
  if (codes.includes(value)) return value;
  for (const language of preferences) {
    const tag = language.toLowerCase();
    if (tag === "zh" || tag.startsWith("zh-")) return /-(hant|tw|hk|mo)(-|$)/.test(tag) ? "zh-TW" : "zh-CN";
    const base = tag.split("-")[0];
    if (codes.includes(base)) return base;
  }
  return "zh-CN";
}

export function t(text) {
  return table.get(text)?.[locale] || text;
}

// Remember the source of fixed labels and leave rendered messages and files alone.
const labels = [];
const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
while (walker.nextNode()) {
  const node = walker.currentNode;
  const [, before, key, after] = node.data.match(/^(\s*)(.*?)(\s*)$/s);
  if (table.has(key)) labels.push(() => { node.data = before + t(key) + after; });
}
for (const element of document.querySelectorAll("[aria-label],[title],[placeholder]")) {
  for (const attr of ["aria-label", "title", "placeholder"]) {
    const key = element.getAttribute(attr);
    if (table.has(key)) labels.push(() => element.setAttribute(attr, t(key)));
  }
}
const title = document.title;
export function setLocale(value) {
  locale = chooseLocale(value);
  document.documentElement.lang = locale;
  document.title = t(title);
  for (const apply of labels) apply();
}
