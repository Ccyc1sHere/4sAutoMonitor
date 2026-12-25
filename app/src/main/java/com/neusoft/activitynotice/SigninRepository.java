package com.neusoft.activitynotice;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 签到助手数据层（由 4sAutoDetect 移植，对齐 PC 端低请求调度与语义错误判断）。
 */
public class SigninRepository {
    public static final String API_SIN_TIME = ApiClient.API + "/activities/info/getSinTime";
    public static final String API_MEMBER_INFO = ApiClient.API + "/activities/register_info/memberInfo";
    public static final String API_SIGN_OR_OUT = ApiClient.API + "/activities/register_info/signOrOut";
    public static final String PAGE_SIGN_IN = ApiClient.BASE + "/qualityActive/activeSignIn";
    public static final String DEFAULT_COLLEGE_CODE = "1891357079404257281";
    public static final String DEFAULT_SIGN_CODE_TPL = "{infoId}{collegeCode}1";

    private final Context app;
    private final SessionManager session;
    private final AuthRepository auth;
    private final SessionRecoveryManager recovery;
    private final PrefsManager prefs;

    public SigninRepository(Context context) {
        this.app = context.getApplicationContext();
        this.session = new SessionManager(app);
        this.auth = new AuthRepository(app);
        this.recovery = SessionRecoveryManager.get(app);
        this.prefs = new PrefsManager(app);
    }

    public static class SignRec {
        public String infoId = "";
        public String activityName = "";
        public String activityPlace = "";
        public String sponsorName = "";
        public long activityStartTime;
        public long activityEndTime;
        public long signInStartTime;
        public long signInEndTime;
        public String link = "";
        public String inSigninTime = "";
        public boolean inSignin;

        public boolean inWindow(long now) {
            return signInStartTime > 0 && signInEndTime > 0 && signInStartTime < now && now < signInEndTime;
        }
    }

    public static class LookupResult {
        public boolean ok;
        public boolean found;
        public SignRec rec;
        public String message = "";
    }

    public static class AutoResult {
        public boolean ok;
        public int code;
        public int http;
        public String message = "";
        public boolean retryable;
    }

    public static class ScanResult {
        public long scannedAtMs;
        public List<SignRec> activities = new ArrayList<>();
        public List<SignRec> inTime = new ArrayList<>();
        public List<SignRec> upcoming = new ArrayList<>();
        public int total;
        public int completed;
        public int valid;
        public int errors;
        public boolean aborted;
        public double elapsedSec;
    }

    public static String normalizeId(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (!s.matches("\\d{1,4}")) return "";
        return String.format(Locale.US, "%04d", Integer.parseInt(s));
    }

    public String collegeCode() {
        return prefs.getSigninCollegeCode();
    }

    public String signCodeTpl() {
        return prefs.getSigninSignCodeTpl();
    }

    public static String buildLink(String infoId, String collegeCode, String tpl) {
        String code;
        try {
            code = tpl.replace("{infoId}", infoId).replace("{collegeCode}", collegeCode);
        } catch (Exception e) {
            code = infoId + collegeCode + "1";
        }
        return PAGE_SIGN_IN + "?infoId=" + infoId + "&collegeCode=" + Uri.encode(collegeCode)
                + "&signCode=" + Uri.encode(code);
    }

    private SignRec parseRec(String infoId, JSONObject data, String college, String tpl) {
        SignRec rec = new SignRec();
        rec.infoId = infoId;
        rec.activityName = data.optString("activityName", "");
        rec.activityPlace = data.optString("activityPlace", "");
        rec.sponsorName = data.optString("sponsorName", "");
        rec.activityStartTime = data.optLong("activityStartTime", 0);
        rec.activityEndTime = data.optLong("activityEndTime", 0);
        rec.signInStartTime = data.optLong("signInStartTime", 0);
        rec.signInEndTime = data.optLong("signInEndTime", 0);
        rec.link = buildLink(infoId, college, tpl);
        rec.inSignin = rec.inWindow(System.currentTimeMillis());
        return rec;
    }

    private Object[] fetchRaw(String infoId, int retries) {
        String url = API_SIN_TIME + "?infoId=" + Uri.encode(infoId);
        String lastErr = "";
        for (int attempt = 0; attempt <= retries; attempt++) {
            try {
                ApiClient.Response r = ApiClient.get(url, null, null);
                if (r.json == null) {
                    lastErr = r.error == null ? "网络异常" : r.error;
                } else {
                    int code = ApiClient.code(r.json);
                    JSONObject data = r.json.optJSONObject("data");
                    if (code == 0 && data != null) {
                        return new Object[]{true, parseRec(infoId, data, collegeCode(), signCodeTpl()), ""};
                    }
                    if (data == null && (code == 500 || code == 404)) {
                        return new Object[]{false, null, ""};
                    }
                    lastErr = ApiClient.message(r.json, "code=" + code);
                    if (code == 1000001006 && attempt < retries) continue;
                }
            } catch (Exception e) {
                lastErr = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            if (attempt < retries) {
                try { Thread.sleep(400L * (attempt + 1)); } catch (InterruptedException ignored) { break; }
            }
        }
        return new Object[]{false, null, lastErr.isEmpty() ? "查询失败" : lastErr};
    }

    public SignRec fetchSignRec(String rawId) {
        String iid = normalizeId(rawId);
        if (iid.isEmpty()) return null;
        Object[] r = fetchRaw(iid, 1);
        if (Boolean.TRUE.equals(r[0])) return (SignRec) r[1];
        return null;
    }

    public LookupResult lookup(String rawId) {
        LookupResult out = new LookupResult();
        String iid = normalizeId(rawId);
        if (iid.isEmpty()) {
            out.message = "infoId 必须是 0~9999 的数字";
            return out;
        }
        Object[] r = fetchRaw(iid, 1);
        if (Boolean.TRUE.equals(r[0])) {
            out.ok = true;
            out.found = true;
            out.rec = (SignRec) r[1];
            return out;
        }
        String err = String.valueOf(r[2] == null ? "" : r[2]);
        if (err.isEmpty()) {
            out.ok = true;
            out.found = false;
            out.message = "活动不存在";
        } else {
            out.ok = false;
            out.found = false;
            out.message = "查询失败：" + err;
        }
        return out;
    }

    /** 并发查询若干已报名活动（最多 3 并发）。 */
    public Map<String, SignRec> fetchMany(List<String> rawIds) {
        Map<String, SignRec> out = new HashMap<>();
        List<String> ids = new ArrayList<>();
        for (String raw : rawIds) {
            String iid = normalizeId(raw);
            if (!iid.isEmpty() && !ids.contains(iid)) ids.add(iid);
        }
        if (ids.isEmpty()) return out;
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(3, ids.size()));
        try {
            List<Future<Object[]>> futures = new ArrayList<>();
            for (final String iid : ids) {
                futures.add(pool.submit(() -> {
                    Object[] r = fetchRaw(iid, 0);
                    return new Object[]{iid, r};
                }));
            }
            long deadline = System.currentTimeMillis() + 25000;
            for (Future<Object[]> f : futures) {
                try {
                    long remain = Math.max(1, deadline - System.currentTimeMillis());
                    Object[] wrap = f.get(remain, TimeUnit.MILLISECONDS);
                    String iid = (String) wrap[0];
                    Object[] r = (Object[]) wrap[1];
                    if (Boolean.TRUE.equals(r[0])) out.put(iid, (SignRec) r[1]);
                } catch (Exception ignored) {
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    public Boolean fetchMemberSigned(String infoId, String registerId) {
        if (infoId == null || infoId.isEmpty() || registerId == null || registerId.isEmpty()) return null;
        String url = API_MEMBER_INFO + "?infoId=" + Uri.encode(infoId) + "&id=" + Uri.encode(registerId);
        JSONObject json = authGet(url);
        if (json == null) return null;
        int code = ApiClient.code(json);
        if (code != 0 && code != 200) return null;
        JSONObject data = json.optJSONObject("data");
        if (data == null) return null;
        Object v = data.opt("signInTime");
        boolean signed;
        if (v == null || v == JSONObject.NULL) signed = false;
        else if (v instanceof Number) signed = ((Number) v).longValue() > 0;
        else {
            String s = String.valueOf(v).trim().toLowerCase(Locale.ROOT);
            signed = !(s.isEmpty() || "0".equals(s) || "null".equals(s) || "none".equals(s)
                    || "-".equals(s) || "无".equals(s) || "暂无数据".equals(s));
        }
        return signed;
    }

    public AutoResult autoSignIn(String rawId, String account, String password) {
        AutoResult out = new AutoResult();
        String iid = normalizeId(rawId);
        if (iid.isEmpty()) {
            out.message = "infoId 无效";
            return out;
        }
        String college = collegeCode();
        String tpl = signCodeTpl();
        String signCode = tpl.replace("{infoId}", iid).replace("{collegeCode}", college);
        try {
            JSONObject payload = new JSONObject();
            payload.put("number", account == null ? "" : account.trim());
            payload.put("password", password == null ? "" : password);
            payload.put("signType", "1");
            payload.put("collegeCode", college);
            payload.put("activityInfoId", iid);
            payload.put("signCode", signCode);
            ApiClient.Response r = ApiClient.post(API_SIGN_OR_OUT,
                    session.getAccessToken(), session.getTenantId(), payload);
            if (r.json == null) {
                out.message = r.error == null ? "网络异常" : r.error;
                out.retryable = true;
                return out;
            }
            out.http = r.httpCode;
            out.code = ApiClient.code(r.json);
            String msg = r.json.optString("msg", r.json.optString("message", ""));
            boolean ok = r.httpCode < 400 && (out.code == 0 || out.code == 200);
            if (!ok && (msg.contains("已签到") || msg.contains("已经签到") || msg.contains("请勿重复")
                    || msg.contains("重复签到"))) {
                ok = true;
            }
            out.ok = ok;
            out.message = msg.isEmpty() ? (ok ? "签到成功" : "签到失败") : msg;
            if (!ok) {
                boolean semantic = msg.contains("密码") || msg.contains("学号") || msg.contains("账号")
                        || msg.contains("用户不存在") || msg.contains("活动不存在") || msg.contains("未报名")
                        || msg.contains("无权限") || msg.contains("不在签到") || msg.contains("验证码");
                out.retryable = !semantic && (out.http == 0 || out.http == 408 || out.http == 429
                        || out.http >= 500 || out.code == 429 || out.code >= 500);
            }
            return out;
        } catch (Exception e) {
            out.message = e.getMessage() == null ? "签到异常" : e.getMessage();
            out.retryable = true;
            return out;
        }
    }

    private JSONObject authGet(String url) {
        String token = session.getAccessToken();
        if (token == null || token.isEmpty()) return null;
        ApiClient.Response response = ApiClient.get(url, token, session.getTenantId());
        JSONObject json = response.json;
        if (json != null && ApiClient.isSessionExpired(json)) {
            if (auth.refreshToken()) {
                response = ApiClient.get(url, session.getAccessToken(), session.getTenantId());
                json = response.json;
            }
        }
        if (json == null) return null;
        return json;
    }

    // ------------------------------------------------------------ 全量扫描（手动触发，低并发 + 间隔）
    public interface ScanListener {
        void onProgress(int done, int total, int valid, int inTime, int errors, double elapsedSec);
        void onDone(ScanResult result);
    }

    public static class Scanner {
        private final SigninRepository repo;
        private final AtomicBoolean cancel = new AtomicBoolean(false);
        private volatile boolean running = false;

        public Scanner(SigninRepository repo) {
            this.repo = repo;
        }

        public boolean isRunning() { return running; }

        public void stop() { cancel.set(true); }

        public void start(int start, int end, ScanListener listener) {
            if (running) return;
            running = true;
            cancel.set(false);
            new Thread(() -> {
                ScanResult result = new ScanResult();
                long t0 = System.currentTimeMillis();
                int total = Math.max(0, end - start + 1);
                result.total = total;
                int done = 0, errors = 0, valid = 0;
                List<SignRec> activities = new ArrayList<>();
                ExecutorService pool = Executors.newFixedThreadPool(3);
                CompletionService<Object[]> cs = new ExecutorCompletionService<>(pool);
                for (int n = start; n <= end; n++) {
                    final String iid = String.format(Locale.US, "%04d", n);
                    cs.submit(() -> {
                        if (cancel.get()) return new Object[]{iid, null, ""};
                        try { Thread.sleep(300); } catch (InterruptedException ignored) {}
                        Object[] r = repo.fetchRaw(iid, 1);
                        return new Object[]{iid, r, ""};
                    });
                }
                try {
                    for (int i = 0; i < total; i++) {
                        if (cancel.get()) {
                            result.aborted = true;
                            break;
                        }
                        Object[] wrap;
                        try {
                            wrap = cs.take().get();
                        } catch (InterruptedException e) {
                            result.aborted = true;
                            break;
                        } catch (Exception e) {
                            done++;
                            errors++;
                            continue;
                        }
                        done++;
                        Object[] r = (Object[]) wrap[1];
                        if (r != null && Boolean.TRUE.equals(r[0])) {
                            SignRec rec = (SignRec) r[1];
                            rec.inSignin = rec.inWindow(System.currentTimeMillis());
                            activities.add(rec);
                            valid++;
                        } else if (r != null && r[2] != null && !String.valueOf(r[2]).isEmpty()) {
                            errors++;
                        }
                        if (done % 25 == 0 || done == total) {
                            double elapsed = (System.currentTimeMillis() - t0) / 1000.0;
                            int hits = 0;
                            for (SignRec a : activities) if (a.inWindow(System.currentTimeMillis())) hits++;
                            listener.onProgress(done, total, valid, hits, errors, elapsed);
                        }
                    }
                } finally {
                    pool.shutdownNow();
                }
                long now = System.currentTimeMillis();
                Collections.sort(activities, (a, b) -> a.infoId.compareTo(b.infoId));
                List<SignRec> hits = new ArrayList<>();
                List<SignRec> upcoming = new ArrayList<>();
                for (SignRec r : activities) {
                    r.inSignin = r.inWindow(now);
                    if (r.inSignin) hits.add(r);
                    else if (r.signInStartTime > now) upcoming.add(r);
                }
                Collections.sort(hits, (a, b) -> Long.compare(a.signInEndTime, b.signInEndTime));
                Collections.sort(upcoming, (a, b) -> Long.compare(a.signInStartTime, b.signInStartTime));
                result.activities = activities;
                result.inTime = hits;
                result.upcoming = upcoming;
                result.completed = done;
                result.valid = valid;
                result.errors = errors;
                result.elapsedSec = (System.currentTimeMillis() - t0) / 1000.0;
                result.scannedAtMs = now;
                running = false;
                listener.onDone(result);
            }, "SigninScan").start();
        }
    }
}
