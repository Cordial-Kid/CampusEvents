package com.example.campusevents.shared;

import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class SharedClient {
    final String origin;
    final String token;

    SharedClient(String origin, String token) {
        this.origin = origin;
        this.token = token;
    }

    static boolean localHost(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        return value.equals("localhost") || value.equals("[::1]") || value.endsWith(".local")
                || value.matches("(?:10|127)\\.\\d+\\.\\d+\\.\\d+|192\\.168\\.\\d+\\.\\d+|172\\.(?:1[6-9]|2\\d|3[01])\\.\\d+\\.\\d+")
                || value.startsWith("[fc") || value.startsWith("[fd") || value.startsWith("[fe80:");
    }

    JSONObject get(String path) throws IOException, JSONException {
        return request("GET", path, null);
    }

    JSONObject request(String method, String path, JSONObject body) throws IOException, JSONException {
        return new JSONObject(new String(exchange(method, path, body), StandardCharsets.UTF_8));
    }

    byte[] getImage(long id) throws IOException {
        return exchange("GET", "/api/proofs/" + id + "/image", null);
    }

    private byte[] exchange(String method, String path, JSONObject body) throws IOException {
        HttpURLConnection call = (HttpURLConnection) URI.create(origin + path).toURL().openConnection();
        try {
            call.setInstanceFollowRedirects(false);
            call.setConnectTimeout(8000);
            call.setReadTimeout(12000);
            call.setUseCaches(false);
            call.setRequestMethod(method);
            if (!token.isEmpty()) call.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                call.setDoOutput(true);
                call.setFixedLengthStreamingMode(bytes.length);
                call.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream stream = call.getOutputStream()) { stream.write(bytes); }
            }
            int code = call.getResponseCode();
            boolean success = code >= 200 && code < 300;
            try (InputStream stream = success ? call.getInputStream() : call.getErrorStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                if (stream != null) {
                    for (int count; (count = stream.read(buffer)) != -1;) {
                        if (bytes.size() + count > 4 * 1024 * 1024) throw new IOException("服务器响应过大");
                        bytes.write(buffer, 0, count);
                    }
                }
                if (!success) {
                    String message = "请求失败（HTTP " + code + "）";
                    try { message = new JSONObject(bytes.toString("UTF-8")).optString("message", message); }
                    catch (JSONException ignored) { }
                    throw new HttpError(code, message);
                }
                return bytes.toByteArray();
            }
        } finally {
            call.disconnect();
        }
    }

    static JSONObject fields(Object... pairs) {
        JSONObject result = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        } catch (JSONException invalid) {
            throw new IllegalArgumentException(invalid);
        }
        return result;
    }

    static final class HttpError extends IOException {
        final int code;

        HttpError(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
