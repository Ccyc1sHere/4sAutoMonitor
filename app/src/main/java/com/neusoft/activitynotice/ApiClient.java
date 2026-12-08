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

/**
 * 平台 HTTP 基础客户端。所有请求统一 15 秒超时，返回原始响应和解析后的 JSON。
 */
public final class ApiClient {
    public static final String BASE = "https://study.nsu.edu.cn";
    public static final String API = BASE + "/web-api";
    public static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";

    private ApiClient() {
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
        Response result = new Response();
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
            if ("POST".equals(method)) {
                conn.setRequestProperty("Content-Type", "application/json");
            }
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(bytes.length);
                OutputStream os = conn.getOutputStream();
                os.write(bytes);
                os.close();
            }

            result.httpCode = conn.getResponseCode();
            InputStream input = result.httpCode >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (input != null) {
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(input, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();
                result.body = sb.toString();
            }
            if (!result.body.isEmpty()) {
                try {
                    result.json = new JSONObject(result.body);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            result.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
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
