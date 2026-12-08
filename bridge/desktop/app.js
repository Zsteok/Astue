const find = (id) => document.getElementById(id);
let token = "";
let state;
let revision = "";
let activeSkill = "";
let cachedFiles = [];
let lastFailure = 0;
let connected = false;

const profiles = [
  ["Neon", "#5de6d1", /qwen|gemma/i], ["Hydrogen", "#8fc9ff", /gemini/i],
  ["Carbon", "#d2dec9", /deepseek|mistral|llama/i], ["Claude", "#f4aa7f", /claude/i],
  ["GPT", "#c5acff", /gpt/i],
];

function element(tag, text) {
  const el = document.createElement(tag);
  el.textContent = text;
  return el;
}

async function request(path, data, tag) {
  const headers = { Authorization: "Bearer " + token };
  if (tag) headers["If-None-Match"] = '"' + tag + '"';
  if (data) headers["Content-Type"] = "application/json";
  const response = await fetch("/api/" + path, {
    method: data ? "POST" : "GET", headers, body: data ? JSON.stringify(data) : undefined,
  });
  if (response.status === 304) return null;
  if (!response.ok) throw new Error((await response.json()).error);
  return response;
}

async function api(path, data, tag) {
  const response = await request(path, data, tag);
  return response?.json();
}

function alert(message) {
  find("error").textContent = message;
  find("error").hidden = !message;
}

function refreshEffort() {
  const entry = state?.models.find((model) => model.id === find("models").value);
  const select = find("effort");
  const old = select.value;
  select.replaceChildren(new Option("后端默认", ""), ...(entry?.effort ?? []).map((name) => new Option(name, name)));
  if ([...select.options].some((option) => option.value === old)) select.value = old;
}

function render(s) {
  if (!s || s.revision === revision) return;
  const split = (key) => key.split(":");
  const [nextId, nextVersion] = split(s.revision);
  const [oldId, oldVersion] = split(revision);
  if (nextId === oldId && Number(nextVersion) < Number(oldVersion)) return;
  const previous = state;
  revision = s.revision;
  state = s;
  find("connection").textContent = s.mode + " · " + (s.status ?? "idle");
  find("sendButton").disabled = s.status === "running";
  if (s.error && s.failure !== lastFailure) alert(s.error);
  else if (!s.error && previous?.error) alert("");
  lastFailure = s.failure;
  const list = find("messages");
  const nearBottom = list.scrollHeight - list.scrollTop - list.clientHeight < 45;
  list.replaceChildren(...s.messages.map((message) => {
    const row = element("article", "");
    row.dataset.kind = message.type;
    row.append(element("b", ({ userMessage: "你", agentMessage: "助手", commandExecution: "执行",
      fileChange: "改动", plan: "计划" })[message.type] ?? message.type), element("pre", message.text));
    return row;
  }));
  if (nearBottom) list.scrollTop = list.scrollHeight;
  find("plan").replaceChildren(...s.plan.map((step) => element("p", step.status + " · " + step.step)));
  if (JSON.stringify(previous?.models) !== JSON.stringify(s.models)) {
    const model = find("models");
    const old = model.value;
    model.replaceChildren(new Option("后端默认", ""), ...s.models.map((entry) => new Option(entry.label, entry.id)));
    if (s.models.some((entry) => entry.id === old)) model.value = old;
    refreshEffort();
    find("profiles").replaceChildren(...profiles.map(([name, color, pattern]) => {
      const match = s.models.find((entry) => pattern.test(entry.id));
      const button = element("button", name);
      button.disabled = !match;
      button.title = match?.label ?? "当前后端不可用";
      button.style.setProperty("--accent", color);
      button.onclick = () => { model.value = match.id; refreshEffort(); };
      return button;
    }));
  }
  if (JSON.stringify(previous?.cards) !== JSON.stringify(s.cards)) {
    find("cards").replaceChildren(...s.cards.map(cardNode));
  }
  const usage = s.usage?.last;
  const lines = [
    usage ? "上下文最近一轮：" + (usage.inputTokens ?? "未知") + " / " + (s.usage.modelContextWindow ?? "未知") : "上下文：等待数据",
    Number.isFinite(usage?.cachedInputTokens) && usage.inputTokens > 0 ?
      "缓存输入：" + Math.round(100 * usage.cachedInputTokens / usage.inputTokens) + "%" : "缓存输入：无数据",
    "Gemini 池：未连接",
  ];
  const limits = Object.values(s.limits?.rateLimitsByLimitId ?? {});
  if (!limits.length && s.limits?.rateLimits) limits.push(s.limits.rateLimits);
  lines.push(...(limits.length ? limits.flatMap((pool) => [pool.limitName ?? pool.limitId ?? "Codex 额度",
    ...[pool.primary, pool.secondary].filter(Boolean).map((w) => {
      const time = w.resetsAt ? " · " + new Date(w.resetsAt * 1000).toLocaleString() : "";
      return (w.windowDurationMins ?? "?") + " 分钟 · 已用 " + w.usedPercent + "%" +
        (w.usedPercent >= 90 ? " · 即将耗尽" : "") + time;
    })]) : ["Claude/GPT 池：当前无额度数据"]));
  find("usage").textContent = lines.join("\n");
}

function cardNode(card) {
  const row = element("article", "");
  row.append(element("b", card.title), element("pre", card.text));
  const answers = {};
  for (const question of card.questions) {
    const label = element("label", question.question);
    const input = document.createElement(question.options?.length ? "select" : "input");
    if (question.options?.length) input.replaceChildren(new Option("请选择", ""),
      ...question.options.map((option) => new Option(option.label + " · " + option.description, option.label)));
    label.append(input);
    row.append(label);
    answers[question.id] = input;
  }
  const choices = card.kind === "question" ? ["send"] : card.options;
  for (const choice of choices) {
    const button = element("button", ({ accept: "同意一次", decline: "拒绝", cancel: "中断", send: "提交回答" })[choice]);
    button.onclick = () => perform("respond", { id: card.id, decision: choice,
      answers: Object.fromEntries(Object.entries(answers).map(([id, input]) => [id, input.value])) });
    row.append(button);
  }
  return row;
}

async function perform(path, data) {
  try { render(await api(path, data)); } catch (error) { alert(error.message); }
}

async function poll() {
  if (!token) return;
  try {
    render(await api("state", null, revision));
    if (!connected) {
      connected = true;
      cachedFiles = (await api("files").catch(() => ({ files: [] }))).files;
      alert(state?.error ?? "");
      find("connection").textContent = state.mode + " · " + state.status;
    }
  } catch (error) {
    connected = false;
    find("connection").textContent = "连接中断，正在重试";
    alert(error.message);
  }
}

find("connect").onsubmit = async (event) => {
  event.preventDefault();
  token = find("token").value.trim();
  find("token").value = "";
  revision = "";
  connected = false;
  await poll();
};

find("send").onsubmit = async (event) => {
  event.preventDefault();
  const prompt = find("prompt");
  const text = prompt.value.trim();
  if (!text) return;
  try {
    render(text === "/compact" ? await api("compact", {}) : await api("send", {
      text, model: find("models").value, effort: find("effort").value, skill: activeSkill,
    }));
    prompt.value = "";
    activeSkill = "";
    find("suggestions").replaceChildren();
  } catch (error) { alert(error.message); }
};
find("refresh").onclick = () => perform("refresh", {});
find("models").onchange = refreshEffort;
find("prompt").oninput = () => {
  const prompt = find("prompt");
  const word = prompt.value.match(/(?:^|\s)([/@][^\s]*)$/)?.[1] ?? "";
  const suggestions = find("suggestions");
  suggestions.replaceChildren();
  if (word.startsWith("@")) {
    const query = word.slice(1).toLowerCase();
    for (const file of cachedFiles.filter((name) => name.toLowerCase().includes(query)).slice(0, 8)) {
      const button = element("button", file);
      button.type = "button";
      button.onclick = () => {
        prompt.value = prompt.value.slice(0, -word.length) + "@" + file + " ";
        suggestions.replaceChildren();
        prompt.focus();
      };
      suggestions.append(button);
    }
  } else if (word.startsWith("/") && state) {
    const query = word.slice(1).toLowerCase();
    const entries = [{ name: "compact" }, ...state.skills, ...state.plugins]
      .filter((entry) => entry.name?.toLowerCase().includes(query)).slice(0, 10);
    for (const entry of entries) {
      const button = element("button", "/" + entry.name);
      button.type = "button";
      if (entry.id && !entry.path) button.disabled = true;
      button.onclick = () => {
        activeSkill = entry.path ?? "";
        prompt.value = entry.path ? prompt.value.slice(0, -word.length) : "/compact";
        suggestions.replaceChildren(element("span", entry.path ? "Skill：" + entry.name : ""));
        prompt.focus();
      };
      suggestions.append(button);
    }
  }
};

async function panel(path) {
  const panel = find("workspace");
  try {
    if (path === "diff") {
      panel.replaceChildren(element("pre", state?.diff || (await api(path)).diff || "没有跟踪文件改动"));
      return;
    }
    const { files } = await api(path);
    if (path === "files") cachedFiles = files;
    panel.replaceChildren(...files.map((file) => {
      const button = element("button", file);
      button.onclick = async () => {
        try {
          const encoded = encodeURIComponent(file);
          if (path === "files") {
            panel.prepend(element("pre", (await api("file?path=" + encoded)).text));
          } else {
            const blob = await (await request("artifact?path=" + encoded)).blob();
            const link = document.createElement("a");
            link.href = URL.createObjectURL(blob);
            link.download = file;
            link.click();
            setTimeout(() => URL.revokeObjectURL(link.href), 10000);
          }
        } catch (error) { alert(error.message); }
      };
      return button;
    }));
  } catch (error) { alert(error.message); }
}
for (const path of ["files", "diff", "artifacts"]) find(path).onclick = () => panel(path);
async function monitor() {
  await poll();
  setTimeout(monitor, 1200);
}
void monitor();

async function showSchedule() {
  const panel = find("workspace");
  try {
    const schedule = await api("schedule");
    panel.replaceChildren();
    if (!schedule.enabled) {
      panel.append(element("p", "桥接主机启用本地定时任务后可添加。"));
      return;
    }
    const form = element("form", "");
    const input = (label, type, value) => {
      const field = element("label", label);
      const control = element("input", "");
      control.type = type;
      control.value = value;
      control.required = true;
      field.append(control);
      form.append(field);
      return control;
    };
    const text = input("提示词", "text", "");
    const delay = input("延迟（分钟）", "number", "1");
    const repeat = input("重复间隔（分钟，0 为一次）", "number", "0");
    form.append(element("button", "保存定时任务"));
    form.onsubmit = async (event) => {
      event.preventDefault();
      try {
        await api("schedule", { text: text.value, delayMinutes: Number(delay.value), repeatMinutes: Number(repeat.value) });
        await showSchedule();
      } catch (error) { alert(error.message); }
    };
    panel.append(form);
    for (const job of schedule.jobs) {
      const row = element("article", "");
      row.append(element("p", job.state + " · " + new Date(job.nextAt).toLocaleString()), element("p", job.text));
      const remove = element("button", "移除");
      remove.disabled = job.state === "running";
      remove.onclick = async () => {
        try { await api("schedule/remove", { id: job.id }); await showSchedule(); }
        catch (error) { alert(error.message); }
      };
      row.append(remove);
      panel.append(row);
    }
  } catch (error) { alert(error.message); }
}
find("schedule").onclick = showSchedule;
