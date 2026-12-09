package io.github.zsteok.astue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

final class SshTerminal {
    static final int PICK_KEY = 83;
    private final Activity activity;
    private final AstueLook look;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService writes = Executors.newSingleThreadExecutor();
    private volatile Session session;
    private volatile OutputStream output;
    private volatile boolean closed;
    private final StringBuilder screen = new StringBuilder();
    private AlertDialog login;
    private AlertDialog terminal;
    private Button keyButton;
    private TextView display;
    private ScrollView scroll;
    private Uri identity;

    SshTerminal(Activity activity, AstueLook look) {
        this.activity = activity;
        this.look = look;
    }

    void chooseKey(Uri uri) {
        identity = uri;
        if (keyButton != null) keyButton.setText("已选私钥");
    }

    void open() {
        LinearLayout form = vertical();
        EditText destination = field(form, "主机名或 Tailscale IP");
        EditText port = field(form, "端口");
        port.setText("22");
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText user = field(form, "SSH 用户名");
        EditText pinned = field(form, "已核对的主机公钥，例如 ecdsa-sha2-nistp256 AAAA…");
        EditText password = field(form, "密码，或私钥口令（可空）");
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyButton = button(form, "选择私钥文件（可选）", () -> activity.startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*"), PICK_KEY));
        login = new AlertDialog.Builder(activity).setTitle("SSH 终端").setView(form)
                .setNegativeButton("取消", (dialog, which) -> close()).setPositiveButton("连接", null).create();
        login.setOnShowListener(event -> login.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(click -> {
            String host = value(destination);
            String account = value(user);
            String key = value(pinned);
            int selectedPort;
            try { selectedPort = Integer.parseInt(value(port)); } catch (NumberFormatException error) { selectedPort = 0; }
            if (!host.matches("[a-zA-Z0-9][a-zA-Z0-9.\u002d]{0,252}") ||
                    !account.matches("[a-zA-Z0-9_.@-]{1,128}") || selectedPort < 1 || selectedPort > 65535 ||
                    !key.matches("(ecdsa-sha2-nistp256|ssh-rsa|ssh-ed25519) [a-zA-Z0-9+/=]{40,8192}")) {
                pinned.setError("请填写主机、端口、账号和从主机核对过的公钥两段");
                return;
            }
            final int targetPort = selectedPort;
            char[] secret = new char[password.length()];
            password.getText().getChars(0, secret.length, secret, 0);
            password.setText("");
            login.dismiss();
            showScreen(host, targetPort);
            io.execute(() -> connect(host, targetPort, account, key, secret));
        }));
        login.setOnCancelListener(event -> close());
        look.show(login);
    }

    private void connect(String host, int port, String account, String pinned, char[] secret) {
        byte[] privateKey = null;
        byte[] passphrase = null;
        JSch ssh = new JSch();
        try {
            String hostName = port == 22 ? host : "[" + host + "]:" + port;
            ssh.setKnownHosts(new ByteArrayInputStream((hostName + " " + pinned + "\n").getBytes(StandardCharsets.US_ASCII)));
            passphrase = new String(secret).getBytes(StandardCharsets.UTF_8);
            if (identity != null) {
                try (InputStream source = activity.getContentResolver().openInputStream(identity)) {
                    if (source == null) throw new IOException("无法读取私钥");
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] chunk = new byte[4096];
                    for (int n; (n = source.read(chunk)) != -1;) {
                        if (bytes.size() + n > 65536) throw new IOException("私钥文件过大");
                        bytes.write(chunk, 0, n);
                    }
                    privateKey = bytes.toByteArray();
                }
                ssh.addIdentity("astue-session", privateKey, null, passphrase.length == 0 ? null : passphrase);
            }
            Session connection = ssh.getSession(account, host, port);
            if (closed) return;
            session = connection;
            connection.setConfig("StrictHostKeyChecking", "yes");
            connection.setConfig("PreferredAuthentications", identity == null ? "password" : "publickey");
            if (identity == null) connection.setPassword(passphrase);
            connection.setServerAliveInterval(15000);
            connection.connect(10000);
            ChannelShell shell = (ChannelShell) connection.openChannel("shell");
            shell.setPty(true);
            shell.setPtyType("dumb", 96, 32, 0, 0);
            InputStream input = shell.getInputStream();
            output = shell.getOutputStream();
            shell.connect(8000);
            append("\n已连接，快捷键可发送 Ctrl+C、Tab。\n");
            try (InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                char[] buffer = new char[2048];
                for (int n; !closed && (n = reader.read(buffer)) >= 0;) append(new String(buffer, 0, n));
            }
        } catch (Exception error) {
            if (!closed) append("\n[连接中断] " + error.getMessage() + "\n");
        } finally {
            output = null;
            if (session != null) session.disconnect();
            Arrays.fill(secret, '\0');
            if (privateKey != null) Arrays.fill(privateKey, (byte) 0);
            if (passphrase != null) Arrays.fill(passphrase, (byte) 0);
            try { ssh.removeAllIdentity(); } catch (Exception ignored) {}
        }
    }

    private void showScreen(String host, int port) {
        LinearLayout view = vertical();
        scroll = new ScrollView(activity);
        display = new TextView(activity);
        display.setTextIsSelectable(true);
        display.setTypeface(Typeface.MONOSPACE);
        display.setTextColor(look.front);
        display.setText("正在验证主机并连接…");
        scroll.addView(display);
        view.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        EditText input = field(view, "输入命令");
        input.setSingleLine(true);
        LinearLayout keys = new LinearLayout(activity);
        view.addView(keys);
        button(keys, "Enter", () -> { write(input.getText().toString() + "\r"); input.setText(""); });
        button(keys, "Ctrl+C", () -> write("\u0003"));
        button(keys, "Tab", () -> write(input.getText().toString() + "\t"));
        terminal = new AlertDialog.Builder(activity).setTitle(host + ":" + port).setView(view)
                .setPositiveButton("断开", null).create();
        terminal.setOnDismissListener(event -> close());
        look.show(terminal);
        terminal.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                (int) (activity.getResources().getDisplayMetrics().heightPixels * .79));
    }

    private void write(String value) {
        OutputStream stream = output;
        if (stream == null || closed) { append("\n等待 SSH 连接。\n"); return; }
        writes.execute(() -> {
            try {
                stream.write(value.getBytes(StandardCharsets.UTF_8));
                stream.flush();
            } catch (IOException error) { append("\n无法发送到 SSH。\n"); }
        });
    }

    private void append(String text) {
        activity.runOnUiThread(() -> {
            if (closed || display == null) return;
            screen.append(text.replace("\r", ""));
            if (screen.length() > 45000) screen.delete(0, screen.length() - 45000);
            display.setText(screen.toString());
            scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    void close() {
        closed = true;
        Session current = session;
        if (current != null) new Thread(current::disconnect, "astue-ssh-close").start();
        io.shutdownNow();
        writes.shutdownNow();
    }

    private LinearLayout vertical() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (12 * activity.getResources().getDisplayMetrics().density);
        view.setPadding(padding, padding, padding, padding);
        return view;
    }

    private EditText field(LinearLayout form, String hint) {
        EditText input = new EditText(activity);
        input.setHint(hint);
        look.field(input);
        form.addView(input);
        return input;
    }

    private Button button(LinearLayout line, String label, Runnable action) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextColor(look.front);
        look.interactive(button, look.glass, 16);
        button.setOnClickListener(view -> action.run());
        line.addView(button);
        return button;
    }

    private static String value(EditText input) { return input.getText().toString().trim(); }
}
