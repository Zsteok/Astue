import { createServer } from "node:http";
import { createHash, timingSafeEqual } from "node:crypto";
import { readFile, readdir, realpath, stat } from "node:fs/promises";
import { basename, resolve } from "node:path";
import { parseArgs } from "node:util";
import { pipeline } from "node:stream/promises";
import { pathToFileURL } from "node:url";
import { Session } from "./session.mjs";
import { Schedule } from "./schedule.mjs";
import * as workspace from "./workspace.mjs";

const asset = (name) => new URL("./desktop/" + name, import.meta.url);
const publicAssets = {
  "/": ["index.html", "text/html; charset=utf-8"],
  "/app.css": ["app.css", "text/css; charset=utf-8"],
  "/material.css": ["material.css", "text/css; charset=utf-8"],
  "/app.js": ["app.js", "text/javascript; charset=utf-8"],
  "/locale.js": ["locale.js", "text/javascript; charset=utf-8"],
  "/ui.tsv": ["../i18n/ui.tsv", "text/tab-separated-values; charset=utf-8"],
  "/astue.svg": ["astue.svg", "image/svg+xml"],
  "/details.css": ["details.css", "text/css; charset=utf-8"],
  ...Object.fromEntries(["neon", "hydrogen", "carbon", "amber", "gravity"].map((id) =>
    ["/role-" + id + ".webp", ["role-" + id + ".webp", "image/webp"]])),
};

function json(response, status, data) {
  response.writeHead(status, { "Content-Type": "application/json; charset=utf-8" });
  response.end(JSON.stringify(data));
}

async function previewRevision() {
  const entries = await Promise.all(Object.entries(publicAssets).map(async ([path, [file]]) => {
    const info = await stat(asset(file), { bigint: true });
    return [path, [info.mtimeNs, info.ctimeNs, info.size].join("-")];
  }));
  const styles = Object.fromEntries(entries.filter(([path]) => path.endsWith(".css")));
  const page = createHash("sha256")
    .update(JSON.stringify(entries.filter(([path]) => !path.endsWith(".css")))).digest("hex");
  return { page, styles };
}

function authorized(header, token) {
  const expected = Buffer.from("Bearer " + token);
  const actual = Buffer.from(header ?? "");
  return actual.length === expected.length && timingSafeEqual(actual, expected);
}

async function body(request) {
  let data = "";
  request.setEncoding("utf8");
  for await (const part of request) {
    data += part;
    if (Buffer.byteLength(data) > 54000) throw new Error("请求体过大");
  }
  const parsed = JSON.parse(data);
  if (!parsed || Array.isArray(parsed) || typeof parsed !== "object") throw new Error("请求格式不正确");
  return parsed;
}

export async function start(options) {
  const { port = 8765, mode = "mock", transport = "stdio", binary = "codex" } = options;
  const token = options.token;
  if (!/^[!-~]{32,128}$/.test(token ?? "")) throw new Error("请生成 32–128 字符的随机 ASTUE_TOKEN");
  if (!["mock", "ollama", "llama", "codex"].includes(mode)) throw new Error("运行模式无效");
  if (!["stdio", "proxy"].includes(transport)) throw new Error("Codex 传输模式无效");
  if (options.threadId && mode !== "codex") throw new Error("仅 Codex 后端可恢复会话");
  const root = await realpath(resolve(options.root ?? "."));
  const artifacts = options.artifacts ? await realpath(resolve(options.artifacts)) : null;
  const session = new Session(mode, root);
  if (options.schedule && mode === "codex") throw new Error("定时任务只支持无云端费用的后端");
  const schedule = new Schedule(options.schedule ? resolve(options.schedule) : null, session);
  try {
    await session.connect({ binary, transport, threadId: options.threadId });
    await schedule.load();
  } catch (error) {
    session.close();
    throw error;
  }

  let readingDiff;
  const server = createServer(async (request, response) => {
    response.setHeader("Cache-Control", "no-store");
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setHeader("Referrer-Policy", "no-referrer");
    response.setHeader("Content-Security-Policy", "default-src 'self'; img-src 'self' blob:; media-src 'self' blob:; object-src 'none'; frame-ancestors 'none'; base-uri 'none'");
    try {
      const url = new URL(request.url, "http://localhost");
      const { pathname } = url;
      if (options.livePreview && request.method === "GET") {
        if (pathname === "/__preview/revision") return json(response, 200, await previewRevision());
        if (pathname === "/__preview/reload.js") {
          response.setHeader("Content-Type", "text/javascript; charset=utf-8");
          response.end(await readFile(asset("live-preview.js")));
          return;
        }
        if (pathname === "/") {
          const html = await readFile(asset("index.html"), "utf8");
          response.setHeader("Content-Type", "text/html; charset=utf-8");
          response.end(html.replace("<html ", "<html data-live-preview ")
            .replace("</body>", '<script type="module" src="/__preview/reload.js"></script></body>'));
          return;
        }
      }
      const publicAsset = publicAssets[pathname];
      if (request.method === "GET" && Array.isArray(publicAsset)) {
        response.writeHead(200, { "Content-Type": publicAsset[1] });
        response.end(await readFile(asset(publicAsset[0])));
        return;
      }
      if (!authorized(request.headers.authorization, token)) {
        json(response, 401, { error: "连接令牌无效" });
        return;
      }
      if (request.method === "GET") {
        if (pathname === "/api/state") {
          const state = session.snapshot();
          if (request.headers["if-none-match"] === '"' + state.revision + '"') {
            response.writeHead(304).end();
          } else {
            response.setHeader("ETag", '"' + state.revision + '"');
            json(response, 200, state);
          }
          return;
        }
        if (pathname === "/api/schedule") return json(response, 200, schedule.snapshot());
        if (pathname === "/api/files") return json(response, 200, { files: await workspace.files(root) });
        if (pathname === "/api/diff") {
          readingDiff ??= workspace.diff(root).finally(() => { readingDiff = undefined; });
          const diff = await readingDiff;
          const revision = createHash("sha256").update(diff).digest("hex");
          const etag = '"' + revision + '"';
          response.setHeader("ETag", etag);
          if (request.headers["if-none-match"] === etag) response.writeHead(304).end();
          else json(response, 200, { diff, revision });
          return;
        }
        if (pathname === "/api/artifacts") {
          const entries = artifacts ? await readdir(artifacts, { withFileTypes: true }) : [];
          return json(response, 200, { files: entries.filter((entry) => entry.isFile() &&
            workspace.artifactPath(entry.name)).map((entry) => entry.name).slice(0, 200) });
        }
        if (pathname === "/api/file" || pathname === "/api/artifact") {
          const shared = pathname === "/api/artifact";
          const name = url.searchParams.get("path");
          if (shared && (!artifacts || !name || /[\\/]/.test(name))) throw new Error("产物未共享");
          const { handle, size } = await workspace.readFile(shared ? artifacts : root, name, shared);
          if (!shared) {
            try {
              const bytes = await handle.readFile();
              if (bytes.includes(0)) throw new Error("此文件不支持文本预览");
              return json(response, 200, { text: new TextDecoder("utf-8", { fatal: true }).decode(bytes) });
            } finally { await handle.close(); }
          }
          response.writeHead(200, {
            "Content-Type": "application/octet-stream", "Content-Length": size,
            "Content-Disposition": "attachment; filename*=UTF-8''" +
              encodeURIComponent(basename(name)).replace(/[()']/g, (c) => "%" + c.charCodeAt(0).toString(16)),
          });
          await pipeline(handle.createReadStream(), response);
          return;
        }
      }
      if (request.method === "POST") {
        const data = await body(request);
        if (pathname === "/api/schedule") return json(response, 200, await schedule.add(data));
        if (pathname === "/api/schedule/remove") return json(response, 200, await schedule.remove(data.id));
        if (pathname === "/api/send") {
          if (schedule.isRunning()) throw new Error("定时任务正在收尾，请稍候");
          await session.send(data);
        }
        else if (pathname === "/api/respond") session.respond(data.id, data.decision, data.answers);
        else if (pathname === "/api/interrupt") await session.interrupt();
        else if (pathname === "/api/compact") await session.compact();
        else if (pathname === "/api/refresh") await session.refresh();
        else return json(response, 404, { error: "接口不存在" });
        return json(response, 200, session.snapshot());
      }
      json(response, 404, { error: "接口不存在" });
    } catch (error) {
      if (response.headersSent) response.destroy();
      else json(response, 400, { error: String(error.message).slice(0, 1500) });
    }
  });
  try {
    await new Promise((resolve, reject) => {
      server.once("error", reject);
      server.listen(port, "127.0.0.1", resolve);
    });
  } catch (error) {
    session.close();
    throw error;
  }
  schedule.start();
  server.once("close", () => { schedule.stop(); session.close(); });
  return server;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const { values } = parseArgs({ options: {
    root: { type: "string" }, port: { type: "string", default: "8765" },
    mode: { type: "string", default: "mock" }, artifacts: { type: "string" },
    transport: { type: "string" }, schedule: { type: "string" }, thread: { type: "string" }, codex: { type: "string" },
    "live-preview": { type: "boolean" },
  } });
  const server = await start({ ...values, port: Number(values.port), token: process.env.ASTUE_TOKEN,
    binary: values.codex, threadId: values.thread, livePreview: values["live-preview"] });
  console.log("Astue " + values.mode + " · http://127.0.0.1:" + server.address().port);
  process.once("SIGINT", () => server.close());
  process.once("SIGTERM", () => server.close());
}
