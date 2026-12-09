package io.github.zsteok.astue;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.Executor;

final class LiveDiff {
    private static final int INTERVAL_MS = 1500;
    private final Handler ui;
    private final Executor requests;
    private final BridgeClient bridge;
    private final UiStrings strings;
    private final AstueLook look;
    private final Runnable poll = this::poll;
    private final AlertDialog dialog;
    private final TextView status, body;
    private final ScrollView scroll;
    private boolean resumed, polling, closed;
    private String revision = "", displayed;

    LiveDiff(Activity activity, AstueLook look, UiStrings strings, Handler ui,
             Executor requests, BridgeClient bridge, Runnable showTurnDiff) {
        this.look = look;
        this.strings = strings;
        this.ui = ui;
        this.requests = requests;
        this.bridge = bridge;
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(look.dp(14), look.dp(6), look.dp(14), look.dp(8));
        status = new TextView(activity);
        status.setTextColor(look.secondary);
        status.setTextSize(12);
        status.setPadding(0, 0, 0, look.dp(8));
        status.setText(strings.text("读取中…"));
        content.addView(status);
        scroll = new GlassScrollView(activity, look, look.tile);
        scroll.setBackground(look.surface(look.tile, 14));
        body = new TextView(activity);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextSize(12);
        body.setTextColor(look.front);
        body.setPadding(look.dp(9), look.dp(8), look.dp(9), look.dp(8));
        body.setTextIsSelectable(true);
        body.setLineSpacing(look.dp(2), 1.06f);
        scroll.addView(body);
        int screen = activity.getResources().getDisplayMetrics().heightPixels;
        scroll.setFillViewport(true);
        content.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(look.dp(420), (int) (screen * .54f))));
        dialog = new AlertDialog.Builder(activity).setTitle(strings.text("实时改动"))
                .setView(content).setPositiveButton(strings.text("关闭"), null)
                .setNeutralButton(strings.text("本轮差异"), (view, which) -> showTurnDiff.run()).create();
        dialog.setOnDismissListener(ignored -> stop());
    }

    void show(boolean foreground) {
        look.show(dialog);
        setForeground(foreground);
    }

    void dismiss() {
        stop();
        dialog.dismiss();
    }

    void setForeground(boolean value) {
        resumed = value;
        ui.removeCallbacks(poll);
        if (isActive() && !polling) ui.post(poll);
    }

    private boolean isActive() { return resumed && !closed && dialog.isShowing(); }

    private void stop() {
        closed = true;
        ui.removeCallbacks(poll);
    }

    private void poll() {
        if (!isActive() || polling) return;
        polling = true;
        String tag = revision;
        requests.execute(() -> {
            try {
                JSONObject result = bridge.request("diff", null, tag);
                ui.post(() -> finish(result, true));
            } catch (Exception error) {
                ui.post(() -> finish(null, false));
            }
        });
    }

    private void finish(JSONObject result, boolean online) {
        polling = false;
        if (!isActive()) return;
        if (result != null && !body.hasSelection()) {
            revision = result.optString("revision");
            String next = result.optString("diff");
            if (!next.equals(displayed)) {
                displayed = next;
                int previous = scroll.getScrollY();
                body.setText(next.isEmpty() ? strings.text("当前没有可审查的改动。") : colorDiff(next));
                scroll.post(() -> scroll.scrollTo(0, previous));
            }
        }
        String label = online ? strings.text("实时查看中") + " · " + DateFormat.getTimeInstance().format(new Date())
                : strings.text("差异读取失败，正在重试");
        status.setTextColor(online ? look.secondary : look.dangerText);
        status.setText(label);
        ui.postDelayed(poll, INTERVAL_MS);
    }

    private CharSequence colorDiff(String diff) {
        SpannableString output = new SpannableString(diff);
        for (int start = 0; start < diff.length();) {
            int end = diff.indexOf('\n', start);
            if (end < 0) end = diff.length();
            if (end > start) {
                int color = lineColor(diff, start);
                if (color != look.front) output.setSpan(new ForegroundColorSpan(color), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            start = end + 1;
        }
        return output;
    }

    private int lineColor(String diff, int start) {
        if (diff.startsWith("diff ", start) || diff.startsWith("index ", start) || diff.startsWith("@@", start)
                || diff.startsWith("+++", start) || diff.startsWith("---", start)) return look.primary;
        if (diff.charAt(start) == '+') return look.dark ? 0xffa5e5c6 : 0xff186b54;
        if (diff.charAt(start) == '-') return look.dark ? 0xffffbed1 : 0xff992748;
        return look.front;
    }
}
