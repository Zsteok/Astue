import { execFile } from "node:child_process";
import { open, realpath, stat } from "node:fs/promises";
import { isAbsolute, relative, resolve, sep } from "node:path";
import { promisify } from "node:util";

const run = promisify(execFile);
const blocked = /(^|\/)(\.git|\.env(?:\.[^/]*)?|secrets?|credentials?|id_(?:rsa|ed25519))(\/|$)|\.(?:pem|key|p12|pfx|sqlite3?|db)$/i;
const allowedArtifact = /\.(?:apk|pdf|png|jpe?g|webp|gif|mp3|wav|ogg|mp4|webm|docx?|xlsx?|pptx?|wps|txt|md)$/i;

export function artifactPath(file) { return publicPath(file) && allowedArtifact.test(file); }

export function publicPath(file) {
  return typeof file === "string" && !file.includes("\\") && !file.includes(":")
    && !file.split("/").some((part) => part === "" || part === ".." || part === ".")
    && !blocked.test(file);
}

async function git(root, args) {
  const { stdout } = await run("git", ["--no-pager", "--literal-pathspecs", "-C", root, ...args], {
    maxBuffer: 2 * 1024 * 1024, windowsHide: true, timeout: 8000,
  });
  return stdout;
}

export async function files(root) {
  return (await git(root, ["ls-files", "--cached", "--others", "--exclude-standard", "-z"]))
    .split("\0").filter(publicPath).slice(0, 4000);
}

export async function diff(root) {
  let hasHead = true;
  try { await git(root, ["rev-parse", "--verify", "HEAD"]); }
  catch (error) {
    if (error.code !== 128) throw error;
    hasHead = false;
  }
  const output = [];
  const sources = hasHead ? [["HEAD"]] : [["--cached"], []];
  for (const source of sources) {
    const options = ["diff", "--no-ext-diff", "--no-textconv", "--no-renames", ...source];
    const changed = await git(root, [...options, "--name-only", "-z", "--"]);
    const visible = changed.split("\0").filter(publicPath).slice(0, 4000);
    for (let start = 0; start < visible.length; start += 80) {
      const chunk = visible.slice(start, start + 80);
      output.push(await git(root, [...options, "--", ...chunk]));
      if (output.join("").length > 180000) break;
    }
    if (output.join("").length > 180000) break;
  }
  const added = (await git(root, ["ls-files", "--others", "--exclude-standard", "-z"]))
    .split("\0").filter(publicPath).slice(0, 4000);
  for (const file of added) {
    if (output.join("").length >= 180000) break;
    try {
      const { handle } = await readFile(root, file, false, true);
      let bytes;
      try { bytes = await handle.readFile(); } finally { await handle.close(); }
      if (bytes.includes(0)) continue;
      const text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
      const lines = text.split("\n");
      if (lines.at(-1) === "") lines.pop();
      const name = JSON.stringify(file);
      output.push(`diff --git ${name} ${name}\nnew file mode 100644\n--- /dev/null\n+++ ${name}\n@@ -0,0 +1,${lines.length} @@\n`
        + lines.map((line) => "+" + line).join("\n") + (lines.length ? "\n" : ""));
    } catch (error) {
      if (["ENOENT", "EISDIR"].includes(error.code) || error instanceof TypeError ||
          /未共享|大小限制|超出共享范围/.test(error.message)) continue;
      throw error;
    }
  }
  return output.join("").slice(0, 180000);
}

export async function readFile(root, file, artifacts, alreadyListed = false) {
  if (!publicPath(file)) throw new Error("文件路径不可用");
  if (artifacts ? !allowedArtifact.test(file) : !alreadyListed && !(await files(root)).includes(file)) {
    throw new Error("文件未共享");
  }
  const target = await realpath(resolve(root, file));
  const path = relative(root, target);
  if (!path || isAbsolute(path) || path === ".." || path.startsWith(".." + sep) ||
      !publicPath(path.split(sep).join("/"))) throw new Error("文件超出共享范围");
  const meta = await stat(target);
  const max = artifacts ? 128 * 1024 * 1024 : 128 * 1024;
  if (!meta.isFile() || meta.size > max) throw new Error("文件超过大小限制或不可读");
  const handle = await open(target, "r");
  return { handle, size: meta.size };
}
