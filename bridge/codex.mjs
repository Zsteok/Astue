import { spawn } from "node:child_process";
import { createInterface } from "node:readline";

export class Codex {
  #child;
  #pending = new Map();
  #id = 0;

  constructor({ binary, root, transport, event, exit }) {
    const args = transport === "proxy" ? ["app-server", "proxy"] : ["app-server"];
    this.#child = spawn(binary, args, {
      cwd: root, windowsHide: true, stdio: ["pipe", "pipe", "ignore"],
    });
    const failed = (error) => {
      for (const entry of this.#pending.values()) entry.finish(error);
      exit(error);
    };
    this.#child.once("error", failed);
    this.#child.once("exit", (code) => failed(new Error("Codex 桥接进程已退出：" + code)));
    this.#child.stdin.on("error", failed);
    createInterface({ input: this.#child.stdout }).on("line", (line) => {
      let message;
      try { message = JSON.parse(line); } catch { return; }
      if (message.method) {
        event(message);
      } else {
        this.#pending.get(message.id)?.finish(
          message.error ? new Error(message.error.message) : null, message.result,
        );
      }
    });
  }

  write(message) {
    this.#child.stdin.write(JSON.stringify(message) + "\n");
  }

  request(method, params) {
    const id = ++this.#id;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => finish(new Error(method + " 超时")), 20000);
      const finish = (error, result) => {
        clearTimeout(timer);
        this.#pending.delete(id);
        if (error) reject(error);
        else resolve(result);
      };
      this.#pending.set(id, { finish });
      this.write({ id, method, params });
    });
  }

  async initialize() {
    await this.request("initialize", {
      clientInfo: { name: "astue", title: "Astue", version: "0.6.0" },
      capabilities: { experimentalApi: true },
    });
    this.write({ method: "initialized" });
  }

  close() {
    this.#child.kill();
  }
}
