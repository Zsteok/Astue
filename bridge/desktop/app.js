import { languages, setLocale, t } from "./locale.js";

const byId = (id) => document.getElementById(id);
const svg = "http://www.w3.org/2000/svg";
const connection = byId("connection");
const prompt = byId("prompt");

const profiles = [
  ["neon", "Luna", "环月", "浅芋紫 · 月亮与星尘", "Qwen"],
  ["hydrogen", "Wren", "携云", "薄荷 · 云朵与晨露", "Gemini"],
  ["carbon", "Jade", "矿晶", "开心果绿 · 口袋里的宝石", "Llama"],
  ["amber", "Ember", "提灯", "杏桃 · 暖灯与毛线", "Claude"],
  ["gravity", "Skye", "星罗盘", "晴蓝 · 星星与风", "ChatGPT"],
];
const views = {
  overview: ["概览", "我的工作区"], chat: ["对话", "任务接续"], files: ["文件", "工作区文件"], diff: ["Git Diff", "改动审查"],
  artifacts: ["产物", "交付产物"], schedule: ["定时任务", "定时任务"],
};
const states = { idle: "已连接", running: "进行中", completed: "已完成",
  interrupted: "已暂停", failed: "任务报错" };
const backends = { mock: "离线演示", ollama: "Ollama · 本机", llama: "llama.cpp · 本机", codex: "Codex · 桌面桥" };

let token = "";
let state;
let revision = "";
let online = false;
let skill = "";
let cachedFiles = [];
let active = "chat";
let viewGeneration = 0;
let diffTimer = 0;
let pollGeneration = 0;
let previewUrl = "";
let previewMedia = null;
let profileSignature = "";
let activeRole = "neon";
let artifactCount;
try { const saved = localStorage.getItem("astue-role"); if (profiles.some((role) => role[0] === saved)) activeRole = saved; } catch {}

function node(tag, text = "", className = "") {
  const child = document.createElement(tag);
  child.textContent = text;
  if (className) child.className = className;
  return child;
}
function icon(name) {
  const wrapper = document.createElementNS(svg, "svg");
  wrapper.setAttribute("class", "icon");
  wrapper.setAttribute("aria-hidden", "true");
  const use = document.createElementNS(svg, "use");
  use.setAttribute("href", "#i-" + name);
  wrapper.append(use);
  return wrapper;
}
function button(text, glyph, action, classes = "button") {
  const control = node("button", "", classes);
  control.type = "button";
  if (glyph) control.append(icon(glyph));
  control.append(document.createTextNode(t(text)));
  control.onclick = action;
  return control;
}
function notice(text) {
  const message = byId("error");
  message.textContent = text;
  message.hidden = !text;
}
function connectDialog() {
  byId("connect-error").hidden = true;
  openPopup(byId("connection-dialog"));
}
function setConnection(text, value) {
  connection.querySelector("span").textContent = t(text);
  connection.dataset.state = value;
}
async function request(path, data, tag) {
  if (!token) throw new Error("请先连接工作区");
  const headers = { Authorization: "Bearer " + token };
  if (tag) headers["If-None-Match"] = '"' + tag + '"';
  if (data) headers["Content-Type"] = "application/json";
  const response = await fetch("/api/" + path, {
    method: data ? "POST" : "GET", headers, body: data ? JSON.stringify(data) : undefined,
    signal: AbortSignal.timeout(data ? 24000 : 7500),
  });
  if (response.status === 304) return null;
  if (response.status === 401) throw new Error("桥接令牌无效，请重新连接");
  if (!response.ok) throw new Error((await response.json()).error ?? ("连接错误 " + response.status));
  return response;
}
async function api(path, data, tag) {
  return (await request(path, data, tag))?.json();
}
function effect() {
  const model = state?.models.find((entry) => entry.id === byId("models").value);
  const control = byId("effort");
  const previous = control.value;
  control.replaceChildren(new Option(t("默认"), ""), ...(model?.effort ?? []).map((name) => new Option(name, name)));
  if ([...control.options].some((option) => option.value === previous)) control.value = previous;
}
function modelPanel(models) {
  const signature = JSON.stringify(models);
  if (signature === profileSignature) return;
  profileSignature = signature;
  const control = byId("models");
  const old = control.value;
  control.replaceChildren(new Option(t("后端默认"), ""), ...models.map((m) => new Option(m.label, m.id)));
  if (models.some((m) => m.id === old)) control.value = old;
  effect();
  refreshRoster();
}
function meter(label, value, percentage, detail) {
  const box = node("div", "", "meter");
  const line = node("div", "", "meter-head");
  line.append(node("strong", t(label)), node("span", t(value)));
  box.append(line);
  if (Number.isFinite(percentage)) {
    const progress = node("progress");
    progress.max = 100;
    progress.value = Math.max(0, Math.min(100, percentage));
    progress.setAttribute("aria-label", t(label));
    box.dataset.warn = percentage >= 90;
    box.append(progress);
  }
  if (detail) box.append(node("p", t(detail)));
  return box;
}
function quota(s) {
  const last = s?.usage?.last;
  const context = s?.usage?.modelContextWindow;
  const used = last?.totalTokens ?? last?.inputTokens;
  const usage = [
    meter("上下文", Number.isFinite(used) ? used.toLocaleString() + (context ? " / " + context.toLocaleString() : "") : "等待数据",
      context && Number.isFinite(used) ? 100 * used / context : undefined, s?.demoMetrics ? "最近一轮 · 演示数据" : "最近一轮"),
    meter("输入缓存", Number.isFinite(last?.cachedInputTokens) && last.inputTokens > 0 ?
      Math.round(100 * last.cachedInputTokens / last.inputTokens) + "%" : "无数据", undefined, s?.demoMetrics ? "演示数据" : ""),
  ];
  if (s?.mode === "mock" && s.demoMetrics) {
    usage.push(meter("Wren · 5 小时", "已用 38%", 38, "演示数据"),
      meter("Wren · 周窗口", "已用 64%", 64, "演示数据"),
      meter("Ember / Skye · 5 小时", "已用 91%", 91, "演示数据 · 接近额度"),
      meter("Ember / Skye · 周窗口", "已用 53%", 53, "演示数据"));
    byId("usage").replaceChildren(...usage);
    return;
  }
  const limits = Object.values(s?.limits?.rateLimitsByLimitId ?? {});
  if (!limits.length && s?.limits?.rateLimits) limits.push(s.limits.rateLimits);
  usage.push(meter("Wren", "无额度数据"), meter("Ember", "无额度数据"));
  if (!limits.length) usage.push(meter("Skye", "无额度数据"));
  for (const pool of limits) {
    for (const window of [pool.primary, pool.secondary].filter(Boolean)) {
      const time = window.resetsAt ? "重置于 " + new Date(window.resetsAt * 1000).toLocaleString() : "";
      const minutes = window.windowDurationMins;
      const period = minutes === 300 ? "5 小时" : minutes === 10080 ? "周窗口" : minutes ? minutes + " 分钟" : "";
      usage.push(meter([pool.limitName ?? pool.limitId ?? "Codex", period].filter(Boolean).join(" · "),
        "已用 " + window.usedPercent + "%", window.usedPercent, time));
    }
  }
  byId("usage").replaceChildren(...usage);
}
function messageNode(message) {
  const role = {
    userMessage: ["你", "mobile"], agentMessage: ["助手", "spark"], commandExecution: ["终端", "terminal"],
    fileChange: ["改动", "diff"], plan: ["计划", "stack"],
  }[message.type] ?? [message.type, "conversation"];
  const row = node("article", "", "message");
  row.dataset.kind = message.type;
  row.dataset.message = message.id;
  const glyph = node("span", "", "message-glyph");
  glyph.append(icon(role[1]));
  const body = node("div", "", "message-body");
  const header = node("div", "", "message-meta");
  header.append(node("b", t(role[0])));
  if (message.type === "agentMessage") {
    glyph.replaceChildren(portrait(activeRole));
    glyph.classList.add("message-portrait");
    header.append(button("复制", "", () => copyText(row.dataset.text), "quiet-button"));
    if ("speechSynthesis" in window) header.append(button("朗读", "", () => speak(row.dataset.text), "quiet-button"));
  }
  body.append(header, messageContent(message));
  row.dataset.text = message.text;
  row.append(glyph, body);
  return row;
}
function syncMessages(messages) {
  const container = byId("messages");
  const current = new Map([...container.children].map((entry) => [entry.dataset.message, entry]));
  const keep = new Set();
  for (let index = 0; index < messages.length; index++) {
    const message = messages[index];
    const row = current.get(message.id) ?? messageNode(message);
    if (row.dataset.text !== message.text) {
      row.querySelector(".message-content").replaceWith(messageContent(message));
      row.dataset.text = message.text;
    }
    if (container.children[index] !== row) container.insertBefore(row, container.children[index] ?? null);
    keep.add(row);
  }
  for (const child of [...container.children]) if (!keep.has(child)) child.remove();
}
function planBox(steps) {
  if (!steps.length) return [];
  const plan = node("div", "", "plan-box");
  plan.append(node("strong", "执行计划"));
  for (const step of steps) {
    const item = node("div", step.step, "plan-step");
    item.prepend(icon(step.status === "completed" ? "check" : step.status === "inProgress" ? "pulse" : "clock"));
    plan.append(item);
  }
  return [plan];
}
function cardNode(card) {
  const row = node("article", "", "approval");
  const heading = node("div", "", "approval-head");
  heading.append(icon("shield"), node("span", ({
    "item/commandExecution/requestApproval": "确认执行命令",
    "item/fileChange/requestApproval": "确认修改文件",
    "item/tool/requestUserInput": "需要你的回答",
  })[card.title] ?? card.title));
  row.append(heading);
  if (card.text) row.append(node("pre", card.text));
  const answers = new Map();
  for (const question of card.questions) {
    const label = node("label", question.question);
    const control = node(question.options?.length ? "select" : "input");
    if (question.options?.length) control.replaceChildren(new Option(t("请选择"), ""),
      ...question.options.map((option) => new Option(option.label + " · " + option.description, option.label)));
    label.append(control);
    row.append(label);
    answers.set(question.id, control);
  }
  const actions = node("div", "", "actions");
  for (const choice of card.kind === "question" ? ["send"] : card.options) {
    actions.append(button(({ accept: "同意一次", decline: "拒绝", cancel: "中断", send: "提交回答" })[choice], "",
      () => perform("respond", { id: card.id, decision: choice,
        answers: Object.fromEntries([...answers].map(([id, control]) => [id, control.value])) }),
      choice === "accept" || choice === "send" ? "button primary" : "button"));
  }
  row.append(actions);
  return row;
}
function acceptState(next) {
  if (!next || next.revision === revision) return;
  const [epoch, version] = next.revision.split(":");
  const [oldEpoch, oldVersion] = revision.split(":");
  if (epoch === oldEpoch && Number(version) < Number(oldVersion)) return;
  const old = state;
  revision = next.revision;
  state = next;
  const mode = backends[next.mode] ?? next.mode;
  setConnection(mode, next.status === "failed" ? "failed" : "online");
  byId("workspace-mode").textContent = t(mode);
  byId("privacy-title").textContent = t(next.mode === "codex" ? "Codex 账号与额度" : "本机运行");
  byId("privacy-text").textContent = t(next.mode === "mock" ? "演示无需模型与 API 密钥" :
    next.mode === "codex" ? "用量随现有账号结算" : "使用回环上的本机模型");
  byId("view-state").dataset.state = next.status;
  byId("view-state").textContent = t(states[next.status] ?? next.status);
  byId("view-state").hidden = active !== "chat";
  byId("sendButton").disabled = next.status === "running";
  byId("welcome").hidden = next.messages.length > 0 || next.cards.length > 0;
  byId("welcome-connect").hidden = true;
  if (!byId("welcome").hidden) byId("welcome").querySelector("p").textContent = t("工作区已连接，可以输入任务或从左侧打开文件与产物。");
  if (next.error || old?.error) notice(next.error ?? "");
  const scrolling = byId("chat-scroll");
  const nearBottom = scrolling.scrollHeight - scrolling.scrollTop - scrolling.clientHeight < 65;
  if (JSON.stringify(old?.messages) !== JSON.stringify(next.messages)) syncMessages(next.messages);
  if (JSON.stringify(old?.plan) !== JSON.stringify(next.plan)) byId("plan").replaceChildren(...planBox(next.plan));
  if (JSON.stringify(old?.cards) !== JSON.stringify(next.cards)) byId("cards").replaceChildren(...next.cards.map(cardNode));
  if (nearBottom) scrolling.scrollTop = scrolling.scrollHeight;
  modelPanel(next.models);
  updateSessionTools();
  if (online && next.status === "completed" && old?.status !== next.status) void fetchArtifactCount();
  quota(next);
}
async function perform(path, data) {
  try { acceptState(await api(path, data)); }
  catch (error) { notice(error.message); }
}
async function poll() {
  if (!token) return;
  const generation = pollGeneration;
  try {
    const next = await api("state", null, revision);
    if (generation !== pollGeneration) return;
    acceptState(next);
    if (!online) {
      online = true;
      syncOverview();
      void fetchArtifactCount();
      setConnection(backends[state.mode] ?? state.mode, state.status === "failed" ? "failed" : "online");
      notice(state.error);
      const result = await api("files").catch(() => ({ files: [] }));
      if (generation === pollGeneration) cachedFiles = result.files;
    }
  } catch (error) {
    if (generation !== pollGeneration) return;
    online = false;
    syncOverview();
    setConnection("连接中断", "failed");
    notice(error.message);
  }
}
byId("connect").onsubmit = async (event) => {
  event.preventDefault();
  const dialogError = byId("connect-error");
  const input = byId("token");
  const generation = ++pollGeneration;
  token = input.value.trim();
  artifactCount = undefined;
  updateSessionTools();
  revision = ""; online = false;
  try {
    const next = await api("state");
    if (generation !== pollGeneration) return;
    acceptState(next);
    online = true;
    syncOverview();
    void fetchArtifactCount();
    notice(next.error ?? "");
    input.value = "";
    byId("connection-dialog").close();
    const result = await api("files").catch(() => ({ files: [] }));
    if (generation === pollGeneration) cachedFiles = result.files;
    if (active !== "chat") await chooseView(active);
  } catch (error) {
    if (generation !== pollGeneration) return;
    token = "";
    dialogError.textContent = error.message;
    dialogError.hidden = false;
  }
};
byId("open-connect").onclick = connectDialog;
byId("welcome-connect").onclick = connectDialog;
const popupStack = [];
const closingPopups = new WeakMap();

function closePopup(dialog) {
  if (!dialog?.open || closingPopups.has(dialog)) return;
  if (matchMedia("(prefers-reduced-motion: reduce)").matches) { dialog.close(); return; }
  const animation = dialog.animate([{ opacity:1 }, { opacity:0 }], {
    duration:150, easing:"ease-in", fill:"forwards",
  });
  closingPopups.set(dialog, animation);
  animation.finished.then(() => {
    closingPopups.delete(dialog);
    if (dialog.open) dialog.close();
    animation.cancel();
  }).catch(() => {});
}

function openPopup(dialog, focus) {
  const closing = closingPopups.get(dialog);
  if (closing) { closingPopups.delete(dialog); closing.cancel(); }
  if (dialog.open) return;
  byId("suggestions").replaceChildren();
  const trigger = document.activeElement;
  popupStack.at(-1)?.dialog.setAttribute("data-covered", "");
  dialog.showModal();
  popupStack.push({ dialog, trigger });
  focus?.focus();
}

for (const dialog of document.querySelectorAll(".modal")) {
  dialog.addEventListener("cancel", (event) => {
    event.preventDefault();
    closePopup(dialog);
  });
  dialog.addEventListener("close", () => {
    closingPopups.get(dialog)?.cancel();
    closingPopups.delete(dialog);
    const index = popupStack.findIndex((entry) => entry.dialog === dialog);
    if (index === -1 || dialog.open) return;
    const wasTop = index === popupStack.length - 1;
    const [{ trigger }] = popupStack.splice(index, 1);
    dialog.removeAttribute("data-covered");
    if (wasTop) {
      const previous = popupStack.at(-1)?.dialog;
      previous?.removeAttribute("data-covered");
      if (trigger?.isConnected && (!previous || previous.contains(trigger))) trigger.focus({ preventScroll:true });
    }
  });
}

function openChoices(select) {
  if (select.disabled || select.multiple || select.size > 1 || !select.options.length) return false;
  const dialog = byId("choice-dialog");
  const options = byId("choice-options");
  const selected = select.selectedIndex;
  byId("choice-title").textContent = select.getAttribute("aria-label")
    || select.labels?.[0]?.firstChild?.textContent.trim() || t("请选择");
  options.replaceChildren(...[...select.options].flatMap((option, index) => {
    if (option.hidden) return [];
    const control = button(option.label, index === selected ? "check" : "", () => {
      dialog.close();
      if (select.selectedIndex !== index && select.isConnected) {
        select.selectedIndex = index;
        select.dispatchEvent(new Event("input", { bubbles:true }));
        select.dispatchEvent(new Event("change", { bubbles:true }));
      }
    });
    control.setAttribute("aria-pressed", index === selected);
    control.disabled = option.disabled || option.parentElement.disabled === true;
    return [control];
  }));
  select.focus({ preventScroll:true });
  openPopup(dialog, options.querySelector('[aria-pressed=true]:not(:disabled)') ?? options.querySelector("button:not(:disabled)"));
  return true;
}

document.addEventListener("mousedown", (event) => {
  const select = event.target;
  if (event.button === 0 && select instanceof HTMLSelectElement && !select.multiple && select.size <= 1)
    event.preventDefault();
}, true);
document.addEventListener("click", (event) => {
  if (event.target instanceof HTMLSelectElement && openChoices(event.target)) event.preventDefault();
}, true);
document.addEventListener("keydown", (event) => {
  if (!(event.target instanceof HTMLSelectElement)) return;
  const opens = event.key === "Enter" || event.key === " " || event.key === "F4" ||
    (event.key === "ArrowDown" && event.altKey);
  if (opens && openChoices(event.target)) event.preventDefault();
});
byId("choice-options").addEventListener("keydown", (event) => {
  const keys = ["ArrowUp","ArrowDown","Home","End"];
  if (!keys.includes(event.key)) return;
  const controls = [...event.currentTarget.querySelectorAll("button:not(:disabled)")];
  if (!controls.length) return;
  const index = controls.indexOf(document.activeElement);
  const next = event.key === "Home" ? 0 : event.key === "End" ? controls.length - 1
    : (index + (event.key === "ArrowDown" ? 1 : -1) + controls.length) % controls.length;
  event.preventDefault();
  controls[next].focus();
});

byId("devices").onclick = () => openPopup(byId("device-dialog"));
document.querySelectorAll(".close-dialog").forEach((control) => { control.onclick = () => closePopup(control.closest("dialog")); });
byId("models").onchange = () => {
  const selected = state?.models.find((model) => model.id === byId("models").value);
  if (selected?.role) rememberRole(selected.role);
  byId("effort").value = "";
  effect();
  refreshRoster();
};
byId("effort").onchange = () => { if (byId("role-dialog").open) renderRoleSheet(); };
byId("session-artifacts").onclick = () => chooseView("artifacts");
byId("export-conversation").onclick = exportConversation;
byId("role-trigger").onclick = openRoles;
byId("model-sheet").onclick = openRoles;
byId("refresh").onclick = () => token ? perform("refresh", {}) : connectDialog();
function syncOverview() {
  const connected = Boolean(state && online);
  byId("overview-mode").textContent = t(connected ? backends[state.mode] ?? state.mode : "桥接待连接");
  byId("overview-continue").textContent = t(connected ? "打开当前对话" : "连接工作区");
  byId("overview-description").textContent = t(connected
    ? "查看当前会话的步骤、修改和确认请求，或打开共享的工作区文件。"
    : "连接你自己的电脑或本机后端，查看改动、运行状态和待处理的确认。");
}
byId("overview-trigger").onclick = (event) => { event.preventDefault(); chooseView("overview"); };
byId("overview-rail").onclick = () => chooseView("overview");
byId("overview-continue").onclick = () => online ? chooseView("chat") : connectDialog();
for (const link of document.querySelectorAll("[data-overview-view]")) {
  link.onclick = () => chooseView(link.dataset.overviewView);
}

const desktopMaterial = document.documentElement;
const wideScreen = matchMedia("(min-width:851px)");
const reduceMotion = matchMedia("(prefers-reduced-motion: reduce)");
const mobileDock = matchMedia("(max-width:600px)");
const navigationDock = byId("navigation");
const dockLens = navigationDock.querySelector(".dock-selection");
const dockTabs = [...navigationDock.querySelectorAll("[data-view]")];
const dockIndex = (name) => dockTabs.findIndex((tab) => tab.dataset.view === name);
const dockState = { position: 0, bend: 0, lift: 0 };
const refractedTabs = new Set();
let dockFrame = 0, dockPointer = null, ignoreDockClick = false;
reduceMotion.addEventListener("change", resetDock);
mobileDock.addEventListener("change", resetDock);
navigationDock.addEventListener("pointerdown", beginDockDrag);
navigationDock.addEventListener("pointermove", followDockDrag);
navigationDock.addEventListener("pointerup", finishDockDrag);
navigationDock.addEventListener("pointercancel", finishDockDrag);
navigationDock.addEventListener("lostpointercapture", (event) => {
  if (event.target === navigationDock) finishDockDrag(event);
});
navigationDock.addEventListener("click", (event) => {
  if (!ignoreDockClick || event.detail === 0) return;
  ignoreDockClick = false;
  event.preventDefault();
  event.stopPropagation();
}, true);
const darkPreference = matchMedia("(prefers-color-scheme: dark)");
const settings = { mode: "system", theme: "petal", glass: "clear", language: "system" };
const choices = { mode: ["light", "dark", "system"], theme: ["petal", "mint"], glass: ["clear", "frost"],
  language: languages.map(([id]) => id) };
for (const [type, values] of Object.entries(choices)) {
  try {
    const saved = localStorage.getItem("astue-" + type);
    if (values.includes(saved)) settings[type] = saved;
  } catch {}
}
function remember(type, value) {
  settings[type] = value;
  try { localStorage.setItem("astue-" + type, value); } catch {}
}
const languageChoice = byId("ui-language");
function updateLocale() {
  setLocale(settings.language);
  languageChoice.replaceChildren(...languages.map(([id, name]) => new Option(t(name), id)));
  languageChoice.value = settings.language;
}
updateLocale();
function applyLanguage() {
  updateLocale();
  inspector(desktopMaterial.dataset.inspector === "open");
  syncOverview();
  profileSignature = "";
  if (state) {
    const current = state;
    const position = byId("chat-scroll").scrollTop;
    state = null;
    revision = "";
    byId("messages").replaceChildren();
    acceptState(current);
    byId("chat-scroll").scrollTop = position;
  } else {
    modelPanel([]);
    quota(null);
    updateSessionTools();
  }
  void chooseView(active);
}
languageChoice.onchange = () => {
  remember("language", languageChoice.value);
  applyLanguage();
};
window.addEventListener("languagechange", () => { if (settings.language === "system") applyLanguage(); });
function applyAppearance() {
  desktopMaterial.dataset.theme = settings.theme;
  desktopMaterial.dataset.glass = settings.glass;
  desktopMaterial.dataset.color = settings.mode === "system" ? (darkPreference.matches ? "dark" : "light") : settings.mode;
  for (const type of ["mode", "theme", "glass"]) {
    const options = [...document.querySelectorAll("[data-" + type + "-choice]")];
    const group = options[0].parentElement;
    const selected = options.findIndex((option) => option.dataset[type + "Choice"] === settings[type]);
    group.style.setProperty("--choice-count", options.length);
    group.style.setProperty("--choice-index", selected);
    options.forEach((option, index) => option.setAttribute("aria-pressed", index === selected));
  }
}
for (const type of ["mode", "theme", "glass"]) {
  for (const option of document.querySelectorAll("[data-" + type + "-choice]")) {
    option.onclick = () => {
      remember(type, option.dataset[type + "Choice"]);
      applyAppearance();
    };
  }
}
applyAppearance();
darkPreference.addEventListener("change", () => { if (settings.mode === "system") applyAppearance(); });
byId("theme").onclick = () => openPopup(byId("appearance-dialog"));
const inspectorPanel = byId("inspector");
const inspectorPopup = byId("inspector-dialog");
const stage = inspectorPanel.parentElement;
function inspector(open) {
  desktopMaterial.dataset.inspector = open ? "open" : "closed";
  const control = byId("toggle-inspector");
  control.setAttribute("aria-expanded", open);
  control.setAttribute("aria-label", t(open ? "收起运行面板" : "显示运行面板"));
  if (!wideScreen.matches && open) openPopup(inspectorPopup);
  else if (inspectorPopup.open) inspectorPopup.close();
}
function placeInspector() {
  const target = wideScreen.matches ? stage : inspectorPopup;
  if (inspectorPanel.parentElement !== target) target.append(inspectorPanel);
  inspector(wideScreen.matches);
}
placeInspector();
wideScreen.addEventListener("change", placeInspector);
inspectorPopup.addEventListener("close", () => { if (!wideScreen.matches && !inspectorPopup.open) inspector(false); });
byId("toggle-inspector").onclick = () => inspector(desktopMaterial.dataset.inspector !== "open");
const scrollAreas = document.querySelectorAll(".chat-scroll,.workspace-view,.overview-view,#inspector,.modal,.suggestions");
const pendingScrollEdges = new Set();
let scrollEdgeFrame = 0;

function scheduleScrollEdges(area) {
  if (!area) return;
  pendingScrollEdges.add(area);
  if (scrollEdgeFrame) return;
  scrollEdgeFrame = requestAnimationFrame(() => {
    scrollEdgeFrame = 0;
    const rows = [...pendingScrollEdges].map((element) => {
      const height = element.clientHeight;
      const range = height ? element.scrollHeight - height : 0;
      const offset = Math.max(0, element.scrollTop);
      const opacity = (distance) => range < 2 ? 0 : Math.round(Math.max(0, Math.min(1, (distance - 1) / 24)) * 100) / 100;
      return [element, opacity(offset), opacity(range - offset)];
    });
    pendingScrollEdges.clear();
    for (const [element, above, below] of rows) {
      element.toggleAttribute("data-scroll-above", above > 0);
      element.toggleAttribute("data-scroll-below", below > 0);
      const previous = scrollEdgeValues.get(element);
      if (previous?.[0] === above && previous[1] === below) continue;
      scrollEdgeValues.set(element, [above, below]);
      element.style.setProperty("--edge-above", above);
      element.style.setProperty("--edge-below", below);
    }
  });
}

const scrollEdgeValues = new WeakMap();
const scrollSizes = new ResizeObserver((entries) => {
  const padding = entries.map(({target}) => {
    const style = getComputedStyle(target);
    return [target, style.paddingTop, style.paddingBottom, style.paddingInlineStart, style.paddingInlineEnd];
  });
  for (const [target, top, bottom, start, end] of padding) {
    target.style.setProperty("--edge-pad-top", top);
    target.style.setProperty("--edge-pad-bottom", bottom);
    target.style.setProperty("--edge-pad-start", start);
    target.style.setProperty("--edge-pad-end", end);
    scheduleScrollEdges(target);
  }
});
const scrollContents = new MutationObserver((entries) => {
  for (const {target} of entries) scheduleScrollEdges(target.closest("[data-scroll-edges]"));
});
for (const area of scrollAreas) {
  area.setAttribute("data-scroll-edges", "");
  const top = node("span", "", "scroll-fade scroll-fade-top");
  const bottom = node("span", "", "scroll-fade scroll-fade-bottom");
  top.setAttribute("aria-hidden", "true");
  bottom.setAttribute("aria-hidden", "true");
  area.prepend(top);
  area.append(bottom);
  area.addEventListener("scroll", () => scheduleScrollEdges(area), { passive:true });
  scrollSizes.observe(area);
  scrollContents.observe(area, { childList:true, subtree:true, attributeFilter:["hidden","open"] });
  scheduleScrollEdges(area);
}
document.addEventListener("load", (event) => {
  if (event.target instanceof Element) scheduleScrollEdges(event.target.closest("[data-scroll-edges]"));
}, true);

document.addEventListener("pointerdown", (event) => {
  if (!event.target.closest("#suggestion-popup,#prompt,#slash,#mention")) byId("suggestions").replaceChildren();
  if (!event.isPrimary || event.button !== 0 || reduceMotion.matches) return;
  const target = event.target.closest("button:not(.nav-item,:disabled),a.button,a.brand,summary");
  if (!target) return;
  const rect = target.getBoundingClientRect();
  if (!rect.width || !rect.height) return;
  const x = Math.max(0, Math.min(1, (event.clientX - rect.left) / rect.width));
  const y = Math.max(0, Math.min(1, (event.clientY - rect.top) / rect.height));
  target.style.setProperty("--touch-x", Math.round(x * 100) + "%");
  target.style.setProperty("--touch-y", Math.round(y * 100) + "%");
  target.style.setProperty("--touch-bend", ((.5 - x) * 3).toFixed(2) + "deg");
}, { passive: true });
for (const layer of [document.querySelector(".mast"), byId("send")]) {
  let frame = 0;
  layer.addEventListener("pointermove", (event) => {
    if (event.pointerType !== "mouse" || reduceMotion.matches || frame) return;
    frame = requestAnimationFrame(() => {
      frame = 0;
      const rect = layer.getBoundingClientRect();
      layer.style.setProperty("--light-x", Math.round(event.clientX - rect.left) + "px");
      layer.style.setProperty("--light-y", Math.round(event.clientY - rect.top) + "px");
    });
  }, { passive: true });
  layer.addEventListener("pointerleave", () => {
    cancelAnimationFrame(frame); frame = 0;
    layer.style.removeProperty("--light-x"); layer.style.removeProperty("--light-y");
  });
}
const viewport = window.visualViewport;
const updateViewport = () => {
  if (!viewport) return;
  const open = document.activeElement === prompt && window.innerHeight - viewport.height > 105;
  desktopMaterial.dataset.keyboard = open;
  desktopMaterial.style.setProperty("--popup-center-x", Math.round(viewport.offsetLeft + viewport.width / 2) + "px");
  desktopMaterial.style.setProperty("--popup-center-y", Math.round(viewport.offsetTop + viewport.height / 2) + "px");
  desktopMaterial.style.setProperty("--popup-viewport-width", Math.round(viewport.width) + "px");
  desktopMaterial.style.setProperty("--popup-viewport-height", Math.round(viewport.height) + "px");
  if (open) desktopMaterial.style.setProperty("--visible-height", Math.round(viewport.height) + "px");
  else desktopMaterial.style.removeProperty("--visible-height");
};
viewport?.addEventListener("resize", updateViewport);
viewport?.addEventListener("scroll", updateViewport);
updateViewport();
prompt.addEventListener("focus", updateViewport);
prompt.addEventListener("blur", updateViewport);

byId("send").onsubmit = async (event) => {
  event.preventDefault();
  const text = prompt.value.trim();
  if (!token) { connectDialog(); return; }
  if (!text || state?.status === "running") return;
  try {
    acceptState(text === "/compact" ? await api("compact", {}) : await api("send", {
      text, model: byId("models").value, effort: byId("effort").value, skill,
    }));
    if (prompt.value.trim() === text) prompt.value = "";
    skill = "";
    byId("skill-selection").textContent = "";
    byId("suggestions").replaceChildren();
  } catch (error) { notice(error.message); }
};
prompt.onkeydown = (event) => {
  if (event.key === "Enter" && (event.metaKey || event.ctrlKey) && !event.isComposing) {
    event.preventDefault(); byId("send").requestSubmit();
  } else if (!event.isComposing) {
    const panel = byId("suggestions");
    const options = [...panel.children];
    const index = options.findIndex((option) => option.dataset.picked === "true");
    if (options.length && ["ArrowUp", "ArrowDown", "Enter"].includes(event.key)) {
      event.preventDefault();
      if (event.key === "Enter") options[Math.max(0, index)].click();
      else {
        const next = (Math.max(0, index) + (event.key === "ArrowDown" ? 1 : -1) + options.length) % options.length;
        options.forEach((option, position) => { option.dataset.picked = position === next; });
        options[next].scrollIntoView({ block: "nearest" });
      }
    } else if (event.key === "Escape") panel.replaceChildren();
  }
};
for (const [control, value] of [["slash", "/"], ["mention", "@"]]) {
  byId(control).onclick = () => {
    prompt.value += (prompt.value && !/\s$/.test(prompt.value) ? " " : "") + value;
    prompt.focus(); suggest();
  };
}
function suggestionRow(title, description, label, action) {
  const option = button("", "", action, "suggestion-row");
  const copy = node("span", "", "suggestion-copy");
  copy.append(node("strong", title));
  if (description) copy.append(node("small", description));
  option.append(copy, node("span", label, "suggestion-kind"));
  return option;
}
function suggest() {
  const word = prompt.value.match(/(?:^|\s)([/@][^\s]*)$/)?.[1] ?? "";
  const target = byId("suggestions");
  target.replaceChildren();
  if (!word) return;
  const completion = byId("skill-selection");
  const add = (title, subtitle, kind, action) => target.append(suggestionRow(title, subtitle, kind, action));
  if (word.startsWith("@")) {
    const query = word.slice(1).toLowerCase();
    for (const path of cachedFiles.filter((name) => name.toLowerCase().includes(query)).slice(0, 8)) {
      const slash = path.lastIndexOf("/");
      add(path.slice(slash + 1), slash < 0 ? "工作区根目录" : path.slice(0, slash), "文件", () => {
        prompt.value = prompt.value.slice(0, -word.length) + "@" + path + " ";
        target.replaceChildren(); prompt.focus();
      });
    }
  } else if (state) {
    const query = word.slice(1).toLowerCase();
    const builtins = state.mode === "mock" ? [
      { name: "tour", description: "查看步骤、额度示例和确认卡片。" },
      { name: "card", description: "打开一张演示确认卡。" },
      { name: "error", description: "查看执行中断时的反馈。" },
    ] : [{ name: "compact", description: "压缩当前 Codex 会话的上下文。" }];
    for (const entry of [...builtins, ...state.skills, ...state.plugins].filter(
      (item) => item.name?.toLowerCase().includes(query)).slice(0, 10)) {
      add("/" + entry.name, entry.description ?? (entry.id ? "从当前后端同步" : ""),
        entry.path ? "技能" : entry.id ? "插件" : "内置", () => {
          if (entry.id && !entry.path) { report("已发现插件，由当前后端提供调用入口"); return; }
          skill = entry.path ?? "";
          prompt.value = entry.path ? prompt.value.slice(0, -word.length) : "/" + entry.name;
          completion.textContent = skill ? "Skill · " + entry.name : "";
          target.replaceChildren(); prompt.focus();
        });
    }
  }
  target.firstElementChild?.setAttribute("data-picked", "true");
}
prompt.oninput = suggest;

modelPanel([]);
quota(null);
updateSessionTools();
async function monitor() {
  await poll();
  setTimeout(monitor, 1050);
}
const launchView = location.hash.slice(1);
const previewLink = desktopMaterial.hasAttribute("data-live-preview") && Object.hasOwn(views, launchView);
void chooseView(previewLink || launchView === "overview" ? launchView : "chat");
void monitor();

function showPanel(body) { byId("workspace").replaceChildren(...body); }
function empty(text) { return node("div", t(text), "weather-empty"); }
function clearPreview() {
  previewMedia?.pause();
  previewMedia = null;
  if (previewUrl) URL.revokeObjectURL(previewUrl);
  previewUrl = "";
}
async function chooseView(name) {
  if (!Object.hasOwn(views, name)) return;
  clearTimeout(diffTimer);
  active = name;
  const turn = ++viewGeneration;
  clearPreview();
  const [label, title] = views[name];
  byId("view-title").textContent = t(title);
  byId("view-context").textContent = t("工作区") + " / " + t(label);
  byId("chat-view").hidden = name !== "chat";
  byId("overview-view").hidden = name !== "overview";
  byId("workspace-view").hidden = name === "chat" || name === "overview";
  moveDock(name);
  byId("view-state").hidden = name !== "chat" || !state;
  for (const nav of document.querySelectorAll("[data-view]")) {
    if (nav.dataset.view === name) nav.setAttribute("aria-current", "page");
    else nav.removeAttribute("aria-current");
  }
  if (name === "overview") { syncOverview(); return; }
  if (name === "chat") return;
  if (!token) {
    showPanel([empty("连接后查看" + label), button("连接工作区", "key", connectDialog, "button primary")]);
    return;
  }
  if (name === "diff") {
    watchDiff(turn);
    return;
  }
  showPanel([empty("读取中…")]);
  try {
    const data = await api(name);
    if (turn !== viewGeneration) return;
    if (name === "schedule") renderSchedule(data);
    else {
      if (name === "files") cachedFiles = data.files;
      if (name === "artifacts") { artifactCount = data.files.length; updateSessionTools(); }
      renderFiles(name, data.files);
    }
  } catch (error) {
    if (turn === viewGeneration) showPanel([empty(error.message), button("重试", "refresh", () => chooseView(name))]);
  }
}
document.querySelectorAll("[data-view]").forEach((nav) => { nav.onclick = () => chooseView(nav.dataset.view); });
function moveDock(name) {
  const previous = navigationDock.dataset.active;
  if (previous === name) return;
  navigationDock.dataset.active = name;
  if (!mobileDock.matches || reduceMotion.matches || previous === "overview" || name === "overview") {
    resetDock();
  } else {
    settleDock(dockIndex(name));
  }
}

function resetDock() {
  cancelAnimationFrame(dockFrame);
  dockPointer = null;
  ignoreDockClick = false;
  clearDockDrawing();
}

function clearDockDrawing() {
  dockFrame = 0;
  Object.assign(dockState, { position: Math.max(0, dockIndex(navigationDock.dataset.active)), bend: 0, lift: 0 });
  dockLens.style.removeProperty("transform");
  dockLens.style.removeProperty("--reflected-light");
  dockLens.style.removeProperty("--reflection-side");
  for (const tab of refractedTabs) tab.style.removeProperty("--optical-shift");
  refractedTabs.clear();
}

function drawDock(position, bend, lift) {
  Object.assign(dockState, { position, bend, lift });
  const tension = Math.abs(bend);
  const width = .99 + .23 * tension + .061 * lift;
  const height = 1 - .10 * tension + .079 * lift;
  const inset = Math.max(0, (width - 1) / 2 - .036);
  const center = Math.max(inset, Math.min(dockTabs.length - 1 - inset, position));
  dockLens.style.transform = `translate3d(${center * 100}%,0,0) skewX(${-bend * 8}deg) scale(${width},${height})`;
  dockLens.style.setProperty("--reflected-light", .18 + .66 * tension + .13 * lift);
  dockLens.style.setProperty("--reflection-side", bend < 0 ? -1 : 1);
  for (const [index, tab] of dockTabs.entries()) {
    const proximity = Math.max(0, 1 - Math.abs(position - index) / .87);
    const refraction = bend * proximity;
    if (Math.abs(refraction) > .015) {
      tab.style.setProperty("--optical-shift",
        `translateX(${refraction * 2.4}px) skewX(${-refraction * 7}deg) scale(${1 + Math.abs(refraction) * .085},${1 - Math.abs(refraction) * .042})`);
      refractedTabs.add(tab);
    } else if (refractedTabs.delete(tab)) {
      tab.style.removeProperty("--optical-shift");
    }
  }
}

function settleDock(target) {
  cancelAnimationFrame(dockFrame);
  const { position, bend, lift } = dockState;
  const distance = target - position;
  const strength = Math.min(1, Math.abs(distance) + Math.abs(bend));
  if (strength < .012 && Math.abs(lift) < .015) { clearDockDrawing(); return; }
  const direction = Math.sign(distance);
  const duration = 350 + 34 * Math.min(2, Math.abs(distance));
  const start = performance.now();
  function frame(now) {
    const progress = Math.min(1, (now - start) / duration);
    if (progress >= 1) { clearDockDrawing(); return; }
    const glide = Math.min(1, progress / .75);
    const travel = 1 - (1 - glide) ** 3;
    const stretch = Math.sin(Math.PI * glide) ** 2;
    const arrival = Math.sin(Math.PI * Math.max(0, (progress - .52) / .48)) ** 2;
    const carry = (1 - progress) ** 3;
    drawDock(position + distance * travel + direction * .062 * strength * arrival,
      Math.max(-1, Math.min(1, bend * carry + direction * strength * stretch)),
      lift * carry + strength * arrival);
    dockFrame = requestAnimationFrame(frame);
  }
  dockFrame = requestAnimationFrame(frame);
}

function beginDockDrag(event) {
  if (!event.isPrimary || event.button !== 0) return;
  ignoreDockClick = false;
  if (!mobileDock.matches || reduceMotion.matches || navigationDock.dataset.active === "overview") return;
  dockPointer = { id: event.pointerId, x: event.clientX, y: event.clientY, dragging: false };
}

function followDockDrag(event) {
  const pointer = dockPointer;
  if (pointer?.id !== event.pointerId) return;
  if (!pointer.dragging) {
    const dx = Math.abs(event.clientX - pointer.x);
    const dy = Math.abs(event.clientY - pointer.y);
    if (dy > 7 && dy > dx) { dockPointer = null; return; }
    if (dx < 7) return;
    const bounds = navigationDock.getBoundingClientRect();
    const first = dockTabs[0].getBoundingClientRect();
    if (!first.width) { dockPointer = null; return; }
    cancelAnimationFrame(dockFrame);
    dockFrame = 0;
    pointer.dragging = true;
    pointer.cell = first.width;
    pointer.origin = first.left + first.width / 2;
    pointer.position = dockState.position;
    pointer.bend = dockState.bend;
    pointer.top = bounds.top;
    pointer.bottom = bounds.bottom;
    navigationDock.setPointerCapture(event.pointerId);
  }
  updateDockPointer(pointer, event.clientX);
  if (!dockFrame) {
    dockFrame = requestAnimationFrame(() => {
      dockFrame = 0;
      drawDock(pointer.position, pointer.bend, .18);
    });
  }
}

function updateDockPointer(pointer, x) {
  const position = Math.max(0, Math.min(dockTabs.length - 1, (x - pointer.origin) / pointer.cell));
  const delta = position - pointer.position;
  pointer.position = position;
  if (Math.abs(delta) > .006) {
    pointer.bend = pointer.bend * .30 + Math.max(-1, Math.min(1, delta * 4)) * .70;
  }
}

function finishDockDrag(event) {
  const pointer = dockPointer;
  if (pointer?.id !== event.pointerId) return;
  dockPointer = null;
  if (!pointer.dragging) return;
  cancelAnimationFrame(dockFrame);
  dockFrame = 0;
  ignoreDockClick = event.type === "pointerup";
  if (ignoreDockClick) updateDockPointer(pointer, event.clientX);
  drawDock(pointer.position, pointer.bend, .18);
  const inside = event.type === "pointerup" && event.clientY >= pointer.top - 22 && event.clientY <= pointer.bottom + 22;
  const target = inside ? Math.round(pointer.position) : dockIndex(navigationDock.dataset.active);
  const name = dockTabs[target].dataset.view;
  if (name === navigationDock.dataset.active) settleDock(target);
  else void chooseView(name);
}
function watchDiff(generation) {
  const status = node("p", t("读取中…"), "diff-live-status context-label");
  status.setAttribute("role", "status");
  const result = node("div");
  const turn = button("本轮差异", "diff", () => {
    showPanel([button("实时改动", "refresh", () => chooseView("diff")), diffContent(state?.diff)]);
    clearTimeout(diffTimer);
  });
  showPanel([turn, status, result]);
  let displayed;
  let revision = "";
  async function check() {
    if (generation !== viewGeneration || !result.isConnected) return;
    if (!document.hidden) {
      try {
        const data = await api("diff", null, revision);
        if (generation !== viewGeneration || !result.isConnected) return;
        const selection = window.getSelection();
        if (data && (selection?.isCollapsed !== false || !result.contains(selection.anchorNode))) {
          revision = data.revision ?? "";
          if (data.diff !== displayed) {
            displayed = data.diff;
            const view = byId("workspace-view");
            const offset = view.scrollTop;
            result.replaceChildren(diffContent(displayed));
            view.scrollTop = offset;
          }
        }
        status.dataset.error = "false";
        status.textContent = t("实时查看中");
      } catch {
        if (generation !== viewGeneration || !result.isConnected) return;
        status.dataset.error = "true";
        status.textContent = t("差异读取失败，正在重试");
      }
    }
    diffTimer = setTimeout(check, 1500);
  }
  void check();
}
function diffContent(diff) {
  if (!diff) return empty("当前没有可审查的改动。");
  const box = node("div", "", "mono diff-box");
  for (const value of diff.split("\n")) {
    const row = node("span", value || " ", "diff-line");
    row.dataset.kind = /^(diff |index |@@|\+\+\+|---)/.test(value) ? "meta" :
      value.startsWith("+") ? "add" : value.startsWith("-") ? "remove" : "context";
    box.append(row);
  }
  return box;
}
function renderFiles(name, paths) {
  if (!paths.length) { showPanel([empty(name === "files" ? "当前没有已共享的工作区文件。" : "当前没有可用产物。")]); return; }
  const tools = node("div", "", "file-toolbox");
  const search = node("input");
  search.type = "search";
  search.setAttribute("aria-label", t("按文件名搜索"));
  search.placeholder = t("按文件名搜索");
  tools.append(search, button("刷新", "refresh", () => chooseView(name)));
  const results = node("div", "", "grouped-files");
  const list = () => {
    const query = search.value.trim().toLowerCase();
    const groups = new Map();
    for (const path of paths.filter((file) => file.toLowerCase().includes(query)).slice(0, 300)) {
      const file = path.split("/").pop();
      const ext = file.includes(".") ? file.split(".").pop().toLowerCase() : "";
      const group = name === "files" ? "工作区文件" : /^(png|jpe?g|gif|webp)$/.test(ext) ? "图片" :
        /^(wav|mp3|mp4|webm|ogg)$/.test(ext) ? "音视频" :
        /^(pdf|docx?|xlsx?|pptx?|wps|apk)$/.test(ext) ? "文档与安装包" : "代码与文本";
      if (!groups.has(group)) groups.set(group, []);
      const row = node("li");
      const hit = button("", "", () => openFile(name, path), "file-row");
      hit.setAttribute("aria-label", path);
      const badge = node("span", "", "file-badge");
      badge.append(icon(name === "files" ? "folder" : "stack"));
      const copy = node("span", "", "file-copy");
      copy.append(node("strong", file), node("small", path.includes("/") ? path.slice(0, -file.length - 1) : group));
      hit.append(badge, copy, node("span", ext ? ext.toUpperCase() : "文件", "file-kind"),
        icon("chevron"));
      row.append(hit);
      groups.get(group).push(row);
    }
    results.replaceChildren(...[...groups].map(([title, rows]) => {
      const section = node("section", "", "file-group");
      const header = node("div", "", "file-group-heading");
      header.append(node("h3", t(title)), node("span", String(rows.length)));
      const entries = node("ul", "", "list");
      entries.append(...rows);
      section.append(header, entries);
      return section;
    }));
    if (!groups.size) results.append(empty("没有匹配的文件。"));
  };
  search.oninput = list;
  list();
  showPanel([tools, results]);
}
const mediaTypes = { png: "image/png", jpg: "image/jpeg", jpeg: "image/jpeg", gif: "image/gif", webp: "image/webp",
  mp3: "audio/mpeg", wav: "audio/wav", ogg: "audio/ogg", mp4: "video/mp4", webm: "video/webm" };
function mediaTime(seconds) {
  const total = Number.isFinite(seconds) ? Math.max(0, Math.floor(seconds)) : 0;
  const minutes = Math.floor(total / 60);
  const remainder = String(total % 60).padStart(2, "0");
  if (minutes < 60) return `${minutes}:${remainder}`;
  return `${Math.floor(minutes / 60)}:${String(minutes % 60).padStart(2, "0")}:${remainder}`;
}

function mediaPlayer(category, source, file) {
  const frame = node("div", "", "glass-player");
  const media = node(category, "", "file-preview");
  media.src = source;
  media.preload = "metadata";
  media.setAttribute("aria-label", file);
  if (category === "video") media.playsInline = true;
  previewMedia = media;

  const controls = node("div", "", "player-controls");
  const timing = node("div", "", "player-timing");
  const value = node("output", "0:00 / 0:00");
  const timeline = node("input");
  timeline.type = "range";
  timeline.min = "0";
  timeline.max = "1";
  timeline.step = "0.1";
  timeline.value = "0";
  timeline.disabled = true;
  timeline.setAttribute("aria-label", t("播放进度"));
  timeline.oninput = () => { media.currentTime = Number(timeline.value); };
  timing.append(timeline, value);

  const actions = node("div", "", "player-actions");
  const play = button("播放", "", async () => {
    if (media.paused) {
      try { await media.play(); } catch { if (media.isConnected) report(t("无法播放此文件")); }
    } else media.pause();
  }, "button primary");
  const mute = button("静音", "", () => { media.muted = !media.muted; }, "quiet-button");
  const back = button("−10 s", "", () => { media.currentTime = Math.max(0, media.currentTime - 10); }, "quiet-button");
  const forward = button("+10 s", "", () => { media.currentTime = Math.min(media.duration, media.currentTime + 10); }, "quiet-button");
  back.setAttribute("aria-label", t("后退 10 秒"));
  forward.setAttribute("aria-label", t("前进 10 秒"));
  const rate = node("select");
  rate.setAttribute("aria-label", t("播放速度"));
  for (const speed of [.5, .75, 1, 1.25, 1.5, 2]) rate.append(new Option(speed + "×", speed, false, speed === 1));
  rate.onchange = () => { media.playbackRate = Number(rate.value); };
  actions.append(play, back, forward, mute, rate);
  const volume = node("input");
  volume.type = "range";
  volume.min = "0";
  volume.max = "1";
  volume.step = ".05";
  volume.value = "1";
  volume.className = "player-volume";
  volume.setAttribute("aria-label", t("音量"));
  volume.oninput = () => { media.volume = Number(volume.value); media.muted = false; };
  actions.append(volume);
  if (category === "video" && (frame.requestFullscreen || media.webkitEnterFullscreen)) {
    const full = button("全屏", "", async () => {
      try {
        if (document.fullscreenElement === frame) await document.exitFullscreen();
        else if (frame.requestFullscreen) await frame.requestFullscreen();
        else media.webkitEnterFullscreen();
      } catch { report(t("无法全屏播放")); }
    }, "quiet-button");
    frame.addEventListener("fullscreenchange", () => {
      full.textContent = t(document.fullscreenElement === frame ? "退出全屏" : "全屏");
    });
    actions.append(full);
  }
  if (category === "video" && document.pictureInPictureEnabled && media.requestPictureInPicture) {
    const picture = button("画中画", "", async () => {
      try {
        if (document.pictureInPictureElement === media) await document.exitPictureInPicture();
        else await media.requestPictureInPicture();
      } catch { report(t("无法打开画中画")); }
    }, "quiet-button");
    actions.append(picture);
  }
  function updateTime() {
    const seekable = Number.isFinite(media.duration) && media.duration > 0;
    timeline.disabled = back.disabled = forward.disabled = !seekable;
    timeline.max = seekable ? media.duration : 1;
    timeline.value = media.currentTime;
    timeline.style.setProperty("--progress", (seekable ? 100 * media.currentTime / media.duration : 0) + "%");
    value.textContent = `${mediaTime(media.currentTime)} / ${mediaTime(media.duration)}`;
    timeline.setAttribute("aria-valuetext", value.textContent);
  }
  for (const event of ["loadedmetadata","durationchange","timeupdate","emptied"]) media.addEventListener(event, updateTime);
  for (const event of ["play","pause","ended"]) media.addEventListener(event, () => {
    play.textContent = t(media.paused ? "播放" : "暂停");
  });
  media.addEventListener("error", () => {
    if (media.isConnected) report(t("无法播放此文件"));
    play.disabled = true;
  });
  media.addEventListener("volumechange", () => {
    mute.setAttribute("aria-pressed", String(media.muted));
    mute.textContent = t(media.muted ? "取消静音" : "静音");
    volume.value = media.volume;
    volume.style.setProperty("--progress", (media.muted ? 0 : media.volume * 100) + "%");
  });
  updateTime();
  controls.append(timing, actions);
  frame.append(media, controls);
  return frame;
}

async function openFile(name, file) {
  clearPreview();
  const turn = ++viewGeneration;
  const endpoint = (name === "files" ? "file" : "artifact") + "?path=" + encodeURIComponent(file);
  showPanel([empty("读取 " + file + "…")]);
  try {
    const box = node("section", "", "file-viewer");
    const head = node("div", "", "viewer-head");
    head.append(node("strong", file), button("返回列表", "", () => chooseView(name)));
    box.append(head);
    if (name === "files") {
      const data = await api(endpoint);
      if (turn !== viewGeneration) return;
      box.append(file.toLowerCase().endsWith(".md") ? markdown(data.text) : node("pre", data.text, "mono"));
    } else {
      const response = await request(endpoint);
      const extension = file.split(".").pop().toLowerCase();
      const type = mediaTypes[extension];
      const blob = await response.blob();
      if (turn !== viewGeneration) return;
      previewUrl = URL.createObjectURL(type ? new Blob([blob], { type }) : blob);
      const download = node("a", t("保存文件"), "button");
      download.href = previewUrl;
      download.download = file;
      head.append(download);
      if (type) {
        const category = type.split("/")[0];
        if (category === "image") {
          const preview = node("img", "", "file-preview");
          preview.src = previewUrl;
          preview.alt = file;
          box.append(preview);
        } else box.append(mediaPlayer(category, previewUrl, file));
      } else if (["md", "txt"].includes(extension)) {
        box.append(node("pre", (await blob.text()).slice(0, 180000), "mono"));
      } else box.append(node("p", "保存后可用系统应用打开。", "muted"));
    }
    if (turn === viewGeneration) showPanel([box]);
  } catch (error) {
    if (turn === viewGeneration) showPanel([empty(error.message), button("返回列表", "", () => chooseView(name))]);
  }
}
function renderSchedule(schedule) {
  if (!schedule.enabled) { showPanel([empty("桥接主机启用定时任务后，可以添加仅使用本机后端的任务。")]); return; }
  const form = node("form", "", "schedule-form");
  form.append(node("strong", t("新建本机任务")));
  function field(parent, text, type, value) {
    const label = node("label", t(text));
    const input = node("input");
    input.type = type; input.value = value; input.required = true;
    label.append(input); parent.append(label);
    return input;
  }
  const text = field(form, "提示词", "text", "");
  text.maxLength = 4000;
  const fields = node("div", "", "schedule-fields");
  const delay = field(fields, "延迟（分钟）", "number", "1");
  const repeat = field(fields, "重复间隔（分钟，0 为一次）", "number", "0");
  delay.min = 1; repeat.min = 0;
  const save = node("button", t("保存定时任务"), "button primary");
  save.type = "submit";
  form.append(fields, save);
  form.onsubmit = async (event) => {
    event.preventDefault(); save.disabled = true;
    try {
      const value = await api("schedule", { text: text.value, delayMinutes: Number(delay.value), repeatMinutes: Number(repeat.value) });
      if (active === "schedule") renderSchedule(value);
    } catch (error) { form.append(node("p", error.message, "muted")); save.disabled = false; }
  };
  const items = schedule.jobs.map((job) => {
    const row = node("article", "", "job");
    const head = node("div", "", "job-head");
    const when = ({ scheduled: "待执行", running: "进行中", completed: "已完成", failed: "失败", unknown: "状态未知" })[job.state] ?? job.state;
    head.append(node("strong", t(when)), node("span", new Date(job.nextAt).toLocaleString(document.documentElement.lang), "muted"));
    const remove = button("移除", "", async () => {
      try { const next = await api("schedule/remove", { id: job.id }); if (active === "schedule") renderSchedule(next); }
      catch (error) { row.append(node("p", error.message, "muted")); }
    });
    remove.disabled = job.state === "running";
    row.append(head, node("p", job.text), remove);
    return row;
  });
  showPanel([form, ...(items.length ? items : [empty("还没有定时任务。")])]);
}

function portraitPath(id) {
  const art = { neon: "gravity", gravity: "neon" }[id] ?? id;
  return "/role-" + art + ".webp";
}
function portrait(id, decorative = true) {
  const image = node("img");
  image.src = portraitPath(id);
  image.alt = decorative ? "" : profiles.find((role) => role[0] === id)?.[1] ?? "";
  image.decoding = "async";
  image.draggable = false;
  return image;
}
function matchingModel(id) {
  const selected = byId("models").value;
  const entries = state?.models.filter((model) => model.role === id) ?? [];
  return entries.find((model) => model.id === selected) ?? entries[0];
}
function rememberRole(id) {
  activeRole = id;
  try { localStorage.setItem("astue-role", id); } catch {}
}
function selectRole(id) {
  rememberRole(id);
  const model = matchingModel(id);
  if (model && byId("models").value !== model.id) {
    byId("models").value = model.id;
    byId("effort").value = "";
    effect();
  }
  refreshRoster();
}
function castButton([id, name, , , aiName]) {
  const control = button("", "", () => selectRole(id), "cast-member");
  control.dataset.role = id;
  control.title = name;
  control.setAttribute("aria-pressed", String(id === activeRole));
  const frame = node("span", "", "cast-frame");
  frame.append(portrait(id));
  control.append(frame, node("strong", aiName));
  return control;
}
function refreshRoster() {
  const role = profiles.find((item) => item[0] === activeRole) ?? profiles[0];
  const trigger = byId("role-trigger");
  trigger.dataset.role = role[0];
  trigger.setAttribute("aria-description", "当前角色 " + role[1]);
  trigger.replaceChildren(portrait(role[0]));
  const illustration = byId("overview-portrait");
  illustration.closest(".overview-hero").dataset.role = role[0];
  const path = portraitPath(role[0]);
  if (illustration.getAttribute("src") !== path) illustration.src = path;
  function roster(target) {
    if (!target.children.length) target.replaceChildren(...profiles.map(castButton));
    for (const control of target.children) control.setAttribute("aria-pressed", String(control.dataset.role === activeRole));
  }
  roster(byId("profiles"));
  roster(byId("overview-roster"));
  if (byId("role-dialog").open) renderRoleSheet();
  for (const glyph of document.querySelectorAll(".message-portrait")) {
    const image = glyph.querySelector("img");
    if (image) image.src = path;
  }
}
function renderRoleSheet() {
  const role = profiles.find((item) => item[0] === activeRole) ?? profiles[0];
  const match = matchingModel(role[0]);
  const selectedModel = byId("models").value;
  const chosen = match && selectedModel === match.id;
  const detail = byId("role-detail");
  detail.dataset.role = role[0];
  const copy = node("div", "", "role-copy");
  copy.append(node("p", t(role[2]), "context-label"), node("h3", role[1]), node("p", t(role[3]), "role-bio"));
  if (match) {
    if (!chosen) copy.append(button(t("启用") + " " + role[1], "", () => selectRole(role[0]), "button primary"));
    else copy.append(node("p", match.label + " · " + t("已选用"), "role-status"));
  } else {
    const current = byId("models").selectedOptions[0]?.text;
    const availability = state?.mode === "mock" || !state ? "角色预览" : "当前后端未提供";
    copy.append(node("p", t(availability) + (selectedModel ? " · 会话仍使用" + current : ""), "role-availability"));
  }
  const art = node("div", "", "role-art");
  art.append(portrait(role[0]));
  detail.replaceChildren(copy, art);
  const roster = byId("sheet-roster");
  if (!roster.children.length) roster.replaceChildren(...profiles.map(castButton));
  for (const control of roster.children) control.setAttribute("aria-pressed", String(control.dataset.role === activeRole));
  const efforts = byId("sheet-efforts");
  efforts.replaceChildren(node("h3", t("推理强度")));
  const options = byId("effort");
  if (!chosen || options.options.length < 2) {
    efforts.append(node("p", t(chosen ? "当前模型使用默认推理强度。" : "启用角色后可查看可用档位。"), "muted"));
    return;
  }
  const row = node("div", "", "effort-track");
  for (const entry of options.options) {
    const label = ({ minimal: "极简", low: "轻量", medium: "均衡", high: "深入", xhigh: "最高" })[entry.value] ?? entry.text;
    const control = button(label, "", () => {
      options.value = entry.value; renderRoleSheet();
    }, "quiet-button");
    control.setAttribute("aria-pressed", String(entry.value === options.value));
    row.append(control);
  }
  efforts.append(row);
}
function openRoles() {
  openPopup(byId("role-dialog"));
  renderRoleSheet();
}

function updateSessionTools() {
  const count = state?.messages?.filter((message) => ["userMessage","agentMessage"].includes(message.type)).length ?? 0;
  byId("turn-count").textContent = t("对话") + (count ? " · " + count : "");
  byId("session-artifacts").textContent = t("产物") + (artifactCount === undefined ? "" : " · " + artifactCount);
  byId("export-conversation").disabled = count === 0;
}
async function fetchArtifactCount() {
  const currentToken = token;
  try {
    const response = await api("artifacts");
    if (token !== currentToken || !Array.isArray(response?.files)) return;
    artifactCount = response.files.length;
    updateSessionTools();
  } catch { /* The artifact tab can retry independently. */ }
}
function exportConversation() {
  const messages = state?.messages?.filter((item) => ["userMessage", "agentMessage"].includes(item.type)) ?? [];
  if (!messages.length) return;
  const body = ["# Astue 会话", ...messages.map((item) =>
    "## " + (item.type === "userMessage" ? "你" : "助手") + "\n\n" + item.text)].join("\n\n");
  const url = URL.createObjectURL(new Blob([body], { type: "text/markdown;charset=utf-8" }));
  const anchor = node("a");
  anchor.href = url;
  anchor.download = "Astue-session.md";
  anchor.click();
  setTimeout(() => URL.revokeObjectURL(url), 30000);
}
async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text);
    report("已复制消息");
  } catch { report("可长按或选取文本后复制"); }
}
function speak(text) {
  try {
    speechSynthesis.cancel();
    const message = new SpeechSynthesisUtterance(text);
    message.lang = "zh-CN";
    speechSynthesis.speak(message);
  } catch { report("当前浏览器无法朗读"); }
}
let reportTimer;
function report(message) {
  let status = byId("action-feedback");
  if (!status) {
    status = node("div", "", "action-feedback");
    status.id = "action-feedback";
    status.setAttribute("role", "status");
    document.body.append(status);
  }
  status.textContent = message;
  status.hidden = false;
  clearTimeout(reportTimer);
  reportTimer = setTimeout(() => { status.hidden = true; }, 2200);
}
function messageContent(message) {
  if (message.type !== "agentMessage") {
    return node("pre", message.text, "message-content" + (message.type === "commandExecution" ? " mono" : ""));
  }
  return markdown(message.text);
}
function inlineMarkup(target, line) {
  const pattern = /\x60([^\x60]+)\x60|\*\*([^*]+)\*\*/g;
  let end = 0;
  for (const hit of line.matchAll(pattern)) {
    target.append(document.createTextNode(line.slice(end, hit.index)));
    target.append(node(hit[1] ? "code" : "strong", hit[1] ?? hit[2]));
    end = hit.index + hit[0].length;
  }
  target.append(document.createTextNode(line.slice(end)));
}
function markdown(text) {
  const article = node("div", "", "message-content prose");
  let list, fence;
  for (const line of text.split("\n")) {
    if (/^\x60{3}/.test(line)) {
      if (fence) fence = null;
      else { list = null; fence = node("pre", "", "mono"); article.append(fence); }
    } else if (fence) fence.append(document.createTextNode(line + "\n"));
    else {
      const bullet = /^(?:\s*[-*]|\s*\d+\.)\s+(.+)$/.exec(line);
      if (bullet) {
        if (!list) { list = node(/^\s*\d/.test(line) ? "ol" : "ul"); article.append(list); }
        const item = node("li"); inlineMarkup(item, bullet[1]); list.append(item);
      } else {
        list = null;
        if (!line.trim()) continue;
        const heading = /^#{1,6}\s+(.+)$/.exec(line);
        const item = node(heading ? "h4" : "p");
        inlineMarkup(item, heading?.[1] ?? line);
        article.append(item);
      }
    }
  }
  return article;
}
