package com.neusoft.activitynotice;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 手机端“签到助手”页面控制器：
 * - 快速检查已报名 / 全量扫描（手动，默认 3 并发 + 300ms 间隔）/ infoId 查询
 * - 六组优先级排序与默认展开规则，组内全部展开/收起，整组隐藏
 * - 已报名默认展开（V 形箭头显示 signCode 链接），未报名默认收起
 * - memberInfo 明确返回时才判定未签到，未知归入“其他/待确认”
 * - 自动签到默认关闭；开启后到点通知提醒并最多尝试 3 次，语义错误不重试
 */
public class SigninPageController {
    public interface Host {
        List<ActivityRepository.ActivityItem> getActivities();
        Map<String, SigninRepository.SignRec> getSigninMap();
        Map<String, Boolean> getMemberSigned();
        void onSigninDataChanged();
        void requestSigninRefresh(boolean force);
    }

    private static final String[] GROUP_ORDER = {"g1", "g2", "g3", "g4", "g5", "g6"};
    private static final String[][] GROUP_META = {
            {"g1", "已报名 · 尚未签到（签到进行中）", "1"},
            {"g2", "已报名 · 已签到", "1"},
            {"g3", "已报名 · 签到未到时间", "1"},
            {"g4", "已签到 · 活动已结束", "0"},
            {"g5", "未签到（签到已结束/无签到）", "0"},
            {"g6", "其他活动（未报名/状态待确认）", "0"},
    };

    private final Activity activity;
    private final Host host;
    private final SigninRepository repo;
    private final PrefsManager prefs;
    private final SessionManager session;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SharedPreferences autoPrefs;
    private final NotificationHelper notifier;

    private final EditText etLookup;
    private final EditText etSearch;
    private final ProgressBar progress;
    private final TextView tvStatus;
    private final LinearLayout results;
    private final Button btnQuick, btnScan, btnStop;

    private final Map<String, Boolean> expanded = new HashMap<>();
    private final Map<String, Boolean> groupCollapsed = new HashMap<>();
    private final List<Object[]> countdowns = new ArrayList<>();
    private final Set<String> autoRunning = new HashSet<>();

    private SigninRepository.Scanner scanner;
    private SigninRepository.ScanResult scanResult;
    private SigninRepository.LookupResult lookupResult;
    private String search = "";
    private int g6Limit = 20;
    private boolean active = false;
    private boolean quickBusy = false;
    private long lastRefreshAt = 0;

    public SigninPageController(Activity activity, View root, Host host) {
        this.activity = activity;
        this.host = host;
        this.repo = new SigninRepository(activity);
        this.prefs = new PrefsManager(activity);
        this.session = new SessionManager(activity);
        this.autoPrefs = activity.getSharedPreferences("signin_auto_state", Context.MODE_PRIVATE);
        this.notifier = new NotificationHelper(activity);

        etLookup = root.findViewById(R.id.etSigninLookup);
        etSearch = root.findViewById(R.id.etSigninSearch);
        progress = root.findViewById(R.id.signinProgress);
        tvStatus = root.findViewById(R.id.tvSigninStatus);
        results = root.findViewById(R.id.signinResults);
        btnQuick = root.findViewById(R.id.btnSigninQuick);
        btnScan = root.findViewById(R.id.btnSigninScan);
        btnStop = root.findViewById(R.id.btnSigninStop);

        btnQuick.setOnClickListener(v -> quickCheck());
        btnScan.setOnClickListener(v -> confirmScan());
        btnStop.setOnClickListener(v -> { if (scanner != null) scanner.stop(); setStatus("正在停止扫描...", false); });
        root.findViewById(R.id.btnSigninLookup).setOnClickListener(v -> lookup());
        etSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                search = s == null ? "" : s.toString().trim();
                g6Limit = 20;
                render();
            }
        });
        handler.post(ticker);
    }

    public void setActive(boolean active) {
        this.active = active;
        if (active) render();
    }

    public void stop() {
        active = false;
        handler.removeCallbacks(ticker);
        if (scanner != null) scanner.stop();
    }

    public void onDataUpdated() {
        if (active) render();
    }

    public void quickCheck() {
        if (quickBusy) return;
        List<String> ids = new ArrayList<>();
        List<ActivityRepository.ActivityItem> regs = new ArrayList<>();
        for (ActivityRepository.ActivityItem it : host.getActivities()) {
            if ("1".equals(it.status) && !SigninRepository.normalizeId(it.id).isEmpty()) {
                ids.add(it.id);
                regs.add(it);
            }
        }
        if (ids.isEmpty()) {
            setStatus("没有已报名活动，请先登录并刷新活动列表", true);
            return;
        }
        quickBusy = true;
        btnQuick.setEnabled(false);
        setStatus("正在检查 " + ids.size() + " 个已报名活动的签到状态...", false);
        new Thread(() -> {
            Map<String, SigninRepository.SignRec> map = repo.fetchMany(ids);
            Map<String, Boolean> member = new HashMap<>();
            for (ActivityRepository.ActivityItem it : regs) {
                if (it.registerId == null || it.registerId.isEmpty()) continue;
                Boolean signed = repo.fetchMemberSigned(it.id, it.registerId);
                if (signed != null) member.put(it.id, signed);
            }
            lastRefreshAt = System.currentTimeMillis();
            runOnUi(() -> {
                quickBusy = false;
                btnQuick.setEnabled(true);
                if (!map.isEmpty()) {
                    host.getSigninMap().putAll(map);
                }
                host.getMemberSigned().putAll(member);
                int hits = 0;
                for (SigninRepository.SignRec rec : map.values()) if (rec.inWindow(System.currentTimeMillis())) hits++;
                setStatus("已检查 " + map.size() + " 个已报名活动 · 正在签到 " + hits + " 个", hits == 0);
                host.onSigninDataChanged();
                render();
            });
        }, "SigninQuick").start();
    }

    private void confirmScan() {
        if (scanner != null && scanner.isRunning()) return;
        new AlertDialog.Builder(activity)
                .setTitle("全量扫描")
                .setMessage("将手动扫描 infoId 0000~9999（共 10000 个），默认 3 并发、约 300ms 间隔，耗时较长并会持续请求平台接口。\n日常使用建议用“快速检查已报名”。确定继续？")
                .setNegativeButton("取消", null)
                .setPositiveButton("开始扫描", (d, w) -> startScan())
                .show();
    }

    private void startScan() {
        scanner = new SigninRepository.Scanner(repo);
        btnQuick.setEnabled(false);
        btnScan.setEnabled(false);
        btnStop.setEnabled(true);
        progress.setProgress(0);
        setStatus("正在扫描 0000 ~ 9999 ...", false);
        scanner.start(0, 9999, new SigninRepository.ScanListener() {
            @Override public void onProgress(int done, int total, int valid, int inTime, int errors, double elapsedSec) {
                runOnUi(() -> {
                    progress.setProgress((int) Math.min(100, done * 100L / Math.max(1, total)));
                    setStatus(done + "/" + total + " · 有效 " + valid + " · 签到中 " + inTime
                            + " · 失败 " + errors + " · " + String.format(Locale.CHINA, "%.1fs", elapsedSec), false);
                });
            }
            @Override public void onDone(SigninRepository.ScanResult result) {
                runOnUi(() -> {
                    scanResult = result;
                    g6Limit = 20;
                    btnQuick.setEnabled(true);
                    btnScan.setEnabled(true);
                    btnStop.setEnabled(false);
                    progress.setProgress(result.aborted ? progress.getProgress() : 100);
                    setStatus("扫描" + (result.aborted ? "已中止" : "完成") + "：有效 " + result.valid
                            + " · 正在签到 " + result.inTime.size() + " · 失败 " + result.errors
                            + " · 用时 " + String.format(Locale.CHINA, "%.1fs", result.elapsedSec), result.inTime.isEmpty());
                    render();
                });
            }
        });
    }

    private void lookup() {
        String raw = etLookup.getText() == null ? "" : etLookup.getText().toString().trim();
        if (SigninRepository.normalizeId(raw).isEmpty()) {
            setStatus("请输入 0~9999 的 infoId", true);
            return;
        }
        setStatus("正在查询 infoId " + raw + "...", false);
        new Thread(() -> {
            SigninRepository.LookupResult r = repo.lookup(raw);
            runOnUi(() -> {
                lookupResult = r;
                if (r.ok && r.found) {
                    setStatus("infoId " + r.rec.infoId + "：" + r.rec.activityName, false);
                } else {
                    setStatus(r.message, true);
                }
                render();
            });
        }, "SigninLookup").start();
    }

    private void setStatus(String text, boolean warn) {
        tvStatus.setText(text);
        tvStatus.setTextColor(warn ? Color.parseColor("#D68910") : Color.parseColor("#666666"));
    }

    private void runOnUi(Runnable r) {
        if (!activity.isFinishing()) handler.post(r);
    }

    // ------------------------------------------------------------ countdown + auto sign-in ticker
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            try {
                if (active) {
                    updateCountdowns();
                    checkAutoSignin();
                    long now = System.currentTimeMillis();
                    if (now - lastRefreshAt > 60000) {
                        lastRefreshAt = now;
                        host.requestSigninRefresh(false);
                    }
                }
            } catch (Throwable ignored) {
            }
            handler.postDelayed(this, 1000);
        }
    };

    private void updateCountdowns() {
        if (countdowns.isEmpty()) return;
        long now = System.currentTimeMillis();
        boolean transitioned = false;
        for (Object[] item : countdowns) {
            TextView tv = (TextView) item[0];
            long start = (Long) item[1];
            long end = (Long) item[2];
            if (now < start) {
                tv.setText("距离开始签到还有：" + fmtCountdown(start - now));
                tv.setTextColor(Color.parseColor("#D68910"));
            } else if (now < end) {
                tv.setText("签到进行中，请及时签到");
                tv.setTextColor(Color.parseColor("#16A085"));
                transitioned = true;
            } else {
                tv.setText("签到已结束");
                transitioned = true;
            }
        }
        if (transitioned) {
            countdowns.clear();
            render();
            host.onSigninDataChanged();
        }
    }

    private void checkAutoSignin() {
        if (!prefs.isAutoSigninEnabled() || !session.isLoggedIn()) return;
        long now = System.currentTimeMillis();
        Set<String> registered = new HashSet<>();
        for (ActivityRepository.ActivityItem it : host.getActivities()) {
            if ("1".equals(it.status)) registered.add(it.id);
        }
        for (String iid : registered) {
            SigninRepository.SignRec rec = host.getSigninMap().get(iid);
            if (rec == null || !rec.inWindow(now)) continue;
            String key = iid + ":" + rec.signInStartTime + ":" + rec.signInEndTime;
            String status = autoPrefs.getString("status_" + key, "");
            if ("success".equals(status) || "failed".equals(status) || autoRunning.contains(key)) continue;
            startAutoSignin(key, rec);
        }
    }

    private void startAutoSignin(String key, SigninRepository.SignRec rec) {
        autoRunning.add(key);
        boolean reminded = autoPrefs.getBoolean("reminded_" + key, false);
        if (!reminded) {
            autoPrefs.edit().putBoolean("reminded_" + key, true).apply();
            notifier.send(6100, NotificationHelper.CHANNEL_ALERT,
                    "签到开始提醒：" + rec.activityName,
                    "签到时间 " + fmtTime(rec.signInStartTime) + "，自动签到已启动（最多尝试 3 次）。", true);
        }
        autoPrefs.edit().putString("status_" + key, "pending").apply();
        String account = prefs.getAutoSigninAccount();
        String password = prefs.getAutoSigninPassword();
        new Thread(() -> {
            int attempts = 0;
            String lastErr = "未配置自动签到账号或密码";
            boolean ok = false;
            if (!account.isEmpty() && !password.isEmpty()) {
                while (attempts < 3) {
                    if (System.currentTimeMillis() >= rec.signInEndTime) {
                        lastErr = "签到时间已结束";
                        break;
                    }
                    attempts++;
                    SigninRepository.AutoResult r = repo.autoSignIn(rec.infoId, account, password);
                    if (r.ok) { ok = true; lastErr = r.message; break; }
                    lastErr = r.message;
                    if (!r.retryable) break;
                    if (attempts < 3) {
                        try { Thread.sleep(attempts == 1 ? 3000 : 6000); } catch (InterruptedException e) { break; }
                    }
                }
            }
            final int att = attempts;
            final boolean success = ok;
            final String msg = lastErr;
            autoPrefs.edit().putString("status_" + key, success ? "success" : "failed")
                    .putInt("attempts_" + key, att).putString("error_" + key, success ? "" : msg).apply();
            runOnUi(() -> {
                autoRunning.remove(key);
                if (success) {
                    host.getMemberSigned().put(rec.infoId, true);
                    notifier.send(6101, NotificationHelper.CHANNEL_ALERT,
                            "自动签到成功：" + rec.activityName,
                            "已尝试 " + att + " 次：" + msg, true);
                } else {
                    notifier.send(6102, NotificationHelper.CHANNEL_ALERT,
                            "自动签到失败：" + rec.activityName,
                            "已尝试 " + att + " 次：" + msg + "\n请尽快手动签到。", true);
                }
                host.onSigninDataChanged();
                if (active) render();
            });
        }, "AutoSignin").start();
    }

    // ------------------------------------------------------------ grouping
    private List<ActivityRepository.ActivityItem> registeredItems() {
        List<ActivityRepository.ActivityItem> out = new ArrayList<>();
        for (ActivityRepository.ActivityItem it : host.getActivities()) {
            if ("1".equals(it.status) && !SigninRepository.normalizeId(it.id).isEmpty()) out.add(it);
        }
        return out;
    }

    private SigninRepository.SignRec recFromItem(ActivityRepository.ActivityItem it) {
        SigninRepository.SignRec exist = host.getSigninMap().get(it.id);
        SigninRepository.SignRec rec = new SigninRepository.SignRec();
        if (exist != null) {
            rec.activityName = exist.activityName;
            rec.activityPlace = exist.activityPlace;
            rec.sponsorName = exist.sponsorName;
            rec.activityStartTime = exist.activityStartTime;
            rec.activityEndTime = exist.activityEndTime;
            rec.signInStartTime = exist.signInStartTime;
            rec.signInEndTime = exist.signInEndTime;
            rec.link = exist.link;
        }
        rec.infoId = it.id;
        if (rec.activityName.isEmpty()) rec.activityName = it.name;
        if (rec.activityPlace.isEmpty()) rec.activityPlace = it.place;
        if (rec.activityStartTime <= 0) rec.activityStartTime = it.activityStart;
        if (rec.activityEndTime <= 0) rec.activityEndTime = it.activityEnd;
        if (rec.signInStartTime <= 0) rec.signInStartTime = it.signStart;
        if (rec.signInEndTime <= 0) rec.signInEndTime = it.signEnd;
        if (rec.link == null || rec.link.isEmpty()) rec.link = SigninRepository.buildLink(it.id, repo.collegeCode(), repo.signCodeTpl());
        return rec;
    }

    private Boolean signedState(String iid, SigninRepository.SignRec rec) {
        if (rec != null) {
            String autoKey = iid + ":" + rec.signInStartTime + ":" + rec.signInEndTime;
            if ("success".equals(autoPrefs.getString("status_" + autoKey, ""))) return true;
        }
        return host.getMemberSigned().get(iid);
    }

    private String groupKey(SigninRepository.SignRec rec, boolean registered, Boolean signed, long now) {
        if (!registered || signed == null) return "g6";
        if (signed) {
            return (rec.activityEndTime > 0 && now >= rec.activityEndTime) ? "g4" : "g2";
        }
        if (rec.signInStartTime > 0 && now < rec.signInStartTime) return "g3";
        if (rec.inWindow(now)) return "g1";
        return "g5";
    }

    private void render() {
        try {
            results.removeAllViews();
            countdowns.clear();
            long now = System.currentTimeMillis();
            Map<String, SigninRepository.SignRec> all = new HashMap<>();
            if (scanResult != null) for (SigninRepository.SignRec r : scanResult.activities) all.put(r.infoId, r);
            for (Map.Entry<String, SigninRepository.SignRec> e : host.getSigninMap().entrySet()) all.put(e.getKey(), e.getValue());
            Set<String> regIds = new HashSet<>();
            for (ActivityRepository.ActivityItem it : registeredItems()) {
                regIds.add(it.id);
                SigninRepository.SignRec rec = recFromItem(it);
                SigninRepository.SignRec cur = all.get(it.id);
                if (cur == null) all.put(it.id, rec);
                else {
                    if (cur.activityName == null || cur.activityName.isEmpty()) cur.activityName = rec.activityName;
                    if (cur.activityPlace == null || cur.activityPlace.isEmpty()) cur.activityPlace = rec.activityPlace;
                    if (cur.link == null || cur.link.isEmpty()) cur.link = rec.link;
                    if (cur.activityStartTime <= 0) cur.activityStartTime = rec.activityStartTime;
                    if (cur.activityEndTime <= 0) cur.activityEndTime = rec.activityEndTime;
                    if (cur.signInStartTime <= 0) cur.signInStartTime = rec.signInStartTime;
                    if (cur.signInEndTime <= 0) cur.signInEndTime = rec.signInEndTime;
                }
            }
            if (lookupResult != null) {
                addSectionTitle("快速查询结果", Color.parseColor("#E6A817"));
                if (lookupResult.ok && lookupResult.found && lookupResult.rec != null) {
                    SigninRepository.SignRec rec = lookupResult.rec;
                    all.put(rec.infoId, rec);
                } else {
                    addText(results, lookupResult.message, 13, Color.parseColor("#999999"));
                }
            }
            Map<String, List<SigninRepository.SignRec>> groups = new HashMap<>();
            for (String k : GROUP_ORDER) groups.put(k, new ArrayList<>());
            String kw = search.toLowerCase(Locale.ROOT);
            for (SigninRepository.SignRec rec : all.values()) {
                boolean registered = regIds.contains(rec.infoId);
                groups.get(groupKey(rec, registered, signedState(rec.infoId, rec), now)).add(rec);
            }
            for (String gkey : GROUP_ORDER) {
                List<SigninRepository.SignRec> rows = groups.get(gkey);
                if (rows == null || rows.isEmpty()) continue;
                sortGroup(gkey, rows, now);
                List<SigninRepository.SignRec> filtered = new ArrayList<>();
                for (SigninRepository.SignRec r : rows) {
                    if (kw.isEmpty() || (r.activityName != null && r.activityName.toLowerCase(Locale.ROOT).contains(kw))
                            || (r.infoId != null && r.infoId.contains(kw))) filtered.add(r);
                }
                String title = "";
                boolean defExpand = false;
                for (String[] meta : GROUP_META) if (meta[0].equals(gkey)) { title = meta[1]; defExpand = "1".equals(meta[2]); }
                boolean folded = Boolean.TRUE.equals(groupCollapsed.get(gkey));
                addGroupHeader(gkey, title, rows, filtered.size(), folded, defExpand);
                if (folded) continue;
                if (filtered.isEmpty()) {
                    addText(results, "没有匹配的活动。", 12, Color.parseColor("#999999"));
                    continue;
                }
                int limit = "g6".equals(gkey) ? Math.min(g6Limit, filtered.size()) : filtered.size();
                for (int i = 0; i < limit; i++) {
                    SigninRepository.SignRec rec = filtered.get(i);
                    addActivityRow(rec, regIds.contains(rec.infoId), defExpand, now);
                }
                if ("g6".equals(gkey) && filtered.size() > limit) {
                    Button more = new Button(activity);
                    more.setText("加载更多（已显示 " + limit + " / " + filtered.size() + "）");
                    more.setTextSize(12);
                    more.setOnClickListener(v -> { g6Limit += 20; render(); });
                    results.addView(more, matchWrap());
                }
            }
            if (results.getChildCount() == 0) {
                addText(results, "点击“快速检查已报名”检查已报名活动，或“全量扫描”检索全部 infoId。", 13, Color.parseColor("#999999"));
            }
        } catch (Throwable t) {
            android.util.Log.e("SigninPage", "render 异常", t);
        }
    }

    private void sortGroup(String gkey, List<SigninRepository.SignRec> rows, final long now) {
        Collections.sort(rows, (a, b) -> {
            switch (gkey) {
                case "g3": return Long.compare(a.signInStartTime, b.signInStartTime);
                case "g4": return Long.compare(b.activityEndTime, a.activityEndTime);
                case "g5": return Long.compare(b.signInEndTime, a.signInEndTime);
                case "g2": return Long.compare(a.activityEndTime, b.activityEndTime);
                case "g1": return Long.compare(a.signInEndTime, b.signInEndTime);
                default:
                    boolean aa = a.inWindow(now), ba = b.inWindow(now);
                    boolean af = a.signInStartTime > now, bf = b.signInStartTime > now;
                    int ga = aa ? 0 : (af ? 1 : 2), gb = ba ? 0 : (bf ? 1 : 2);
                    if (ga != gb) return ga - gb;
                    int c = Long.compare(a.signInStartTime, b.signInStartTime);
                    return c != 0 ? c : a.infoId.compareTo(b.infoId);
            }
        });
    }

    private void addGroupHeader(final String gkey, String title, List<SigninRepository.SignRec> allRows,
                                int matched, final boolean folded, boolean defExpand) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(0, dp(10), 0, dp(4));
        TextView arrow = new TextView(activity);
        arrow.setText(folded ? "▸" : "▾");
        arrow.setTextSize(15);
        arrow.setTextColor(Color.parseColor("#245FE6"));
        arrow.setPadding(0, 0, dp(4), 0);
        box.addView(arrow);
        TextView tv = new TextView(activity);
        tv.setText(title + "（" + (matched != allRows.size() ? matched + "/" + allRows.size() : allRows.size()) + "）");
        tv.setTextSize(13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(Color.parseColor(defExpand ? "#1A1A1A" : "#666666"));
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(tv);
        View.OnClickListener fold = v -> { groupCollapsed.put(gkey, !Boolean.TRUE.equals(groupCollapsed.get(gkey))); render(); };
        arrow.setOnClickListener(fold);
        tv.setOnClickListener(fold);
        TextView foldBtn = smallBtn(folded ? "展开本组" : "收起本组", Color.parseColor("#EEF4FF"), Color.parseColor("#245FE6"));
        foldBtn.setOnClickListener(fold);
        box.addView(foldBtn);
        TextView expand = smallBtn("全部展开", Color.parseColor("#EEF1F6"), Color.parseColor("#1A1A1A"));
        expand.setOnClickListener(v -> {
            for (SigninRepository.SignRec r : allRows) expanded.put(r.infoId, true);
            groupCollapsed.put(gkey, false);
            render();
        });
        box.addView(expand);
        TextView collapse = smallBtn("全部收起", Color.parseColor("#EEF1F6"), Color.parseColor("#1A1A1A"));
        collapse.setOnClickListener(v -> {
            for (SigninRepository.SignRec r : allRows) expanded.put(r.infoId, false);
            render();
        });
        box.addView(collapse);
        results.addView(box, matchWrap());
    }

    private void addActivityRow(final SigninRepository.SignRec rec, boolean registered, boolean defExpand, long now) {
        boolean isExpanded = expanded.containsKey(rec.infoId) ? Boolean.TRUE.equals(expanded.get(rec.infoId)) : defExpand;
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(Color.WHITE);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams cp = matchWrap();
        cp.bottomMargin = dp(6);
        card.setLayoutParams(cp);

        LinearLayout head = new LinearLayout(activity);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        final TextView arrow = new TextView(activity);
        arrow.setText(isExpanded ? "∧" : "∨");
        arrow.setTextSize(16);
        arrow.setTextColor(Color.parseColor("#245FE6"));
        arrow.setTypeface(null, Typeface.BOLD);
        arrow.setPadding(0, 0, dp(6), 0);
        head.addView(arrow);
        TextView name = new TextView(activity);
        name.setText(rec.activityName == null || rec.activityName.isEmpty() ? ("infoId " + rec.infoId) : rec.activityName);
        name.setTextSize(14);
        name.setTypeface(null, Typeface.BOLD);
        name.setTextColor(Color.parseColor("#1A1A1A"));
        name.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(name);
        Boolean signed = registered ? signedState(rec.infoId, rec) : null;
        String stateText = !registered ? "未报名" : (signed == null ? "状态待确认" : (signed ? "已签到" : "尚未签到"));
        int stateColor = !registered ? Color.parseColor("#999999") : (signed != null && signed ? Color.parseColor("#16A085")
                : (signed == null ? Color.parseColor("#999999") : Color.parseColor("#D68910")));
        TextView badge = new TextView(activity);
        badge.setText((registered ? "已报名 · " : "") + stateText);
        badge.setTextSize(11);
        badge.setTextColor(stateColor);
        head.addView(badge);
        card.addView(head);

        LinearLayout meta = new LinearLayout(activity);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(dp(20), dp(2), 0, dp(2));
        String signText = fmtRange(rec.signInStartTime, rec.signInEndTime);
        if (!signText.isEmpty()) {
            TextView st = new TextView(activity);
            st.setText("签到时间：" + signText);
            st.setTextSize(11);
            st.setTextColor(Color.parseColor("#666666"));
            meta.addView(st);
        }
        if (registered) {
            TextView cd = new TextView(activity);
            cd.setTextSize(11);
            cd.setTypeface(null, Typeface.BOLD);
            cd.setPadding(dp(8), 0, 0, 0);
            if (rec.signInStartTime > now) {
                cd.setText("距离开始签到还有：" + fmtCountdown(rec.signInStartTime - now));
                cd.setTextColor(Color.parseColor("#D68910"));
                countdowns.add(new Object[]{cd, rec.signInStartTime, rec.signInEndTime});
            } else if (rec.inWindow(now)) {
                cd.setText("签到进行中");
                cd.setTextColor(Color.parseColor("#16A085"));
            } else if (rec.signInEndTime > 0 && now >= rec.signInEndTime) {
                cd.setText("签到已结束");
                cd.setTextColor(Color.parseColor("#999999"));
            } else {
                cd.setText("暂无签到时间");
                cd.setTextColor(Color.parseColor("#999999"));
            }
            meta.addView(cd);
        }
        card.addView(meta);

        final LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(4), 0, dp(2));
        if (!isExpanded) body.setVisibility(View.GONE);
        if (rec.activityPlace != null && !rec.activityPlace.isEmpty()) {
            addText(body, "地点：" + rec.activityPlace, 12, Color.parseColor("#666666"));
        }
        String actRange = fmtRange(rec.activityStartTime, rec.activityEndTime);
        if (!actRange.isEmpty()) addText(body, "活动时间：" + actRange, 11, Color.parseColor("#999999"));
        TextView link = new TextView(activity);
        link.setText(rec.link == null || rec.link.isEmpty() ? "暂无签到链接" : rec.link);
        link.setTextSize(11);
        link.setTextColor(Color.parseColor("#245FE6"));
        link.setBackgroundColor(Color.parseColor("#F6F8FC"));
        link.setPadding(dp(8), dp(6), dp(8), dp(6));
        body.addView(link, matchWrap());
        LinearLayout btns = new LinearLayout(activity);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, dp(6), 0, 0);
        if (rec.link != null && !rec.link.isEmpty()) {
            TextView go = smallBtn("去签到", Color.parseColor("#16A085"), Color.WHITE);
            go.setOnClickListener(v -> openLink(rec.link));
            btns.addView(go);
            TextView copy = smallBtn("复制链接", Color.parseColor("#EEF1F6"), Color.parseColor("#666666"));
            copy.setOnClickListener(v -> copy(rec.link));
            btns.addView(copy);
        }
        String autoKey = rec.infoId + ":" + rec.signInStartTime + ":" + rec.signInEndTime;
        String autoStatus = registered ? autoPrefs.getString("status_" + autoKey, "") : "";
        if (!autoStatus.isEmpty()) {
            TextView as = new TextView(activity);
            int att = autoPrefs.getInt("attempts_" + autoKey, 0);
            String err = autoPrefs.getString("error_" + autoKey, "");
            if ("success".equals(autoStatus)) as.setText("自动签到：成功（尝试 " + att + " 次）");
            else if ("failed".equals(autoStatus)) as.setText("自动签到：失败（已尝试 " + att + " 次）" + (err.isEmpty() ? "" : "：" + err));
            else as.setText("自动签到：等待/进行中");
            as.setTextSize(11);
            as.setTextColor("success".equals(autoStatus) ? Color.parseColor("#16A085")
                    : ("failed".equals(autoStatus) ? Color.parseColor("#E74C3C") : Color.parseColor("#D68910")));
            as.setPadding(dp(8), 0, 0, 0);
            btns.addView(as);
        }
        body.addView(btns);
        card.addView(body);

        View.OnClickListener toggle = v -> {
            boolean nowExp = body.getVisibility() != View.VISIBLE;
            expanded.put(rec.infoId, nowExp);
            body.setVisibility(nowExp ? View.VISIBLE : View.GONE);
            arrow.setText(nowExp ? "∧" : "∨");
        };
        arrow.setOnClickListener(toggle);
        name.setOnClickListener(toggle);
        results.addView(card);
    }

    private void addSectionTitle(String text, int color) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(color);
        tv.setPadding(0, dp(10), 0, dp(6));
        results.addView(tv);
    }

    private void addText(LinearLayout parent, String text, int sp, int color) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setPadding(0, dp(2), 0, dp(2));
        parent.addView(tv, matchWrap());
    }

    private TextView smallBtn(String text, int bg, int fg) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(fg);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(12));
        tv.setBackground(d);
        tv.setPadding(dp(8), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void openLink(String link) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
        } catch (Exception e) {
            Toast.makeText(activity, "无法打开浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    private void copy(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("签到链接", text));
            Toast.makeText(activity, "签到链接已复制", Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return (int) (v * activity.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static String fmtCountdown(long ms) {
        long total = Math.max(0, ms / 1000);
        long d = total / 86400;
        long h = (total % 86400) / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (d > 0) return String.format(Locale.US, "%d天 %02d:%02d:%02d", d, h, m, s);
        if (h > 0) return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private static String fmtTime(long ms) {
        if (ms <= 0) return "-";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(ms));
    }

    private static String fmtRange(long start, long end) {
        if (start <= 0 && end <= 0) return "";
        return fmtTime(start) + " - " + fmtTime(end);
    }
}
