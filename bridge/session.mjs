import { randomUUID } from "node:crypto";
import { resolve } from "node:path";
import { Codex } from "./codex.mjs";
import { listLocal, streamLocal } from "./local-engine.mjs";
import { displayModels } from "./model-roles.mjs";

const approvals = new Set([
  "item/commandExecution/requestApproval", "item/fileChange/requestApproval", "item/tool/requestUserInput",
]);

function itemText(item) {
  if (item.type === "userMessage") {
    return item.content?.filter((entry) => entry.type === "text").map((entry) => entry.text).join("\n");
  }
  if (item.type === "agentMessage" || item.type === "plan") return item.text;
  if (item.type === "commandExecution") return [item.command, item.status].filter(Boolean).join("\n");
  if (item.type === "fileChange") return item.changes?.map((change) => change.path).join("\n");
  return item.type;
}

export class Session {
  #rpc;
  #pending = new Map();
  #abort;
  #mockTimer;
  #interrupting = false;
  #activeTurn;
  #history = [];
  #root;
  #thread;
  #generation = randomUUID();
  #revision = 0;

  constructor(mode, root) {
    this.mode = mode;
    this.#root = root;
    this.messages = [];
    this.status = "idle";
    this.error = "";
    this.failure = 0;
    this.diff = "";
    this.plan = [];
    this.usage = null;
    this.models = [];
    this.limits = null;
    this.skills = [];
    this.plugins = [];
    this.demoMetrics = false;
  }

  touch() { this.#revision++; }

  snapshot() {
    return {
      revision: this.#generation + ":" + this.#revision, mode: this.mode, status: this.status,
      thread: this.#thread, messages: this.messages, error: this.error, failure: this.failure,
      diff: this.diff, plan: this.plan, usage: this.usage, models: displayModels(this.models), demoMetrics: this.demoMetrics,
      limits: this.limits, skills: this.skills, plugins: this.plugins,
      cards: [...this.#pending.values()].map(({ card }) => card),
    };
  }

  async connect(options) {
    if (this.mode === "mock") return;
    if (this.mode === "ollama" || this.mode === "llama") {
      this.models = await listLocal(this.mode);
      this.touch();
      return;
    }
    this.#rpc = new Codex({
      ...options, root: this.#root, event: (message) => this.event(message),
      exit: (error) => { this.#pending.clear(); this.fail(error); },
    });
    await this.#rpc.initialize();
    const { threadId, transport } = options;
    if (threadId) {
      const { thread } = await this.#rpc.request("thread/read", { threadId, includeTurns: true });
      const normalize = (path) => process.platform === "win32" ? resolve(path).toLowerCase() : resolve(path);
      if (normalize(thread.cwd) !== normalize(this.#root)) throw new Error("会话与所选工作区不匹配");
      this.#thread = thread.id;
      for (const turn of thread.turns ?? []) for (const item of turn.items ?? []) this.record(item);
      const active = thread.turns?.findLast((turn) => turn.status === "inProgress");
      if (active && transport !== "proxy") throw new Error("独立桥不可接管正在运行的外部会话");
      if (active) { this.#activeTurn = active.id; this.status = "running"; }
      await this.#rpc.request("thread/resume", active ? { threadId } : {
        threadId, cwd: this.#root, sandbox: "workspace-write", approvalPolicy: "on-request",
      });
    } else {
      const { thread } = await this.#rpc.request("thread/start", {
        cwd: this.#root, sandbox: "workspace-write", approvalPolicy: "on-request",
      });
      this.#thread = thread.id;
    }
    await this.refresh();
  }

  async refresh() {
    if (!this.#rpc) return;
    const responses = await Promise.allSettled([
      this.#rpc.request("model/list", { limit: 100 }),
      this.#rpc.request("account/rateLimits/read", null),
      this.#rpc.request("skills/list", { cwds: [this.#root] }),
      this.#rpc.request("plugin/list", { cwds: [this.#root] }),
    ]);
    const value = (index) => responses[index].status === "fulfilled" ? responses[index].value : null;
    this.models = (value(0)?.data ?? []).filter((model) => !model.hidden).map((model) => ({
      id: model.model, label: model.displayName, effort: model.supportedReasoningEfforts.map(
        (option) => option.reasoningEffort),
    }));
    this.limits = value(1);
    this.skills = (value(2)?.data ?? []).flatMap((entry) => entry.skills ?? [])
      .filter((item) => item.enabled).map(({ name, description, path }) => ({ name, description, path }));
    this.plugins = (value(3)?.marketplaces ?? []).flatMap((entry) => entry.plugins ?? [])
      .filter((item) => item.installed && item.enabled).map(({ id, name }) => ({ id, name }));
    this.touch();
  }

  record(item, delta) {
    const text = delta === undefined ? itemText(item) : delta;
    if (!text) return;
    let entry = this.messages.find((row) => row.id === item.id);
    if (!entry) {
      entry = { id: item.id, type: item.type, text: "" };
      this.messages.push(entry);
      if (this.messages.length > 140) this.messages.shift();
    }
    entry.text = (delta === undefined ? text : entry.text + text).slice(-10000);
    this.touch();
  }

  fail(error) {
    this.status = "failed";
    this.error = String(error.message ?? error).slice(0, 1500);
    this.failure++;
    this.touch();
  }

  event(message) {
    const { method, params = {}, id } = message;
    if (method === "account/rateLimits/updated") {
      this.limits = { ...(this.limits ?? {}), rateLimits: params.rateLimits,
        rateLimitsByLimitId: params.rateLimitsByLimitId ?? this.limits?.rateLimitsByLimitId };
      this.touch();
      return;
    }
    if (!this.#thread || params.threadId !== this.#thread) return;
    if (id !== undefined) {
      if (!approvals.has(method)) {
        this.#rpc.write({ id, error: { code: -32601, message: "Unsupported approval" } });
        return;
      }
      this.#pending.set(String(id), { id, card: {
        id: String(id), kind: method.endsWith("requestUserInput") ? "question" : "approval",
        title: method, text: [params.command, params.cwd, params.reason].filter(Boolean).join("\n"),
        options: (params.availableDecisions ?? ["accept", "decline", "cancel"])
          .filter((decision) => ["accept", "decline", "cancel"].includes(decision)),
        questions: params.questions ?? [],
      } });
    } else if (method === "turn/started") {
      this.#activeTurn = params.turn.id;
      this.status = "running";
      this.error = "";
    } else if (method === "turn/completed") {
      this.#activeTurn = null;
      this.#pending.clear();
      if (params.turn.status === "failed") this.fail(params.turn.error?.message ?? "任务执行失败");
      else this.status = params.turn.status;
    } else if (method === "error" && !params.willRetry) {
      this.fail(params.error?.message ?? "任务运行出错");
    } else if (method === "item/started" || method === "item/completed") {
      this.record(params.item);
    } else if (method === "item/agentMessage/delta" || method === "item/plan/delta") {
      this.record({ id: params.itemId, type: method.split("/")[1] }, params.delta);
    } else if (method === "item/commandExecution/outputDelta") {
      const entry = this.messages.find((item) => item.id === params.itemId);
      if (entry && params.delta) {
        entry.text = (entry.text + "\n" + params.delta).slice(-10000);
      }
    } else if (method === "turn/plan/updated") {
      this.plan = params.plan ?? [];
    } else if (method === "turn/diff/updated") {
      this.diff = (params.diff ?? "").slice(0, 180000);
    } else if (method === "thread/tokenUsage/updated") {
      this.usage = params.tokenUsage;
    }
    this.touch();
  }

  respond(id, decision, answers) {
    const entry = this.#pending.get(id);
    if (!entry) throw new Error("卡片已处理或不存在");
    const { card } = entry;
    let result;
    if (card.kind === "question") {
      const response = Object.create(null);
      for (const question of card.questions) {
        const answer = answers?.[question.id];
        if (typeof answer !== "string" || !answer.trim() || answer.length > 2000) throw new Error("请回答每个问题");
        response[question.id] = { answers: [answer] };
      }
      result = { answers: response };
    } else {
      if (!card.options.includes(decision)) throw new Error("选择无效");
      result = { decision };
    }
    this.#pending.delete(id);
    if (this.#rpc) this.#rpc.write({ id: entry.id, result });
    else {
      this.record({ id: randomUUID(), type: "agentMessage", text: "已收到选择：" + (decision ?? "已回答") });
      this.status = "completed";
      if (this.demoMetrics) this.plan = this.plan.map((step) => ({ ...step, status: "completed" }));
    }
    this.touch();
  }

  async send({ text, model = "", effort = "", skill = "" }) {
    if (typeof text !== "string" || !text.trim() || text.length > 12000) throw new Error("请输入 1–12000 字符");
    if (this.status === "running" || this.#activeTurn) throw new Error("已有任务运行");
    if (model && !this.models.some((item) => item.id === model && (!effort || item.effort.includes(effort)))) {
      throw new Error("当前后端的模型或推理档位不可用");
    }
    if (effort && !model) throw new Error("请先选择模型");
    if (skill && !this.skills.some((item) => item.path === skill)) throw new Error("Skill 当前不可用");
    this.status = "running";
    this.error = "";
    this.plan = [];
    this.diff = "";
    this.touch();
    if (this.#rpc) {
      const input = [{ type: "text", text, text_elements: [] }];
      if (skill) input.push({ type: "skill", path: skill, name: this.skills.find((item) => item.path === skill).name });
      try {
        await this.#rpc.request("turn/start", {
          threadId: this.#thread, input, ...(model ? { model } : {}), ...(effort ? { effort } : {}),
        });
      } catch (error) { this.fail(error); }
      return;
    }
    this.record({ id: randomUUID(), type: "userMessage" }, text);
    if (this.mode === "mock") {
      if (text === "/tour") {
        this.demoMetrics = true;
        this.usage = { last: { totalTokens: 7600, inputTokens: 6200, cachedInputTokens: 2400 },
          modelContextWindow: 16384 };
        this.plan = [
          { step: "读取工作区文件", status: "completed" },
          { step: "整理改动并生成验收产物", status: "completed" },
          { step: "交给你确认", status: "inProgress" },
        ];
        this.record({ id: randomUUID(), type: "agentMessage" },
          "### 示例改动已就绪\n- **审查改动**，对照工作区中的 Git Diff。\n- **打开产物**，查看验收记录或预览角色图片。\n\n看完后，可以在下方处理确认卡片。");
      }
      this.#mockTimer = setTimeout(() => {
        this.#mockTimer = null;
        if (text === "/error") { this.fail(new Error("离线演示：执行端任务中断")); return; }
        if (text === "/card" || text === "/tour") {
          this.#pending.set("mock-card", { card: {
            id: "mock-card", kind: "approval", title: "演示交互卡",
            text: "请选择是否继续演示。此卡片不执行命令。",
            options: ["accept", "decline"], questions: [],
          } });
        } else {
          this.record({ id: randomUUID(), type: "agentMessage" }, "离线演示已完成。\n" + text);
          this.status = "completed";
        }
        this.touch();
      }, 450);
      return;
    }
    this.#abort = new AbortController();
    const controller = this.#abort;
    void this.local(text, model).catch((error) => {
      if (controller.signal.aborted) {
        this.status = "interrupted";
        this.touch();
      } else this.fail(error);
    }).finally(() => { if (this.#abort === controller) this.#abort = null; });
  }

  async interrupt() {
    if (this.status !== "running") throw new Error("当前没有运行中的任务");
    if (this.#interrupting) return;
    if (this.#rpc) {
      if (!this.#activeTurn) throw new Error("任务正在启动，请稍后再试");
      this.#interrupting = true;
      try { await this.#rpc.request("turn/interrupt", { threadId: this.#thread, turnId: this.#activeTurn }); }
      finally { this.#interrupting = false; }
      return;
    }
    if (this.mode === "mock") {
      clearTimeout(this.#mockTimer);
      this.#mockTimer = null;
      this.#pending.clear();
      this.status = "interrupted";
      this.touch();
    } else if (this.#abort) {
      this.#abort.abort();
    }
  }

  async local(text, model) {
    if (!this.models.length) throw new Error("请先用 Ollama 下载本地模型");
    const messages = [...this.#history.slice(-10), { role: "user", content: text }];
    const item = { id: randomUUID(), type: "agentMessage" };
    let answer = "";
    const last = await streamLocal(this.mode, model || this.models[0].id, messages, (delta) => {
      answer = (answer + delta).slice(-10000);
      this.record(item, delta);
    }, this.#abort.signal);
    this.#history = [...messages, { role: "assistant", content: answer }];
    this.usage = { last, modelContextWindow: this.mode === "ollama" ? 4096 : null };
    this.status = "completed";
    this.touch();
  }

  async compact() {
    if (this.status === "running" || this.#activeTurn) throw new Error("请等任务结束");
    if (!this.#rpc) throw new Error("当前后端没有上下文压缩接口");
    await this.#rpc.request("thread/compact/start", { threadId: this.#thread });
  }

  close() {
    clearTimeout(this.#mockTimer);
    this.#abort?.abort();
    this.#rpc?.close();
  }
}
