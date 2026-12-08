package com.neusoft.activitynotice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/**
 * 会话管理器 - 基于 Bearer Token 的持久化（该平台实测认证方式）
 *
 * 实测发现：平台接口使用 authorization: Bearer {ACCESS_TOKEN} + tenant-id Header 认证，
 * token 存于 WebView 的 localStorage（ACCESS_TOKEN / REFRESH_TOKEN / TENANT_ID），
 * 而非 Cookie。x-encrypted-timestamp 经验证非必需。
 */
public class SessionManager {
    private static final String PREF_NAME = "session_prefs";
    private static final String KEY_ACCESS = "access_token";
    private static final String KEY_REFRESH = "refresh_token";
    private static final String KEY_TENANT = "tenant_id";
    private static final String KEY_TENANT_NAME = "tenant_name";
    private static final String KEY_USERNAME = "username";
    private static final String KEY_LOGGED_IN = "logged_in";
    private static final String KEY_LAST_VERIFY = "last_verify";

    private final SharedPreferences prefs;

    public SessionManager(Context context) {
        prefs = context.getApplicationContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    /**
     * 从 WebView 的 JS 结果中解析并保存 token
     * 兼容 evaluateJavascript 返回字符串（带外层引号转义）和返回对象两种情况
     */
    public boolean saveTokensFromJson(String json) {
        try {
            if (json == null || json.isEmpty() || "{}".equals(json) || "null".equals(json)) return false;
            JSONObject o = parseJsonObject(json);
            if (o == null) return false;
            String access = o.optString("access", "");
            String tenant = o.optString("tenant", "");
            if (access.isEmpty()) return false;
            prefs.edit()
                    .putString(KEY_ACCESS, access)
                    .putString(KEY_REFRESH, o.optString("refresh", ""))
                    .putString(KEY_TENANT, tenant)
                    .putString(KEY_USERNAME, o.optString("username", ""))
                    .putBoolean(KEY_LOGGED_IN, true)
                    .putLong(KEY_LAST_VERIFY, System.currentTimeMillis())
                    .apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public String getAccessToken() { return prefs.getString(KEY_ACCESS, ""); }
    public String getRefreshToken() { return prefs.getString(KEY_REFRESH, ""); }
    public String getTenantId() { return prefs.getString(KEY_TENANT, ""); }
    public String getTenantName() { return prefs.getString(KEY_TENANT_NAME, ""); }
    public String getUsername() { return prefs.getString(KEY_USERNAME, ""); }

    public void saveLogin(String access, String refresh, String tenantId,
                          String tenantName, String username) {
        prefs.edit()
                .putString(KEY_ACCESS, access == null ? "" : access)
                .putString(KEY_REFRESH, refresh == null ? "" : refresh)
                .putString(KEY_TENANT, tenantId == null ? "" : tenantId)
                .putString(KEY_TENANT_NAME, tenantName == null ? "" : tenantName)
                .putString(KEY_USERNAME, username == null ? "" : username)
                .putBoolean(KEY_LOGGED_IN, true)
                .putLong(KEY_LAST_VERIFY, System.currentTimeMillis())
                .apply();
    }

    public void setTenantName(String tenantName) {
        prefs.edit().putString(KEY_TENANT_NAME, tenantName == null ? "" : tenantName).apply();
    }

    /** 更新 access token（刷新后） */
    public void updateAccessToken(String access, String refresh) {
        SharedPreferences.Editor e = prefs.edit().putString(KEY_ACCESS, access);
        if (refresh != null && !refresh.isEmpty()) e.putString(KEY_REFRESH, refresh);
        e.putLong(KEY_LAST_VERIFY, System.currentTimeMillis()).apply();
    }

    public boolean isLoggedIn() {
        return prefs.getBoolean(KEY_LOGGED_IN, false)
                && !getAccessToken().isEmpty();
    }

    public void markSessionInvalid() {
        prefs.edit().putBoolean(KEY_LOGGED_IN, false).apply();
    }

    public void clearAll() {
        prefs.edit().clear().apply();
    }

    public void updateLastVerify() {
        prefs.edit().putLong(KEY_LAST_VERIFY, System.currentTimeMillis()).apply();
    }

    public long getLastVerify() {
        return prefs.getLong(KEY_LAST_VERIFY, 0);
    }

    /** 从任意格式的 JS 返回值中解析出 JSONObject（兼容带外层引号的字符串） */
    private JSONObject parseJsonObject(String json) {
        try {
            String s = json == null ? "" : json.trim();
            // 循环解包：evaluateJavascript 可能把字符串再包一层引号
            int guard = 0;
            while (guard++ < 3 && s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
                Object inner = new org.json.JSONTokener(s).nextValue();
                if (inner instanceof String) {
                    s = ((String) inner).trim();
                } else if (inner instanceof JSONObject) {
                    return (JSONObject) inner;
                } else {
                    break;
                }
            }
            if (s.isEmpty() || "null".equals(s)) return null;
            return new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }

    /** 提取 localStorage token 的 JS 代码（返回对象，避免字符串二次转义） */
    public static String getExtractTokensJs() {
        return "(function(){"
                + "function p(s){if(!s)return '';try{var o=JSON.parse(s);var v=o.v;"
                + "if(typeof v==='string'&&v.length>0&&v.charAt(0)==='\"'){try{v=JSON.parse(v);}catch(e){}}"
                + "return String(v||'');}catch(e){return String(s||'');}}"
                + "var r={"
                + "access:p(localStorage.getItem('ACCESS_TOKEN')),"
                + "refresh:p(localStorage.getItem('REFRESH_TOKEN')),"
                + "tenant:p(localStorage.getItem('TENANT_ID')),"
                + "username:p(localStorage.getItem('userName'))"
                + "};"
                + "return JSON.stringify(r);"
                + "})()";
    }
}
