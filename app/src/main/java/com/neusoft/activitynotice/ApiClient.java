package com.neusoft.activitynotice;

import android.net.Uri;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 平台 HTTP 基础客户端。所有请求统一 15 秒超时，返回原始响应和解析后的 JSON。
 */
public final class ApiClient {
    public static final String BASE = "https://study.nsu.edu.cn";
    public static final String API = BASE + "/web-api";
    public static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";

    private static final String API_SERVER_TIME = API + "/infra/common/current-date-time";
    private static final Object TIME_LOCK = new Object();
    private static Long sTimeOffsetMs = null;

    private ApiClient() {
    }

    /** 同步平台服务器时间（/infra/common/current-date-time 返回可能是 encrypt=1 的加密时间戳）。 */
    private static Long syncServerTime(String tenantId, boolean force) {
        synchronized (TIME_LOCK) {
            if (!force && sTimeOffsetMs != null) return sTimeOffsetMs;
            HttpURLConnection conn = null;
            try {
                long t0 = System.currentTimeMillis();
                URL url = new URL(API_SERVER_TIME + "?_=" + t0);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setUseCaches(false);
                conn.setRequestProperty("Accept", "application/json, text/plain, */*");
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Cache-Control", "no-cache");
                if (tenantId != null && !tenantId.isEmpty()) {
                    conn.setRequestProperty("tenant-id", tenantId);
                }
                String body = readBody(conn);
                long t1 = System.currentTimeMillis();
                JSONObject js = new JSONObject(body);
                String code = js.has("code") ? js.optString("code", "") : js.optString("repCode", "");
                if (!("200".equals(code) || "0".equals(code) || "0000".equals(code))) {
                    return sTimeOffsetMs;
                }
                Object data = js.opt("data");
                String text;
                if (js.optInt("encrypt", 0) == 1 && data instanceof String) {
                    text = CryptoUtils.decryptTimestamp((String) data);
                } else {
                    text = data == null ? "" : String.valueOf(data).trim();
                }
                if (text == null || text.length() != 13 || !text.matches("\\d{13}")) {
                    return sTimeOffsetMs;
                }
                long serverMs = Long.parseLong(text);
                sTimeOffsetMs = Math.round(serverMs - (t0 + t1) / 2.0);
                return sTimeOffsetMs;
            } catch (Exception ignored) {
                return sTimeOffsetMs;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
    }

    private static String timestampHeader(String tenantId, boolean force) {
        Long offset = syncServerTime(tenantId, force);
        if (offset == null) return "";
        try {
            return CryptoUtils.encryptTimestamp(System.currentTimeMillis() + offset);
        } catch (Exception e) {
            return "";
        }
    }

    private static String readBody(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        InputStream input = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (input == null) return "";
        BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();
        return sb.toString();
    }

    public static class Response {
        public int httpCode;
        public String body = "";
        public JSONObject json;
        public String error;

        public boolean isOk() {
            return error == null && httpCode >= 200 && httpCode < 300 && json != null;
        }
    }

    public static Response get(String url, String token, String tenantId) {
        return request("GET", url, token, tenantId, null);
    }

    public static Response post(String url, String token, String tenantId, JSONObject body) {
        return request("POST", url, token, tenantId, body);
    }

    private static Response request(String method, String url, String token,
                                    String tenantId, JSONObject body) {
        byte[] bodyBytes = body == null ? null
                : body.toString().getBytes(StandardCharsets.UTF_8);
        boolean loginUrl = url.contains("/system/auth/login")
                || url.contains("/system/auth/sms-login");
        Response result = new Response();
        for (int attempt = 0; attempt < 2; attempt++) {
            result = new Response();
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod(method);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                conn.setUseCaches(false);
                conn.setRequestProperty("Accept", "application/json, text/plain, */*");
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Referer", BASE + "/qualityActive/activeSquareIndex");
                if (token != null && !token.isEmpty()) {
                    conn.setRequestProperty("authorization", "Bearer " + token);
                }
                if (tenantId != null && !tenantId.isEmpty()) {
                    conn.setRequestProperty("tenant-id", tenantId);
                }
                String ts = timestampHeader(tenantId, loginUrl && attempt == 0);
                if (ts != null && !ts.isEmpty()) {
                    conn.setRequestProperty("X-Encrypted-Timestamp", ts);
                }
                if ("POST".equals(method)) {
                    conn.setRequestProperty("Content-Type", "application/json");
                }
                if (bodyBytes != null) {
                    conn.setDoOutput(true);
                    conn.setFixedLengthStreamingMode(bodyBytes.length);
                    OutputStream os = conn.getOutputStream();
                    os.write(bodyBytes);
                    os.close();
                }
                result.httpCode = conn.getResponseCode();
                result.body = readBody(conn);
                if (!result.body.isEmpty()) {
                    try {
                        result.json = new JSONObject(result.body);
                    } catch (Exception ignored) {
                    }
                }
                if (result.json != null && result.json.optInt("code", 0) == 1000001006
                        && attempt == 0) {
                    syncServerTime(tenantId, true);
                    continue;
                }
            } catch (Exception e) {
                result.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            } finally {
                if (conn != null) conn.disconnect();
            }
            break;
        }
        return result;
    }

    public static boolean isSessionExpired(JSONObject json) {
        if (json == null) return false;
        int code = json.optInt("code", 0);
        return code == 401 || code == 302 || code == -1;
    }

    public static int code(JSONObject json) {
        return json == null ? -1 : json.optInt("code", -1);
    }

    public static String message(JSONObject json, String fallback) {
        if (json == null) return fallback;
        String msg = json.optString("msg", "");
        return msg.isEmpty() ? fallback : msg;
    }

    public static String imageUrl(String eid) {
        if (eid == null || eid.isEmpty()) return "";
        if (eid.startsWith("http://") || eid.startsWith("https://")) return eid;
        return BASE + "/content/v2/s3/getObjectIO?eid=" + Uri.encode(eid) + "&source=NEUNSE";
    }

    public static String fileUrl(String fileId) {
        return imageUrl(fileId);
    }
}
