import { randomUUID } from "node:crypto";
import { mkdir, readFile, rename, unlink, writeFile } from "node:fs/promises";
import { dirname } from "node:path";

const MINUTE = 60000;
const MAX_DELAY = 30 * 24 * 60 * MINUTE;

export class Schedule {
  #jobs = [];
  #timer;
  #queue = Promise.resolve();

  constructor(path, session, clock = Date.now) {
    this.path = path;
    this.session = session;
    this.clock = clock;
  }

  async load() {
    if (!this.path) return;
    try {
      const jobs = JSON.parse(await readFile(this.path, "utf8"));
      if (!Array.isArray(jobs)) throw new Error("定时任务文件无效");
      this.#jobs = jobs;
    } catch (error) {
      if (error.code !== "ENOENT") throw error;
    }
    // A claimed execution cannot be safely replayed after a host restart.
    const interrupted = this.#jobs.filter((job) => job.state === "running");
    if (interrupted.length) {
      interrupted.forEach((job) => { job.state = "unknown"; });
      await this.#save();
    }
  }

  start() {
    if (this.path) this.#timer = setInterval(() => {
      this.tick().catch((error) => this.session.fail(error));
    }, 1000);
  }

  stop() { clearInterval(this.#timer); }
  isRunning() { return this.#jobs.some((job) => job.state === "running"); }

  snapshot() {
    return { enabled: Boolean(this.path), jobs: this.#jobs.map((job) => ({ ...job })) };
  }

  #serial(work) {
    const task = this.#queue.then(work);
    this.#queue = task.catch(() => {});
    return task;
  }

  async #save() {
    await mkdir(dirname(this.path), { recursive: true, mode: 0o700 });
    const temporary = this.path + "." + randomUUID() + ".tmp";
    try {
      await writeFile(temporary, JSON.stringify(this.#jobs, null, 2), { mode: 0o600, flag: "wx" });
      await rename(temporary, this.path);
    } catch (error) {
      await unlink(temporary).catch(() => {});
      throw error;
    }
  }

  add({ text, delayMinutes, repeatMinutes = 0 }) {
    return this.#serial(async () => {
      if (!this.path) throw new Error("此桥未启用本地定时任务");
      if (typeof text !== "string" || !text.trim() || text.length > 4000) throw new Error("请输入 1–4000 字的提示");
      if (!Number.isInteger(delayMinutes) || delayMinutes < 1 || delayMinutes * MINUTE > MAX_DELAY ||
          !Number.isInteger(repeatMinutes) || (repeatMinutes !== 0 && repeatMinutes < 15) ||
          repeatMinutes * MINUTE > MAX_DELAY) throw new Error("延迟需为 1–43200 分钟，重复间隔为 0 或 15–43200 分钟");
      if (this.#jobs.length >= 30) throw new Error("最多保留 30 项定时任务，请清理完成项");
      const job = { id: randomUUID(), text: text.trim(), nextAt: this.clock() + delayMinutes * MINUTE,
        every: repeatMinutes * MINUTE, state: "scheduled" };
      this.#jobs.push(job);
      try { await this.#save(); }
      catch (error) { this.#jobs.pop(); throw error; }
      return this.snapshot();
    });
  }

  remove(id) {
    return this.#serial(async () => {
      const index = this.#jobs.findIndex((job) => job.id === id);
      if (index < 0 || this.#jobs[index].state === "running") throw new Error("任务不存在或正在运行");
      const [job] = this.#jobs.splice(index, 1);
      try { await this.#save(); }
      catch (error) { this.#jobs.splice(index, 0, job); throw error; }
      return this.snapshot();
    });
  }

  tick() {
    return this.#serial(async () => {
      if (this.session.status === "running") return;
      const active = this.#jobs.find((job) => job.state === "running");
      if (active) {
        active.lastRun = this.clock();
        active.lastOutcome = this.session.status === "completed" ? "completed" : "failed";
        active.state = active.every ? "scheduled" : active.lastOutcome;
        if (active.every) active.nextAt = active.lastRun + active.every;
        await this.#save();
        return;
      }
      const next = this.#jobs.find((job) => job.state === "scheduled" && job.nextAt <= this.clock());
      if (!next) return;
      next.state = "running";
      try { await this.#save(); }
      catch (error) { next.state = "scheduled"; throw error; }
      try {
        await this.session.send({ text: "[定时任务]\n" + next.text });
      } catch (error) {
        next.state = "failed";
        await this.#save();
        throw error;
      }
    });
  }
}