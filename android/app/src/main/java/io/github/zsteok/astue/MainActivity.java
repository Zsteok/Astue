package io.github.zsteok.astue;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.InputType;
import android.text.method.ScrollingMovementMethod;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.AdapterView;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService requests = Executors.newFixedThreadPool(2);
    private LinearLayout root, messages, cards, suggestions, profiles;
    private ScrollView history;
    private TextView status, warning;
    private EditText address, token, prompt;
    private Spinner mode, model, effort;
    private Button send;
    private BridgeClient client;
    private SshTerminal terminal;
    private JSONObject snapshot;
    private JSONArray fileIndex = new JSONArray();
    private String revision = "", selectedSkill = "", selectedArtifact = "";
    private String cardsSignature = "", modelsSignature = "";
    private boolean resumed, polling;
    private int epoch;
    private final ArrayList<JSONObject> availableModels = new ArrayList<>();

    @Override public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        getWindow().setStatusBarColor(0xff182124);
        getWindow().setNavigationBarColor(0xff182124);
        root = column();
        root.setBackgroundColor(0xff151a20);
        int padding = dp(14);
        root.setPadding(padding, dp(8), padding, padding);
        if (Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets system = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.ime());
            view.setPadding(padding, dp(8) + system.top, padding, padding + system.bottom);
            return insets;
        });
        setContentView(root);

        LinearLayout top = row(root);
        TextView title = label(top, "Astue", 25);
        title.setTextColor(0xff80ddc5);
        button(top, "连接设置", this::connectDialog);
        button(top, "后台报错", this::monitor);
        status = label(root, "等待连接", 14);
        warning = label(root, "", 14);
        warning.setBackgroundColor(0xff6a2633);
        warning.setPadding(dp(8), dp(5), dp(8), dp(5));
        warning.setVisibility(TextView.GONE);

        LinearLayout tools = row(root);
        button(tools, "文件", () -> files(false));
        button(tools, "Diff", () -> request("diff", null, result ->
                viewer("Git Diff", snapshot != null && !snapshot.optString("diff").isEmpty() ?
                        snapshot.optString("diff") : result.optString("diff", "没有改动"))));
        button(tools, "产物", () -> files(true));
        button(tools, "额度", () -> statusDetail());
        LinearLayout engineering = row(root);
        button(engineering, "SSH 终端", () -> {
            if (terminal != null) terminal.close();
            terminal = new SshTerminal(this);
            terminal.open();
        });
        button(engineering, "定时任务", () -> request("schedule", null, this::schedule));

        LinearLayout options = row(root);
        model = new Spinner(this);
        effort = new Spinner(this);
        options.addView(model, new LinearLayout.LayoutParams(0, dp(44), 3));
        options.addView(effort, new LinearLayout.LayoutParams(0, dp(44), 2));
        setChoices(model, new String[]{"后端默认"});
        setChoices(effort, new String[]{"默认推理"});
        model.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, android.view.View view, int position, long id) { efforts(); }
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        HorizontalScrollViewBuilder profileScroll = new HorizontalScrollViewBuilder();
        profiles = profileScroll.add(root);
        refreshProfiles();

        history = new ScrollView(this);
        LinearLayout content = column();
        messages = column();
        cards = column();
        content.addView(messages);
        content.addView(cards);
        history.addView(content);
        root.addView(history, new LinearLayout.LayoutParams(-1, 0, 1));

        suggestions = profileScroll.add(root);
        LinearLayout composer = row(root);
        prompt = input("消息、/Skills、@文件");
        prompt.setMaxLines(4);
        composer.addView(prompt, new LinearLayout.LayoutParams(0, -2, 1));
        send = button(composer, "发送", this::send);
        prompt.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { suggest(s.toString()); }
            public void afterTextChanged(Editable e) {}
        });

        client = ErrorMonitor.client;
        send.setEnabled(client != null);
        if (client == null) connectDialog();
    }

    private void connectDialog() {
        LinearLayout settings = column();
        settings.setPadding(dp(16), 0, dp(16), 0);
        mode = new Spinner(this);
        setChoices(mode, new String[]{"电脑桌面桥 · HTTPS", "本机 PRoot · 回环", "SSH 转发 · 回环"});
        settings.addView(mode);
        address = input("https://电脑.tailnet.ts.net");
        address.setText(getPreferences(MODE_PRIVATE).getString("address", ""));
        token = input("桥接令牌");
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        settings.addView(address);
        settings.addView(token);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("连接 Astue").setView(settings)
                .setNegativeButton("取消", null).setPositiveButton("连接", null).create();
        dialog.setOnShowListener(v -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                BridgeClient next = new BridgeClient(address.getText().toString(), token.getText().toString().trim(),
                        mode.getSelectedItemPosition() > 0);
                stopService(new Intent(this, ErrorMonitor.class));
                client = next;
                ErrorMonitor.client = next;
                getPreferences(MODE_PRIVATE).edit().putString("address", address.getText().toString().trim()).apply();
                token.setText("");
                snapshot = null;
                revision = ""; cardsSignature = ""; modelsSignature = ""; epoch++;
                fileIndex = new JSONArray(); selectedSkill = "";
                messages.removeAllViews(); cards.removeAllViews();
                send.setEnabled(false);
                dialog.dismiss();
                status.setText("正在连接…");
                poll();
                request("files", null, result -> fileIndex = array(result, "files"));
            } catch (Exception error) { token.setError(error.getMessage()); }
        }));
        dialog.show();
    }

    private void monitor() {
        if (client == null) { showError("请先连接桥接。"); return; }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 44);
        } else enableMonitor();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == 44 && results.length != 0 && results[0] == 0) enableMonitor();
    }

    private void enableMonitor() {
        startForegroundService(new Intent(this, ErrorMonitor.class));
        status.setText("后台报错通知已启用");
    }

    @Override protected void onResume() { super.onResume(); resumed = true; poll(); }
    @Override protected void onPause() { resumed = false; super.onPause(); }
    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        requests.shutdownNow();
        if (terminal != null) terminal.close();
        super.onDestroy();
    }

    private void poll() {
        if (!resumed || polling || client == null) return;
        polling = true;
        BridgeClient peer = client;
        String tag = revision;
        requests.execute(() -> {
            try {
                JSONObject result = peer.request("state", null, tag);
                ui.post(() -> {
                    if (peer != client) return;
                    if (result != null) render(result);
                    else if (snapshot != null) updateStatus(snapshot);
                });
            } catch (Exception error) {
                ui.post(() -> { if (peer == client) {
                    status.setText("连接中断 · 正在重试");
                    showError(error.getMessage());
                } });
            } finally {
                ui.post(() -> {
                    polling = false;
                    if (resumed) ui.postDelayed(this::poll, 1200);
                });
            }
        });
    }

    private interface Result { void next(JSONObject result) throws Exception; }
    private void request(String path, JSONObject payload, Result receiver) {
        BridgeClient peer = client;
        int generation = epoch;
        if (peer == null) { showError("请先连接桥接。"); return; }
        requests.execute(() -> {
            try {
                JSONObject result = peer.request(path, payload, "");
                ui.post(() -> {
                    if (generation != epoch || result == null) return;
                    try { receiver.next(result); } catch (Exception error) { showError(error.getMessage()); }
                });
            } catch (Exception error) {
                ui.post(() -> { if (generation == epoch) showError(error.getMessage()); });
            }
        });
    }

    private void send() {
        String text = prompt.getText().toString().trim();
        if (text.isEmpty()) return;
        JSONObject chosen = chosenModel();
        String selectedEffort = effort.getSelectedItemPosition() > 0 ? effort.getSelectedItem().toString() : "";
        try {
            JSONObject payload = new JSONObject().put("text", text)
                    .put("model", chosen == null ? "" : chosen.optString("id"))
                    .put("effort", selectedEffort).put("skill", selectedSkill);
            request(text.equals("/compact") ? "compact" : "send", payload, result -> {
                if (prompt.getText().toString().trim().equals(text)) prompt.setText("");
                selectedSkill = "";
                render(result);
            });
        } catch (Exception error) { showError(error.getMessage()); }
    }

    private void updateStatus(JSONObject state) {
        status.setText(state.optString("mode") + "  ·  " + state.optString("status"));
        showError(state.optString("error"));
        send.setEnabled(!state.optString("status").equals("running"));
    }

    private void render(JSONObject state) {
        String next = state.optString("revision");
        if (next.equals(revision)) { updateStatus(state); return; }
        int nextColon = next.lastIndexOf(':');
        int oldColon = revision.lastIndexOf(':');
        if (nextColon > 0 && oldColon > 0
                && next.substring(0, nextColon).equals(revision.substring(0, oldColon))
                && Long.parseLong(next.substring(nextColon + 1)) < Long.parseLong(revision.substring(oldColon + 1))) return;
        revision = next;
        snapshot = state;
        updateStatus(state);
        boolean bottom = history.getChildAt(0).getBottom() <= history.getHeight() + history.getScrollY() + dp(60);
        messages.removeAllViews();
        JSONArray steps = array(state, "plan");
        for (int i = 0; i < steps.length(); i++) {
            JSONObject step = steps.optJSONObject(i);
            label(messages, step.optString("status") + " · " + step.optString("step"), 13);
        }
        JSONArray conversation = array(state, "messages");
        for (int i = 0; i < conversation.length(); i++) {
            JSONObject message = conversation.optJSONObject(i);
            String name = switch (message.optString("type")) {
                case "userMessage" -> "你"; case "agentMessage" -> "助手"; case "plan" -> "计划";
                case "fileChange" -> "改动"; case "commandExecution" -> "执行";
                default -> message.optString("type");
            };
            TextView item = label(messages, name + "\n" + message.optString("text"), 15);
            if (name.equals("助手")) {
                item.setText(RichText.format("**助手**\n" + message.optString("text")));
            }
            item.setTextIsSelectable(true);
            item.setPadding(dp(10), dp(6), dp(10), dp(8));
            item.setBackgroundColor(name.equals("你") ? 0xff243d38 : 0xff242c35);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) item.getLayoutParams();
            params.bottomMargin = dp(6);
            if (name.equals("助手")) phoneProposal(message.optString("text"));
        }
        if (bottom) history.post(() -> history.fullScroll(ScrollView.FOCUS_DOWN));
        JSONArray nextCards = array(state, "cards");
        if (!nextCards.toString().equals(cardsSignature)) {
            cardsSignature = nextCards.toString();
            cards.removeAllViews();
            for (int i = 0; i < nextCards.length(); i++) card(nextCards.optJSONObject(i));
        }
        JSONArray models = array(state, "models");
        if (!models.toString().equals(modelsSignature)) {
            JSONObject old = chosenModel();
            modelsSignature = models.toString();
            availableModels.clear();
            ArrayList<String> names = new ArrayList<>();
            names.add("后端默认");
            int selection = 0;
            for (int i = 0; i < models.length(); i++) {
                JSONObject item = models.optJSONObject(i);
                availableModels.add(item); names.add(item.optString("label"));
                if (old != null && old.optString("id").equals(item.optString("id"))) selection = i + 1;
            }
            setChoices(model, names.toArray(new String[0]));
            model.setSelection(selection);
            efforts(); refreshProfiles();
        }
    }

    private void card(JSONObject card) {
        TextView head = label(cards, card.optString("title") + "\n" + card.optString("text"), 14);
        head.setTextIsSelectable(true);
        Map<String, EditText> inputs = new LinkedHashMap<>();
        if (card.optString("kind").equals("question")) {
            JSONArray questions = array(card, "questions");
            for (int i = 0; i < questions.length(); i++) {
                JSONObject q = questions.optJSONObject(i);
                label(cards, q.optString("question"), 14);
                EditText answer = input("你的回答");
                cards.addView(answer);
                inputs.put(q.optString("id"), answer);
                LinearLayout choices = row(cards);
                JSONArray options = array(q, "options");
                for (int j = 0; j < options.length(); j++) {
                    String option = options.optJSONObject(j).optString("label");
                    button(choices, option, () -> answer.setText(option));
                }
            }
            button(cards, "提交回答", () -> submitCard(card, "", inputs));
        } else {
            LinearLayout choices = row(cards);
            JSONArray options = array(card, "options");
            for (int i = 0; i < options.length(); i++) {
                String option = options.optString(i);
                button(choices, switch (option) { case "accept" -> "同意一次"; case "decline" -> "拒绝";
                    default -> "中断"; }, () -> submitCard(card, option, inputs));
            }
        }
    }

    private void submitCard(JSONObject card, String option, Map<String, EditText> fields) {
        try {
            JSONObject answers = new JSONObject();
            for (Map.Entry<String, EditText> field : fields.entrySet()) {
                answers.put(field.getKey(), field.getValue().getText().toString());
            }
            request("respond", new JSONObject().put("id", card.optString("id"))
                    .put("decision", option).put("answers", answers), this::render);
        } catch (Exception error) { showError(error.getMessage()); }
    }

    private void suggest(String text) {
        suggestions.removeAllViews();
        String word = text.substring(Math.max(text.lastIndexOf(' '), text.lastIndexOf('\n')) + 1);
        if (word.startsWith("@")) {
            int shown = 0;
            for (int i = 0; i < fileIndex.length() && shown < 8; i++) {
                String file = fileIndex.optString(i);
                if (!file.toLowerCase(java.util.Locale.ROOT).contains(word.substring(1).toLowerCase(java.util.Locale.ROOT))) continue;
                shown++;
                button(suggestions, file, () -> replaceWord(text, word, "@" + file + " "));
            }
        } else if (word.startsWith("/") && snapshot != null) {
            button(suggestions, "/compact", () -> replaceWord(text, word, "/compact"));
            JSONArray skills = array(snapshot, "skills");
            JSONArray plugins = array(snapshot, "plugins");
            for (int i = 0; i < skills.length() && i < 40; i++) {
                JSONObject skill = skills.optJSONObject(i);
                String name = skill.optString("name");
                if (name.contains(word.substring(1))) button(suggestions, "/" + name, () -> {
                    selectedSkill = skill.optString("path");
                    replaceWord(text, word, "");
                    status.setText("Skill · " + name);
                });
            }
            for (int i = 0; i < plugins.length() && i < 15; i++) {
                String name = plugins.optJSONObject(i).optString("name");
                if (!name.contains(word.substring(1))) continue;
                button(suggestions, name, () -> viewer("插件", name + " 已安装。可用工具由当前会话决定。"));
            }
        }
    }

    private void replaceWord(String text, String word, String replacement) {
        prompt.setText(text.substring(0, text.length() - word.length()) + replacement);
        prompt.setSelection(prompt.length());
        suggestions.removeAllViews();
    }

    private void files(boolean artifact) {
        request(artifact ? "artifacts" : "files", null, result -> {
            JSONArray list = array(result, "files");
            if (!artifact) { fileIndex = list; tree(list, ""); return; }
            if (list.length() == 0) { viewer("文件", "当前没有可用文件。"); return; }
            String[] items = new String[list.length()];
            for (int i = 0; i < list.length(); i++) items[i] = list.optString(i);
            new AlertDialog.Builder(this).setTitle(artifact ? "产物" : "工作区文件").setItems(items, (dialog, index) -> {
                String name = items[index];
                if (artifact) save(name);
                else request("file?path=" + Uri.encode(name), null, data -> viewer(name, data.optString("text")));
            }).setNegativeButton("关闭", null).show();
        });
    }

    private void tree(JSONArray paths, String prefix) {
        java.util.TreeSet<String> children = new java.util.TreeSet<>();
        for (int i = 0; i < paths.length(); i++) {
            String path = paths.optString(i);
            if (!path.startsWith(prefix)) continue;
            String tail = path.substring(prefix.length());
            int folder = tail.indexOf('/');
            children.add(folder < 0 ? tail : tail.substring(0, folder + 1));
        }
        if (children.isEmpty()) { viewer("工作区", "没有共享文件。"); return; }
        String[] entries = children.toArray(new String[0]);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(prefix.isEmpty() ? "工作区" : prefix)
                .setItems(entries, (view, index) -> {
                    String child = prefix + entries[index];
                    if (child.endsWith("/")) tree(paths, child);
                    else request("file?path=" + Uri.encode(child), null, result -> {
                        if (child.toLowerCase(java.util.Locale.ROOT).endsWith(".md")) {
                            renderViewer(child, RichText.format(result.optString("text")));
                        } else viewer(child, result.optString("text"));
                    });
                }).setNegativeButton("关闭", null);
        if (!prefix.isEmpty()) dialog.setNeutralButton("上一级", (view, which) ->
                tree(paths, prefix.substring(0, prefix.lastIndexOf('/', prefix.length() - 2) + 1)));
        dialog.show();
    }

    private void save(String name) {
        selectedArtifact = name;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(intent, 52);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SshTerminal.PICK_KEY) {
            if (terminal != null && resultCode == RESULT_OK && data != null && data.getData() != null) {
                terminal.chooseKey(data.getData());
            }
            return;
        }
        if (requestCode != 52 || resultCode != RESULT_OK || client == null || data == null || data.getData() == null) return;
        Uri target = data.getData();
        BridgeClient peer = client;
        String file = selectedArtifact;
        requests.execute(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(target)) {
                if (out == null) throw new IllegalStateException("无法写入所选位置");
                peer.download(file, out);
                ui.post(() -> new AlertDialog.Builder(this).setTitle("产物已保存").setMessage(file)
                        .setPositiveButton("用系统打开", (dialog, which) -> openArtifact(target, file))
                        .setNegativeButton("关闭", null).show());
            } catch (Exception error) { ui.post(() -> showError(error.getMessage())); }
        });
    }

    private void openArtifact(Uri target, String file) {
        String extension = android.webkit.MimeTypeMap.getFileExtensionFromUrl(file.replace(" ", "%20"));
        String mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.toLowerCase(java.util.Locale.ROOT));
        if (mime != null && mime.startsWith("image/") && Build.VERSION.SDK_INT >= 28
                && !mime.equals("image/gif")) {
            try {
                android.graphics.drawable.Drawable drawable = android.graphics.ImageDecoder.decodeDrawable(
                        android.graphics.ImageDecoder.createSource(getContentResolver(), target),
                        (decoder, info, source) -> {
                            int greatest = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                            if (greatest > 2560) decoder.setTargetSampleSize((greatest + 2559) / 2560);
                        });
                android.widget.ImageView image = new android.widget.ImageView(this);
                image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                image.setImageDrawable(drawable);
                image.setAdjustViewBounds(true);
                new AlertDialog.Builder(this).setTitle(file).setView(image).setPositiveButton("关闭", null).show();
                return;
            } catch (Exception ignored) { /* Ask the installed image viewer instead. */ }
        }
        if (mime != null && mime.startsWith("audio/")) {
            try {
                android.media.MediaPlayer audio = new android.media.MediaPlayer();
                LinearLayout controls = column();
                android.widget.SeekBar position = new android.widget.SeekBar(this);
                controls.addView(position);
                LinearLayout actions = row(controls);
                button(actions, "−10 秒", () -> audio.seekTo(Math.max(0, audio.getCurrentPosition() - 10000)));
                button(actions, "播放 / 暂停", () -> { if (audio.isPlaying()) audio.pause(); else audio.start(); });
                button(actions, "+10 秒", () -> audio.seekTo(Math.min(audio.getDuration(), audio.getCurrentPosition() + 10000)));
                AlertDialog player = new AlertDialog.Builder(this).setTitle(file).setView(controls)
                        .setPositiveButton("关闭", null).create();
                Runnable progress = new Runnable() {
                    @Override public void run() {
                        if (!player.isShowing()) return;
                        position.setProgress(audio.getCurrentPosition());
                        ui.postDelayed(this, 500);
                    }
                };
                position.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                    public void onStartTrackingTouch(android.widget.SeekBar bar) {}
                    public void onStopTrackingTouch(android.widget.SeekBar bar) {}
                    public void onProgressChanged(android.widget.SeekBar bar, int value, boolean user) {
                        if (user) audio.seekTo(value);
                    }
                });
                try {
                    audio.setDataSource(this, target);
                    audio.prepare();
                } catch (Exception error) { audio.release(); throw error; }
                position.setMax(audio.getDuration());
                player.setOnDismissListener(dialog -> { ui.removeCallbacks(progress); audio.release(); });
                player.show();
                audio.start();
                ui.post(progress);
                return;
            } catch (Exception ignored) { /* Ask the installed audio player instead. */ }
        }
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(target, mime == null ? "*/*" : mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(intent); } catch (Exception error) { showError("没有可打开此文件的应用。"); }
    }

    private void statusDetail() {
        if (snapshot == null) return;
        StringBuilder result = new StringBuilder("Gemini 池：未连接\nClaude 池：未连接\n");
        JSONObject stats = snapshot.optJSONObject("limits");
        if (stats == null) result.append("GPT / Codex：无额度数据\n");
        else {
            JSONObject pools = stats.optJSONObject("rateLimitsByLimitId");
            if (pools != null && pools.length() > 0) {
                pools.keys().forEachRemaining(key -> quotaLine(result, pools.optJSONObject(key)));
            } else quotaLine(result, stats.optJSONObject("rateLimits"));
        }
        JSONObject usage = snapshot.optJSONObject("usage");
        JSONObject last = usage == null ? null : usage.optJSONObject("last");
        if (last != null) {
            long input = last.optLong("inputTokens");
            result.append("\n最近输入 / 上下文：").append(input).append(" / ")
                    .append(usage.optString("modelContextWindow", "未知")).append("\n");
            if (last.has("cachedInputTokens") && input > 0) {
                result.append("缓存输入：").append(100 * last.optLong("cachedInputTokens") / input).append("%");
            }
        }
        viewer("配额与上下文", result.toString());
    }

    private static void quotaLine(StringBuilder display, JSONObject pool) {
        if (pool == null) return;
        display.append(pool.optString("limitName", "Codex")).append("\n");
        for (String key : new String[]{"primary", "secondary"}) {
            JSONObject window = pool.optJSONObject(key);
            if (window == null) continue;
            int used = window.optInt("usedPercent");
            display.append(window.optString("windowDurationMins", "?")).append(" 分钟 · 已用 ")
                    .append(used).append("%").append(used >= 90 ? " · 即将耗尽" : "");
            if (window.optLong("resetsAt") > 0) display.append(" · 重置 ")
                    .append(java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(window.optLong("resetsAt") * 1000)));
            display.append("\n");
        }
    }

    private JSONObject chosenModel() {
        int index = model.getSelectedItemPosition() - 1;
        return index >= 0 && index < availableModels.size() ? availableModels.get(index) : null;
    }

    private void efforts() {
        JSONArray depths = array(chosenModel(), "effort");
        String[] choices = new String[depths.length() + 1];
        choices[0] = "默认推理";
        for (int i = 0; i < depths.length(); i++) choices[i + 1] = depths.optString(i);
        setChoices(effort, choices);
    }

    private void refreshProfiles() {
        profiles.removeAllViews();
        String[] names = {"Neon", "Hydrogen", "Carbon", "Claude", "GPT"};
        String[] patterns = {"qwen|gemma", "gemini", "llama|mistral|deepseek", "claude", "gpt"};
        int[] accents = {0xff5de6d1, 0xff8fc9ff, 0xffd2dec9, 0xfff4aa7f, 0xffc5acff};
        for (int i = 0; i < names.length; i++) {
            int match = -1;
            for (int j = 0; j < availableModels.size(); j++) {
                if (availableModels.get(j).optString("id").matches("(?i).*(" + patterns[i] + ").*")) { match = j; break; }
            }
            int position = match + 1;
            Button profile = button(profiles, names[i], () -> model.setSelection(position));
            profile.setEnabled(position > 0);
            profile.setTextColor(accents[i]);
            profile.setCompoundDrawables(null, new Portrait(i, accents[i], dp(33)), null, null);
        }
    }

    private void schedule(JSONObject state) {
        if (!state.optBoolean("enabled")) {
            viewer("定时任务", "在桥接主机指定 --schedule 状态文件后，即可添加本地任务。");
            return;
        }
        JSONArray jobs = array(state, "jobs");
        String[] labels = new String[jobs.length()];
        for (int i = 0; i < labels.length; i++) {
            JSONObject job = jobs.optJSONObject(i);
            String next = java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(job.optLong("nextAt")));
            labels[i] = job.optString("state") + " · " + next + "\n" + job.optString("text");
        }
        new AlertDialog.Builder(this).setTitle("定时任务")
                .setItems(labels, (dialog, index) -> {
                    JSONObject job = jobs.optJSONObject(index);
                    new AlertDialog.Builder(this).setTitle("移除任务？").setMessage(job.optString("text"))
                            .setNegativeButton("取消", null).setPositiveButton("移除", (view, button) -> {
                                try { request("schedule/remove", new JSONObject().put("id", job.optString("id")), this::schedule); }
                                catch (Exception error) { showError(error.getMessage()); }
                            }).show();
                }).setNegativeButton("关闭", null)
                .setPositiveButton("添加本地任务", (view, which) -> addSchedule()).show();
    }

    private void addSchedule() {
        LinearLayout form = column();
        EditText text = input("任务说明");
        EditText delay = input("多少分钟后运行");
        EditText repeat = input("重复间隔分钟数（0 为一次）");
        delay.setInputType(InputType.TYPE_CLASS_NUMBER);
        repeat.setInputType(InputType.TYPE_CLASS_NUMBER);
        repeat.setText("0");
        form.addView(text);
        form.addView(delay);
        form.addView(repeat);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("添加本地任务").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(event -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                JSONObject job = new JSONObject().put("text", text.getText().toString())
                        .put("delayMinutes", Integer.parseInt(delay.getText().toString()))
                        .put("repeatMinutes", Integer.parseInt(repeat.getText().toString()));
                dialog.dismiss();
                request("schedule", job, this::schedule);
            } catch (Exception error) { delay.setError("请输入有效分钟数"); }
        }));
        dialog.show();
    }

    private void phoneProposal(String text) {
        java.util.regex.Matcher marker = java.util.regex.Pattern
                .compile("```astue-action\\s*\\n([\\s\\S]{1,2400}?)\\n```").matcher(text);
        if (!marker.find()) return;
        try {
            JSONObject item = new JSONObject(marker.group(1));
            String action = item.optString("action");
            String value = item.optString("text");
            if (!action.equals("wifi_settings") && !action.equals("share_text")) return;
            if (action.equals("share_text") && (value.trim().isEmpty() || value.length() > 1200)) return;
            Button proposal = button(messages, action.equals("wifi_settings") ? "打开 Wi-Fi 设置的提议" : "分享文本的提议", () ->
                    new AlertDialog.Builder(this).setTitle("执行手机动作？")
                        .setMessage(action.equals("wifi_settings") ? "打开 Android 的 Wi-Fi 设置页。" : value)
                        .setNegativeButton("取消", null).setPositiveButton("确认", (view, which) -> {
                            try {
                                if (action.equals("wifi_settings")) {
                                    startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS));
                                } else {
                                    Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value);
                                    startActivity(Intent.createChooser(share, "分享文本"));
                                }
                            } catch (Exception error) { showError(error.getMessage()); }
                        }).show());
            proposal.setContentDescription("仅在你确认后执行");
        } catch (Exception ignored) {}
    }

    private void viewer(String title, String contents) { renderViewer(title, contents); }

    private void renderViewer(String title, CharSequence contents) {
        TextView view = new TextView(this);
        view.setPadding(dp(14), dp(8), dp(14), dp(8));
        view.setMaxLines(25);
        view.setTextIsSelectable(true);
        view.setMovementMethod(new ScrollingMovementMethod());
        view.setTypeface(Typeface.MONOSPACE);
        view.setText(contents.length() == 0 ? "暂无内容" : contents);
        new AlertDialog.Builder(this).setTitle(title).setView(view).setPositiveButton("关闭", null).show();
    }

    private void showError(String text) {
        warning.setText(text == null ? "连接失败" : text);
        warning.setVisibility(text != null && text.isEmpty() ? TextView.GONE : TextView.VISIBLE);
    }

    private static JSONArray array(JSONObject obj, String key) {
        JSONArray value = obj == null ? null : obj.optJSONArray(key);
        return value == null ? new JSONArray() : value;
    }

    private void setChoices(Spinner spinner, String[] labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL); return view;
    }
    private LinearLayout row(LinearLayout container) {
        LinearLayout view = new LinearLayout(this); container.addView(view); return view;
    }
    private TextView label(LinearLayout parent, String value, int size) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size);
        view.setTextColor(Color.WHITE); parent.addView(view); return view;
    }
    private EditText input(String hint) {
        EditText view = new EditText(this); view.setHint(hint); view.setTextSize(15); return view;
    }
    private Button button(LinearLayout parent, String label, Runnable action) {
        Button view = new Button(this); view.setText(label); view.setAllCaps(false);
        view.setOnClickListener(v -> action.run()); parent.addView(view); return view;
    }
    private final class HorizontalScrollViewBuilder {
        LinearLayout add(LinearLayout parent) {
            android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(MainActivity.this);
            LinearLayout line = new LinearLayout(MainActivity.this);
            scroll.addView(line); parent.addView(scroll); return line;
        }
    }
}
