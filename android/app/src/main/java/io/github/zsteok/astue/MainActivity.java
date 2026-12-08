package io.github.zsteok.astue;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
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
import android.widget.ImageButton;
import android.widget.ImageView;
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
    private TextView status, warning, taskStatus;
    private LinearLayout runtime, welcome, dock;
    private boolean runtimeExpanded;
    private AstueLook look;
    private UiStrings strings;
    private EditText address, token, prompt;
    private Spinner mode, model, effort;
    private Button send, exportButton;
    private ImageButton roleTrigger;
    private android.widget.ImageView navigator;
    private ScrollView suggestionPane;
    private int activeRole;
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
        var preferences = getPreferences(MODE_PRIVATE);
        String displayMode = preferences.getString("display-mode", "system");
        boolean systemDark = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        boolean dark = "dark".equals(displayMode) || ("system".equals(displayMode) && systemDark);
        setTheme(dark ? R.style.AstueNightTheme : R.style.AstueTheme);
        super.onCreate(bundle);
        strings = new UiStrings(this, preferences.getString("language", "system"));
        activeRole = Math.max(0, Math.min(Cast.ART.length - 1, getPreferences(MODE_PRIVATE).getInt("cast", 0)));
        look = new AstueLook(this, getPreferences(MODE_PRIVATE).getBoolean("frosted", false),
                getPreferences(MODE_PRIVATE).getBoolean("mint", false), dark);
        getWindow().setStatusBarColor(look.page);
        getWindow().setNavigationBarColor(look.page);
        root = column();
        root.setBackground(look.backdrop());
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int padding = Math.max(dp(10), (screenWidth - dp(730)) / 2);
        root.setPadding(padding, dp(6), padding, dp(7));
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets system = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.ime());
            boolean keyboard = insets.isVisible(android.view.WindowInsets.Type.ime());
            int topInset = Build.VERSION.SDK_INT >= 35 ? system.top : 0;
            int bottomInset = Build.VERSION.SDK_INT >= 35 ? system.bottom : 0;
            view.setPadding(padding, dp(6) + topInset, padding, dp(7) + bottomInset);
            if (dock != null) dock.setVisibility(keyboard ? TextView.GONE : TextView.VISIBLE);
            if (runtime != null) runtime.setVisibility(!keyboard && runtimeExpanded ? TextView.VISIBLE : TextView.GONE);
            return insets;
        });
        setContentView(root);

        LinearLayout top = row(root);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), dp(6), dp(8), dp(6));
        top.setBackground(look.raised());
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.astue_mark);
        top.addView(logo, new LinearLayout.LayoutParams(dp(39), dp(39)));
        LinearLayout wordmark = column();
        wordmark.setPadding(dp(8), 0, 0, 0);
        top.addView(wordmark, new LinearLayout.LayoutParams(0, -2, 1));
        TextView title = label(wordmark, "Astue", 23);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setLetterSpacing(-.04f);
        status = label(wordmark, "等待连接", 11);
        status.setTextColor(look.secondary);
        Button connect = button(top, "连接", this::connectDialog);
        primary(connect);
        roleTrigger = new ImageButton(this);
        roleTrigger.setPadding(dp(4), dp(4), dp(4), dp(4));
        roleTrigger.setScaleType(ImageView.ScaleType.FIT_CENTER);
        roleTrigger.setOnClickListener(view -> showCast());
        LinearLayout.LayoutParams avatarSize = new LinearLayout.LayoutParams(dp(44), dp(44));
        avatarSize.setMargins(dp(2), 0, dp(2), 0);
        top.addView(roleTrigger, avatarSize);
        refreshRoleMark();
        button(top, "运行", this::toggleRuntime);

        runtime = column();
        runtime.setPadding(dp(9), dp(7), dp(9), dp(5));
        runtime.setBackground(look.raised());
        LinearLayout.LayoutParams runtimeParams = new LinearLayout.LayoutParams(-1, -2);
        runtimeParams.topMargin = dp(6);
        root.addView(runtime, runtimeParams);
        runtimeExpanded = bundle != null && bundle.getBoolean("runtime");
        runtime.setVisibility(runtimeExpanded ? TextView.VISIBLE : TextView.GONE);

        profiles = new HorizontalScrollViewBuilder().add(runtime);
        refreshProfiles();
        LinearLayout options = row(runtime);
        model = new Spinner(this);
        effort = new Spinner(this);
        options.addView(model, new LinearLayout.LayoutParams(0, dp(39), 3));
        options.addView(effort, new LinearLayout.LayoutParams(0, dp(39), 2));
        setChoices(model, new String[]{"后端默认"});
        setChoices(effort, new String[]{"默认推理"});
        model.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, android.view.View view, int position, long id) {
                efforts();
                JSONObject selected = chosenModel();
                if (selected == null) return;
                int role = java.util.Arrays.asList(Cast.IDS).indexOf(selected.optString("role"));
                if (role >= 0 && role != activeRole) rememberCast(role);
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        LinearLayout runtimeTools = new HorizontalScrollViewBuilder().add(runtime);
        button(runtimeTools, "额度", this::statusDetail);
        button(runtimeTools, "后台报错", this::monitor);
        button(runtimeTools, "外观", this::appearance);
        button(runtimeTools, "SSH 终端", () -> {
            if (terminal != null) terminal.close();
            terminal = new SshTerminal(this);
            terminal.open();
        });

        LinearLayout stage = column();
        stage.setBackground(look.surface(look.glass, 21));
        stage.setPadding(dp(9), dp(8), dp(9), dp(7));
        LinearLayout.LayoutParams stageParams = new LinearLayout.LayoutParams(-1, 0, 1);
        stageParams.topMargin = dp(8);
        stageParams.bottomMargin = dp(7);
        root.addView(stage, stageParams);

        LinearLayout stageHeader = row(stage);
        stageHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView heading = label(stageHeader, "任务接续", 23);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setPadding(dp(2), dp(1), 0, dp(5));
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        taskStatus = label(stageHeader, "等待连接", 11);
        taskStatus.setTextColor(look.secondary);
        taskStatus.setPadding(dp(8), dp(3), dp(8), dp(3));
        taskStatus.setBackground(look.surface(look.tile, 13));

        LinearLayout sessionTools = row(stage);
        button(sessionTools, "产物", () -> files(true));
        exportButton = button(sessionTools, "导出 Markdown", this::exportSession);
        exportButton.setEnabled(false);

        warning = label(stage, "", 13);
        warning.setTextColor(look.dangerText);
        warning.setBackground(look.surface(look.danger, 12));
        warning.setPadding(dp(9), dp(6), dp(9), dp(6));
        warning.setVisibility(TextView.GONE);

        history = new ScrollView(this);
        history.setFillViewport(false);
        LinearLayout content = column();
        welcome = column();
        welcome.setPadding(dp(13), dp(12), dp(13), dp(9));
        welcome.setBackground(look.raised());
        LinearLayout overview = row(welcome);
        overview.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout copy = column();
        overview.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView intro = label(copy, "随时接续你的任务", 22);
        intro.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView help = label(copy, "从手机接回电脑上的对话、改动和确认请求。", 13);
        help.setTextColor(look.secondary);
        primary(button(copy, "连接工作区", this::connectDialog));
        navigator = new android.widget.ImageView(this);
        navigator.setImageResource(Cast.ART[activeRole]);
        navigator.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        navigator.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        overview.addView(navigator, new LinearLayout.LayoutParams(dp(103), dp(123)));
        content.addView(welcome);
        messages = column();
        cards = column();
        content.addView(messages);
        content.addView(cards);
        history.addView(content);
        stage.addView(history, new LinearLayout.LayoutParams(-1, 0, 1));

        suggestionPane = new ScrollView(this);
        suggestions = column();
        suggestions.setPadding(dp(4), dp(3), dp(4), dp(3));
        suggestions.setBackground(look.surface(look.tile, 12));
        suggestionPane.addView(suggestions);
        stage.addView(suggestionPane, new LinearLayout.LayoutParams(-1, dp(1)));
        suggestionPane.setVisibility(TextView.GONE);
        LinearLayout composer = row(stage);
        composer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(4), dp(1), dp(4), dp(1));
        composer.setBackground(look.raised());
        prompt = input("输入消息 · / 命令 · @ 文件");
        prompt.setBackgroundColor(0x00000000);
        prompt.setPadding(dp(6), dp(8), dp(4), dp(8));
        prompt.setMaxLines(4);
        composer.addView(prompt, new LinearLayout.LayoutParams(0, -2, 1));
        send = button(composer, "发送", this::send);
        primary(send);
        prompt.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { suggest(s.toString()); }
            public void afterTextChanged(Editable e) {}
        });

        dock = row(root);
        dock.setPadding(dp(3), dp(3), dp(3), dp(3));
        dock.setBackground(look.raised());
        dockItem(dock, "✦", "对话", () -> history.post(() -> history.fullScroll(ScrollView.FOCUS_DOWN)));
        dockItem(dock, "▤", "文件", () -> files(false));
        dockItem(dock, "±", "改动", () -> request("diff", null, result ->
                viewer("Git Diff", snapshot != null && !snapshot.optString("diff").isEmpty() ?
                        snapshot.optString("diff") : result.optString("diff", "没有改动"))));
        dockItem(dock, "◇", "产物", () -> files(true));
        dockItem(dock, "◷", "定时", () -> request("schedule", null, this::schedule));

        client = ErrorMonitor.client;
        send.setEnabled(client != null);
        if (bundle != null) prompt.setText(bundle.getString("draft", ""));
    }

    private void toggleRuntime() {
        runtimeExpanded = runtime.getVisibility() != TextView.VISIBLE;
        runtime.setVisibility(runtimeExpanded ? TextView.VISIBLE : TextView.GONE);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("draft", prompt == null ? "" : prompt.getText().toString());
        state.putBoolean("runtime", runtimeExpanded);
    }

    private void appearance() {
        var preferences = getPreferences(MODE_PRIVATE);
        String[] modes = {"light", "dark", "system"};
        String modeChoice = preferences.getString("display-mode", "system");
        String languageChoice = preferences.getString("language", "system");
        boolean mint = preferences.getBoolean("mint", false);
        boolean frosted = preferences.getBoolean("frosted", false);
        LinearLayout settings = column();
        settings.setPadding(dp(22), dp(6), dp(22), dp(12));
        Spinner display = preference(settings, "显示模式", new String[]{"白天", "黑夜", "跟随系统"},
                Math.max(0, java.util.Arrays.asList(modes).indexOf(modeChoice)));
        Spinner palette = preference(settings, "主题配色", new String[]{"蜜桃花雾", "薄荷云朵"}, mint ? 1 : 0);
        Spinner finish = preference(settings, "玻璃材质", new String[]{"通透", "柔雾"}, frosted ? 1 : 0);
        Spinner language = preference(settings, "语言", UiStrings.NAMES,
                Math.max(0, java.util.Arrays.asList(UiStrings.CODES).indexOf(languageChoice)));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(settings);
        new AlertDialog.Builder(this).setTitle(tr("外观")).setView(scroll)
                .setPositiveButton(tr("应用"), (dialog, which) -> {
                    String newMode = modes[display.getSelectedItemPosition()];
                    String newLanguage = UiStrings.CODES[language.getSelectedItemPosition()];
                    boolean newMint = palette.getSelectedItemPosition() == 1;
                    boolean newFrosted = finish.getSelectedItemPosition() == 1;
                    if (modeChoice.equals(newMode) && languageChoice.equals(newLanguage)
                            && mint == newMint && frosted == newFrosted) return;
                    preferences.edit().putString("display-mode", newMode).putString("language", newLanguage)
                            .putBoolean("mint", newMint).putBoolean("frosted", newFrosted).apply();
                    recreate();
                }).setNegativeButton(tr("取消"), null).show();
    }

    private Spinner preference(LinearLayout form, String title, String[] choices, int selected) {
        label(form, title, 13);
        Spinner spinner = new Spinner(this);
        spinner.setContentDescription(tr(title));
        setChoices(spinner, choices);
        spinner.setSelection(selected);
        form.addView(spinner, new LinearLayout.LayoutParams(-1, dp(43)));
        return spinner;
    }

    private void dockItem(LinearLayout parent, String glyph, String text, Runnable action) {
        Button control = button(parent, glyph + "\n" + tr(text), action);
        control.setContentDescription(tr(text));
        control.setTextSize(12);
        control.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
        params.setMargins(dp(1), 0, dp(1), 0);
        control.setLayoutParams(params);
        if ("对话".equals(text)) look.interactive(control, look.chat, 12);
    }

    private void primary(Button target) {
        target.setTextColor(look.onPrimary);
        look.interactive(target, look.primary, 13);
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
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(tr("连接 Astue")).setView(settings)
                .setNegativeButton(tr("取消"), null).setPositiveButton(tr("连接"), null).create();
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
                status.setText(tr("正在连接…"));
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
                    status.setText(tr("连接中断 · 正在重试"));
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
                suggestions.removeAllViews(); updateSuggestionHeight();
                render(result);
            });
        } catch (Exception error) { showError(error.getMessage()); }
    }

    private void updateStatus(JSONObject state) {
        String modeName = switch (state.optString("mode")) {
            case "mock" -> "离线演示";
            case "ollama" -> "Ollama · 本机";
            case "llama" -> "llama.cpp · 本机";
            case "codex" -> "Codex · 桌面桥";
            default -> state.optString("mode");
        };
        String taskName = switch (state.optString("status")) {
            case "idle" -> "已连接";
            case "running" -> "进行中";
            case "completed" -> "已完成";
            case "failed" -> "任务报错";
            case "interrupted" -> "已暂停";
            default -> state.optString("status");
        };
        status.setText(tr(modeName));
        taskStatus.setText(tr(taskName));
        boolean failed = "failed".equals(state.optString("status"));
        if (exportButton != null) exportButton.setEnabled(array(state, "messages").length() > 0);
        taskStatus.setTextColor(failed ? look.dangerText : look.secondary);
        taskStatus.setBackground(look.surface(failed ? look.danger : look.tile, 13));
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
        welcome.setVisibility(TextView.GONE);
        for (int i = 0; i < conversation.length(); i++) {
            JSONObject message = conversation.optJSONObject(i);
            String name = switch (message.optString("type")) {
                case "userMessage" -> "你"; case "agentMessage" -> "助手"; case "plan" -> "计划";
                case "fileChange" -> "改动"; case "commandExecution" -> "执行";
                default -> message.optString("type");
            };
            TextView item = label(messages, tr(name) + "\n" + message.optString("text"), 15);
            if (name.equals("助手")) {
                item.setText(RichText.format("**" + tr("助手") + "**\n" + message.optString("text")));
            }
            item.setTextIsSelectable(true);
            item.setPadding(dp(9), dp(6), dp(9), dp(10));
            item.setLineSpacing(dp(2), 1.08f);
            if (name.equals("你") || name.equals("执行")) item.setBackground(look.surface(look.chat, 15));
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) item.getLayoutParams();
            params.bottomMargin = dp(6);
            if (name.equals("你")) params.leftMargin = dp(23);
            else params.rightMargin = dp(10);
            if (name.equals("助手")) {
                LinearLayout actions = row(messages);
                actions.setGravity(android.view.Gravity.END);
                String original = message.optString("text");
                button(actions, "复制", () -> {
                    android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Astue", original));
                    if (Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(this, "已复制", android.widget.Toast.LENGTH_SHORT).show();
                });
                phoneProposal(original);
            }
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
        head.setPadding(dp(10), dp(8), dp(10), dp(8));
        head.setBackground(look.surface(look.light, 13));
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

    private void suggestion(String title, String description, Runnable select) {
        Button item = button(suggestions, description.isEmpty() ? title : title + "\n" + description, select);
        item.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        item.setMaxLines(2);
        item.setEllipsize(android.text.TextUtils.TruncateAt.END);
        item.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(44)));
    }

    private void updateSuggestionHeight() {
        int count = suggestions.getChildCount();
        suggestionPane.setVisibility(count == 0 ? TextView.GONE : TextView.VISIBLE);
        if (count > 0) {
            android.view.ViewGroup.LayoutParams layout = suggestionPane.getLayoutParams();
            layout.height = dp(Math.min(144, 44 * count + 6));
            suggestionPane.setLayoutParams(layout);
            suggestionPane.scrollTo(0, 0);
        }
    }

    private void suggest(String text) {
        suggestions.removeAllViews();
        String word = text.substring(Math.max(text.lastIndexOf(' '), text.lastIndexOf('\n')) + 1);
        if (word.startsWith("@")) {
            String query = word.substring(1).toLowerCase(java.util.Locale.ROOT);
            for (int i = 0; i < fileIndex.length() && suggestions.getChildCount() < 8; i++) {
                String file = fileIndex.optString(i);
                if (!file.toLowerCase(java.util.Locale.ROOT).contains(query)) continue;
                int slash = file.lastIndexOf('/');
                String title = file.substring(slash + 1);
                suggestion(title, slash < 0 ? "工作区根目录" : file.substring(0, slash),
                        () -> replaceWord(text, word, "@" + file + " "));
            }
        } else if (word.startsWith("/") && snapshot != null) {
            String query = word.substring(1).toLowerCase(java.util.Locale.ROOT);
            if ("mock".equals(snapshot.optString("mode"))) {
                if ("tour".contains(query)) suggestion("/tour", "预览执行步骤和确认卡", () -> replaceWord(text, word, "/tour"));
                if ("error".contains(query)) suggestion("/error", "查看错误反馈", () -> replaceWord(text, word, "/error"));
            } else if ("compact".contains(query)) suggestion("/compact", "压缩当前会话上下文", () -> replaceWord(text, word, "/compact"));
            JSONArray skills = array(snapshot, "skills");
            JSONArray plugins = array(snapshot, "plugins");
            for (int i = 0; i < skills.length() && suggestions.getChildCount() < 9; i++) {
                JSONObject skill = skills.optJSONObject(i);
                String name = skill.optString("name");
                if (name.toLowerCase(java.util.Locale.ROOT).contains(query)) suggestion("/" + name, skill.optString("description"), () -> {
                    selectedSkill = skill.optString("path");
                    replaceWord(text, word, "");
                    status.setText("技能 · " + name);
                });
            }
            for (int i = 0; i < plugins.length() && suggestions.getChildCount() < 9; i++) {
                String name = plugins.optJSONObject(i).optString("name");
                if (name.toLowerCase(java.util.Locale.ROOT).contains(query)) suggestion(name, "已连接插件",
                        () -> viewer("插件", name + " 已安装。可用工具由当前会话决定。"));
            }
        }
        updateSuggestionHeight();
    }

    private void replaceWord(String text, String word, String replacement) {
        prompt.setText(text.substring(0, text.length() - word.length()) + replacement);
        prompt.setSelection(prompt.length());
        suggestions.removeAllViews();
        updateSuggestionHeight();
    }

    private void files(boolean artifact) {
        request(artifact ? "artifacts" : "files", null, result -> {
            JSONArray list = array(result, "files");
            if (!artifact) { fileIndex = list; tree(list, ""); return; }
            if (list.length() == 0) { viewer("产物", "当前没有可用产物。"); return; }
            LinearLayout content = column();
            content.setPadding(dp(12), dp(9), dp(12), dp(11));
            content.setBackground(look.raised());
            label(content, "交付产物 · " + list.length(), 21).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            Map<String, ArrayList<String>> categories = new LinkedHashMap<>();
            for (int i = 0; i < list.length(); i++) {
                String file = list.optString(i);
                String group = file.matches("(?i).*\\.(png|jpe?g|gif|webp)$") ? "图片"
                        : file.matches("(?i).*\\.(mp4|mp3|ogg|wav|webm)$") ? "音视频"
                        : file.matches("(?i).*\\.(apk|pdf|docx?|xlsx?|pptx?|wps)$") ? "文档与安装包" : "代码与文本";
                categories.computeIfAbsent(group, name -> new ArrayList<>()).add(file);
            }
            android.app.Dialog picker = sheet(content);
            for (Map.Entry<String, ArrayList<String>> group : categories.entrySet()) {
                label(content, group.getKey() + " · " + group.getValue().size(), 12).setTextColor(look.secondary);
                for (String file : group.getValue()) {
                    Button item = button(content, file + "\n保存或预览", () -> { picker.dismiss(); save(file); });
                    item.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
                    item.setMaxLines(2);
                    item.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    item.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(48)));
                }
            }
            button(content, "关闭", picker::dismiss);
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
                }).setNegativeButton(tr("关闭"), null);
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
        if (requestCode == 53) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri destination = data.getData();
                String contents = sessionMarkdown();
                requests.execute(() -> {
                    try (OutputStream out = getContentResolver().openOutputStream(destination, "wt")) {
                        if (out == null) throw new java.io.IOException("无法打开所选文件");
                        out.write(contents.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        ui.post(() -> android.widget.Toast.makeText(this, "Markdown 已保存", android.widget.Toast.LENGTH_SHORT).show());
                    } catch (Exception error) { ui.post(() -> showError(error.getMessage())); }
                });
            }
            return;
        }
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
                ui.post(() -> new AlertDialog.Builder(this).setTitle(tr("产物已保存")).setMessage(file)
                        .setPositiveButton(tr("用系统打开"), (dialog, which) -> openArtifact(target, file))
                        .setNegativeButton(tr("关闭"), null).show());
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
                new AlertDialog.Builder(this).setTitle(file).setView(image).setPositiveButton(tr("关闭"), null).show();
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
                        .setPositiveButton(tr("关闭"), null).create();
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
        if (snapshot == null) { viewer("额度与上下文", "连接桥接后可查看当前会话的用量。"); return; }
        LinearLayout dashboard = column();
        dashboard.setPadding(dp(12), dp(4), dp(12), dp(9));
        boolean sample = snapshot.optBoolean("demoMetrics") && "mock".equals(snapshot.optString("mode"));
        if (sample) label(dashboard, "离线演示数据", 12).setTextColor(look.secondary);
        JSONObject usage = snapshot.optJSONObject("usage");
        JSONObject last = usage == null ? null : usage.optJSONObject("last");
        if (last != null) {
            long used = last.optLong("totalTokens", last.optLong("inputTokens"));
            long max = usage.optLong("modelContextWindow");
            usageMeter(dashboard, "上下文", used + (max > 0 ? " / " + max : " Token"),
                    max > 0 ? (int) Math.min(100, 100.0 * used / max) : -1, "最近一轮");
            long input = last.optLong("inputTokens");
            if (last.has("cachedInputTokens") && input > 0) {
                int rate = (int) (100 * last.optLong("cachedInputTokens") / input);
                usageMeter(dashboard, "输入缓存", rate + "%", rate, "");
            } else usageMeter(dashboard, "输入缓存", "无数据", -1, "");
        } else usageMeter(dashboard, "上下文", "等待数据", -1, "");
        usageMeter(dashboard, "Wren", "无额度数据", -1, "");
        usageMeter(dashboard, "Ember", "无额度数据", -1, "");
        JSONObject limits = snapshot.optJSONObject("limits");
        if (limits == null) usageMeter(dashboard, "Skye", "无额度数据", -1, "");
        else {
            JSONObject pools = limits.optJSONObject("rateLimitsByLimitId");
            if (pools != null && pools.length() > 0) pools.keys().forEachRemaining(key -> quotaLine(dashboard, pools.optJSONObject(key)));
            else quotaLine(dashboard, limits.optJSONObject("rateLimits"));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(dashboard);
        new AlertDialog.Builder(this).setTitle(tr("额度与上下文")).setView(scroll)
                .setPositiveButton(tr("完成"), null).show();
    }

    private void quotaLine(LinearLayout dashboard, JSONObject pool) {
        if (pool == null) return;
        String label = pool.optString("limitName", "Codex");
        for (String key : new String[]{"primary", "secondary"}) {
            JSONObject window = pool.optJSONObject(key);
            if (window == null) continue;
            int used = window.optInt("usedPercent");
            int mins = window.optInt("windowDurationMins");
            String period = mins == 300 ? "5 小时" : mins == 10080 ? "周窗口" : mins > 0 ? mins + " 分钟" : "";
            String end = window.optLong("resetsAt") <= 0 ? "" : "重置于 " + java.text.DateFormat.getDateTimeInstance()
                    .format(new java.util.Date(window.optLong("resetsAt") * 1000));
            usageMeter(dashboard, period.isEmpty() ? label : label + " · " + period,
                    "已用 " + used + "%", used, end);
        }
    }

    private void usageMeter(LinearLayout container, String title, String value, int progress, String detail) {
        LinearLayout meter = column();
        meter.setPadding(dp(10), dp(6), dp(10), dp(6));
        meter.setBackground(look.surface(look.tile, 12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(6);
        container.addView(meter, params);
        LinearLayout heading = row(meter);
        TextView name = label(heading, title, 13);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        TextView number = label(heading, value, 12);
        number.setTextColor(progress >= 90 ? look.dangerText : look.secondary);
        if (progress >= 0) {
            android.widget.ProgressBar bar = new android.widget.ProgressBar(this, null,
                    android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(progress);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(progress >= 90 ? look.dangerText : look.primary));
            bar.setContentDescription(title + " " + value);
            meter.addView(bar, new LinearLayout.LayoutParams(-1, dp(12)));
        }
        if (!detail.isEmpty()) label(meter, detail, 11).setTextColor(look.secondary);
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

    private void refreshRoleMark() {
        if (roleTrigger == null) return;
        roleTrigger.setContentDescription(tr("选择角色") + " · " + Cast.NAMES[activeRole]);
        roleTrigger.setImageResource(Cast.ART[activeRole]);
        look.interactive(roleTrigger, Cast.TINT[activeRole], 22);
        if (navigator != null) navigator.setImageResource(Cast.ART[activeRole]);
    }

    private void chooseCast(int index) {
        rememberCast(index);
        int match = matchingModel(index);
        if (match > 0 && model.getSelectedItemPosition() != match) {
            model.setSelection(match);
            efforts();
        }
    }

    private void rememberCast(int index) {
        activeRole = index;
        getPreferences(MODE_PRIVATE).edit().putInt("cast", index).apply();
        refreshProfiles();
        refreshRoleMark();
    }

    private void fillRoster(LinearLayout roster, java.util.function.IntConsumer select, int size) {
        for (int i = 0; i < Cast.NAMES.length; i++) {
            final int index = i;
            Button profile = button(roster, Cast.AI_NAMES[i], () -> select.accept(index));
            profile.setTextSize(11);
            profile.setPadding(dp(2), dp(4), dp(2), dp(4));
            profile.setContentDescription(Cast.AI_NAMES[i] + (i == activeRole ? "，已选" : ""));
            android.graphics.drawable.Drawable art = getDrawable(Cast.ART[i]);
            if (art != null) {
                art.setBounds(0, 0, dp(size), dp(size));
                profile.setCompoundDrawables(null, art, null, null);
            }
            profile.setTextColor(look.dark ? look.front : Cast.INK[i]);
            look.interactive(profile, i == activeRole ? (look.dark ? look.chat : Cast.TINT[i]) : look.glass, 12);
            LinearLayout.LayoutParams item = new LinearLayout.LayoutParams(0, -2, 1);
            item.setMargins(dp(2), 0, dp(2), 0);
            profile.setLayoutParams(item);
        }
    }

    private void refreshProfiles() {
        profiles.removeAllViews();
        int width = getResources().getDisplayMetrics().widthPixels;
        profiles.setLayoutParams(new android.widget.FrameLayout.LayoutParams(Math.min(width - dp(40), dp(630)), -2));
        fillRoster(profiles, this::chooseCast, 34);
    }

    private int matchingModel(int role) {
        JSONObject current = chosenModel();
        if (current != null && Cast.IDS[role].equals(current.optString("role"))) return model.getSelectedItemPosition();
        for (int index = 0; index < availableModels.size(); index++) {
            if (Cast.IDS[role].equals(availableModels.get(index).optString("role"))) return index + 1;
        }
        return -1;
    }

    private android.app.Dialog sheet(LinearLayout content) {
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        dialog.setContentView(scroll);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            window.setGravity(android.view.Gravity.BOTTOM);
        }
        dialog.show();
        if (window != null) window.setLayout(Math.min(dp(550), getResources().getDisplayMetrics().widthPixels), -2);
        return dialog;
    }

    private void showCast() {
        LinearLayout content = column();
        content.setPadding(dp(14), dp(12), dp(14), dp(15));
        content.setBackground(look.raised());
        android.app.Dialog dialog = sheet(content);
        buildCast(content, dialog);
    }

    private void buildCast(LinearLayout content, android.app.Dialog dialog) {
        content.removeAllViews();
        TextView title = label(content, "角色与模型", 22);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout hero = row(content);
        hero.setGravity(android.view.Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(9), dp(6), dp(5), dp(6));
        hero.setBackground(look.surface(look.dark ? look.chat : Cast.TINT[activeRole], 17));
        LinearLayout copy = column();
        hero.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        label(copy, Cast.PROPS[activeRole], 11).setTextColor(look.dark ? look.primary : Cast.INK[activeRole]);
        label(copy, Cast.NAMES[activeRole], 24).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label(copy, Cast.BIOS[activeRole], 12).setTextColor(look.secondary);
        int match = matchingModel(activeRole);
        boolean chosen = match > 0 && model.getSelectedItemPosition() == match;
        if (match > 0) {
            if (!chosen) primary(button(copy, tr("启用") + " " + Cast.NAMES[activeRole], () -> {
                chooseCast(activeRole);
                buildCast(content, dialog);
            }));
            else label(copy, availableModels.get(match - 1).optString("label") + " · " + tr("已选用"), 11)
                    .setTextColor(look.dark ? look.primary : Cast.INK[activeRole]);
        } else {
            JSONObject current = chosenModel();
            label(copy, tr("当前后端未提供") + (current == null ? "" : " · 会话仍使用" + current.optString("label")),
                    11).setTextColor(look.secondary);
        }
        android.widget.ImageView art = new android.widget.ImageView(this);
        art.setImageResource(Cast.ART[activeRole]);
        art.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hero.addView(art, new LinearLayout.LayoutParams(dp(116), dp(144)));
        LinearLayout roster = row(content);
        fillRoster(roster, (index) -> { chooseCast(index); buildCast(content, dialog); }, 39);
        label(content, "推理强度", 13).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        android.widget.SpinnerAdapter choices = effort.getAdapter();
        if (chosen && choices != null && choices.getCount() > 1) {
            LinearLayout levels = new HorizontalScrollViewBuilder().add(content);
            for (int i = 0; i < choices.getCount(); i++) {
                final int index = i;
                Button level = button(levels, choices.getItem(i).toString(), () -> {
                    effort.setSelection(index); buildCast(content, dialog);
                });
                if (i == effort.getSelectedItemPosition()) primary(level);
            }
        } else label(content, chosen ? "当前模型使用默认推理强度。" : "启用角色后可查看可用档位。", 11).setTextColor(look.secondary);
        button(content, "完成", dialog::dismiss);
    }

    private String sessionMarkdown() {
        StringBuilder contents = new StringBuilder("# Astue 会话\n\n");
        JSONArray rows = array(snapshot, "messages");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            String type = row.optString("type");
            if ("userMessage".equals(type) || "agentMessage".equals(type)) {
                contents.append("## ").append("userMessage".equals(type) ? "你" : "助手")
                        .append("\n\n").append(row.optString("text")).append("\n\n");
            }
        }
        return contents.toString();
    }

    private void exportSession() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/markdown").putExtra(Intent.EXTRA_TITLE, "Astue-session.md");
        startActivityForResult(intent, 53);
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
        new AlertDialog.Builder(this).setTitle(tr("定时任务"))
                .setItems(labels, (dialog, index) -> {
                    JSONObject job = jobs.optJSONObject(index);
                    new AlertDialog.Builder(this).setTitle(tr("移除任务？")).setMessage(job.optString("text"))
                            .setNegativeButton(tr("取消"), null).setPositiveButton(tr("移除"), (view, button) -> {
                                try { request("schedule/remove", new JSONObject().put("id", job.optString("id")), this::schedule); }
                                catch (Exception error) { showError(error.getMessage()); }
                            }).show();
                }).setNegativeButton(tr("关闭"), null)
                .setPositiveButton(tr("添加本地任务"), (view, which) -> addSchedule()).show();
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
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(tr("添加本地任务")).setView(form)
                .setNegativeButton(tr("取消"), null).setPositiveButton(tr("保存"), null).create();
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
                    new AlertDialog.Builder(this).setTitle(tr("执行手机动作？"))
                        .setMessage(action.equals("wifi_settings") ? "打开 Android 的 Wi-Fi 设置页。" : value)
                        .setNegativeButton(tr("取消"), null).setPositiveButton(tr("确认"), (view, which) -> {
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
        new AlertDialog.Builder(this).setTitle(title).setView(view).setPositiveButton(tr("关闭"), null).show();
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
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                java.util.Arrays.stream(labels).map(this::tr).toArray(String[]::new));
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
    }

    private String tr(String text) { return strings.text(text); }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL); return view;
    }
    private LinearLayout row(LinearLayout container) {
        LinearLayout view = new LinearLayout(this); container.addView(view); return view;
    }
    private TextView label(LinearLayout parent, String value, int size) {
        TextView view = new TextView(this); view.setText(tr(value)); view.setTextSize(size);
        view.setTextColor(look.front); parent.addView(view); return view;
    }
    private EditText input(String hint) {
        EditText view = new EditText(this); view.setHint(tr(hint)); view.setTextSize(14);
        view.setTextColor(look.front); view.setHintTextColor(look.secondary); return view;
    }
    private Button button(LinearLayout parent, String label, Runnable action) {
        Button view = new Button(this); view.setText(tr(label)); view.setAllCaps(false);
        view.setTextColor(look.front);
        view.setTextSize(12);
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setMinHeight(dp(38));
        view.setMinimumHeight(dp(38));
        view.setPadding(dp(8), dp(4), dp(8), dp(4));
        look.interactive(view, look.tile, 12);
        view.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMargins(dp(2), dp(2), dp(2), dp(2));
        parent.addView(view, params);
        return view;
    }
    private final class HorizontalScrollViewBuilder {
        LinearLayout add(LinearLayout parent) {
            android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(MainActivity.this);
            LinearLayout line = new LinearLayout(MainActivity.this);
            scroll.addView(line); parent.addView(scroll); return line;
        }
    }
}
