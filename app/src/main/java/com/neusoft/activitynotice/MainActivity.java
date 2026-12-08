package com.neusoft.activitynotice;

import android.Manifest;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 主 Activity
 * - 已登录：原生活动广场界面
 * - 未登录：跳转原生登录页
 */
public class MainActivity extends AppCompatActivity {
    public static final String EXTRA_RECOVER_SESSION = "recover_session";
    private static final String TAG = "MainActivity";
    private static final int REQ_NOTIFICATION = 100;
    private static final int REQ_INSTALL_UNKNOWN = 101;

    private FrameLayout contentHost;
    private TextView tvTitle;
    private TextView tabHome, tabNotif, tabSettings;

    private SessionManager session;
    private PrefsManager prefs;
    private ActivityRepository repo;
    private NotificationHelper notif;
    private NotifStore notifStore;

    private View currentView;
    private SwipeRefreshLayout swipeRefresh;
    private LinearLayout activityListContainer;
    private TextView tvEmpty, tvPageInfo, tvSquareMonitor;
    private String currentFilter = "全部";
    private String searchKeyword = "";
    private List<ActivityRepository.ActivityItem> allActivities = new ArrayList<>();
    private List<String> newActivityIds = new ArrayList<>();

    private boolean destroyed = false;
    private boolean firstResume = true;
    private boolean manualScanning = false;
    private File pendingUpdateApk;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final int[] gradients = {R.drawable.grad_blue, R.drawable.grad_purple,
            R.drawable.grad_green, R.drawable.grad_orange};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            setContentView(R.layout.activity_main);
            session = new SessionManager(this);
            prefs = new PrefsManager(this);
            repo = new ActivityRepository(this);
            notif = new NotificationHelper(this);
            notifStore = new NotifStore(this);

            SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
            if (recovery.isManualRequired() || !session.isLoggedIn()) {
                openLogin();
                return;
            }

            // 处理状态栏/导航栏内边距，避免 UI 与系统栏重叠
            applyWindowInsets();

            contentHost = findViewById(R.id.contentHost);
            tvTitle = findViewById(R.id.tvTitle);
            tabHome = findViewById(R.id.tabHome);
            tabNotif = findViewById(R.id.tabNotif);
            tabSettings = findViewById(R.id.tabSettings);
            findViewById(R.id.tvRefresh).setOnClickListener(v -> {
                if (session.isLoggedIn()) loadActivities(true);
                else Toast.makeText(this, "请先登录", Toast.LENGTH_SHORT).show();
            });

            tabHome.setOnClickListener(v -> switchToHome());
            tabNotif.setOnClickListener(v -> switchToNotifications());
            tabSettings.setOnClickListener(v -> switchToSettings());

            requestNotificationPermission();

            String openTab = getIntent().getStringExtra("open_tab");
            if ("notifications".equals(openTab)) switchToNotifications();
            else switchToHome();

            if (getIntent().getBooleanExtra(EXTRA_RECOVER_SESSION, false)
                    || "ready".equals(recovery.getState())) {
                mainHandler.postDelayed(() -> {
                    if (!destroyed) recovery.showRecoveryEntryForCurrentActivity();
                }, 350);
            }

            mainHandler.postDelayed(() -> {
                if (!destroyed && prefs.isMonitorEnabled()
                        && !SessionRecoveryManager.get(this).isPaused()) {
                    startMonitorServiceSafely();
                }
            }, 1500);
        } catch (Throwable t) {
            Log.e(TAG, "onCreate 异常", t);
        }
    }

    /**
     * 处理状态栏与导航栏内边距：
     * 顶部标题栏增加状态栏高度的 padding（蓝色背景延伸到状态栏，内容下移）
     * 底部导航增加导航栏高度的 padding
     */
    private void applyWindowInsets() {
        try {
            WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

            final View topBar = findViewById(R.id.topBarLayout);
            final View bottomNav = findViewById(R.id.bottomNavLayout);
            if (topBar == null || bottomNav == null) return;

            final int topBase = topBar.getPaddingTop();
            final int bottomBase = bottomNav.getPaddingBottom();

            ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootLayout), (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                // 顶部：状态栏高度加到标题栏上（标题栏蓝色填充状态栏区域）
                topBar.setPadding(topBar.getPaddingLeft(), topBase + bars.top,
                        topBar.getPaddingRight(), topBar.getPaddingBottom());
                // 底部：手势导航条高度加到底部导航
                bottomNav.setPadding(bottomNav.getPaddingLeft(), bottomNav.getPaddingTop(),
                        bottomNav.getPaddingRight(), bottomBase + bars.bottom);
                return insets;
            });
        } catch (Throwable t) {
            Log.e(TAG, "applyWindowInsets 异常", t);
        }
    }

    private void switchToHome() {
        updateTabColors(0);
        if (SessionRecoveryManager.get(this).isManualRequired() || !session.isLoggedIn()) {
            openLogin();
            return;
        }
        tvTitle.setText("活动广场");
        showActivitySquare();
    }

    private void openLogin() {
        try {
            startActivity(new Intent(this, LoginActivity.class));
        } catch (Throwable ignored) {
        }
        finish();
    }

    private void showActivitySquare() {
        try {
            contentHost.removeAllViews();
            View view = LayoutInflater.from(this).inflate(R.layout.view_activity_square, null);
            swipeRefresh = view.findViewById(R.id.swipeRefresh);
            activityListContainer = view.findViewById(R.id.activityList);
            tvEmpty = view.findViewById(R.id.tvEmpty);
            tvPageInfo = view.findViewById(R.id.tvPageInfo);
            tvSquareMonitor = view.findViewById(R.id.tvSquareMonitor);
            tvSquareMonitor.setOnClickListener(v -> {
                SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
                if (recovery.isManualRequired()) {
                    openLogin();
                } else if (recovery.isPaused()) {
                    if ("waiting".equals(recovery.getState())) {
                        Toast.makeText(this, "登录已失效，将稍后尝试自动恢复", Toast.LENGTH_SHORT).show();
                    } else {
                        recovery.showRecoveryEntryForCurrentActivity();
                    }
                }
            });
            EditText etSearch = view.findViewById(R.id.etSearch);
            Button btnSearch = view.findViewById(R.id.btnSearch);
            LinearLayout tabs = view.findViewById(R.id.filterTabs);

            // 搜索
            btnSearch.setOnClickListener(v -> {
                searchKeyword = etSearch.getText().toString().trim();
                renderActivities();
            });
            etSearch.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                public void onTextChanged(CharSequence s, int a, int b, int c) { }
                public void afterTextChanged(Editable s) {
                    searchKeyword = s.toString().trim();
                    renderActivities();
                }
            });

            // 筛选标签
            for (int i = 0; i < tabs.getChildCount(); i++) {
                final int idx = i;
                tabs.getChildAt(i).setOnClickListener(v -> {
                    currentFilter = ((TextView) v).getText().toString().replaceAll("\\d+", "").trim();
                    for (int j = 0; j < tabs.getChildCount(); j++) {
                        TextView t = (TextView) tabs.getChildAt(j);
                        if (j == idx) {
                            t.setBackgroundColor(ContextCompat.getColor(this, R.color.primary));
                            t.setTextColor(Color.WHITE);
                            t.setTypeface(null, android.graphics.Typeface.BOLD);
                        } else {
                            t.setBackgroundColor(ContextCompat.getColor(this, R.color.white));
                            t.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
                            t.setTypeface(null, android.graphics.Typeface.NORMAL);
                        }
                    }
                    renderActivities();
                });
            }

            swipeRefresh.setOnRefreshListener(() -> loadActivities(true));
            contentHost.addView(view, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            contentHost.setVisibility(View.VISIBLE);
            currentView = view;

            updateSquareMonitorText();
            loadActivities(false);
        } catch (Throwable t) {
            Log.e(TAG, "showActivitySquare 异常", t);
        }
    }

    private void loadActivities(boolean forceRefresh) {
        if (swipeRefresh == null || activityListContainer == null) return;
        if (SessionRecoveryManager.get(this).isPaused()) {
            allActivities = repo.loadFromCache();
            renderActivities();
            updateSquareMonitorText();
            Toast.makeText(this, "登录已失效，当前显示缓存数据", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!forceRefresh && !prefs.isAutoRefreshOnOpen()) {
            allActivities = repo.loadFromCache();
            renderActivities();
            updateSquareMonitorText();
            return;
        }
        if (!isNetworkAvailable() && !forceRefresh) {
            allActivities = repo.loadFromCache();
            renderActivities();
            Toast.makeText(this, "离线模式：显示缓存数据", Toast.LENGTH_SHORT).show();
            return;
        }
        if (swipeRefresh != null) swipeRefresh.setRefreshing(true);
        new Thread(() -> {
            List<ActivityRepository.ActivityItem> items = new ArrayList<>();
            try {
                items = repo.fetchActivities(null);
            } catch (Throwable t) {
                Log.e(TAG, "加载活动失败", t);
            }
            final List<ActivityRepository.ActivityItem> result = items;
            runOnUiThread(() -> {
                allActivities = result;
                if (swipeRefresh != null) swipeRefresh.setRefreshing(false);
                renderActivities();
                updateSquareMonitorText();
            });
        }).start();
    }

    private void renderActivities() {
        try {
            if (activityListContainer == null) return;
            // 保留 tvEmpty，移除卡片
            for (int i = activityListContainer.getChildCount() - 1; i >= 0; i--) {
                View child = activityListContainer.getChildAt(i);
                if (child.getId() != R.id.tvEmpty) activityListContainer.removeViewAt(i);
            }

            List<ActivityRepository.ActivityItem> filtered = filterActivities();
            if (filtered.isEmpty()) {
                tvEmpty.setVisibility(View.VISIBLE);
                tvEmpty.setText(searchKeyword.isEmpty() ? "暂无活动" : "未找到匹配的活动");
            } else {
                tvEmpty.setVisibility(View.GONE);
                for (int i = 0; i < filtered.size(); i++) {
                    View card = createActivityCard(filtered.get(i), i);
                    activityListContainer.addView(card);
                }
            }
            int total = repo.getLastTotal();
            if (total <= 0) total = allActivities.size();
            tvPageInfo.setText("共 " + total + " 条 · 当前 " + filtered.size() + " 条");
        } catch (Throwable t) {
            Log.e(TAG, "renderActivities 异常", t);
        }
    }

    private List<ActivityRepository.ActivityItem> filterActivities() {
        List<ActivityRepository.ActivityItem> result = new ArrayList<>();
        for (ActivityRepository.ActivityItem item : allActivities) {
            if (!searchKeyword.isEmpty()
                    && !item.name.toLowerCase(Locale.ROOT)
                    .contains(searchKeyword.toLowerCase(Locale.ROOT))) continue;

            // 实测状态映射（来自网页筛选标签的真实 status 参数）：
            // 4=未报名  0=审核中  1=已报名  2=报名失败  3=取消报名
            String st = item.status == null ? "" : item.status;
            boolean match;
            switch (currentFilter) {
                case "未报名": match = "4".equals(st); break;
                case "审核中": match = "0".equals(st); break;
                case "已报名": match = "1".equals(st); break;
                case "报名失败": match = "2".equals(st); break;
                case "取消报名": match = "3".equals(st); break;
                default: match = true;
            }
            if (match) result.add(item);
        }
        return result;
    }

    private View createActivityCard(ActivityRepository.ActivityItem item, int index) {
        View card = LayoutInflater.from(this).inflate(R.layout.item_activity_card, null);
        ImageView ivPoster = card.findViewById(R.id.ivPoster);
        TextView tvPoster = card.findViewById(R.id.tvPosterText);
        TextView tvBadge = card.findViewById(R.id.tvBadge);
        TextView tvNew = card.findViewById(R.id.tvNewBadge);
        TextView tvName = card.findViewById(R.id.tvActivityName);
        TextView tvBtn = card.findViewById(R.id.tvSignupBtn);
        TextView tvTypeOrg = card.findViewById(R.id.tvTypeOrg);
        TextView tvAdmin = card.findViewById(R.id.tvAdmin);
        TextView tvTime = card.findViewById(R.id.tvTime);
        TextView tvId = card.findViewById(R.id.tvId);
        FrameLayout poster = card.findViewById(R.id.posterArea);

        poster.setBackgroundResource(gradients[index % gradients.length]);
        tvPoster.setText(item.name.length() > 12 ? item.name.substring(0, 12) + "…" : item.name);
        if (prefs.isImageAutoLoad() && item.logoPath != null && !item.logoPath.isEmpty()) {
            tvPoster.setVisibility(View.GONE);
            if (ivPoster != null) {
                ivPoster.setVisibility(View.VISIBLE);
                ImageLoader.load(ApiClient.imageUrl(item.logoPath), ivPoster);
            }
        } else {
            tvPoster.setVisibility(View.VISIBLE);
            if (ivPoster != null) ivPoster.setVisibility(View.GONE);
        }

        String st = item.status == null ? "" : item.status;
        String badgeText;
        int badgeColor;
        if ("4".equals(st)) { badgeText = "未报名"; badgeColor = Color.parseColor("#E6A817"); }
        else if ("0".equals(st)) { badgeText = "审核中"; badgeColor = Color.parseColor("#4A90E2"); }
        else if ("1".equals(st)) { badgeText = "已报名"; badgeColor = Color.parseColor("#1AB388"); }
        else if ("2".equals(st)) { badgeText = "报名失败"; badgeColor = Color.parseColor("#F56C6C"); }
        else if ("3".equals(st)) { badgeText = "取消报名"; badgeColor = Color.parseColor("#909399"); }
        else { badgeText = "活动"; badgeColor = Color.parseColor("#909399"); }
        tvBadge.setText(badgeText);
        tvBadge.setBackgroundColor(badgeColor);

        if (newActivityIds.contains(item.id)) tvNew.setVisibility(View.VISIBLE);

        tvName.setText(item.name);
        boolean canRegister = ("4".equals(st) || "3".equals(st))
                && item.registerFlag && !item.full;
        if ("4".equals(st) && item.full) {
            tvBtn.setText("已满额");
            tvBtn.setTextColor(ContextCompat.getColor(this, R.color.text_hint));
        } else if ("4".equals(st) && !item.registerFlag) {
            tvBtn.setText("未到时间");
            tvBtn.setTextColor(ContextCompat.getColor(this, R.color.text_hint));
        } else if (canRegister) {
            tvBtn.setText("3".equals(st) ? "重新报名" : "报名");
            tvBtn.setTextColor(ContextCompat.getColor(this, R.color.primary));
            tvBtn.setOnClickListener(v -> doRegister(item, tvBtn));
        } else if ("0".equals(st)) {
            tvBtn.setText("查看进度");
            tvBtn.setTextColor(ContextCompat.getColor(this, R.color.primary));
            tvBtn.setOnClickListener(v -> openDetail(item));
        } else if ("2".equals(st)) {
            tvBtn.setText("查看原因");
            tvBtn.setTextColor(ContextCompat.getColor(this, R.color.primary));
            tvBtn.setOnClickListener(v -> openDetail(item));
        } else if ("1".equals(st)) {
            tvBtn.setText("已报名");
            tvBtn.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        } else {
            tvBtn.setText("查看详情");
            tvBtn.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        }
        tvBtn.setClickable(true);

        tvTypeOrg.setText("活动类型：" + (item.type.isEmpty() ? "—" : item.type)
                + "    主办单位：" + (item.org.isEmpty() ? "—" : item.org));
        tvAdmin.setText("管理人员：" + (item.admin.isEmpty() ? "—" : item.admin));
        tvTime.setText("报名时间：" + item.signupStart + " ~ " + item.signupEnd);
        tvId.setText("infoId: " + item.id);

        card.setOnClickListener(v -> openDetail(item));
        return card;
    }

    private void openDetail(ActivityRepository.ActivityItem item) {
        try {
            Intent intent = new Intent(this, ActivityDetailActivity.class);
            intent.putExtra(ActivityDetailActivity.EXTRA_ITEM, item);
            startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开活动详情", Toast.LENGTH_SHORT).show();
        }
    }

    private void doRegister(ActivityRepository.ActivityItem item, TextView button) {
        if (item == null || button == null) return;
        button.setEnabled(false);
        button.setText("报名中...");
        new Thread(() -> {
            ActivityRepository.ApiResult result = repo.register(item.id);
            runOnUiThread(() -> {
                if (result.success) {
                    Toast.makeText(this, "报名成功", Toast.LENGTH_SHORT).show();
                    loadActivities(true);
                } else {
                    Toast.makeText(this,
                            result.message == null ? "报名失败" : result.message,
                            Toast.LENGTH_LONG).show();
                    button.setEnabled(true);
                    loadActivities(false);
                }
            });
        }).start();
    }

    public void onAuthRecovered() {
        if (destroyed) return;
        updateSquareMonitorText();
        if (session.isLoggedIn()) loadActivities(true);
    }

    public void onAuthStateChanged() {
        if (!destroyed) updateSquareMonitorText();
    }

    private void updateSquareMonitorText() {
        try {
            if (tvSquareMonitor == null) return;
            if (SessionRecoveryManager.get(this).isPaused()) {
                tvSquareMonitor.setText("登录已失效 · 监控暂停，等待恢复");
                return;
            }
            long last = prefs.getLastScanSuccess();
            String lastStr = last > 0 ? new SimpleDateFormat("HH:mm", Locale.CHINA).format(last) : "尚未扫描";
            tvSquareMonitor.setText(String.format(Locale.CHINA,
                    "监控%s · 上次 %s · 每 %d 分钟",
                    prefs.isMonitorEnabled() ? "运行中" : "已暂停", lastStr, prefs.getScanInterval()));
        } catch (Throwable ignore) { }
    }

    private void switchToNotifications() {
        updateTabColors(1);
        tvTitle.setText("通知中心");
        try {
            contentHost.removeAllViews();
            View view = LayoutInflater.from(this).inflate(R.layout.view_notifications, null);
            LinearLayout list = view.findViewById(R.id.notifList);
            TextView empty = view.findViewById(R.id.tvNotifEmpty);
            list.removeAllViews();
            List<NotifStore.NotifItem> items = notifStore.load();
            if (items.isEmpty()) {
                empty.setVisibility(View.VISIBLE);
            } else {
                empty.setVisibility(View.GONE);
                for (NotifStore.NotifItem item : items) {
                    TextView tv = new TextView(this);
                    tv.setText(item.title + "\n" + item.text + "\n" + item.time);
                    tv.setTextSize(13);
                    tv.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
                    tv.setBackgroundColor(ContextCompat.getColor(this, R.color.white));
                    tv.setPadding(16, 14, 16, 14);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lp.bottomMargin = 8;
                    tv.setLayoutParams(lp);
                    list.addView(tv);
                }
            }
            contentHost.addView(view, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            contentHost.setVisibility(View.VISIBLE);
            currentView = view;
        } catch (Throwable t) { Log.e(TAG, "switchToNotifications 异常", t); }
    }

    private void switchToSettings() {
        updateTabColors(2);
        tvTitle.setText("设置");
        try {
            contentHost.removeAllViews();
            View view = LayoutInflater.from(this).inflate(R.layout.view_settings, null);
            setupSettings(view);
            contentHost.addView(view, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            contentHost.setVisibility(View.VISIBLE);
            currentView = view;
        } catch (Throwable t) { Log.e(TAG, "switchToSettings 异常", t); }
    }

    private void setupSettings(View view) {
        Switch swMonitor = view.findViewById(R.id.switchMonitor);
        Switch swNew = view.findViewById(R.id.switchNew);
        Switch swStatus = view.findViewById(R.id.switchStatus);
        Switch swError = view.findViewById(R.id.switchError);
        Switch swLowPower = view.findViewById(R.id.switchLowPower);
        Switch swExactAlarm = view.findViewById(R.id.switchExactAlarm);
        Switch swScanWakeLock = view.findViewById(R.id.switchScanWakeLock);
        Switch swImageAutoLoad = view.findViewById(R.id.switchImageAutoLoad);
        Switch swAutoRefresh = view.findViewById(R.id.switchAutoRefresh);
        Spinner spinner = view.findViewById(R.id.spinnerInterval);
        Spinner spinnerStart = view.findViewById(R.id.spinnerStartHour);
        Spinner spinnerEnd = view.findViewById(R.id.spinnerEndHour);
        TextView tvStatus = view.findViewById(R.id.tvStatusDetail);
        TextView tvSession = view.findViewById(R.id.tvSessionStatus);
        Button btnBattery = view.findViewById(R.id.btnBattery);
        Button btnLogout = view.findViewById(R.id.btnLogout);
        Button btnScanNow = view.findViewById(R.id.btnScanNow);
        Button btnCheckUpdate = view.findViewById(R.id.btnCheckUpdate);
        TextView tvCurrentVersion = view.findViewById(R.id.tvCurrentVersion);

        swMonitor.setChecked(prefs.isMonitorEnabled());
        swNew.setChecked(prefs.notifyNew());
        swStatus.setChecked(prefs.notifyStatus());
        swError.setChecked(prefs.notifyError());
        swLowPower.setChecked(prefs.isLowPowerMode());
        swExactAlarm.setChecked(prefs.isExactAlarmEnabled());
        swScanWakeLock.setChecked(prefs.isScanWakeLock());
        swImageAutoLoad.setChecked(prefs.isImageAutoLoad());
        swAutoRefresh.setChecked(prefs.isAutoRefreshOnOpen());
        tvCurrentVersion.setText(localVersionText());
        btnCheckUpdate.setOnClickListener(v -> checkForUpdate(btnCheckUpdate));

        String[] intervals = {"15 分钟", "30 分钟", "45 分钟", "60 分钟"};
        int[] values = {15, 30, 45, 60};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, intervals);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        int cur = prefs.getScanInterval();
        for (int i = 0; i < values.length; i++) {
            if (values[i] == cur) { spinner.setSelection(i); break; }
        }

        String[] startHours = new String[24];
        String[] endHours = new String[24];
        for (int i = 0; i < 24; i++) {
            startHours[i] = String.format(Locale.CHINA, "%02d:00", i);
            endHours[i] = String.format(Locale.CHINA, "%02d:00", i + 1);
        }
        ArrayAdapter<String> startAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, startHours);
        startAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerStart.setAdapter(startAdapter);
        ArrayAdapter<String> endAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, endHours);
        endAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerEnd.setAdapter(endAdapter);
        spinnerStart.setSelection(Math.max(0, Math.min(23, prefs.getStartHour())));
        int endHour = Math.max(1, Math.min(24, prefs.getEndHour()));
        spinnerEnd.setSelection(endHour - 1);

        tvStatus.setText(settingsStatusText());
        tvSession.setText(sessionText());
        tvSession.setTextColor(ContextCompat.getColor(this, sessionColor()));

        boolean[] binding = {true};
        swMonitor.setOnCheckedChangeListener((b, checked) -> {
            prefs.setMonitorEnabled(checked);
            if (checked) startMonitorServiceSafely(); else stopMonitorService();
            tvStatus.setText(settingsStatusText());
            Toast.makeText(this, checked ? "监控已开启" : "监控已关闭", Toast.LENGTH_SHORT).show();
        });
        swNew.setOnCheckedChangeListener((b, v) -> prefs.setNotify(PrefsManager.keyNotifyNew(), v));
        swStatus.setOnCheckedChangeListener((b, v) -> prefs.setNotify(PrefsManager.keyNotifyStatus(), v));
        swError.setOnCheckedChangeListener((b, v) -> prefs.setNotify(PrefsManager.keyNotifyError(), v));
        swLowPower.setOnCheckedChangeListener((b, v) -> {
            prefs.setLowPowerMode(v);
            tvStatus.setText(settingsStatusText());
            restartMonitorForSettings();
        });
        swExactAlarm.setOnCheckedChangeListener((b, v) -> {
            prefs.setExactAlarmEnabled(v);
            tvStatus.setText(settingsStatusText());
            rescheduleMonitorIfNeeded();
        });
        swScanWakeLock.setOnCheckedChangeListener((b, v) -> {
            prefs.setScanWakeLock(v);
            tvStatus.setText(settingsStatusText());
        });
        swImageAutoLoad.setOnCheckedChangeListener((b, v) -> {
            prefs.setImageAutoLoad(v);
            tvStatus.setText(settingsStatusText());
        });
        swAutoRefresh.setOnCheckedChangeListener((b, v) -> {
            prefs.setAutoRefreshOnOpen(v);
            tvStatus.setText(settingsStatusText());
        });
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (binding[0] || values[pos] == prefs.getScanInterval()) return;
                prefs.setScanInterval(values[pos]);
                tvStatus.setText(settingsStatusText());
                rescheduleMonitorIfNeeded();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        spinnerStart.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (binding[0] || pos == prefs.getStartHour()) return;
                prefs.setStartHour(pos);
                tvStatus.setText(settingsStatusText());
                rescheduleMonitorIfNeeded();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        spinnerEnd.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (binding[0] || pos + 1 == prefs.getEndHour()) return;
                prefs.setEndHour(pos + 1);
                tvStatus.setText(settingsStatusText());
                rescheduleMonitorIfNeeded();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        mainHandler.post(() -> binding[0] = false);
        btnScanNow.setOnClickListener(v -> startManualScan(btnScanNow, tvStatus));
        btnBattery.setOnClickListener(v -> {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            } catch (Throwable ignore) { }
        });
        btnLogout.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("退出登录")
                .setMessage("将清除本地保存的登录凭证，确定继续？")
                .setPositiveButton("确定", (d, w) -> {
                    session.clearAll();
                    new CredentialStore(this).clear();
                    prefs.resetRecoveryState();
                    new NotificationHelper(this).cancelSessionRecovery();
                    MonitorService.pauseForAuth(this);
                    Toast.makeText(this, "凭证已清除", Toast.LENGTH_SHORT).show();
                    openLogin();
                })
                .setNegativeButton("取消", null)
                .show());
    }

    private String windowText() {
        int start = prefs.getStartHour();
        int end = prefs.getEndHour();
        if (start == end) return "全天";
        String text = String.format(Locale.CHINA, "%02d:00–%02d:00", start, end);
        return start > end ? text + "（跨天）" : text;
    }

    private String settingsStatusText() {
        long last = prefs.getLastScanSuccess();
        String lastStr = last > 0
                ? new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(last) : "尚未扫描";
        SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
        String serviceState;
        if (recovery.isManualRequired()) {
            serviceState = "需要手动登录";
        } else if (recovery.isPaused()) {
            serviceState = "登录失效，监控暂停";
        } else {
            serviceState = prefs.isMonitorEnabled() ? "运行中" : "已停止";
        }
        return "服务状态：" + serviceState + "\n" +
                "上次成功扫描：" + lastStr + "\n" +
                "连续失败次数：" + prefs.getFailCount() + "\n" +
                "扫描间隔：" + prefs.getScanInterval() + " 分钟\n" +
                "扫描时段：" + windowText() + "\n" +
                "省电：" + (prefs.isLowPowerMode() ? "低功耗" : "常驻")
                + " · 精确闹钟：" + (prefs.isExactAlarmEnabled() ? "开" : "关")
                + " · 唤醒锁：" + (prefs.isScanWakeLock() ? "开" : "关");
    }

    private String sessionText() {
        SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
        if (recovery.isManualRequired()) return "● 需要手动登录";
        if (recovery.isPaused()) return "● 需要验证";
        return session.isLoggedIn() ? "● 有效" : "● 未登录";
    }

    private int sessionColor() {
        SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
        if (recovery.isPaused()) return R.color.gold;
        return session.isLoggedIn() ? R.color.green : R.color.red;
    }

    private void rescheduleMonitorIfNeeded() {
        if (prefs.isMonitorEnabled() && !SessionRecoveryManager.get(this).isPaused()) {
            startMonitorServiceSafely();
        }
    }

    private void restartMonitorForSettings() {
        rescheduleMonitorIfNeeded();
    }

    private void startManualScan(Button button, TextView statusView) {
        if (manualScanning) return;
        SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
        if (recovery.isManualRequired()) {
            Toast.makeText(this, "请先手动登录", Toast.LENGTH_SHORT).show();
            openLogin();
            return;
        }
        if (recovery.isPaused()) {
            Toast.makeText(this, "登录已失效，请先完成验证", Toast.LENGTH_SHORT).show();
            return;
        }
        manualScanning = true;
        button.setEnabled(false);
        button.setText("扫描中...");
        new Thread(() -> {
            ActivityRepository.ScanResult result = repo.scan();
            runOnUiThread(() -> {
                manualScanning = false;
                button.setEnabled(true);
                button.setText("立即扫描（不影响下次自动扫描）");
                if (result.success) {
                    prefs.setLastScanSuccess(System.currentTimeMillis());
                    ScanNotifier.notifyResult(this, result, prefs);
                    int newCount = result.newActivities == null ? 0 : result.newActivities.size();
                    if (statusView != null) statusView.setText(settingsStatusText());
                    Toast.makeText(this,
                            "扫描完成：" + result.totalCount + " 条活动，新活动 " + newCount + " 条",
                            Toast.LENGTH_SHORT).show();
                } else {
                    if (statusView != null) statusView.setText(settingsStatusText());
                    Toast.makeText(this,
                            result.message == null ? "扫描失败" : result.message,
                            Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private String localVersionText() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (Throwable t) {
            return "未知";
        }
    }

    private void checkForUpdate(Button button) {
        button.setEnabled(false);
        button.setText("检查中...");
        Toast.makeText(this, "正在检查 GitHub Release...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final UpdateRepository.UpdateInfo info = UpdateRepository.check(MainActivity.this);
            runOnUiThread(() -> {
                button.setEnabled(true);
                button.setText("检查更新");
                if (info.error) {
                    Toast.makeText(this, info.message, Toast.LENGTH_LONG).show();
                } else if (info.noRelease) {
                    new AlertDialog.Builder(this)
                            .setTitle("暂无更新")
                            .setMessage("当前 GitHub 仓库还没有发布正式 Release。\n发布后即可在这里检查并更新。")
                            .setPositiveButton("知道了", null)
                            .show();
                } else if (!info.available) {
                    Toast.makeText(this, "已是最新版本", Toast.LENGTH_SHORT).show();
                } else {
                    showUpdateDialog(info);
                }
            });
        }).start();
    }

    private void showUpdateDialog(UpdateRepository.UpdateInfo info) {
        String size = info.size > 0
                ? String.format(Locale.CHINA, "%.1f MB", info.size / 1024f / 1024f)
                : "未知";
        String message = "新版本：" + info.versionName
                + (info.versionCode > 0 ? " (" + info.versionCode + ")" : "")
                + "\n大小：" + size
                + "\n安装包：" + info.assetName
                + "\n\n更新说明：\n"
                + (info.changelog == null || info.changelog.isEmpty() ? "暂无说明" : info.changelog);
        new AlertDialog.Builder(this)
                .setTitle("发现新版本")
                .setMessage(message)
                .setPositiveButton("立即更新", (d, w) -> downloadUpdate(info))
                .setNegativeButton("稍后", null)
                .show();
    }

    private void downloadUpdate(UpdateRepository.UpdateInfo info) {
        ProgressDialog dialog = new ProgressDialog(this);
        dialog.setTitle("正在下载更新");
        dialog.setMessage(info.assetName);
        dialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        dialog.setMax(100);
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();

        new Thread(() -> {
            try {
                File apk = UpdateRepository.download(this, info, (percent, downloaded, total) ->
                        runOnUiThread(() -> dialog.setProgress(percent)));
                runOnUiThread(() -> {
                    dialog.dismiss();
                    pendingUpdateApk = apk;
                    if (!UpdateInstaller.canInstall(this)) {
                        new AlertDialog.Builder(this)
                                .setTitle("需要安装权限")
                                .setMessage("请允许本应用安装未知应用，返回后会自动打开安装界面。")
                                .setPositiveButton("去设置", (d, w) -> {
                                    Intent intent = new Intent(
                                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                            Uri.parse("package:" + getPackageName()));
                                    startActivityForResult(intent, REQ_INSTALL_UNKNOWN);
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    } else {
                        installPendingUpdate();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    dialog.dismiss();
                    Toast.makeText(this,
                            "下载失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()),
                            Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void installPendingUpdate() {
        if (pendingUpdateApk == null || !pendingUpdateApk.exists()) {
            Toast.makeText(this, "安装包不存在，请重新下载", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!UpdateInstaller.canInstall(this)) {
            Toast.makeText(this, "仍未授权安装权限", Toast.LENGTH_LONG).show();
            return;
        }
        UpdateInstaller.install(this, pendingUpdateApk);
    }

    private void updateTabColors(int active) {
        tabHome.setTextColor(ContextCompat.getColor(this, active == 0 ? R.color.primary : R.color.text_hint));
        tabNotif.setTextColor(ContextCompat.getColor(this, active == 1 ? R.color.primary : R.color.text_hint));
        tabSettings.setTextColor(ContextCompat.getColor(this, active == 2 ? R.color.primary : R.color.text_hint));
    }

    private void startMonitorServiceSafely() {
        try {
            if (!prefs.isMonitorEnabled()) return;
            if (SessionRecoveryManager.get(this).isPaused()) return;
            if (!session.isLoggedIn() && session.getAccessToken().isEmpty()) return;
            Intent i = new Intent(this, MonitorService.class);
            i.setAction(MonitorService.ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
            else startService(i);
        } catch (Throwable t) {
            Log.e(TAG, "启动监控服务失败（已降级）", t);
        }
    }

    private void stopMonitorService() {
        try {
            Intent i = new Intent(this, MonitorService.class);
            i.setAction(MonitorService.ACTION_STOP);
            startService(i);
        } catch (Throwable ignore) { }
    }

    private void requestNotificationPermission() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(this,
                            new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATION);
                }
            }
        } catch (Throwable ignore) { }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_INSTALL_UNKNOWN) {
            installPendingUpdate();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATION && !destroyed && prefs.isMonitorEnabled()) {
            mainHandler.postDelayed(() -> startMonitorServiceSafely(), 500);
        }
    }

    private boolean isNetworkAvailable() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm != null ? cm.getActiveNetworkInfo() : null;
            return ni != null && ni.isConnected();
        } catch (Throwable ignore) { return true; }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
        if (recovery.isManualRequired()) {
            openLogin();
            return;
        }
        if (intent != null && intent.getBooleanExtra(EXTRA_RECOVER_SESSION, false)) {
            mainHandler.postDelayed(() -> recovery.showRecoveryEntryForCurrentActivity(), 300);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        destroyed = false;
        SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
        if (recovery.isManualRequired()) {
            openLogin();
            return;
        }
        if (!recovery.isPaused() && prefs.isNeedsResumeOnOpen()) {
            prefs.setNeedsResumeOnOpen(false);
            startMonitorServiceSafely();
        }
        if (firstResume) {
            firstResume = false;
            return;
        }
        if (session.isLoggedIn() && !recovery.isPaused()
                && tvTitle != null && "活动广场".contentEquals(tvTitle.getText())) {
            loadActivities(false);
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }
}
