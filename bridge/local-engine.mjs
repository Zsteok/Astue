const origins = { ollama: "http://127.0.0.1:11434", llama: "http://127.0.0.1:8080" };

async function request(mode, path, payload, signal) {
  const response = await fetch(origins[mode] + path, {
    redirect: "error",
    ...(payload && { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(payload) }),
    signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(90000)]) : AbortSignal.timeout(8000),
  });
  if (!response.ok) throw new Error(mode + " HTTP " + response.status);
  return response;
}

export async function listLocal(mode) {
  const result = await (await request(mode, mode === "ollama" ? "/api/tags" : "/v1/models")).json();
  const ids = mode === "ollama" ? result.models.map((item) => item.name) : result.data.map((item) => item.id);
  return ids.filter((id) => typeof id === "string").map((id) => ({ id, label: id, effort: [] }));
}

async function* lines(body) {
  const decoder = new TextDecoder();
  let buffered = "";
  for await (const bytes of body) {
    buffered += decoder.decode(bytes, { stream: true });
    if (buffered.length > 256000) throw new Error("本地推理输出格式不正确");
    for (let nl; (nl = buffered.indexOf("\n")) >= 0;) {
      yield buffered.slice(0, nl).trim();
      buffered = buffered.slice(nl + 1);
    }
  }
  buffered += decoder.decode();
  if (buffered.trim()) yield buffered.trim();
}

export async function streamLocal(mode, model, messages, onText, signal) {
  if (mode === "ollama") {
    const response = await request(mode, "/api/chat", {
      model, messages, stream: true, keep_alive: "2m",
      options: { num_ctx: 4096, num_predict: 384 },
    }, signal);
    for await (const line of lines(response.body)) {
      if (!line) continue;
      const chunk = JSON.parse(line);
      if (chunk.error) throw new Error(chunk.error);
      if (chunk.message?.content) onText(chunk.message.content);
      if (chunk.done) return { inputTokens: chunk.prompt_eval_count, outputTokens: chunk.eval_count };
    }
    throw new Error("Ollama 流中断");
  }
  const response = await request(mode, "/v1/chat/completions", {
    model, messages, max_tokens: 384, stream: true, stream_options: { include_usage: true },
  }, signal);
  let usage = {};
  for await (const line of lines(response.body)) {
    if (!line.startsWith("data:")) continue;
    const data = line.slice(5).trimStart();
    if (data === "[DONE]") return usage;
    const chunk = JSON.parse(data);
    if (chunk.error) throw new Error(chunk.error.message ?? "llama.cpp 返回错误");
    if (chunk.usage) usage = { inputTokens: chunk.usage.prompt_tokens, outputTokens: chunk.usage.completion_tokens,
      cachedInputTokens: chunk.usage.prompt_tokens_details?.cached_tokens };
    const text = chunk.choices?.[0]?.delta?.content;
    if (text) onText(text);
  }
  throw new Error("llama.cpp 流中断");
}