package io.github.zsteok.astue;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.InputType;
import android.view.ViewGroup;
import android.view.View;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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
    private LinearLayout root, messages, cards, suggestions, profiles, plan;
    private ScrollView history;
    private TextView status, warning, taskStatus, sessionCount, feedback;
    private LinearLayout welcome;
    private GlassDock dock;
    private Dialog runtimePopup;
    private AstueLook look;
    private UiStrings strings;
    private EditText address, token, prompt;
    private Spinner mode, model, effort;
    private Button exportButton, welcomeAction, interrupt;
    private ImageButton roleTrigger, send;
    private android.widget.ImageView navigator;
    private ScrollView suggestionPane;
    private final Runnable hideFeedback = () -> feedback.setVisibility(View.GONE);
    private int activeRole;
    private BridgeClient client;
    private SshTerminal terminal;
    private LiveDiff liveDiff;
    private JSONObject snapshot;
    private JSONArray fileIndex = new JSONArray();
    private String revision = "", selectedSkill = "", selectedArtifact = "";
    private String cardsSignature = "", modelsSignature = "", planSignature = "";
    private boolean resumed, polling, planExpanded;
    private int epoch;
    private final ArrayList<JSONObject> availableModels = new ArrayList<>();
    private final LinkedHashMap<String, MessageCard> messageCards = new LinkedHashMap<>();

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
        look = new AstueLook(this, false,
                getPreferences(MODE_PRIVATE).getBoolean("mint", false), dark);
        getWindow().setStatusBarColor(look.page);
        getWindow().setNavigationBarColor(look.page);
        FrameLayout screen = new FrameLayout(this);
        root = column();
        screen.addView(root, new FrameLayout.LayoutParams(-1, -1));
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
            float centerOffset = (topInset - bottomInset) / 2f;
            if (suggestionPane != null) suggestionPane.setTranslationY(centerOffset);
            if (feedback != null) feedback.setTranslationY(centerOffset);
            if (dock != null) dock.setVisibility(keyboard ? TextView.GONE : TextView.VISIBLE);
            return insets;
        });
        setContentView(screen);

        LinearLayout top = row(root);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), dp(6), dp(8), dp(6));
        top.setBackground(look.raised(25, look.chat));
        top.setElevation(dp(1));
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.astue_mark);
        top.addView(logo, new LinearLayout.LayoutParams(dp(39), dp(39)));
        LinearLayout wordmark = column();
        wordmark.setPadding(dp(8), 0, 0, 0);
        top.addView(wordmark, new LinearLayout.LayoutParams(0, -2, 1));
        TextView title = label(wordmark, "Astue", 23);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setLetterSpacing(-.045f);
        title.setMaxLines(1);
        status = label(wordmark, "等待连接", 11);
        status.setTextColor(look.secondary);
        status.setMaxLines(1);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Button connect = button(top, "连接", this::connectDialog);
        connect.setTextColor(look.primary);
        connect.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        connect.setStateListAnimator(null);
        roleTrigger = new ImageButton(this);
        roleTrigger.setPadding(dp(4), dp(4), dp(4), dp(4));
        roleTrigger.setScaleType(ImageView.ScaleType.FIT_CENTER);
        roleTrigger.setOnClickListener(view -> showCast());
        LinearLayout.LayoutParams avatarSize = new LinearLayout.LayoutParams(dp(44), dp(44));
        avatarSize.setMargins(dp(2), 0, dp(2), 0);
        top.addView(roleTrigger, avatarSize);
        roleTrigger.setVisibility(View.GONE);
        refreshRoleMark();
        ImageButton runtimeControl = iconButton(top, AstueIcon.Mark.TUNE, "运行面板", this::toggleRuntime, false);
        runtimeControl.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        runtimeControl.setStateListAnimator(null);

        LinearLayout runtime = column();
        runtime.setPadding(dp(14), dp(10), dp(14), dp(13));
        runtimePopup = createPopup(runtime);
        LinearLayout runtimeHeading = row(runtime);
        runtimeHeading.setGravity(Gravity.CENTER_VERTICAL);
        TextView runtimeTitle = label(runtimeHeading, "运行面板", 23);
        runtimeTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        runtimeTitle.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        button(runtimeHeading, "关闭", runtimePopup::dismiss);

        profiles = new HorizontalScrollViewBuilder().add(runtime);
        ((View) profiles.getParent()).setVisibility(View.GONE);
        refreshProfiles();
        LinearLayout options = row(runtime);
        model = new GlassSpinner(this, look);
        effort = new GlassSpinner(this, look);
        model.setContentDescription(tr("后端模型"));
        effort.setContentDescription(tr("推理强度"));
        options.addView(model, new LinearLayout.LayoutParams(0, dp(44), 3));
        options.addView(effort, new LinearLayout.LayoutParams(0, dp(44), 2));
        options.setVisibility(View.GONE);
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
            terminal = new SshTerminal(this, look);
            terminal.open();
        });

        LinearLayout stage = column();
        stage.setBackground(look.surface(look.glass, 24));
        stage.setPadding(dp(10), dp(9), dp(10), dp(8));
        LinearLayout.LayoutParams stageParams = new LinearLayout.LayoutParams(-1, 0, 1);
        stageParams.topMargin = dp(8);
        stageParams.bottomMargin = dp(2);
        root.addView(stage, stageParams);

        LinearLayout stageHeader = row(stage);
        stageHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView heading = label(stageHeader, "任务接续", 23);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setMaxLines(2);
        heading.setPadding(dp(2), dp(1), 0, dp(5));
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        taskStatus = label(stageHeader, "等待连接", 11);
        taskStatus.setTextColor(look.secondary);
        taskStatus.setPadding(dp(8), dp(3), dp(8), dp(3));
        taskStatus.setBackground(look.surface(look.tile, 13));

        LinearLayout sessionTools = row(stage);
        sessionTools.setGravity(android.view.Gravity.CENTER_VERTICAL);
        sessionCount = label(sessionTools, "对话", 12);
        sessionCount.setTextColor(look.secondary);
        sessionCount.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        Button artifactShortcut = button(sessionTools, "产物", () -> files(true));
        artifactShortcut.setCompoundDrawablesRelative(icon(AstueIcon.Mark.ARTIFACTS, look.primary, 16), null, null, null);
        artifactShortcut.setCompoundDrawablePadding(dp(5));
        exportButton = button(sessionTools, "导出 Markdown", this::exportSession);
        exportButton.setMaxLines(1);
        exportButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        exportButton.setMaxWidth(dp(145));
        exportButton.setEnabled(false);

        warning = label(stage, "", 13);
        warning.setTextColor(look.dangerText);
        warning.setBackground(look.surface(look.danger, 12));
        warning.setPadding(dp(9), dp(6), dp(9), dp(6));
        warning.setVisibility(TextView.GONE);

        history = new GlassScrollView(this, look, look.glass);
        history.setFillViewport(false);
        history.setClipToPadding(false);
        history.setVerticalScrollBarEnabled(false);
        history.setPadding(0, dp(5), 0, dp(8));
        LinearLayout content = column();
        welcome = column();
        welcome.setPadding(dp(15), dp(17), dp(10), dp(15));
        welcome.setBackground(look.raised(22, look.chat));
        LinearLayout overview = row(welcome);
        overview.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout copy = column();
        overview.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView intro = label(copy, "随时接续你的任务", 24);
        intro.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        intro.setLetterSpacing(-.025f);
        TextView help = label(copy, "从手机接回电脑上的对话、改动和确认请求。", 14);
        help.setLineSpacing(dp(1), 1.12f);
        help.setPadding(0, dp(5), 0, dp(7));
        help.setTextColor(look.secondary);
        welcomeAction = button(copy, "连接工作区", this::startConversation);
        primary(welcomeAction);
        navigator = new android.widget.ImageView(this);
        navigator.setImageResource(Cast.ART[activeRole]);
        navigator.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        navigator.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        content.addView(welcome);
        plan = column();
        plan.setVisibility(View.GONE);
        messages = column();
        cards = column();
        content.addView(plan);
        content.addView(messages);
        content.addView(cards);
        history.addView(content);
        stage.addView(history, new LinearLayout.LayoutParams(-1, 0, 1));

        suggestionPane = new GlassScrollView(this, look, look.glass);
        suggestions = column();
        suggestions.setPadding(dp(7), dp(5), dp(7), dp(5));
        suggestionPane.setBackground(look.popupSurface());
        suggestionPane.setElevation(dp(9));
        suggestionPane.setClipToOutline(true);
        suggestionPane.addView(suggestions);
        int popupWidth = Math.min(dp(420), screenWidth - dp(28));
        screen.addView(suggestionPane, new FrameLayout.LayoutParams(popupWidth, dp(1), Gravity.CENTER));
        suggestionPane.setVisibility(TextView.GONE);
        feedback = new TextView(this);
        feedback.setTextColor(look.front);
        feedback.setTextSize(13);
        feedback.setGravity(Gravity.CENTER);
        feedback.setPadding(dp(16), dp(9), dp(16), dp(9));
        feedback.setMaxWidth(popupWidth);
        feedback.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        feedback.setBackground(look.popupSurface());
        feedback.setElevation(dp(10));
        feedback.setVisibility(View.GONE);
        screen.addView(feedback, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        LinearLayout composer = row(stage);
        composer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(6), dp(3), dp(5), dp(3));
        composer.setBackground(look.raised(25, look.chat));
        composer.setElevation(dp(2));
        prompt = input("输入消息 · / 命令 · @ 文件");
        prompt.setBackgroundColor(0x00000000);
        prompt.setPadding(dp(9), dp(10), dp(7), dp(10));
        prompt.setMinHeight(dp(44));
        prompt.setMaxLines(4);
        composer.addView(prompt, new LinearLayout.LayoutParams(0, -2, 1));
        interrupt = button(composer, "停止任务", () -> {
            interrupt.setEnabled(false);
            request("interrupt", new JSONObject(), result -> render(result));
        });
        interrupt.setVisibility(View.GONE);
        send = iconButton(composer, AstueIcon.Mark.SEND, "发送", this::send, true);
        prompt.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { suggest(s.toString()); }
            public void afterTextChanged(Editable e) {}
        });

        dock = new GlassDock(this, look);
        LinearLayout.LayoutParams dockSize = new LinearLayout.LayoutParams(Math.min(screenWidth - 2 * padding, dp(336)), -2);
        dockSize.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(dock, dockSize);
        dock.addItem(AstueIcon.Mark.CHAT, tr("对话"), () -> history.post(this::scrollToLatest));
        dock.addItem(AstueIcon.Mark.FOLDER, tr("文件"), () -> files(false));
        dock.addItem(AstueIcon.Mark.DIFF, tr("改动"), this::openLiveDiff);
        dock.addItem(AstueIcon.Mark.ARTIFACTS, tr("产物"), () -> files(true));
        dock.addItem(AstueIcon.Mark.CLOCK, tr("定时"), () -> request("schedule", null, this::schedule));

        client = ErrorMonitor.client;
        send.setEnabled(client != null);
        send.setAlpha(send.isEnabled() ? 1f : .45f);
        if (bundle != null) prompt.setText(bundle.getString("draft", ""));
        if (bundle != null && bundle.getBoolean("runtime")) root.post(() -> {
            if (!isFinishing() && !isDestroyed()) toggleRuntime();
        });
    }

    private void startConversation() {
        if (client == null) { connectDialog(); return; }
        prompt.requestFocus();
        android.view.inputmethod.InputMethodManager keyboard = getSystemService(android.view.inputmethod.InputMethodManager.class);
        keyboard.showSoftInput(prompt, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
    }

    private void toggleRuntime() {
        if (runtimePopup.isShowing()) runtimePopup.dismiss();
        else look.showPopup(runtimePopup);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("draft", prompt == null ? "" : prompt.getText().toString());
        state.putBoolean("runtime", runtimePopup != null && runtimePopup.isShowing());
    }

    private void appearance() {
        var preferences = getPreferences(MODE_PRIVATE);
        String[] modes = {"light", "dark", "system"};
        String modeChoice = preferences.getString("display-mode", "system");
        String languageChoice = preferences.getString("language", "system");
        boolean mint = preferences.getBoolean("mint", false);
        LinearLayout settings = column();
        settings.setPadding(dp(22), dp(6), dp(22), dp(12));
        Spinner display = preference(settings, "显示模式", new String[]{"白天", "黑夜", "跟随系统"},
                Math.max(0, java.util.Arrays.asList(modes).indexOf(modeChoice)));
        Spinner palette = preference(settings, "主题配色", new String[]{"Rose Quartz", "Jade Mist"}, mint ? 1 : 0);
        Spinner language = preference(settings, "语言", UiStrings.NAMES,
                Math.max(0, java.util.Arrays.asList(UiStrings.CODES).indexOf(languageChoice)));
        ScrollView scroll = new GlassScrollView(this, look, look.glass);
        scroll.addView(settings);
        look.show(new AlertDialog.Builder(this).setTitle(tr("外观")).setView(scroll)
                .setPositiveButton(tr("应用"), (dialog, which) -> {
                    String newMode = modes[display.getSelectedItemPosition()];
                    String newLanguage = UiStrings.CODES[language.getSelectedItemPosition()];
                    boolean newMint = palette.getSelectedItemPosition() == 1;
                    if (modeChoice.equals(newMode) && languageChoice.equals(newLanguage)
                            && mint == newMint) return;
                    preferences.edit().putString("display-mode", newMode).putString("language", newLanguage)
                            .putBoolean("mint", newMint).apply();
                    recreate();
                }).setNegativeButton(tr("取消"), null));
    }

    private Spinner preference(LinearLayout form, String title, String[] choices, int selected) {
        label(form, title, 13);
        Spinner spinner = new GlassSpinner(this, look);
        spinner.setContentDescription(tr(title));
        setChoices(spinner, choices);
        spinner.setSelection(selected);
        form.addView(spinner, new LinearLayout.LayoutParams(-1, dp(43)));
        return spinner;
    }

    private void primary(Button target) {
        target.setTextColor(look.primary);
        look.interactive(target, look.primary, 18);
    }

    private void connectDialog() {
        LinearLayout settings = column();
        settings.setPadding(dp(22), dp(12), dp(22), dp(16));
        TextView modeLabel = label(settings, "运行模式", 13);
        modeLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        mode = new GlassSpinner(this, look);
        mode.setContentDescription(tr("运行模式"));
        setChoices(mode, new String[]{"电脑桌面桥 · HTTPS", "本机 PRoot · 回环", "SSH 转发 · 回环"});
        LinearLayout.LayoutParams modeSize = new LinearLayout.LayoutParams(-1, dp(48));
        modeSize.topMargin = dp(8);
        settings.addView(mode, modeSize);
        TextView addressLabel = label(settings, "桥接地址", 13);
        addressLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams addressLabelSize = new LinearLayout.LayoutParams(-1, -2);
        addressLabelSize.topMargin = dp(18);
        addressLabel.setLayoutParams(addressLabelSize);
        address = input("https://电脑.tailnet.ts.net");
        address.setText(getPreferences(MODE_PRIVATE).getString("address", ""));
        token = input("桥接令牌");
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams addressSize = new LinearLayout.LayoutParams(-1, -2);
        addressSize.topMargin = dp(8);
        settings.addView(address, addressSize);
        TextView tokenLabel = label(settings, "桥接令牌", 13);
        tokenLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams tokenLabelSize = new LinearLayout.LayoutParams(-1, -2);
        tokenLabelSize.topMargin = dp(18);
        tokenLabel.setLayoutParams(tokenLabelSize);
        LinearLayout.LayoutParams tokenSize = new LinearLayout.LayoutParams(-1, -2);
        tokenSize.topMargin = dp(8);
        settings.addView(token, tokenSize);
        GlassScrollView settingsScroll = new GlassScrollView(this, look, look.glass);
        settingsScroll.setHeightLimit(getResources().getDisplayMetrics().heightPixels / 2);
        settingsScroll.addView(settings);
        TextView dialogTitle = new TextView(this);
        dialogTitle.setText(tr("连接 Astue"));
        dialogTitle.setTextColor(look.front);
        dialogTitle.setTextSize(22);
        dialogTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        dialogTitle.setGravity(Gravity.CENTER);
        dialogTitle.setPadding(dp(20), dp(22), dp(20), dp(4));
        AlertDialog dialog = new AlertDialog.Builder(this).setCustomTitle(dialogTitle).setView(settingsScroll)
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
                revision = ""; cardsSignature = ""; modelsSignature = ""; planSignature = ""; epoch++;
                fileIndex = new JSONArray(); selectedSkill = "";
                messageCards.clear();
                messages.removeAllViews(); cards.removeAllViews(); plan.removeAllViews();
                plan.setVisibility(View.GONE);
                welcome.setVisibility(View.VISIBLE);
                sessionCount.setText(tr("对话"));
                send.setEnabled(false);
                send.setAlpha(.45f);
                dialog.dismiss();
                status.setText(tr("正在连接…"));
                poll();
                request("files", null, result -> fileIndex = array(result, "files"));
            } catch (Exception error) { token.setError(error.getMessage()); }
        }));
        look.show(dialog);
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

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        poll();
        if (liveDiff != null) liveDiff.setForeground(true);
    }
    @Override protected void onPause() {
        resumed = false;
        if (liveDiff != null) liveDiff.setForeground(false);
        super.onPause();
    }
    @Override protected void onDestroy() {
        if (runtimePopup != null) runtimePopup.dismiss();
        if (liveDiff != null) liveDiff.dismiss();
        ui.removeCallbacksAndMessages(null);
        requests.shutdownNow();
        if (terminal != null) terminal.close();
        super.onDestroy();
    }

    private void openLiveDiff() {
        if (client == null) { showError(tr("请先连接桥接。")); return; }
        if (liveDiff != null) liveDiff.dismiss();
        liveDiff = new LiveDiff(this, look, strings, ui, requests, client, () -> {
            String diff = snapshot == null ? "" : snapshot.optString("diff");
            viewer(tr("本轮差异"), diff.isEmpty() ? tr("当前没有可审查的改动。") : diff);
        });
        liveDiff.show(resumed);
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
        textIfChanged(status, tr(modeName));
        textIfChanged(taskStatus, tr(taskName));
        int count = array(state, "messages").length();
        textIfChanged(sessionCount, tr("对话") + (count == 0 ? "" : " · " + count));
        textIfChanged(welcomeAction, tr("开始对话"));
        boolean failed = "failed".equals(state.optString("status"));
        exportButton.setEnabled(count > 0);
        if (!Boolean.valueOf(failed).equals(taskStatus.getTag())) {
            taskStatus.setTextColor(failed ? look.dangerText : look.secondary);
            taskStatus.setBackground(look.surface(failed ? look.danger : look.tile, 13));
            taskStatus.setTag(failed);
        }
        showError(state.optString("error"));
        send.setEnabled(!state.optString("status").equals("running"));
        send.setAlpha(send.isEnabled() ? 1f : .45f);
        interrupt.setVisibility(send.isEnabled() ? View.GONE : View.VISIBLE);
        interrupt.setEnabled(true);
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
        boolean bottom = history.getChildAt(0).getBottom() <= history.getHeight() + history.getScrollY() + dp(60);
        ScrollAnchor anchor = bottom ? null : captureScrollAnchor();
        updateStatus(state);
        updatePlan(array(state, "plan"));
        JSONArray conversation = array(state, "messages");
        JSONArray nextCards = array(state, "cards");
        welcome.setVisibility(conversation.length() == 0 && nextCards.length() == 0 ? View.VISIBLE : View.GONE);
        syncConversation(conversation);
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
        int scrollBeforeLayout = history.getScrollY();
        history.post(() -> {
            if (!revision.equals(next) || scrollBeforeLayout != history.getScrollY()) return;
            if (bottom) scrollToLatest();
            else if (anchor != null) {
                MessageCard target = messageCards.get(anchor.id());
                if (target != null) history.scrollTo(0, messages.getTop() + target.panel.getTop() + anchor.offset());
            }
        });
    }

    private record ScrollAnchor(String id, int offset) {}

    private ScrollAnchor captureScrollAnchor() {
        int scroll = history.getScrollY() - messages.getTop();
        for (int i = 0; i < messages.getChildCount(); i++) {
            View child = messages.getChildAt(i);
            if (child.getBottom() > scroll && scroll >= 0)
                return new ScrollAnchor((String) child.getTag(), scroll - child.getTop());
        }
        return null;
    }

    private void scrollToLatest() {
        history.scrollTo(0, history.getChildAt(0).getBottom() - history.getHeight() + history.getPaddingBottom());
    }

    private void syncConversation(JSONArray conversation) {
        var entries = new LinkedHashMap<String, JSONObject>();
        for (int i = 0; i < conversation.length(); i++) {
            JSONObject item = conversation.optJSONObject(i);
            if (item != null && !item.optString("id").isEmpty()) entries.put(item.optString("id"), item);
        }
        var iterator = messageCards.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (!entries.containsKey(entry.getKey())) {
                messages.removeView(entry.getValue().panel);
                iterator.remove();
            }
        }
        int position = 0;
        for (var entry : entries.entrySet()) {
            String id = entry.getKey();
            JSONObject data = entry.getValue();
            String type = data.optString("type");
            MessageCard card = messageCards.get(id);
            if (card == null || !card.type.equals(type)) {
                if (card != null) messages.removeView(card.panel);
                card = new MessageCard(id, type);
                messageCards.put(id, card);
            }
            if (messages.getChildAt(position) != card.panel) {
                messages.removeView(card.panel);
                messages.addView(card.panel, position, card.layout);
            }
            card.update(data.optString("text"));
            position++;
        }
    }

    private final class MessageCard {
        final String type;
        final LinearLayout panel = column();
        final LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        final TextView body;
        final LinearLayout proposals;
        String text;

        MessageCard(String id, String kind) {
            type = kind;
            boolean user = "userMessage".equals(kind);
            boolean assistant = "agentMessage".equals(kind);
            boolean command = "commandExecution".equals(kind);
            panel.setTag(id);
            panel.setPadding(dp(12), dp(9), dp(12), dp(8));
            panel.setBackground(look.surface(user ? look.chat : assistant ? look.glass : look.tile, 18));
            layout.setMargins(dp(user ? 30 : 1), dp(3), dp(user ? 1 : 9), dp(7));
            String name = switch (kind) {
                case "userMessage" -> "你"; case "agentMessage" -> "助手"; case "plan" -> "计划";
                case "fileChange" -> "改动"; case "commandExecution" -> "终端";
                default -> kind;
            };
            LinearLayout header = row(panel);
            header.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView title = label(header, name, 12);
            title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            title.setTextColor(user || assistant ? look.primary : look.secondary);
            title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (command) {
                title.setCompoundDrawablesRelative(icon(AstueIcon.Mark.COMMAND, look.secondary, 16), null, null, null);
                title.setCompoundDrawablePadding(dp(6));
            }
            if (assistant) iconButton(header, AstueIcon.Mark.COPY, "复制", this::copy, false);
            body = label(panel, "", command ? 13 : 15);
            body.setLineSpacing(dp(2), 1.14f);
            body.setPadding(0, dp(4), 0, 0);
            body.setTextIsSelectable(true);
            if (command) body.setTypeface(Typeface.MONOSPACE);
            proposals = column();
            panel.addView(proposals);
        }

        void update(String value) {
            if (value.equals(text)) return;
            text = value;
            boolean assistant = "agentMessage".equals(type);
            body.setText(assistant ? RichText.format(value) : value);
            if (assistant && (value.contains("astue-action") || proposals.getChildCount() > 0)) {
                proposals.removeAllViews();
                phoneProposal(proposals, value);
            }
        }

        private void copy() {
            if (text == null) return;
            android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Astue", text));
            if (Build.VERSION.SDK_INT < 33)
                showFeedback("已复制");
        }
    }

    private void updatePlan(JSONArray steps) {
        String signature = steps.toString();
        if (signature.equals(planSignature)) return;
        planSignature = signature;
        plan.removeAllViews();
        plan.setVisibility(steps.length() == 0 ? View.GONE : View.VISIBLE);
        if (steps.length() == 0) return;
        plan.setPadding(dp(6), dp(3), dp(6), dp(8));
        plan.setBackground(look.surface(look.tile, 15));
        int complete = 0;
        LinearLayout details = column();
        details.setPadding(dp(8), dp(4), dp(8), dp(2));
        for (int i = 0; i < steps.length(); i++) {
            JSONObject step = steps.optJSONObject(i);
            if (step == null) continue;
            String state = step.optString("status");
            if (state.equals("completed")) complete++;
            String caption = switch (state) {
                case "completed" -> "已完成"; case "inProgress" -> "进行中"; default -> "待执行";
            };
            TextView item = label(details, "", 13);
            item.setText(tr(caption) + "  ·  " + step.optString("step"));
            item.setPadding(0, dp(3), 0, dp(4));
        }
        Button toggle = button(plan, tr("执行计划") + "  " + complete + "/" + steps.length(), () -> {
            planExpanded = !planExpanded;
            details.setVisibility(planExpanded ? View.VISIBLE : View.GONE);
        });
        toggle.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        toggle.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        android.widget.ProgressBar progress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(steps.length());
        progress.setProgress(complete);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(look.primary));
        progress.setContentDescription(tr("执行计划"));
        LinearLayout.LayoutParams track = new LinearLayout.LayoutParams(-1, dp(5));
        track.setMargins(dp(8), 0, dp(8), 0);
        plan.addView(progress, track);
        details.setVisibility(planExpanded ? View.VISIBLE : View.GONE);
        plan.addView(details);
    }

    private void card(JSONObject card) {
        LinearLayout panel = column();
        panel.setBackground(look.surface(look.light, 17));
        panel.setPadding(dp(11), dp(9), dp(11), dp(8));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(6);
        cards.addView(panel, layout);
        TextView head = label(panel, card.optString("kind").equals("question") ? "需要你的回答" : "待确认", 14);
        head.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView detail = label(panel, "", 13);
        String body = card.optString("text");
        detail.setText(body.isEmpty() ? card.optString("title") : body);
        detail.setTextIsSelectable(true);
        detail.setPadding(0, dp(4), 0, dp(4));
        Map<String, EditText> inputs = new LinkedHashMap<>();
        if (card.optString("kind").equals("question")) {
            JSONArray questions = array(card, "questions");
            for (int i = 0; i < questions.length(); i++) {
                JSONObject q = questions.optJSONObject(i);
                label(panel, q.optString("question"), 14);
                EditText answer = input("你的回答");
                panel.addView(answer);
                inputs.put(q.optString("id"), answer);
                LinearLayout choices = new HorizontalScrollViewBuilder().add(panel);
                JSONArray options = array(q, "options");
                for (int j = 0; j < options.length(); j++) {
                    String option = options.optJSONObject(j).optString("label");
                    button(choices, option, () -> answer.setText(option));
                }
            }
            primary(button(panel, "提交回答", () -> submitCard(card, "", inputs)));
        } else {
            LinearLayout choices = new HorizontalScrollViewBuilder().add(panel);
            JSONArray options = array(card, "options");
            for (int i = 0; i < options.length(); i++) {
                String option = options.optString(i);
                Button choice = button(choices, switch (option) { case "accept" -> "同意一次"; case "decline" -> "拒绝";
                    default -> "中断"; }, () -> submitCard(card, option, inputs));
                if ("accept".equals(option)) primary(choice);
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
        boolean opening = count > 0 && suggestionPane.getVisibility() != View.VISIBLE;
        suggestionPane.setVisibility(count == 0 ? TextView.GONE : TextView.VISIBLE);
        if (count > 0) {
            android.view.ViewGroup.LayoutParams layout = suggestionPane.getLayoutParams();
            layout.height = dp(Math.min(144, 44 * count + 10));
            suggestionPane.setLayoutParams(layout);
            suggestionPane.scrollTo(0, 0);
            if (opening) look.reveal(suggestionPane);
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && suggestionPane != null
                && suggestionPane.getVisibility() == View.VISIBLE
                && !containsTouch(suggestionPane, event) && !containsTouch(prompt, event)) {
            suggestions.removeAllViews();
            updateSuggestionHeight();
        }
        return super.dispatchTouchEvent(event);
    }

    private static boolean containsTouch(View view, MotionEvent event) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        float x = event.getRawX() - location[0], y = event.getRawY() - location[1];
        return x >= 0 && x <= view.getWidth() && y >= 0 && y <= view.getHeight();
    }

    private void showFeedback(String message) {
        ui.removeCallbacks(hideFeedback);
        feedback.setText(tr(message));
        feedback.setVisibility(View.VISIBLE);
        look.reveal(feedback);
        ui.postDelayed(hideFeedback, 2200);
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
            content.setFocusableInTouchMode(true);
            label(content, tr("交付产物") + " · " + list.length(), 22).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            Map<String, ArrayList<String>> categories = new LinkedHashMap<>();
            for (int i = 0; i < list.length(); i++) {
                String file = list.optString(i);
                String group = file.matches("(?i).*\\.(png|jpe?g|gif|webp)$") ? "图片"
                        : file.matches("(?i).*\\.(mp4|mp3|ogg|wav|webm)$") ? "音视频"
                        : file.matches("(?i).*\\.(apk|pdf|docx?|xlsx?|pptx?|wps)$") ? "文档与安装包" : "代码与文本";
                categories.computeIfAbsent(group, name -> new ArrayList<>()).add(file);
            }
            EditText search = input("搜索产物");
            search.setSingleLine(true);
            content.addView(search);
            LinearLayout results = column();
            content.addView(results);
            android.app.Dialog picker = popup(content);
            content.requestFocus();
            renderArtifacts(results, categories, "", picker);
            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    renderArtifacts(results, categories, s.toString().trim().toLowerCase(java.util.Locale.ROOT), picker);
                }
                public void afterTextChanged(Editable e) {}
            });
            button(content, "关闭", picker::dismiss);
        });
    }

    private void renderArtifacts(LinearLayout results, Map<String, ArrayList<String>> categories,
                                 String search, android.app.Dialog picker) {
        results.removeAllViews();
        for (Map.Entry<String, ArrayList<String>> group : categories.entrySet()) {
            ArrayList<String> matches = new ArrayList<>();
            for (String file : group.getValue()) if (file.toLowerCase(java.util.Locale.ROOT).contains(search)) matches.add(file);
            if (matches.isEmpty()) continue;
            TextView heading = label(results, tr(group.getKey()) + " · " + matches.size(), 12);
            heading.setTextColor(look.secondary);
            heading.setPadding(dp(3), dp(10), 0, dp(5));
            boolean image = "图片".equals(group.getKey());
            for (String file : matches) {
                LinearLayout tile = row(results);
                tile.setGravity(android.view.Gravity.CENTER_VERTICAL);
                tile.setPadding(dp(5), dp(4), dp(5), dp(4));
                tile.setBackground(look.surface(look.glass, 15));
                LinearLayout.LayoutParams tileSize = new LinearLayout.LayoutParams(-1, -2);
                tileSize.bottomMargin = dp(5);
                tile.setLayoutParams(tileSize);
                TextView name = label(tile, "", 13);
                name.setText(file);
                name.setMaxLines(2);
                name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                name.setCompoundDrawablesRelative(icon(AstueIcon.Mark.ARTIFACTS, look.primary, 18), null, null, null);
                name.setCompoundDrawablePadding(dp(7));
                if (image) button(tile, "预览", () -> previewImage(file));
                else button(tile, "保存", () -> { picker.dismiss(); save(file); });
            }
        }
        if (results.getChildCount() == 0) label(results, "没有匹配的文件。", 13);
    }

    private void previewImage(String file) {
        BridgeClient peer = client;
        if (peer == null) return;
        LinearLayout content = column();
        content.setPadding(dp(10), dp(10), dp(10), dp(6));
        TextView loading = label(content, "读取中…", 14);
        ImageView image = new ImageView(this);
        image.setAdjustViewBounds(true);
        image.setMaxHeight(getResources().getDisplayMetrics().heightPixels / 2);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(file);
        content.addView(image, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog preview = look.show(new AlertDialog.Builder(this).setTitle(file).setView(content)
                .setNegativeButton(tr("关闭"), null).setPositiveButton(tr("保存"), (dialog, button) -> save(file)));
        preview.setOnDismissListener(dialog -> image.setImageDrawable(null));
        requests.execute(() -> {
            java.io.File temporary = null;
            try {
                temporary = java.io.File.createTempFile("astue-preview-", ".img", getCacheDir());
                try (OutputStream output = new java.io.FileOutputStream(temporary)) {
                    peer.download(file, output, 12L * 1024 * 1024);
                }
                var options = new android.graphics.BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(temporary.getPath(), options);
                if (options.outWidth <= 0 || options.outHeight <= 0) throw new java.io.IOException("预览图片失败");
                int longest = Math.max(options.outWidth, options.outHeight);
                options.inSampleSize = 1;
                while (longest / options.inSampleSize > 1600) options.inSampleSize *= 2;
                options.inJustDecodeBounds = false;
                android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeFile(temporary.getPath(), options);
                if (bitmap == null) throw new java.io.IOException("预览图片失败");
                ui.post(() -> {
                    if (!preview.isShowing() || peer != client) { bitmap.recycle(); return; }
                    loading.setVisibility(View.GONE);
                    image.setImageBitmap(bitmap);
                });
            } catch (Exception error) {
                ui.post(() -> {
                    if (preview.isShowing()) loading.setText(tr("图片太大，请保存后打开".equals(error.getMessage())
                            ? error.getMessage() : "预览图片失败"));
                });
            } finally {
                if (temporary != null) temporary.delete();
            }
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
                .setNegativeButton(tr("关闭"), null);
        if (!prefix.isEmpty()) dialog.setNeutralButton("上一级", (view, which) ->
                tree(paths, prefix.substring(0, prefix.lastIndexOf('/', prefix.length() - 2) + 1)));
        look.showChoices(dialog, entries, -1, index -> {
            String child = prefix + entries[index];
            if (child.endsWith("/")) tree(paths, child);
            else request("file?path=" + Uri.encode(child), null, result -> {
                if (child.toLowerCase(java.util.Locale.ROOT).endsWith(".md")) {
                    renderViewer(child, RichText.format(result.optString("text")));
                } else viewer(child, result.optString("text"));
            });
        });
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
                        ui.post(() -> showFeedback("Markdown 已保存"));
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
                ui.post(() -> look.show(new AlertDialog.Builder(this).setTitle(tr("产物已保存")).setMessage(file)
                        .setPositiveButton(tr("用系统打开"), (dialog, which) -> openArtifact(target, file))
                        .setNegativeButton(tr("关闭"), null)));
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
                look.show(new AlertDialog.Builder(this).setTitle(file).setView(image).setPositiveButton(tr("关闭"), null));
                return;
            } catch (Exception ignored) { /* Ask the installed image viewer instead. */ }
        }
        if (mime != null && mime.startsWith("audio/")) {
            try {
                android.media.MediaPlayer audio = new android.media.MediaPlayer();
                LinearLayout controls = column();
                android.widget.SeekBar position = new android.widget.SeekBar(this);
                look.slider(position);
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
                look.show(player);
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
        JSONObject limits = snapshot.optJSONObject("limits");
        if (limits == null) usageMeter(dashboard, "额度", "无额度数据", -1, "");
        else {
            JSONObject pools = limits.optJSONObject("rateLimitsByLimitId");
            if (pools != null && pools.length() > 0) pools.keys().forEachRemaining(key -> quotaLine(dashboard, pools.optJSONObject(key)));
            else quotaLine(dashboard, limits.optJSONObject("rateLimits"));
        }
        ScrollView scroll = new GlassScrollView(this, look, look.glass);
        scroll.addView(dashboard);
        look.show(new AlertDialog.Builder(this).setTitle(tr("额度与上下文")).setView(scroll)
                .setPositiveButton(tr("完成"), null));
    }

    private void quotaLine(LinearLayout dashboard, JSONObject pool) {
        if (pool == null) return;
        String label = tr("额度");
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
        roleTrigger.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        roleTrigger.setStateListAnimator(null);
        if (navigator != null) navigator.setImageResource(Cast.ART[activeRole]);
        if (welcome != null) welcome.setBackground(look.raised(22, look.chat));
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
            profile.setSelected(i == activeRole);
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
        profiles.setLayoutParams(new FrameLayout.LayoutParams(Math.min(width - dp(58), dp(520)), -2));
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

    private Dialog createPopup(LinearLayout content) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        ScrollView scroll = new GlassScrollView(this, look, look.glass);
        scroll.addView(content);
        dialog.setContentView(scroll);
        return dialog;
    }

    private Dialog popup(LinearLayout content) {
        Dialog dialog = createPopup(content);
        look.showPopup(dialog);
        return dialog;
    }

    private void showCast() {
        LinearLayout content = column();
        content.setPadding(dp(14), dp(12), dp(14), dp(15));
        android.app.Dialog dialog = popup(content);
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
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(tr("定时任务"))
                .setNegativeButton(tr("关闭"), null)
                .setPositiveButton(tr("添加本地任务"), (view, which) -> addSchedule());
        look.showChoices(dialog, labels, -1, index -> {
            JSONObject job = jobs.optJSONObject(index);
            look.show(new AlertDialog.Builder(this).setTitle(tr("移除任务？")).setMessage(job.optString("text"))
                    .setNegativeButton(tr("取消"), null).setPositiveButton(tr("移除"), (view, button) -> {
                        try { request("schedule/remove", new JSONObject().put("id", job.optString("id")), this::schedule); }
                        catch (Exception error) { showError(error.getMessage()); }
                    }));
        });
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
        look.show(dialog);
    }

    private void phoneProposal(LinearLayout target, String text) {
        java.util.regex.Matcher marker = java.util.regex.Pattern
                .compile("```astue-action\\s*\\n([\\s\\S]{1,2400}?)\\n```").matcher(text);
        if (!marker.find()) return;
        try {
            JSONObject item = new JSONObject(marker.group(1));
            String action = item.optString("action");
            String value = item.optString("text");
            if (!action.equals("wifi_settings") && !action.equals("share_text")) return;
            if (action.equals("share_text") && (value.trim().isEmpty() || value.length() > 1200)) return;
            Button proposal = button(target, action.equals("wifi_settings") ? "打开 Wi-Fi 设置的提议" : "分享文本的提议", () ->
                    look.show(new AlertDialog.Builder(this).setTitle(tr("执行手机动作？"))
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
                        })));
            proposal.setContentDescription("仅在你确认后执行");
        } catch (Exception ignored) {}
    }

    private void viewer(String title, String contents) { renderViewer(title, contents); }

    private void renderViewer(String title, CharSequence contents) {
        TextView view = new TextView(this);
        view.setPadding(dp(14), dp(8), dp(14), dp(8));
        view.setTextIsSelectable(true);
        view.setTypeface(Typeface.MONOSPACE);
        view.setText(contents.length() == 0 ? "暂无内容" : contents);
        GlassScrollView scroll = new GlassScrollView(this, look, look.glass);
        scroll.setHeightLimit(Math.min(dp(460), getResources().getDisplayMetrics().heightPixels / 2));
        scroll.addView(view);
        look.show(new AlertDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton(tr("关闭"), null));
    }

    private void showError(String text) {
        textIfChanged(warning, text == null ? tr("连接失败") : text);
        warning.setVisibility(text != null && text.isEmpty() ? TextView.GONE : TextView.VISIBLE);
    }

    private void textIfChanged(TextView view, String value) {
        if (!android.text.TextUtils.equals(view.getText(), value)) view.setText(value);
    }

    private static JSONArray array(JSONObject obj, String key) {
        JSONArray value = obj == null ? null : obj.optJSONArray(key);
        return value == null ? new JSONArray() : value;
    }

    private void setChoices(Spinner spinner, String[] labels) {
        spinner.setAdapter(look.options(java.util.Arrays.stream(labels).map(this::tr).toArray(String[]::new), true));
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
        look.field(view); return view;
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
        look.interactive(view, look.tile, 16);
        view.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMargins(dp(2), dp(2), dp(2), dp(2));
        parent.addView(view, params);
        return view;
    }

    private AstueIcon icon(AstueIcon.Mark mark, int color, int size) {
        return new AstueIcon(mark, color, dp(size));
    }

    private ImageButton iconButton(LinearLayout parent, AstueIcon.Mark mark, String name, Runnable action, boolean strong) {
        ImageButton view = new ImageButton(this);
        view.setContentDescription(tr(name));
        view.setScaleType(ImageView.ScaleType.CENTER);
        view.setImageDrawable(icon(mark, look.primary, strong ? 23 : 19));
        view.setOnClickListener(ignored -> action.run());
        look.interactive(view, strong ? look.primary : look.glass, 22);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(44), dp(44));
        size.setMargins(dp(2), 0, dp(2), 0);
        parent.addView(view, size);
        return view;
    }

    private final class HorizontalScrollViewBuilder {
        LinearLayout add(LinearLayout parent) {
            android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(MainActivity.this);
            scroll.setHorizontalScrollBarEnabled(false);
            LinearLayout line = new LinearLayout(MainActivity.this);
            scroll.addView(line); parent.addView(scroll); return line;
        }
    }
}
