package com.neusoft.activitynotice;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 应用设置管理器
 */
public class PrefsManager {
    private static final String PREF_NAME = "app_prefs";
    private static final String KEY_MONITOR_ENABLED = "monitor_enabled";
    private static final String KEY_SCAN_INTERVAL = "scan_interval";
    private static final String KEY_START_HOUR = "start_hour";
    private static final String KEY_END_HOUR = "end_hour";
    private static final String KEY_NOTIFY_NEW = "notify_new";
    private static final String KEY_NOTIFY_STATUS = "notify_status";
    private static final String KEY_NOTIFY_DEADLINE = "notify_deadline";
    private static final String KEY_NOTIFY_ERROR = "notify_error";
    private static final String KEY_LAST_SCAN_SUCCESS = "last_scan_success";
    private static final String KEY_FAIL_COUNT = "fail_count";
    private static final String KEY_KNOWN_IDS = "known_ids";
    private static final String KEY_KNOWN_STATUSES = "known_statuses";
    private static final String KEY_NOTIF_COUNT = "notif_count";
    private static final String KEY_BATTERY_GUIDED = "battery_guided";
    private static final String KEY_AUTH_STATE = "auth_state";
    private static final String KEY_AUTH_EXPIRED_AT = "auth_expired_at";
    private static final String KEY_KICK_COUNT = "kick_count";
    private static final String KEY_LAST_KICK_AT = "last_kick_at";
    private static final String KEY_MONITOR_PAUSED_AUTH = "monitor_paused_auth";
    private static final String KEY_NEEDS_RESUME_ON_OPEN = "needs_resume_on_open";
    private static final String KEY_RECOVERY_FAIL_COUNT = "recovery_fail_count";
    private static final String KEY_LOW_POWER_MODE = "low_power_mode";
    private static final String KEY_EXACT_ALARM = "exact_alarm";
    private static final String KEY_SCAN_WAKELOCK = "scan_wakelock";
    private static final String KEY_IMAGE_AUTO_LOAD = "image_auto_load";
    private static final String KEY_AUTO_REFRESH = "auto_refresh";
    private static final String KEY_PENDING_UPDATE_PATH = "pending_update_path";
    private static final String KEY_SORT_PRIMARY = "sort_primary";
    private static final String KEY_SORT_SECONDARY = "sort_secondary";
    private static final String KEY_DETAIL_CACHE = "detail_cache";
    private static final String KEY_ENRICH_DETAIL = "enrich_detail";

    /** 排序方式：活动开始时间（早→晚） */
    public static final int SORT_ACTIVITY_ASC = 0;
    /** 排序方式：活动开始时间（晚→早） */
    public static final int SORT_ACTIVITY_DESC = 1;
    /** 排序方式：发布时间（新→旧） */
    public static final int SORT_PUBLISH_DESC = 2;
    /** 排序方式：发布时间（旧→新） */
    public static final int SORT_PUBLISH_ASC = 3;

    private final SharedPreferences prefs;

    public PrefsManager(Context context) {
        prefs = context.getApplicationContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public boolean isMonitorEnabled() {
        return prefs.getBoolean(KEY_MONITOR_ENABLED, true);
    }
    public void setMonitorEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_MONITOR_ENABLED, v).apply();
    }

    /** 扫描间隔（分钟），默认 30 */
    public int getScanInterval() {
        return prefs.getInt(KEY_SCAN_INTERVAL, 30);
    }
    public void setScanInterval(int v) {
        prefs.edit().putInt(KEY_SCAN_INTERVAL, v).apply();
    }

    public int getStartHour() {
        return prefs.getInt(KEY_START_HOUR, 8);
    }
    public void setStartHour(int v) {
        prefs.edit().putInt(KEY_START_HOUR, v).apply();
    }

    public int getEndHour() {
        return prefs.getInt(KEY_END_HOUR, 21);
    }
    public void setEndHour(int v) {
        prefs.edit().putInt(KEY_END_HOUR, v).apply();
    }

    public boolean notifyNew() { return prefs.getBoolean(KEY_NOTIFY_NEW, true); }
    public boolean notifyStatus() { return prefs.getBoolean(KEY_NOTIFY_STATUS, true); }
    public boolean notifyDeadline() { return prefs.getBoolean(KEY_NOTIFY_DEADLINE, true); }
    public boolean notifyError() { return prefs.getBoolean(KEY_NOTIFY_ERROR, true); }
    public void setNotify(String key, boolean v) { prefs.edit().putBoolean(key, v).apply(); }
    public static String keyNotifyNew() { return KEY_NOTIFY_NEW; }
    public static String keyNotifyStatus() { return KEY_NOTIFY_STATUS; }
    public static String keyNotifyDeadline() { return KEY_NOTIFY_DEADLINE; }
    public static String keyNotifyError() { return KEY_NOTIFY_ERROR; }

    public long getLastScanSuccess() { return prefs.getLong(KEY_LAST_SCAN_SUCCESS, 0); }
    public void setLastScanSuccess(long t) {
        prefs.edit().putLong(KEY_LAST_SCAN_SUCCESS, t).putInt(KEY_FAIL_COUNT, 0).apply();
    }

    public int getFailCount() { return prefs.getInt(KEY_FAIL_COUNT, 0); }
    public void incrementFailCount() {
        prefs.edit().putInt(KEY_FAIL_COUNT, getFailCount() + 1).apply();
    }

    /** 已知活动 ID 集合（逗号分隔） */
    public String getKnownIds() { return prefs.getString(KEY_KNOWN_IDS, ""); }
    public void setKnownIds(String ids) { prefs.edit().putString(KEY_KNOWN_IDS, ids).apply(); }

    /** 已知活动状态（JSON：{infoId: status}） */
    public String getKnownStatuses() { return prefs.getString(KEY_KNOWN_STATUSES, ""); }
    public void setKnownStatuses(String value) {
        prefs.edit().putString(KEY_KNOWN_STATUSES, value).apply();
    }

    /** 离线缓存的活动列表 JSON */
    private static final String KEY_CACHE_JSON = "cache_activity_json";
    private static final String KEY_CACHE_TIME = "cache_time";
    public String getCacheJson() { return prefs.getString(KEY_CACHE_JSON, ""); }
    public long getCacheTime() { return prefs.getLong(KEY_CACHE_TIME, 0); }
    public void setCache(String json) {
        prefs.edit().putString(KEY_CACHE_JSON, json).putLong(KEY_CACHE_TIME, System.currentTimeMillis()).apply();
    }

    public int getNotifCount() { return prefs.getInt(KEY_NOTIF_COUNT, 0); }
    public void incrementNotifCount() { prefs.edit().putInt(KEY_NOTIF_COUNT, getNotifCount() + 1).apply(); }

    public boolean isBatteryGuided() { return prefs.getBoolean(KEY_BATTERY_GUIDED, false); }
    public void setBatteryGuided(boolean v) { prefs.edit().putBoolean(KEY_BATTERY_GUIDED, v).apply(); }

    public boolean isLowPowerMode() { return prefs.getBoolean(KEY_LOW_POWER_MODE, false); }
    public void setLowPowerMode(boolean v) { prefs.edit().putBoolean(KEY_LOW_POWER_MODE, v).apply(); }

    public boolean isExactAlarmEnabled() { return prefs.getBoolean(KEY_EXACT_ALARM, true); }
    public void setExactAlarmEnabled(boolean v) { prefs.edit().putBoolean(KEY_EXACT_ALARM, v).apply(); }

    public boolean isScanWakeLock() { return prefs.getBoolean(KEY_SCAN_WAKELOCK, true); }
    public void setScanWakeLock(boolean v) { prefs.edit().putBoolean(KEY_SCAN_WAKELOCK, v).apply(); }

    public boolean isImageAutoLoad() { return prefs.getBoolean(KEY_IMAGE_AUTO_LOAD, true); }
    public void setImageAutoLoad(boolean v) { prefs.edit().putBoolean(KEY_IMAGE_AUTO_LOAD, v).apply(); }

    public boolean isAutoRefreshOnOpen() { return prefs.getBoolean(KEY_AUTO_REFRESH, true); }
    public void setAutoRefreshOnOpen(boolean v) { prefs.edit().putBoolean(KEY_AUTO_REFRESH, v).apply(); }

    public String getPendingUpdatePath() { return prefs.getString(KEY_PENDING_UPDATE_PATH, ""); }
    public void setPendingUpdatePath(String path) {
        prefs.edit().putString(KEY_PENDING_UPDATE_PATH, path == null ? "" : path).apply();
    }

    /** 主排序方式，默认按活动开始时间从早到晚 */
    public int getSortPrimary() { return prefs.getInt(KEY_SORT_PRIMARY, SORT_ACTIVITY_ASC); }
    public void setSortPrimary(int value) { prefs.edit().putInt(KEY_SORT_PRIMARY, value).apply(); }

    /** 次排序方式，默认按发布时间从新到旧 */
    public int getSortSecondary() { return prefs.getInt(KEY_SORT_SECONDARY, SORT_PUBLISH_DESC); }
    public void setSortSecondary(int value) { prefs.edit().putInt(KEY_SORT_SECONDARY, value).apply(); }

    /** 活动详情缓存（活动时间/签到/学分/地点），JSON */
    public String getDetailCache() { return prefs.getString(KEY_DETAIL_CACHE, ""); }
    public void setDetailCache(String value) {
        prefs.edit().putString(KEY_DETAIL_CACHE, value == null ? "" : value).apply();
    }

    /** 是否在列表中补全活动详情（会额外请求详情接口） */
    public boolean isEnrichDetailEnabled() { return prefs.getBoolean(KEY_ENRICH_DETAIL, true); }
    public void setEnrichDetailEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_ENRICH_DETAIL, v).apply();
    }

    public String getAuthState() { return prefs.getString(KEY_AUTH_STATE, "valid"); }
    public void setAuthState(String state) { prefs.edit().putString(KEY_AUTH_STATE, state).apply(); }

    public long getAuthExpiredAt() { return prefs.getLong(KEY_AUTH_EXPIRED_AT, 0); }
    public void setAuthExpiredAt(long t) { prefs.edit().putLong(KEY_AUTH_EXPIRED_AT, t).apply(); }

    public int getKickCount() { return prefs.getInt(KEY_KICK_COUNT, 0); }
    public void setKickCount(int count) { prefs.edit().putInt(KEY_KICK_COUNT, count).apply(); }

    public long getLastKickAt() { return prefs.getLong(KEY_LAST_KICK_AT, 0); }
    public void setLastKickAt(long t) { prefs.edit().putLong(KEY_LAST_KICK_AT, t).apply(); }

    public boolean isMonitorPausedByAuth() {
        return prefs.getBoolean(KEY_MONITOR_PAUSED_AUTH, false);
    }
    public void setMonitorPausedByAuth(boolean paused) {
        prefs.edit().putBoolean(KEY_MONITOR_PAUSED_AUTH, paused).apply();
    }

    public boolean isNeedsResumeOnOpen() {
        return prefs.getBoolean(KEY_NEEDS_RESUME_ON_OPEN, false);
    }
    public void setNeedsResumeOnOpen(boolean value) {
        prefs.edit().putBoolean(KEY_NEEDS_RESUME_ON_OPEN, value).apply();
    }

    public int getRecoveryFailCount() { return prefs.getInt(KEY_RECOVERY_FAIL_COUNT, 0); }
    public void setRecoveryFailCount(int count) {
        prefs.edit().putInt(KEY_RECOVERY_FAIL_COUNT, count).apply();
    }

    public void resetRecoveryState() {
        prefs.edit()
                .putString(KEY_AUTH_STATE, "valid")
                .putLong(KEY_AUTH_EXPIRED_AT, 0)
                .putInt(KEY_KICK_COUNT, 0)
                .putLong(KEY_LAST_KICK_AT, 0)
                .putBoolean(KEY_MONITOR_PAUSED_AUTH, false)
                .putBoolean(KEY_NEEDS_RESUME_ON_OPEN, false)
                .putInt(KEY_RECOVERY_FAIL_COUNT, 0)
                .apply();
    }

    // ------------------------------------------------------------ 签到助手 / 自动签到
    public String getSigninCollegeCode() {
        return prefs.getString("signin_college_code", "1891357079404257281");
    }
    public void setSigninCollegeCode(String v) {
        prefs.edit().putString("signin_college_code", v == null ? "" : v.trim()).apply();
    }
    public String getSigninSignCodeTpl() {
        return prefs.getString("signin_sign_code_tpl", "{infoId}{collegeCode}1");
    }
    public void setSigninSignCodeTpl(String v) {
        prefs.edit().putString("signin_sign_code_tpl", v == null ? "" : v.trim()).apply();
    }
    /** 自动签到默认关闭。 */
    public boolean isAutoSigninEnabled() {
        return prefs.getBoolean("auto_signin_enabled", false);
    }
    public void setAutoSigninEnabled(boolean v) {
        prefs.edit().putBoolean("auto_signin_enabled", v).apply();
    }
    public String getAutoSigninAccount() {
        return prefs.getString("auto_signin_account", "26010420413");
    }
    public void setAutoSigninAccount(String v) {
        prefs.edit().putString("auto_signin_account", v == null ? "" : v.trim()).apply();
    }
    public String getAutoSigninPassword() {
        return prefs.getString("auto_signin_password", "MWF68pil##");
    }
    public void setAutoSigninPassword(String v) {
        prefs.edit().putString("auto_signin_password", v == null ? "" : v).apply();
    }
    public int getSigninWatchPeriodSec() {
        return Math.max(45, prefs.getInt("signin_watch_period_sec", 60));
    }
    public void setSigninWatchPeriodSec(int v) {
        prefs.edit().putInt("signin_watch_period_sec", Math.max(45, Math.min(600, v))).apply();
    }
}
