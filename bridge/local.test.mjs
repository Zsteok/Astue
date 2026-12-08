import assert from "node:assert/strict";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { mkdtemp, rm } from "node:fs/promises";
import { test } from "node:test";
import { streamLocal, listLocal } from "./local-engine.mjs";
import { Schedule } from "./schedule.mjs";
import { displayModels } from "./model-roles.mjs";

test("five role names preserve model IDs, efforts, and distinct variants", () => {
  const ids = ["qwen3:8b", "gemini-pro", "meta-llama/Llama-3", "anthropic/claude-sonnet",
    "gpt-5", "gpt-5-mini", "qwen/unrelated-model"];
  const inputs = ids.map((id) => ({ id, label: id, effort: ["low"] }));
  const displayed = displayModels(inputs);
  assert.deepEqual(displayed.map(({ label }) => label),
    ["Luna", "Wren", "Jade", "Ember", "Skye", "Skye · 2", "qwen/unrelated-model"]);
  assert.deepEqual(displayed.map(({ role }) => role),
    ["neon", "hydrogen", "carbon", "amber", "gravity", "gravity", undefined]);
  assert.deepEqual(displayed.map(({ id, effort }) => [id, effort]), ids.map((id) => [id, ["low"]]));
  assert.equal(inputs[0].label, ids[0]);
});

test("llama streams UTF-8 chunks from the loopback API and preserves reported usage", async (t) => {
  t.mock.method(globalThis, "fetch", async (url, init) => {
    assert.match(url, /^http:\/\/127\.0\.0\.1:8080\//);
    assert.equal(init.redirect, "error");
    if (url.endsWith("/v1/models")) return Response.json({ data: [{ id: "qwen" }] });
    const request = JSON.parse(init.body);
    assert.equal(request.stream, true);
    const response = 'data: {"choices":[{"delta":{"content":"中"}}]}\r\n\r\n' +
      'data: {"usage":{"prompt_tokens":7,"completion_tokens":2}}\n\n' + 'data: [DONE]\n\n';
    const bytes = new TextEncoder().encode(response);
    return new Response(new ReadableStream({ start(sink) {
      bytes.forEach((value) => sink.enqueue(Uint8Array.of(value)));
      sink.close();
    } }));
  });
  assert.deepEqual(await listLocal("llama"), [{ id: "qwen", label: "qwen", effort: [] }]);
  let text = "";
  const usage = await streamLocal("llama", "qwen", [], (delta) => { text += delta; });
  assert.equal(text, "中");
  assert.equal(usage.inputTokens, 7);
  assert.equal(usage.outputTokens, 2);
});

test("Ollama streams NDJSON and flags an incomplete response", async (t) => {
  t.mock.method(globalThis, "fetch", async (url, init) => {
    assert.equal(url, "http://127.0.0.1:11434/api/chat");
    assert.equal(JSON.parse(init.body).options.num_ctx, 4096);
    return new Response('{"message":{"content":"piece"},"done":false}\n');
  });
  let text = "";
  await assert.rejects(streamLocal("ollama", "model", [], (delta) => { text += delta; }), /流中断/);
  assert.equal(text, "piece");
});

test("schedule persists claims and resumes without replaying interrupted work", async (t) => {
  const temp = await mkdtemp(join(tmpdir(), "astue-schedule-"));
  t.after(() => rm(temp, { recursive: true, force: true }));
  let time = 100000;
  const path = join(temp, "jobs.json");
  const sent = [];
  const session = { status: "idle", async send({ text }) {
    sent.push(text); this.status = "running";
  } };
  const schedule = new Schedule(path, session, () => time);
  await schedule.load();
  await assert.rejects(schedule.add({ text: "test", delayMinutes: 0 }), /延迟/);
  await schedule.add({ text: "once", delayMinutes: 1 });
  await schedule.tick();
  assert.equal(sent.length, 0);
  time += 60000;
  await Promise.all([schedule.tick(), schedule.tick()]);
  assert.deepEqual(sent, ["[定时任务]\nonce"]);
  assert.equal(schedule.isRunning(), true);
  const restarted = new Schedule(path, { status: "idle", send: () => assert.fail("replayed") }, () => time);
  await restarted.load();
  assert.equal(restarted.snapshot().jobs[0].state, "unknown");
  await restarted.tick();
  session.status = "completed";
  await schedule.tick();
  assert.equal(schedule.snapshot().jobs[0].state, "completed");
});
