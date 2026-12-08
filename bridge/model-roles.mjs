const roles = [
  ["neon", "Luna", "qwen"],
  ["hydrogen", "Wren", "gemini"],
  ["carbon", "Jade", "llama"],
  ["amber", "Ember", "claude"],
  ["gravity", "Skye", "(?:chat)?gpt"],
].map(([role, label, family]) => ({
  role, label, pattern: new RegExp("(^|[^a-z0-9])" + family, "i"),
}));

export function displayModels(models) {
  const counts = new Map();
  return models.map((model) => {
    // For namespaced IDs, classify the model name rather than its publisher.
    const name = model.id.split("/").at(-1);
    const match = roles.find(({ pattern }) => pattern.test(name));
    if (!match) return model;
    const { role, label } = match;
    const number = (counts.get(role) ?? 0) + 1;
    counts.set(role, number);
    return { ...model, role, label: number === 1 ? label : label + " · " + number };
  });
}
