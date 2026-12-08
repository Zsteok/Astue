package io.github.zsteok.astue;

import android.net.Uri;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

final class BridgeClient {
    private final String root;
    private final String token;

    BridgeClient(String address, String token, boolean loopbackAllowed) {
        URI uri = URI.create(address.trim());
        boolean local = loopbackAllowed && "http".equals(uri.getScheme())
                && "127.0.0.1".equals(uri.getHost());
        if ((!local && !"https".equals(uri.getScheme())) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))
                || !token.matches("[!-~]{32,128}")) {
            throw new IllegalArgumentException("需要 HTTPS 地址和 32–128 字符令牌。本地模式可用 127.0.0.1。");
        }
        this.root = uri.toString().replaceFirst("/$", "");
        this.token = token;
    }

    private HttpURLConnection open(String path, JSONObject payload, String revision) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) URI.create(root + "/api/" + path).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(6000);
        connection.setReadTimeout(payload == null ? 6000 : 25000);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        if (!revision.isEmpty()) connection.setRequestProperty("If-None-Match", "\"" + revision + "\"");
        if (payload != null) {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception error) {
                connection.disconnect();
                throw error;
            }
        }
        return connection;
    }

    JSONObject request(String path, JSONObject payload, String revision) throws Exception {
        HttpURLConnection connection = open(path, payload, revision);
        try {
            int code = connection.getResponseCode();
            if (code == 304) return null;
            if (code != 200) {
                InputStream stream = connection.getErrorStream();
                if (stream != null) {
                    try (InputStream in = stream) {
                        String text = new String(readLimited(in, 4096), StandardCharsets.UTF_8);
                        throw new IllegalStateException(new JSONObject(text).optString("error", "HTTP " + code));
                    }
                }
                throw new IllegalStateException("HTTP " + code);
            }
            try (InputStream in = connection.getInputStream()) {
                return new JSONObject(new String(readLimited(in, 7_000_000), StandardCharsets.UTF_8));
            }
        } finally { connection.disconnect(); }
    }

    private static byte[] readLimited(InputStream in, int limit) throws java.io.IOException {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        for (int n; (n = in.read(chunk)) != -1;) {
            if (buffer.size() + n > limit) throw new java.io.IOException("响应过大");
            buffer.write(chunk, 0, n);
        }
        return buffer.toByteArray();
    }

    void download(String file, OutputStream destination) throws Exception {
        download(file, destination, Long.MAX_VALUE);
    }

    void download(String file, OutputStream destination, long limit) throws Exception {
        HttpURLConnection connection = open("artifact?path=" + Uri.encode(file), null, "");
        try {
            if (connection.getResponseCode() != 200) throw new IllegalStateException("产物下载失败");
            if (connection.getContentLengthLong() > limit) throw new java.io.IOException("图片太大，请保存后打开");
            try (InputStream in = connection.getInputStream()) {
                byte[] chunk = new byte[32768];
                for (int n; (n = in.read(chunk)) != -1;) {
                    limit -= n;
                    if (limit < 0) throw new java.io.IOException("图片太大，请保存后打开");
                    destination.write(chunk, 0, n);
                }
            }
        } finally { connection.disconnect(); }
    }
}
