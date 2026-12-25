package com.neusoft.activitynotice;

import android.Manifest;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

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
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 主 Activity
 * - 已登录：原生活动广场界面
 * - 未登录：跳转原生登录页
 */
public class MainActivity extends AppCompatActivity {
    public static final String EXTRA_RECOVER_SESSION = "recover_session";
    public static final String EXTRA_INSTALL_UPDATE = "install_update";
    private static final String TAG = "MainActivity";
    private static final int REQ_NOTIFICATION = 100;
    private static final int REQ_INSTALL_UNKNOWN = 101;

    private FrameLayout contentHost;
    private FrameLayout webHost;
    private TextView tvTitle;
    private TextView tvRelogin;
    private TextView tabHome, tabNotif, tabSettings;
    private LinearLayout topTabsLayout;
    private TextView tabMonitor, tabAchievement, tabPortal, tabSignin;
    private WebView webView;
    private String currentTopTab = "monitor";
    private String webTargetUrl = "";
    private boolean webTokensInjected = false;
    private AchievementRepository achievementRepo;
    private View achievementView;
    private int achievementRequestSeq = 0;
    private static final String URL_PORTAL = "https://study.nsu.edu.cn/index";
    private static final String WEB_ORIGIN = "https://study.nsu.edu.cn";

    private SessionManager session;
    private PrefsManager prefs;
    private ActivityRepository repo;
    private NotificationHelper notif;
    private NotifStore notifStore;

    private View currentView;
    private SwipeRefreshLayout swipeRefresh;
    private LinearLayout activityListContainer;
    private TextView tvEmpty, tvPageInfo, tvSquareMonitor;
    private String currentFilter = "未报名";
    private String currentSubFilter = "全部已报名";
    private LinearLayout activityFilterTabs;
    private LinearLayout activitySubFilterTabs;
    private View activitySubFilterRow;
    private SigninRepository signinRepo;
    private SigninPageController signinController;
    private final Map<String, SigninRepository.SignRec> signinMap = new HashMap<>();
    private final Map<String, Boolean> memberSigned = new HashMap<>();
    private final Set<String> signinCheckedIds = new HashSet<>();
    private final Set<String> memberCheckedIds = new HashSet<>();
    private String lastRenderSignature = "";
    private long lastSigninFetchAt = 0;
    private boolean signinFetching = false;
    private String searchKeyword = "";
    private List<ActivityRepository.ActivityItem> allActivities = new ArrayList<>();
    /** 当前筛选后展示的活动，详情补全只针对这些条目 */
    private List<ActivityRepository.ActivityItem> visibleActivities = new ArrayList<>();
    private List<String> newActivityIds = new ArrayList<>();

    private boolean destroyed = false;
    private boolean firstResume = true;
    private boolean manualScanning = false;
    /** 详情补全状态 */
    private boolean enrichRunning = false;
    private boolean enrichPending = false;
    private int enrichRetry = 0;
    /** 抑制刷新间隔下拉框的回调，避免恢复选择时重复弹窗 */
    private boolean suppressIntervalSelection = false;
    private File pendingUpdateApk;
    private ProgressDialog updateDialog;
    private final AtomicBoolean updateCanceled = new AtomicBoolean(false);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** 搜索防抖，避免每敲一个字就重建整张列表 */
    private final Runnable searchRenderTask = new Runnable() {
        @Override
        public void run() {
            if (!destroyed) renderActivities();
        }
    };

    /** 前台每 10 秒检查一次登录状态，及时显示/隐藏顶部重新登录入口 */
    private final Runnable sessionCheckTask = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            updateReloginEntry();
            updateSquareMonitorText();
            mainHandler.postDelayed(this, 10000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            setContentView(R.layout.activity_main);
            session = new SessionManager(this);
            prefs = new PrefsManager(this);
            repo = new ActivityRepository(this);
            achievementRepo = new AchievementRepository(this);
            signinRepo = new SigninRepository(this);
            notif = new NotificationHelper(this);
            notifStore = new NotifStore(this);

            if (getIntent().getBooleanExtra(EXTRA_INSTALL_UPDATE, false)) {
                mainHandler.postDelayed(this::installPendingUpdate, 500);
            }

            SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
            if (recovery.isManualRequired() || !session.isLoggedIn()) {
                openLogin();
                return;
            }

            // 处理状态栏/导航栏内边距，避免 UI 与系统栏重叠
            applyWindowInsets();

            contentHost = findViewById(R.id.contentHost);
            tvTitle = findViewById(R.id.tvTitle);
            tvRelogin = findViewById(R.id.tvRelogin);
            if (tvRelogin != null) {
                tvRelogin.setOnClickListener(v -> openLogin());
            }
            updateReloginEntry();
            tabHome = findViewById(R.id.tabHome);
            tabNotif = findViewById(R.id.tabNotif);
            tabSettings = findViewById(R.id.tabSettings);
            topTabsLayout = findViewById(R.id.topTabsLayout);
            tabMonitor = findViewById(R.id.tabMonitor);
            tabAchievement = findViewById(R.id.tabAchievement);
            tabPortal = findViewById(R.id.tabPortal);
            tabSignin = findViewById(R.id.tabSignin);
            webHost = findViewById(R.id.webHost);
            findViewById(R.id.tvRefresh).setOnClickListener(v -> {
                if (webHost != null && webHost.getVisibility() == View.VISIBLE) {
                    if (webView != null) webView.reload();
                    return;
                }
                if ("achievement".equals(currentTopTab)) {
                    loadAchievement();
                    return;
                }
                if ("signin".equals(currentTopTab)) {
                    if (signinController != null) signinController.quickCheck();
                    return;
                }
                if (session.isLoggedIn()) loadActivities(true);
                else Toast.makeText(this, "请先登录", Toast.LENGTH_SHORT).show();
            });

            tabHome.setOnClickListener(v -> switchToHome());
            tabNotif.setOnClickListener(v -> switchToNotifications());
            tabSettings.setOnClickListener(v -> switchToSettings());
            if (tabMonitor != null) tabMonitor.setOnClickListener(v -> switchToHome());
            if (tabAchievement != null) tabAchievement.setOnClickListener(v -> switchToAchievement());
            if (tabPortal != null) tabPortal.setOnClickListener(v -> switchToWebPage("portal"));
            if (tabSignin != null) tabSignin.setOnClickListener(v -> switchToSignin());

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
        pauseSigninPage();
        updateTabColors(0);
        if (SessionRecoveryManager.get(this).isManualRequired() || !session.isLoggedIn()) {
            openLogin();
            return;
        }
        currentTopTab = "monitor";
        achievementRequestSeq++;
        if (topTabsLayout != null) topTabsLayout.setVisibility(View.VISIBLE);
        if (webHost != null) webHost.setVisibility(View.GONE);
        if (contentHost != null) contentHost.setVisibility(View.VISIBLE);
        updateTopTabColors("monitor");
        tvTitle.setText("活动监控");
        showActivitySquare();
    }

    /** 顶部切换：平台首页（WebView 内嵌，注入当前账号令牌） */
    private void switchToWebPage(String page) {
        pauseSigninPage();
        if (SessionRecoveryManager.get(this).isManualRequired() || !session.isLoggedIn()) {
            openLogin();
            return;
        }
        if (webHost == null) return;
        updateTabColors(0);
        currentTopTab = "portal";
        achievementRequestSeq++;
        if (topTabsLayout != null) topTabsLayout.setVisibility(View.VISIBLE);
        if (contentHost != null) contentHost.setVisibility(View.GONE);
        webHost.setVisibility(View.VISIBLE);
        updateTopTabColors("portal");
        tvTitle.setText("平台首页");
        ensureWebView();
        if (webView == null) {
            Toast.makeText(this, "无法初始化网页组件，请稍后重试", Toast.LENGTH_SHORT).show();
            return;
        }
        webTargetUrl = URL_PORTAL;
        webTokensInjected = false;
        webView.loadUrl(URL_PORTAL);
    }

    /** 顶部切换：我的成就（原生界面，不走 WebView） */
    private void switchToAchievement() {
        pauseSigninPage();
        if (SessionRecoveryManager.get(this).isManualRequired() || !session.isLoggedIn()) {
            openLogin();
            return;
        }
        updateTabColors(0);
        currentTopTab = "achievement";
        if (topTabsLayout != null) topTabsLayout.setVisibility(View.VISIBLE);
        if (webHost != null) webHost.setVisibility(View.GONE);
        if (contentHost != null) contentHost.setVisibility(View.VISIBLE);
        updateTopTabColors("achievement");
        tvTitle.setText("我的成就");
        try {
            contentHost.removeAllViews();
            View view = LayoutInflater.from(this).inflate(R.layout.view_achievement, null);
            achievementView = view;
            View retry = view.findViewById(R.id.btnAchRetry);
            if (retry != null) retry.setOnClickListener(v -> loadAchievement());
            contentHost.addView(view, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            contentHost.setVisibility(View.VISIBLE);
            currentView = view;
            loadAchievement();
        } catch (Throwable t) {
            Log.e(TAG, "switchToAchievement 异常", t);
        }
    }

    private void loadAchievement() {
        if (achievementView == null || achievementRepo == null) return;
        final int seq = ++achievementRequestSeq;
        ProgressBar progress = achievementView.findViewById(R.id.achProgress);
        View error = achievementView.findViewById(R.id.achError);
        View scroll = achievementView.findViewById(R.id.achScroll);
        if (progress != null) progress.setVisibility(View.VISIBLE);
        if (error != null) error.setVisibility(View.GONE);
        if (scroll != null) scroll.setVisibility(View.INVISIBLE);
        new Thread(() -> {
            AchievementRepository.Result res;
            try {
                res = achievementRepo.loadAll();
            } catch (Throwable t) {
                res = new AchievementRepository.Result();
                res.error = "成就数据加载异常";
            }
            final AchievementRepository.Result result = res;
            mainHandler.post(() -> {
                if (destroyed || seq != achievementRequestSeq || !"achievement".equals(currentTopTab)) return;
                renderAchievement(result);
            });
        }, "AchievementLoad").start();
    }

    private void renderAchievement(AchievementRepository.Result res) {
        if (achievementView == null) return;
        ProgressBar progress = achievementView.findViewById(R.id.achProgress);
        View error = achievementView.findViewById(R.id.achError);
        View scroll = achievementView.findViewById(R.id.achScroll);
        TextView tvError = achievementView.findViewById(R.id.tvAchError);
        if (progress != null) progress.setVisibility(View.GONE);
        if (res.summary == null) {
            if (error != null) error.setVisibility(View.VISIBLE);
            if (scroll != null) scroll.setVisibility(View.GONE);
            if (tvError != null) tvError.setText(res.error == null || res.error.isEmpty() ? "成就数据加载失败" : res.error);
            updateReloginEntry();
            return;
        }
        if (error != null) error.setVisibility(View.GONE);
        if (scroll != null) scroll.setVisibility(View.VISIBLE);
        AchievementRepository.Summary s = res.summary;

        TextView headline = achievementView.findViewById(R.id.tvAchHeadline);
        if (headline != null) {
            SpannableStringBuilder sb = new SpannableStringBuilder();
            sb.append("我参加了 ");
            SpannableString num = new SpannableString(String.valueOf(s.total));
            num.setSpan(new ForegroundColorSpan(ContextCompat.getColor(this, R.color.primary)), 0, num.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            num.setSpan(new RelativeSizeSpan(1.25f), 0, num.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            num.setSpan(new StyleSpan(Typeface.BOLD), 0, num.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(num).append(" 项活动");
            headline.setText(sb);
        }
        DonutChartView donut = achievementView.findViewById(R.id.donutChart);
        if (donut != null) donut.setData(s.signUp, s.toBeStarted, s.onGoing, s.toBeCompleted, s.completed);
        TextView tvCredit = achievementView.findViewById(R.id.tvAchCredit);
        if (tvCredit != null) tvCredit.setText(String.format(Locale.CHINA, "%.1f分", s.credit));
        TextView tvAward = achievementView.findViewById(R.id.tvAchAward);
        if (tvAward != null) tvAward.setText(s.award + "个");

        LinearLayout legend = achievementView.findViewById(R.id.achLegend);
        if (legend != null) {
            legend.removeAllViews();
            String[] labels = {"报名中的活动", "待开始的活动", "进行中的活动", "待完结的活动", "已完结的活动"};
            int[] colors = {0xFF354EF5, 0xFFF6C131, 0xFF1AD3AB, 0xFFF79A41, 0xFFFA6D51};
            int[] counts = {s.signUp, s.toBeStarted, s.onGoing, s.toBeCompleted, s.completed};
            for (int i = 0; i < labels.length; i++) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rp.bottomMargin = dp(8);
                row.setLayoutParams(rp);
                View dot = new View(this);
                GradientDrawable dg = new GradientDrawable();
                dg.setColor(colors[i]);
                dg.setCornerRadius(dp(3));
                dot.setBackground(dg);
                row.addView(dot, new LinearLayout.LayoutParams(dp(14), dp(6)));
                TextView tv = new TextView(this);
                tv.setText(labels[i]);
                tv.setTextColor(Color.parseColor("#666666"));
                tv.setTextSize(12);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                lp.leftMargin = dp(8);
                row.addView(tv, lp);
                TextView cnt = new TextView(this);
                cnt.setText(String.valueOf(counts[i]));
                cnt.setTextColor(Color.parseColor("#1A1A1A"));
                cnt.setTextSize(12);
                cnt.setTypeface(null, Typeface.BOLD);
                row.addView(cnt);
                legend.addView(row);
            }
        }

        LinearLayout list = achievementView.findViewById(R.id.achDetailList);
        TextView empty = achievementView.findViewById(R.id.tvAchEmpty);
        if (list != null) {
            list.removeAllViews();
            if (res.details == null || res.details.isEmpty()) {
                if (empty != null) empty.setVisibility(View.VISIBLE);
            } else {
                if (empty != null) empty.setVisibility(View.GONE);
                for (AchievementRepository.Detail d : res.details) {
                    list.addView(buildAchievementRow(d));
                }
            }
        }
    }

    private View buildAchievementRow(AchievementRepository.Detail d) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackgroundColor(Color.WHITE);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(8);
        card.setLayoutParams(cp);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = new TextView(this);
        name.setText(d.activityName == null || d.activityName.isEmpty() ? "—" : d.activityName);
        name.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        name.setTextSize(14);
        name.setTypeface(null, Typeface.BOLD);
        left.addView(name);

        LinearLayout sub = new LinearLayout(this);
        sub.setOrientation(LinearLayout.HORIZONTAL);
        sub.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(6);
        sub.setLayoutParams(sp);

        TextView chip = new TextView(this);
        String label = d.statusLabel == null || d.statusLabel.isEmpty() ? "--" : d.statusLabel;
        chip.setText(label);
        chip.setTextSize(11);
        chip.setPadding(dp(8), dp(2), dp(8), dp(2));
        int fg;
        int bg;
        switch (d.status == null ? "" : d.status) {
            case "3": fg = 0xFF3058F0; bg = 0xFFEEF2FF; break;
            case "4": fg = 0xFFD9A300; bg = 0xFFFFF7DB; break;
            case "5": fg = 0xFF12A98A; bg = 0xFFE6F9F4; break;
            case "6": fg = 0xFFF27822; bg = 0xFFFFF0E5; break;
            case "7": fg = 0xFFEC4440; bg = 0xFFFDECEC; break;
            default: fg = 0xFF999999; bg = 0xFFF2F3F5; break;
        }
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor(bg);
        chipBg.setCornerRadius(dp(10));
        chip.setBackground(chipBg);
        chip.setTextColor(fg);
        sub.addView(chip);

        if ("1".equals(d.type)) {
            TextView typeTv = new TextView(this);
            typeTv.setText("学分申报");
            typeTv.setTextColor(Color.parseColor("#999999"));
            typeTv.setTextSize(11);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tp.leftMargin = dp(6);
            sub.addView(typeTv, tp);
        }
        left.addView(sub);
        card.addView(left);

        TextView credit = new TextView(this);
        String c = d.credit == null ? "" : d.credit.trim();
        boolean hasCredit = !c.isEmpty() && !"0".equals(c) && !"0.0".equals(c) && !"--".equals(c);
        credit.setText(hasCredit ? (c + " 分") : "--");
        credit.setTextColor(hasCredit ? ContextCompat.getColor(this, R.color.primary) : Color.parseColor("#999999"));
        credit.setTextSize(14);
        credit.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(10);
        card.addView(credit, clp);
        return card;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void pauseSigninPage() {
        if (signinController != null) {
            signinController.setActive(false);
            signinController.stop();
            signinController = null;
        }
    }

    /** 顶部切换：签到助手（原生页面） */
    private void switchToSignin() {
        if (SessionRecoveryManager.get(this).isManualRequired() || !session.isLoggedIn()) {
            openLogin();
            return;
        }
        updateTabColors(0);
        currentTopTab = "signin";
        achievementRequestSeq++;
        if (topTabsLayout != null) topTabsLayout.setVisibility(View.VISIBLE);
        if (webHost != null) webHost.setVisibility(View.GONE);
        if (contentHost != null) contentHost.setVisibility(View.VISIBLE);
        updateTopTabColors("signin");
        tvTitle.setText("签到助手");
        try {
            contentHost.removeAllViews();
            View view = LayoutInflater.from(this).inflate(R.layout.view_signin, null);
            SigninPageController.Host host = new SigninPageController.Host() {
                @Override public List<ActivityRepository.ActivityItem> getActivities() { return allActivities; }
                @Override public Map<String, SigninRepository.SignRec> getSigninMap() { return signinMap; }
                @Override public Map<String, Boolean> getMemberSigned() { return memberSigned; }
                @Override public void onSigninDataChanged() {
                    if ("monitor".equals(currentTopTab)) renderActivities();
                }
                @Override public void requestSigninRefresh(boolean force) { refreshSigninData(force); }
            };
            signinController = new SigninPageController(this, view, host);
            contentHost.addView(view, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            currentView = view;
            signinController.setActive(true);
        } catch (Throwable t) {
            Log.e(TAG, "switchToSignin 异常", t);
        }
    }

    private void updateTopTabColors(String active) {
        if (tabMonitor == null) return;
        int primary = ContextCompat.getColor(this, R.color.primary);
        int secondary = ContextCompat.getColor(this, R.color.text_secondary);
        int selBg = Color.parseColor("#EEF4FF");
        int white = ContextCompat.getColor(this, R.color.white);
        boolean m = "monitor".equals(active);
        boolean a = "achievement".equals(active);
        boolean p = "portal".equals(active);
        boolean s = "signin".equals(active);
        tabMonitor.setTextColor(m ? primary : secondary);
        tabAchievement.setTextColor(a ? primary : secondary);
        tabPortal.setTextColor(p ? primary : secondary);
        tabMonitor.setTypeface(null, m ? Typeface.BOLD : Typeface.NORMAL);
        tabAchievement.setTypeface(null, a ? Typeface.BOLD : Typeface.NORMAL);
        tabPortal.setTypeface(null, p ? Typeface.BOLD : Typeface.NORMAL);
        tabMonitor.setBackgroundColor(m ? selBg : white);
        tabAchievement.setBackgroundColor(a ? selBg : white);
        tabPortal.setBackgroundColor(p ? selBg : white);
        if (tabSignin != null) {
            tabSignin.setTextColor(s ? primary : secondary);
            tabSignin.setTypeface(null, s ? Typeface.BOLD : Typeface.NORMAL);
            tabSignin.setBackgroundColor(s ? selBg : white);
        }
    }

    private void ensureWebView() {
        if (webView != null) return;
        try {
            WebView wv = new WebView(this);
            WebSettings st = wv.getSettings();
            st.setJavaScriptEnabled(true);
            st.setDomStorageEnabled(true);
            st.setDatabaseEnabled(true);
            st.setMediaPlaybackRequiresUserGesture(false);
            st.setLoadWithOverviewMode(true);
            st.setUseWideViewPort(true);
            st.setAllowContentAccess(true);
            st.setAllowFileAccess(false);
            st.setJavaScriptCanOpenWindowsAutomatically(true);
            wv.setBackgroundColor(Color.WHITE);
            wv.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    Uri uri = request.getUrl();
                    String scheme = uri.getScheme() == null ? "" : uri.getScheme();
                    if ("http".equals(scheme) || "https".equals(scheme)) return false;
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    } catch (Throwable ignored) { }
                    return true;
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    if (webHost == null || webHost.getVisibility() != View.VISIBLE) return;
                    if (!webTokensInjected && url != null && url.startsWith(WEB_ORIGIN)) {
                        webTokensInjected = true;
                        injectWebTokensAndReload();
                    }
                }
            });
            wv.setWebChromeClient(new WebChromeClient());
            wv.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Throwable t) {
                    Toast.makeText(this, "无法打开下载链接", Toast.LENGTH_SHORT).show();
                }
            });
            webView = wv;
            webHost.addView(wv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } catch (Throwable t) {
            Log.e(TAG, "WebView 初始化失败", t);
            webView = null;
        }
    }

    private void injectWebTokensAndReload() {
        if (webView == null) return;
        final String target = webTargetUrl;
        String js = buildWebTokenJs();
        try {
            webView.evaluateJavascript(js, value -> {
                try {
                    if (webView != null && webHost != null
                            && webHost.getVisibility() == View.VISIBLE
                            && target.equals(webTargetUrl)) {
                        webView.loadUrl(target);
                    }
                } catch (Throwable ignored) { }
            });
        } catch (Throwable t) {
            try { webView.loadUrl(target); } catch (Throwable ignored) { }
        }
    }

    private String buildWebTokenJs() {
        try {
            JSONObject d = new JSONObject();
            d.put("access", session.getAccessToken());
            d.put("refresh", session.getRefreshToken());
            d.put("tenant", session.getTenantId());
            d.put("tenantName", session.getTenantName());
            d.put("username", session.getUsername());
            return "(function(){var d=" + d + ";"
                    + "function put(k,v){if(v===undefined||v===null||v==='')return;"
                    + "try{localStorage.setItem(k,JSON.stringify({c:Date.now(),e:4102444800000,v:JSON.stringify(String(v))}));}catch(e){}}"
                    + "put('ACCESS_TOKEN',d.access);put('REFRESH_TOKEN',d.refresh);"
                    + "put('TENANT_ID',d.tenant);put('TENANT_NAME',d.tenantName);put('userName',d.username);"
                    + "return 'ok';})()";
        } catch (Throwable t) {
            return "''";
        }
    }

    /** 顶部栏“重新登录”入口：无有效登录或会话已失效时显示 */
    private void updateReloginEntry() {
        if (tvRelogin == null || session == null) return;
        try {
            SessionRecoveryManager recovery = SessionRecoveryManager.get(this);
            boolean need = !session.isLoggedIn() || recovery.isPaused()
                    || recovery.isManualRequired();
            tvRelogin.setVisibility(need ? View.VISIBLE : View.GONE);
        } catch (Throwable ignored) {
        }
    }

    private void openLogin() {
        try {
            Intent intent = new Intent(this, LoginActivity.class);
            intent.putExtra(LoginActivity.EXTRA_FORCE_LOGIN, true);
            startActivity(intent);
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
            activityFilterTabs = tabs;
            activitySubFilterTabs = view.findViewById(R.id.subFilterTabs);
            activitySubFilterRow = view.findViewById(R.id.subFilterRow);
            lastRenderSignature = "";

            // 搜索
            btnSearch.setOnClickListener(v -> {
                searchKeyword = etSearch.getText().toString().trim();
                mainHandler.removeCallbacks(searchRenderTask);
                renderActivities();
            });
            etSearch.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                public void onTextChanged(CharSequence s, int a, int b, int c) { }
                public void afterTextChanged(Editable s) {
                    searchKeyword = s.toString().trim();
                    mainHandler.removeCallbacks(searchRenderTask);
                    mainHandler.postDelayed(searchRenderTask, 250);
                }
            });

            // 筛选标签（主筛选 + “已报名”二级筛选）
            for (int i = 0; i < tabs.getChildCount(); i++) {
                final int idx = i;
                tabs.getChildAt(i).setOnClickListener(v -> {
                    currentFilter = ((TextView) v).getText().toString().replaceAll("\\d+", "").trim();
                    if ("已报名".equals(currentFilter)) currentSubFilter = "全部已报名";
                    updateFilterUi();
                    renderActivities();
                    if ("已报名".equals(currentFilter) || "正在进行的活动".equals(currentFilter)) {
                        refreshSigninData(false);
                    }
                });
            }
            if (activitySubFilterTabs != null) {
                for (int i = 0; i < activitySubFilterTabs.getChildCount(); i++) {
                    final int sidx = i;
                    activitySubFilterTabs.getChildAt(i).setOnClickListener(v -> {
                        currentFilter = "已报名";
                        currentSubFilter = ((TextView) v).getText().toString().trim();
                        updateFilterUi();
                        renderActivities();
                        refreshSigninData(false);
                    });
                }
            }
            int selectedIndex = 0;
            for (int i = 0; i < tabs.getChildCount(); i++) {
                String tabText = ((TextView) tabs.getChildAt(i)).getText().toString();
                if (tabText.contains(currentFilter)) {
                    selectedIndex = i;
                    break;
                }
            }
            applyFilterTabStyle(tabs, selectedIndex);
            updateFilterUi();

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
            repo.applyDetailCache(allActivities);
            renderActivities();
            updateSquareMonitorText();
            Toast.makeText(this, "登录已失效，当前显示缓存数据", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!forceRefresh && !prefs.isAutoRefreshOnOpen()) {
            allActivities = repo.loadFromCache();
            repo.applyDetailCache(allActivities);
            renderActivities();
            updateSquareMonitorText();
            return;
        }
        if (!isNetworkAvailable() && !forceRefresh) {
            allActivities = repo.loadFromCache();
            repo.applyDetailCache(allActivities);
            renderActivities();
            Toast.makeText(this, "离线模式：显示缓存数据", Toast.LENGTH_SHORT).show();
            return;
        }
        if (swipeRefresh != null) swipeRefresh.setRefreshing(true);
        new Thread(() -> {
            List<ActivityRepository.ActivityItem> items = new ArrayList<>();
            try {
                items = repo.fetchActivities(null);
                repo.applyDetailCache(items);
            } catch (Throwable t) {
                Log.e(TAG, "加载活动失败", t);
            }
            final List<ActivityRepository.ActivityItem> result = items;
            runOnUiThread(() -> {
                allActivities = result;
                if (swipeRefresh != null) swipeRefresh.setRefreshing(false);
                renderActivities();
                if (enrichRunning) {
                    enrichPending = true;
                } else {
                    startDetailEnrichment();
                }
                updateSquareMonitorText();
                refreshSigninData(false);
            });
        }).start();
    }

    private void updateFilterUi() {
        if (activityFilterTabs != null) {
            int mainIdx = 0;
            for (int i = 0; i < activityFilterTabs.getChildCount(); i++) {
                if (((TextView) activityFilterTabs.getChildAt(i)).getText().toString().trim().equals(currentFilter)) {
                    mainIdx = i;
                    break;
                }
            }
            applyFilterTabStyle(activityFilterTabs, mainIdx);
        }
        boolean showSub = "已报名".equals(currentFilter);
        if (activitySubFilterRow != null) {
            activitySubFilterRow.setVisibility(showSub ? View.VISIBLE : View.GONE);
        }
        if (showSub && activitySubFilterTabs != null) {
            int subIdx = 0;
            for (int i = 0; i < activitySubFilterTabs.getChildCount(); i++) {
                if (((TextView) activitySubFilterTabs.getChildAt(i)).getText().toString().trim().equals(currentSubFilter)) {
                    subIdx = i;
                    break;
                }
            }
            applyFilterTabStyle(activitySubFilterTabs, subIdx);
        }
    }

    private long activityStartOf(ActivityRepository.ActivityItem item) {
        long v = item.activityStart;
        SigninRepository.SignRec rec = signinMap.get(item.id);
        if (v <= 0 && rec != null) v = rec.activityStartTime;
        return v;
    }

    private long activityEndOf(ActivityRepository.ActivityItem item) {
        long v = item.activityEnd;
        SigninRepository.SignRec rec = signinMap.get(item.id);
        if (v <= 0 && rec != null) v = rec.activityEndTime;
        return v;
    }

    private boolean itemInSignin(ActivityRepository.ActivityItem item, long now) {
        SigninRepository.SignRec rec = signinMap.get(item.id);
        long s = rec != null && rec.signInStartTime > 0 ? rec.signInStartTime : item.signStart;
        long e = rec != null && rec.signInEndTime > 0 ? rec.signInEndTime : item.signEnd;
        return s > 0 && e > 0 && s <= now && now < e;
    }

    /** 只刷新己方已报名活动：新报名立即查，其余按 55 秒节流，最多 3 并发。 */
    private void refreshSigninData(boolean force) {
        if (allActivities == null || signinRepo == null) return;
        final List<ActivityRepository.ActivityItem> regs = new ArrayList<>();
        final List<String> allIds = new ArrayList<>();
        final List<String> newIds = new ArrayList<>();
        for (ActivityRepository.ActivityItem it : allActivities) {
            if (!"1".equals(it.status) || SigninRepository.normalizeId(it.id).isEmpty()) continue;
            regs.add(it);
            allIds.add(it.id);
            if (!signinCheckedIds.contains(it.id)) newIds.add(it.id);
        }
        if (allIds.isEmpty()) return;
        long now = System.currentTimeMillis();
        final List<String> idsToFetch;
        if (force) idsToFetch = new ArrayList<>(allIds);
        else if (!newIds.isEmpty()) idsToFetch = new ArrayList<>(newIds);
        else {
            if (now - lastSigninFetchAt < 55000) return;
            idsToFetch = new ArrayList<>(allIds);
        }
        final List<ActivityRepository.ActivityItem> memberFetch = new ArrayList<>();
        for (ActivityRepository.ActivityItem it : regs) {
            if (it.registerId == null || it.registerId.isEmpty()) continue;
            if (force || idsToFetch.contains(it.id) || !memberCheckedIds.contains(it.id)) memberFetch.add(it);
        }
        if (signinFetching) return;
        signinFetching = true;
        lastSigninFetchAt = now;
        new Thread(() -> {
            Map<String, SigninRepository.SignRec> map = new HashMap<>();
            Map<String, Boolean> member = new HashMap<>();
            try {
                map = signinRepo.fetchMany(idsToFetch);
                for (ActivityRepository.ActivityItem it : memberFetch) {
                    Boolean signed = signinRepo.fetchMemberSigned(it.id, it.registerId);
                    if (signed != null) member.put(it.id, signed);
                }
            } catch (Throwable t) {
                Log.e(TAG, "refreshSigninData 异常", t);
            }
            final Map<String, SigninRepository.SignRec> mapFinal = map;
            final Map<String, Boolean> memberFinal = member;
            runOnUiThread(() -> {
                signinFetching = false;
                signinMap.putAll(mapFinal);
                signinCheckedIds.addAll(idsToFetch);
                memberSigned.putAll(memberFinal);
                memberCheckedIds.addAll(memberFinal.keySet());
                if ("monitor".equals(currentTopTab)) renderActivities();
                if (signinController != null) signinController.onDataUpdated();
            });
        }, "SigninRefresh").start();
    }

    private void applyFilterTabStyle(LinearLayout tabs, int selectedIndex) {
        if (tabs == null) return;
        for (int j = 0; j < tabs.getChildCount(); j++) {
            TextView t = (TextView) tabs.getChildAt(j);
            if (j == selectedIndex) {
                t.setBackgroundColor(ContextCompat.getColor(this, R.color.primary));
                t.setTextColor(Color.WHITE);
                t.setTypeface(null, android.graphics.Typeface.BOLD);
            } else {
                t.setBackgroundColor(ContextCompat.getColor(this, R.color.white));
                t.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
                t.setTypeface(null, android.graphics.Typeface.NORMAL);
            }
        }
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
            visibleActivities = filtered;
            long sigNow = System.currentTimeMillis();
            StringBuilder sig = new StringBuilder();
            sig.append(currentFilter).append('|').append(currentSubFilter).append('|')
                    .append(searchKeyword).append('|').append(prefs.getSortPrimary()).append('|')
                    .append(prefs.getSortSecondary());
            for (ActivityRepository.ActivityItem it : filtered) {
                sig.append('|').append(it.id).append(',').append(it.status).append(',')
                        .append(it.name).append(',').append(it.activityText).append(',')
                        .append(it.signText).append(',').append(it.place).append(',')
                        .append(it.credits).append(',').append(it.full).append(',')
                        .append(itemInSignin(it, sigNow));
            }
            String signature = sig.toString();
            int totalNow = repo.getLastTotal();
            if (totalNow <= 0) totalNow = allActivities.size();
            if (signature.equals(lastRenderSignature)
                    && (activityListContainer.getChildCount() > 1
                    || (filtered.isEmpty() && tvEmpty.getVisibility() == View.VISIBLE))) {
                tvPageInfo.setText("共 " + totalNow + " 条 · 当前 " + filtered.size() + " 条");
                return;
            }
            lastRenderSignature = signature;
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
            long now = System.currentTimeMillis();
            boolean match;
            switch (currentFilter) {
                case "未报名": match = "4".equals(st); break;
                case "审核中": match = "0".equals(st); break;
                case "已报名":
                    match = "1".equals(st);
                    if (match && "正在签到的报名活动".equals(currentSubFilter)) {
                        match = itemInSignin(item, now);
                    } else if (match && "已经结束（已报名）".equals(currentSubFilter)) {
                        long end = activityEndOf(item);
                        match = end > 0 && end <= now;
                    }
                    break;
                case "正在进行的活动": {
                    long start = activityStartOf(item);
                    long end = activityEndOf(item);
                    match = start > 0 && end > 0 && start <= now && now < end;
                    break;
                }
                case "报名失败": match = "2".equals(st); break;
                case "取消报名": match = "3".equals(st); break;
                default: match = true;
            }
            if (match) result.add(item);
        }
        sortActivities(result);
        return result;
    }

    /** 按用户设置的主/次排序方式排列活动 */
    private void sortActivities(List<ActivityRepository.ActivityItem> list) {
        if (list == null || list.size() <= 1) return;
        final int primary = prefs.getSortPrimary();
        final int secondary = prefs.getSortSecondary();
        Collections.sort(list, (a, b) -> {
            int result = compareBySortMode(a, b, primary);
            if (result != 0) return result;
            result = compareBySortMode(a, b, secondary);
            if (result != 0) return result;
            return a.id.compareTo(b.id);
        });
    }

    private static int compareBySortMode(ActivityRepository.ActivityItem a,
                                         ActivityRepository.ActivityItem b, int mode) {
        switch (mode) {
            case PrefsManager.SORT_ACTIVITY_ASC:
                return compareTimeAsc(a.activityStart, b.activityStart);
            case PrefsManager.SORT_ACTIVITY_DESC:
                return compareTimeDesc(a.activityStart, b.activityStart);
            case PrefsManager.SORT_PUBLISH_DESC:
                return compareTimeDesc(a.publishTime, b.publishTime);
            case PrefsManager.SORT_PUBLISH_ASC:
                return compareTimeAsc(a.publishTime, b.publishTime);
            default:
                return 0;
        }
    }

    /** 时间升序，缺少时间的排在最后 */
    private static int compareTimeAsc(long a, long b) {
        if (a == b) return 0;
        if (a <= 0) return 1;
        if (b <= 0) return -1;
        return a < b ? -1 : 1;
    }

    /** 时间降序，缺少时间的排在最后 */
    private static int compareTimeDesc(long a, long b) {
        if (a == b) return 0;
        if (a <= 0) return 1;
        if (b <= 0) return -1;
        return a > b ? -1 : 1;
    }

    private View createActivityCard(ActivityRepository.ActivityItem item, int index) {
        View card = LayoutInflater.from(this).inflate(R.layout.item_activity_card, null);
        TextView tvName = card.findViewById(R.id.tvActivityName);
        TextView tvBadge = card.findViewById(R.id.tvStatusBadge);
        TextView tvBtn = card.findViewById(R.id.tvSignupBtn);
        TextView tvId = card.findViewById(R.id.tvId);

        tvName.setText(item.name);
        tvId.setText("infoId: " + item.id);
        card.setTag(item.id);

        String st = item.status == null ? "" : item.status;
        String badgeText;
        int badgeColor;
        if ("4".equals(st)) { badgeText = "未报名"; badgeColor = Color.parseColor("#E6A817"); }
        else if ("0".equals(st)) { badgeText = "审核中"; badgeColor = Color.parseColor("#4A90E2"); }
        else if ("1".equals(st)) { badgeText = "已报名"; badgeColor = Color.parseColor("#1AB388"); }
        else if ("2".equals(st)) { badgeText = "报名失败"; badgeColor = Color.parseColor("#F56C6C"); }
        else if ("3".equals(st)) { badgeText = "取消报名"; badgeColor = Color.parseColor("#909399"); }
        else { badgeText = "活动"; badgeColor = Color.parseColor("#909399"); }
        if (newActivityIds.contains(item.id)) badgeText = badgeText + " · NEW";
        tvBadge.setText(badgeText);
        tvBadge.setTextColor(badgeColor);
        tvBadge.setVisibility(View.VISIBLE);

        bindActivityInfo(card, item);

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

        card.setOnClickListener(v -> openDetail(item));
        return card;
    }

    /** 绑定活动卡片的时间/学分/地点/人数信息 */
    private void bindActivityInfo(View card, ActivityRepository.ActivityItem item) {
        if (card == null || item == null) return;
        TextView tvInfoTime = card.findViewById(R.id.tvInfoTime);
        TextView tvInfoMeta = card.findViewById(R.id.tvInfoMeta);
        TextView tvInfoLimit = card.findViewById(R.id.tvInfoLimit);
        if (tvInfoTime == null) return;

        StringBuilder times = new StringBuilder();
        if (item.signupText != null && !item.signupText.isEmpty()) {
            times.append("报名时间：").append(item.signupText);
        }
        if (item.activityText != null && !item.activityText.isEmpty()) {
            if (times.length() > 0) times.append('\n');
            times.append("活动时间：").append(item.activityText);
        }
        if (item.signText != null && !item.signText.isEmpty()) {
            if (times.length() > 0) times.append('\n');
            times.append("签到时间：").append(item.signText);
        }
        tvInfoTime.setText(times.length() > 0 ? times.toString() : "报名时间：—");
        tvInfoTime.setVisibility(View.VISIBLE);

        String credits = item.credits == null ? "" : item.credits.trim();
        String place = item.place == null ? "" : item.place.trim();
        if (tvInfoMeta != null) {
            if (credits.isEmpty() && place.isEmpty()) {
                tvInfoMeta.setVisibility(View.GONE);
            } else {
                StringBuilder meta = new StringBuilder();
                if (!credits.isEmpty()) meta.append("学分：").append(credits);
                if (!place.isEmpty()) {
                    if (meta.length() > 0) meta.append("    ");
                    meta.append("活动地点：").append(place);
                }
                tvInfoMeta.setText(meta.toString());
                tvInfoMeta.setVisibility(View.VISIBLE);
            }
        }

        if (tvInfoLimit != null) {
            String limitText = item.limitText == null ? "" : item.limitText;
            if (limitText.isEmpty()) {
                tvInfoLimit.setVisibility(View.GONE);
            } else {
                tvInfoLimit.setText(limitText);
                tvInfoLimit.setTextColor(ContextCompat.getColor(this,
                        item.full ? R.color.red : R.color.text_secondary));
                tvInfoLimit.setVisibility(View.VISIBLE);
            }
        }
    }

    /** 后台补全活动详情（活动时间/签到/学分/地点），仅在允许且非低功耗模式下执行 */
    private void startDetailEnrichment() {
        if (destroyed || activityListContainer == null) return;
        if (enrichRunning) return;
        if (!prefs.isEnrichDetailEnabled() || prefs.isLowPowerMode()) return;
        if (visibleActivities == null || visibleActivities.isEmpty()) return;
        if (!activityListContainer.isAttachedToWindow()) {
            // 界面尚未挂载，稍后重试，避免错过补全
            if (enrichRetry < 3) {
                enrichRetry++;
                mainHandler.postDelayed(this::startDetailEnrichment, 600);
            }
            return;
        }
        enrichRetry = 0;
        enrichRunning = true;
        List<ActivityRepository.ActivityItem> targets = visibleActivities == null
                || visibleActivities.isEmpty() ? allActivities : visibleActivities;
        repo.enrichDetails(new ArrayList<>(targets), new ActivityRepository.DetailListener() {
            @Override
            public void onDetailUpdated(ActivityRepository.ActivityItem item) {
                runOnUiThread(() -> {
                    if (destroyed || activityListContainer == null) return;
                    View card = activityListContainer.findViewWithTag(item.id);
                    if (card != null) bindActivityInfo(card, item);
                });
            }

            @Override
            public void onComplete() {
                runOnUiThread(() -> {
                    enrichRunning = false;
                    if (enrichPending) {
                        enrichPending = false;
                        startDetailEnrichment();
                    }
                });
            }
        });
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
        pauseSigninPage();
        updateTabColors(1);
        currentTopTab = "other";
        achievementRequestSeq++;
        if (topTabsLayout != null) topTabsLayout.setVisibility(View.GONE);
        if (webHost != null) webHost.setVisibility(View.GONE);
        if (contentHost != null) contentHost.setVisibility(View.VISIBLE);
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
        pauseSigninPage();
        updateTabColors(2);
        currentTopTab = "other";
        achievementRequestSeq++;
        if (topTabsLayout != null) topTabsLayout.setVisibility(View.GONE);
        if (webHost != null) webHost.setVisibility(View.GONE);
        if (contentHost != null) contentHost.setVisibility(View.VISIBLE);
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
        Switch swEnrichDetail = view.findViewById(R.id.switchEnrichDetail);
        Spinner spinner = view.findViewById(R.id.spinnerInterval);
        Button btnCustomInterval = view.findViewById(R.id.btnCustomInterval);
        Spinner spinnerStart = view.findViewById(R.id.spinnerStartHour);
        Spinner spinnerEnd = view.findViewById(R.id.spinnerEndHour);
        Spinner spinnerSortPrimary = view.findViewById(R.id.spinnerSortPrimary);
        Spinner spinnerSortSecondary = view.findViewById(R.id.spinnerSortSecondary);
        TextView tvStatus = view.findViewById(R.id.tvStatusDetail);
        TextView tvSession = view.findViewById(R.id.tvSessionStatus);
        Button btnBattery = view.findViewById(R.id.btnBattery);
        Button btnLogout = view.findViewById(R.id.btnLogout);
        Button btnScanNow = view.findViewById(R.id.btnScanNow);
        Button btnCheckUpdate = view.findViewById(R.id.btnCheckUpdate);
        TextView tvCurrentVersion = view.findViewById(R.id.tvCurrentVersion);
        Switch swAutoSignin = view.findViewById(R.id.switchAutoSignin);
        EditText etAutoSigninAccount = view.findViewById(R.id.etAutoSigninAccount);
        EditText etAutoSigninPassword = view.findViewById(R.id.etAutoSigninPassword);
        swAutoSignin.setChecked(prefs.isAutoSigninEnabled());
        etAutoSigninAccount.setText(prefs.getAutoSigninAccount());
        etAutoSigninPassword.setText(prefs.getAutoSigninPassword());
        swAutoSignin.setOnCheckedChangeListener((b, v) -> {
            prefs.setAutoSigninEnabled(v);
            Toast.makeText(this, v ? "自动签到已开启（最多尝试 3 次）" : "自动签到已关闭", Toast.LENGTH_SHORT).show();
        });
        etAutoSigninAccount.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { prefs.setAutoSigninAccount(s == null ? "" : s.toString().trim()); }
        });
        etAutoSigninPassword.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { prefs.setAutoSigninPassword(s == null ? "" : s.toString()); }
        });

        swMonitor.setChecked(prefs.isMonitorEnabled());
        swNew.setChecked(prefs.notifyNew());
        swStatus.setChecked(prefs.notifyStatus());
        swError.setChecked(prefs.notifyError());
        swLowPower.setChecked(prefs.isLowPowerMode());
        swExactAlarm.setChecked(prefs.isExactAlarmEnabled());
        swScanWakeLock.setChecked(prefs.isScanWakeLock());
        swImageAutoLoad.setChecked(prefs.isImageAutoLoad());
        swAutoRefresh.setChecked(prefs.isAutoRefreshOnOpen());
        swEnrichDetail.setChecked(prefs.isEnrichDetailEnabled());
        tvCurrentVersion.setText(localVersionText());
        btnCheckUpdate.setOnClickListener(v -> checkForUpdate(btnCheckUpdate));

        String[] intervals = {"15 分钟", "30 分钟", "45 分钟", "60 分钟", "自定义"};
        int[] values = {15, 30, 45, 60};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, intervals);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        int cur = prefs.getScanInterval();
        int preset = presetIndex(cur);
        if (preset >= 0) {
            spinner.setSelection(preset);
        } else {
            intervals[4] = "自定义（" + cur + " 分钟）";
            adapter.notifyDataSetChanged();
            spinner.setSelection(4);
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

        String[] sortOptions = {"活动开始时间（早→晚）", "活动开始时间（晚→早）",
                "发布时间（新→旧）", "发布时间（旧→新）"};
        ArrayAdapter<String> sortAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, sortOptions);
        sortAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerSortPrimary.setAdapter(sortAdapter);
        ArrayAdapter<String> sortAdapter2 = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, sortOptions);
        sortAdapter2.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerSortSecondary.setAdapter(sortAdapter2);
        spinnerSortPrimary.setSelection(Math.max(0, Math.min(3, prefs.getSortPrimary())));
        spinnerSortSecondary.setSelection(Math.max(0, Math.min(3, prefs.getSortSecondary())));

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
        swEnrichDetail.setOnCheckedChangeListener((b, v) -> {
            prefs.setEnrichDetailEnabled(v);
            tvStatus.setText(settingsStatusText());
            if (v && !prefs.isLowPowerMode()) startDetailEnrichment();
        });
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (binding[0]) return;
                if (suppressIntervalSelection) {
                    suppressIntervalSelection = false;
                    return;
                }
                if (pos == 4) {
                    // 已经是自定义值时不再重复弹窗，改用右侧“自定义”按钮修改
                    if (presetIndex(prefs.getScanInterval()) < 0) return;
                    promptCustomInterval(spinner, adapter, intervals, () -> {
                        tvStatus.setText(settingsStatusText());
                        rescheduleMonitorIfNeeded();
                    });
                    return;
                }
                if (values[pos] == prefs.getScanInterval()) return;
                prefs.setScanInterval(values[pos]);
                intervals[4] = "自定义";
                adapter.notifyDataSetChanged();
                tvStatus.setText(settingsStatusText());
                rescheduleMonitorIfNeeded();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        btnCustomInterval.setOnClickListener(v -> promptCustomInterval(spinner, adapter, intervals, () -> {
            tvStatus.setText(settingsStatusText());
            rescheduleMonitorIfNeeded();
        }));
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
        spinnerSortPrimary.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (binding[0]) return;
                prefs.setSortPrimary(pos);
                Toast.makeText(MainActivity.this, "主排序已更新", Toast.LENGTH_SHORT).show();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        spinnerSortSecondary.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (binding[0]) return;
                prefs.setSortSecondary(pos);
                Toast.makeText(MainActivity.this, "次排序已更新", Toast.LENGTH_SHORT).show();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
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

    private static int presetIndex(int minutes) {
        if (minutes == 15) return 0;
        if (minutes == 30) return 1;
        if (minutes == 45) return 2;
        if (minutes == 60) return 3;
        return -1;
    }

    /** 自定义刷新间隔：5 - 1440 分钟 */
    private void promptCustomInterval(Spinner spinner, ArrayAdapter<String> adapter,
                                      String[] labels, Runnable afterChange) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("5 - 1440");
        int current = prefs.getScanInterval();
        input.setText(String.valueOf(current));
        input.setSelection(input.getText().length());

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("自定义刷新间隔")
                .setMessage("单位：分钟，范围 5 - 1440\n数值越小越耗电")
                .setView(input)
                .setPositiveButton("确定", null)
                .setNegativeButton("取消", (d, w) -> revertIntervalSelection(spinner))
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    int minutes;
                    try {
                        minutes = Integer.parseInt(input.getText().toString().trim());
                    } catch (Exception e) {
                        Toast.makeText(this, "请输入数字", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (minutes < 5 || minutes > 1440) {
                        Toast.makeText(this, "范围 5 - 1440 分钟", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    prefs.setScanInterval(minutes);
                    labels[4] = "自定义（" + minutes + " 分钟）";
                    adapter.notifyDataSetChanged();
                    if (spinner.getSelectedItemPosition() != 4) {
                        suppressIntervalSelection = true;
                        spinner.setSelection(4);
                    }
                    dialog.dismiss();
                    if (afterChange != null) afterChange.run();
                }));
        dialog.show();
    }

    private void revertIntervalSelection(Spinner spinner) {
        int index = presetIndex(prefs.getScanInterval());
        if (index >= 0 && spinner.getSelectedItemPosition() == 4) {
            suppressIntervalSelection = true;
            spinner.setSelection(index);
        }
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

    private void dismissUpdateDialog() {
        try {
            if (updateDialog != null && updateDialog.isShowing()) {
                updateDialog.dismiss();
            }
        } catch (Throwable ignored) {
        }
        updateDialog = null;
    }

    private void downloadUpdate(UpdateRepository.UpdateInfo info) {
        updateCanceled.set(false);
        dismissUpdateDialog();
        updateDialog = new ProgressDialog(this);
        updateDialog.setTitle("正在下载更新");
        updateDialog.setMessage(info.assetName);
        updateDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        updateDialog.setMax(100);
        updateDialog.setCanceledOnTouchOutside(false);
        updateDialog.setCancelable(true);
        updateDialog.setOnCancelListener(d -> {
            updateCanceled.set(true);
            Toast.makeText(this, "已取消下载", Toast.LENGTH_SHORT).show();
        });
        updateDialog.setButton(DialogInterface.BUTTON_NEGATIVE, "取消",
                (d, which) -> {
                    updateCanceled.set(true);
                    d.dismiss();
                });
        updateDialog.show();

        new Thread(() -> {
            try {
                File apk = UpdateRepository.download(getApplicationContext(), info,
                        (percent, downloaded, total) -> {
                            if (!destroyed && updateDialog != null && updateDialog.isShowing()) {
                                runOnUiThread(() -> {
                                    if (updateDialog != null) updateDialog.setProgress(percent);
                                });
                            }
                        }, updateCanceled);
                runOnUiThread(() -> {
                    if (destroyed) {
                        prefs.setPendingUpdatePath(apk.getAbsolutePath());
                        notif.showUpdateReady();
                        return;
                    }
                    dismissUpdateDialog();
                    pendingUpdateApk = apk;
                    prefs.setPendingUpdatePath(apk.getAbsolutePath());
                    notif.cancelUpdate();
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
            } catch (UpdateRepository.DownloadCanceledException e) {
                runOnUiThread(() -> {
                    dismissUpdateDialog();
                    if (!destroyed) {
                        Toast.makeText(this, "已取消下载", Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    dismissUpdateDialog();
                    if (!destroyed) {
                        Toast.makeText(this,
                                "下载失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private void installPendingUpdate() {
        if (pendingUpdateApk == null || !pendingUpdateApk.exists()) {
            String path = prefs.getPendingUpdatePath();
            if (path != null && !path.isEmpty()) {
                File saved = new File(path);
                if (saved.exists()) pendingUpdateApk = saved;
            }
        }
        if (pendingUpdateApk == null || !pendingUpdateApk.exists()) {
            Toast.makeText(this, "安装包不存在，请重新下载", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!UpdateInstaller.canInstall(this)) {
            Toast.makeText(this, "仍未授权安装权限", Toast.LENGTH_LONG).show();
            return;
        }
        notif.cancelUpdate();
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
        if (intent != null && intent.getBooleanExtra(EXTRA_INSTALL_UPDATE, false)) {
            mainHandler.postDelayed(this::installPendingUpdate, 300);
        }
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
        updateReloginEntry();
        mainHandler.removeCallbacks(sessionCheckTask);
        mainHandler.postDelayed(sessionCheckTask, 1000);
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
                && tvTitle != null && "活动监控".contentEquals(tvTitle.getText())
                && (webHost == null || webHost.getVisibility() != View.VISIBLE)) {
            loadActivities(false);
        }
    }

    @Override
    protected void onPause() {
        mainHandler.removeCallbacks(sessionCheckTask);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        try {
            if (("achievement".equals(currentTopTab) || "signin".equals(currentTopTab))
                    && contentHost != null && contentHost.getVisibility() == View.VISIBLE) {
                switchToHome();
                return;
            }
            if (webHost != null && webHost.getVisibility() == View.VISIBLE) {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    switchToHome();
                }
                return;
            }
        } catch (Throwable ignored) { }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        mainHandler.removeCallbacks(sessionCheckTask);
        mainHandler.removeCallbacks(searchRenderTask);
        updateCanceled.set(true);
        dismissUpdateDialog();
        try {
            if (webView != null) {
                webView.loadUrl("about:blank");
                webView.destroy();
                webView = null;
            }
        } catch (Throwable ignored) { }
        super.onDestroy();
    }
}
