package com.neusoft.activitynotice;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 单用户自动恢复用凭据。按需求保存账号密码，不做额外安全处理。
 */
public class CredentialStore {
    private static final String PREF = "auth_credentials";
    private static final String KEY_USERNAME = "username";
    private static final String KEY_PASSWORD = "password";
    private static final String KEY_TENANT_NAME = "tenant_name";
    private static final String KEY_TENANT_ID = "tenant_id";

    private final SharedPreferences prefs;

    public CredentialStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public void save(String username, String password, String tenantName, String tenantId) {
        prefs.edit()
                .putString(KEY_USERNAME, username == null ? "" : username)
                .putString(KEY_PASSWORD, password == null ? "" : password)
                .putString(KEY_TENANT_NAME, tenantName == null ? "" : tenantName)
                .putString(KEY_TENANT_ID, tenantId == null ? "" : tenantId)
                .apply();
    }

    public String getUsername() {
        return prefs.getString(KEY_USERNAME, "");
    }

    public String getPassword() {
        return prefs.getString(KEY_PASSWORD, "");
    }

    public String getTenantName() {
        return prefs.getString(KEY_TENANT_NAME, "");
    }

    public String getTenantId() {
        return prefs.getString(KEY_TENANT_ID, "");
    }

    public boolean hasCredentials() {
        return !getUsername().isEmpty() && !getPassword().isEmpty();
    }

    public void clear() {
        prefs.edit().clear().apply();
    }
}
