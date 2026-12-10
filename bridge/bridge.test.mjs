import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtemp, mkdir, writeFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { start } from "./server.mjs";

const token = "scope-only-test-token_01234567890123456";
const auth = { Authorization: "Bearer " + token };
const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

test("two clients share live changes, a card, failure and revision history", async (t) => {
  const server = await start({ port: 0, token });
  t.after(() => server.close());
  const base = "http://127.0.0.1:" + server.address().port;
  const view = async () => fetch(base + "/api/state", { headers: auth }).then((r) => r.json());
  const submit = (route, value) => fetch(base + "/api/" + route, {
    method: "POST", headers: { ...auth, "Content-Type": "application/json" }, body: JSON.stringify(value),
  });
  assert.equal((await fetch(base + "/api/state")).status, 401);
  assert.equal((await fetch(base)).status, 200);
  assert.equal((await fetch(base + "/__preview/revision")).status, 401);
  assert.equal((await fetch(base + "/locale.js")).status, 200);
  const catalog = await fetch(base + "/ui.tsv");
  assert.equal(catalog.status, 200);
  const [header, ...labels] = (await catalog.text()).trimEnd().split(/\r?\n/).map((row) => row.split("\t"));
  assert.deepEqual(header, ["zh-CN", "en", "zh-TW", "ja", "es", "fr", "de"]);
  assert.ok(labels.every((row) => row.length === header.length && row.every(Boolean)));
  assert.equal(new Set(labels.map(([key]) => key)).size, labels.length);
  assert.equal((await submit("send", { text: "/card" })).status, 200);
  assert.equal((await submit("send", { text: "overlap" })).status, 400);
  await wait(570);
  const phone = await view();
  assert.equal(phone.cards[0].id, "mock-card");
  assert.equal((await submit("respond", { id: phone.cards[0].id, decision: "accept" })).status, 200);
  assert.equal((await submit("respond", { id: phone.cards[0].id, decision: "accept" })).status, 400);
  const desktop = await view();
  assert.equal(desktop.status, "completed");
  assert.equal(desktop.cards.length, 0);
  const stable = await fetch(base + "/api/state", { headers: { ...auth, "If-None-Match": '"' + desktop.revision + '"' } });
  assert.equal(stable.status, 304);
  await submit("send", { text: "/error" });
  await wait(570);
  assert.match((await view()).error, /任务中断/);
  const reattached = await view();
  assert.equal(reattached.status, "failed");
  assert.equal(reattached.failure, 1);
  assert.ok(reattached.messages.some((message) => message.text === "/card"));
});

test("live preview explicitly enables the browser reload client", async (t) => {
  const server = await start({ port: 0, token, livePreview: true });
  t.after(() => server.close());
  const base = "http://127.0.0.1:" + server.address().port;
  assert.match(await (await fetch(base)).text(), /data-live-preview/);
  assert.equal((await fetch(base + "/__preview/reload.js")).status, 200);
  const revision = await (await fetch(base + "/__preview/revision")).json();
  assert.match(revision.page, /^[a-f0-9]{64}$/);
  assert.ok(revision.styles["/material.css"]);
  assert.equal((await fetch(base + "/api/state")).status, 401);
});

test("stopping a running task allows the next task to run", async (t) => {
  const server = await start({ port: 0, token });
  t.after(() => server.close());
  const base = "http://127.0.0.1:" + server.address().port;
  const post = (path, data) => fetch(base + "/api/" + path, {
    method: "POST", headers: { ...auth, "Content-Type": "application/json" }, body: JSON.stringify(data),
  });
  assert.equal((await post("send", { text: "/error" })).status, 200);
  const stopped = await post("interrupt", {});
  assert.equal(stopped.status, 200);
  assert.equal((await stopped.json()).status, "interrupted");
  await wait(550);
  const state = await (await fetch(base + "/api/state", { headers: auth })).json();
  assert.equal(state.status, "interrupted");
  assert.equal(state.failure, 0);
  assert.equal((await post("send", { text: "next task" })).status, 200);
  await wait(550);
  assert.equal((await (await fetch(base + "/api/state", { headers: auth })).json()).status, "completed");
});

test("live changes work in a new Git workspace before its first commit", async (t) => {
  const root = await mkdtemp(join(tmpdir(), "astue-new-repo-"));
  execFileSync("git", ["-C", root, "init"], { stdio: "ignore" });
  await writeFile(join(root, "draft.txt"), "hello\n");
  const server = await start({ port: 0, token, root });
  t.after(async () => {
    await new Promise((resolve) => server.close(resolve));
    await rm(root, { recursive: true, force: true });
  });
  const api = () => fetch("http://127.0.0.1:" + server.address().port + "/api/diff", { headers: auth });
  const first = await api();
  assert.equal(first.status, 200);
  assert.match((await first.json()).diff, /\+hello/);
  execFileSync("git", ["-C", root, "add", "draft.txt"], { stdio: "ignore" });
  const staged = await api();
  assert.equal(staged.status, 200);
  assert.match((await staged.json()).diff, /\+hello/);
  await writeFile(join(root, "draft.txt"), "hello\ncontinued work\n");
  const both = (await (await api()).json()).diff;
  assert.match(both, /\+hello/);
  assert.match(both, /\+continued work/);
});

test("workspace avoids ignored secrets and confines artifact downloads", async (t) => {
  const folder = await mkdtemp(join(tmpdir(), "astue-"));
  const root = join(folder, "repo");
  const share = join(folder, "share");
  await mkdir(root);
  await mkdir(share);
  const git = (...args) => execFileSync("git", ["-C", root, ...args], { stdio: "ignore" });
  git("init");
  await writeFile(join(root, ".env"), "SECRET=do-not-return");
  await writeFile(join(root, "guide.md"), "before");
  await writeFile(join(share, "说明.md"), "artifact");
  await writeFile(join(share, "oops.key"), "secret");
  git("add", ".");
  git("-c", "user.name=Astue QA", "-c", "user.email=test@example.invalid", "commit", "-m", "test");
  await writeFile(join(root, "guide.md"), "after");
  await writeFile(join(root, ".env"), "SECRET=still-do-not-return");
  const server = await start({ port: 0, token, root, artifacts: share });
  t.after(async () => {
    await new Promise((resolve) => server.close(resolve));
    await rm(folder, { recursive: true, force: true });
  });
  const api = (path) => fetch("http://127.0.0.1:" + server.address().port + "/api/" + path, { headers: auth });
  assert.deepEqual((await (await api("files")).json()).files, ["guide.md"]);
  assert.equal((await api("file?path=.env")).status, 400);
  const observed = await api("diff");
  const { diff, revision } = await observed.json();
  assert.match(diff, /\+after/);
  assert.doesNotMatch(diff, /SECRET|\.env/);
  assert.equal(observed.headers.get("etag"), '"' + revision + '"');
  const diffUrl = "http://127.0.0.1:" + server.address().port + "/api/diff";
  const conditional = () => fetch(diffUrl, { headers: { ...auth, "If-None-Match": '"' + revision + '"' } });
  assert.equal((await conditional()).status, 304);
  await writeFile(join(root, "guide.md"), "live edit");
  const updated = await conditional();
  assert.equal(updated.status, 200);
  const live = await updated.json();
  assert.match(live.diff, /\+live edit/);
  assert.notEqual(live.revision, revision);
  await writeFile(join(root, "guide.md"), "before");
  assert.equal((await (await api("diff")).json()).diff, "");
  await writeFile(join(root, "new-file.txt"), "new content\n");
  await writeFile(join(root, "private.key"), "hidden-key");
  const newFileDiff = (await (await api("diff")).json()).diff;
  assert.match(newFileDiff, /new-file\.txt/);
  assert.match(newFileDiff, /\+new content/);
  assert.doesNotMatch(newFileDiff, /hidden-key|private\.key/);
  assert.deepEqual((await (await api("artifacts")).json()).files, ["说明.md"]);
  assert.equal(await (await api("artifact?path=" + encodeURIComponent("说明.md"))).text(), "artifact");
  assert.equal((await api("artifact?path=..%2F%2Eenv")).status, 400);
  assert.equal((await api("artifact?path=oops.key")).status, 400);
});
