package com.neusoft.activitynotice;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 我的成就数据仓库。
 * 汇总：GET /activities/creditApplication/summary
 * 明细：GET /activities/creditApplication/getDetailList?activityName=&type=
 */
public class AchievementRepository {
    private static final String API_SUMMARY = ApiClient.API + "/activities/creditApplication/summary";
    private static final String API_DETAILS = ApiClient.API + "/activities/creditApplication/getDetailList";

    private final SessionManager session;
    private final AuthRepository auth;
    private final SessionRecoveryManager recovery;

    public AchievementRepository(Context context) {
        Context app = context.getApplicationContext();
        this.session = new SessionManager(app);
        this.auth = new AuthRepository(app);
        this.recovery = SessionRecoveryManager.get(app);
    }

    public static class Summary {
        public int total;
        public int signUp;
        public int toBeStarted;
        public int onGoing;
        public int toBeCompleted;
        public int completed;
        public double credit;
        public int award;
    }

    public static class Detail {
        public String activityName = "";
        public String type = "";
        public String registerTime = "";
        public String status = "";
        public String statusLabel = "--";
        public String configName = "";
        public String credit = "";
    }

    public static class Result {
        public Summary summary;
        public List<Detail> details = new ArrayList<>();
        public String error = "";
        public boolean sessionExpired;
    }

    public Result loadAll() {
        Result result = new Result();
        JSONObject summaryJson = authGet(API_SUMMARY);
        if (summaryJson == null) {
            result.error = recovery.isPaused() ? "登录已失效，请重新登录" : "成就数据加载失败";
            result.sessionExpired = recovery.isPaused();
            return result;
        }
        int code = ApiClient.code(summaryJson);
        if (code == 401 || code == 302) {
            recovery.onAuthExpired();
            result.error = "登录已失效，请重新登录";
            result.sessionExpired = true;
            return result;
        }
        if (code != 0 && code != 200) {
            result.error = ApiClient.message(summaryJson, "成就汇总加载失败");
            return result;
        }
        result.summary = parseSummary(summaryJson.optJSONObject("data"));

        JSONObject detailJson = authGet(API_DETAILS + "?activityName=&type=");
        if (detailJson == null) {
            result.error = recovery.isPaused() ? "登录已失效，请重新登录" : "成就明细加载失败";
            result.sessionExpired = recovery.isPaused();
            return result;
        }
        int dcode = ApiClient.code(detailJson);
        if (dcode == 401 || dcode == 302) {
            recovery.onAuthExpired();
            result.error = "登录已失效，请重新登录";
            result.sessionExpired = true;
            return result;
        }
        if (dcode == 0 || dcode == 200) {
            result.details = parseDetails(detailJson);
        } else if (result.error.isEmpty()) {
            result.error = ApiClient.message(detailJson, "成就明细加载失败");
        }
        return result;
    }

    private static Summary parseSummary(JSONObject data) {
        Summary s = new Summary();
        if (data == null) return s;
        s.total = data.optInt("total", 0);
        s.signUp = data.optInt("signUp", 0);
        s.toBeStarted = data.optInt("toBeStarted", 0);
        s.onGoing = data.optInt("onGoing", 0);
        s.toBeCompleted = data.optInt("toBeCompleted", 0);
        s.completed = data.optInt("completed", 0);
        s.award = data.optInt("award", 0);
        s.credit = parseDouble(data.optString("credit", data.optString("creditValue", "0")));
        return s;
    }

    private static List<Detail> parseDetails(JSONObject json) {
        List<Detail> list = new ArrayList<>();
        JSONArray arr = json.optJSONArray("data");
        if (arr == null) {
            JSONObject data = json.optJSONObject("data");
            if (data != null) {
                arr = data.optJSONArray("list");
                if (arr == null) arr = data.optJSONArray("records");
                if (arr == null) arr = data.optJSONArray("rows");
            }
        }
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Detail d = new Detail();
            d.activityName = o.optString("activityName", "");
            d.type = o.optString("type", "0");
            d.registerTime = formatTime(o.opt("registerTime"));
            d.status = o.optString("status", "");
            d.statusLabel = statusLabel(d.type, d.status);
            d.configName = o.optString("configName", "");
            d.credit = o.optString("credit", "");
            list.add(d);
        }
        return list;
    }

    public static String statusLabel(String type, String status) {
        if ("1".equals(type)) return "--";
        if (status == null || status.isEmpty()) return "--";
        switch (status) {
            case "3": return "报名中";
            case "4": return "待开始";
            case "5": return "进行中";
            case "6": return "待完结";
            case "7": return "已完结";
            default: return "--";
        }
    }

    private static double parseDouble(String text) {
        try {
            return Double.parseDouble(text == null ? "0" : text.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static String formatTime(Object value) {
        if (value == null) return "--";
        try {
            if (value instanceof Number) {
                long ts = ((Number) value).longValue();
                if (ts < 100000000000L) ts *= 1000L;
                return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(ts));
            }
            String s = String.valueOf(value).trim();
            if (s.isEmpty() || "null".equals(s)) return "--";
            if (s.matches("\\d{10,13}")) {
                long ts = Long.parseLong(s);
                if (ts < 100000000000L) ts *= 1000L;
                return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(ts));
            }
            return s;
        } catch (Exception e) {
            return "--";
        }
    }

    private JSONObject authGet(String url) {
        String token = session.getAccessToken();
        if (token.isEmpty()) {
            recovery.onAuthExpired();
            return null;
        }
        ApiClient.Response response = ApiClient.get(url, token, session.getTenantId());
        JSONObject json = response.json;
        if (json != null && ApiClient.isSessionExpired(json)) {
            if (auth.refreshToken()) {
                response = ApiClient.get(url, session.getAccessToken(), session.getTenantId());
                json = response.json;
            }
        }
        if (json != null && ApiClient.isSessionExpired(json)) {
            recovery.onAuthExpired();
            return null;
        }
        if (json == null && response.httpCode == 401) {
            recovery.onAuthExpired();
        }
        return json;
    }
}
