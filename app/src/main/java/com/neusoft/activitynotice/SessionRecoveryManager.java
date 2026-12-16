package com.neusoft.activitynotice;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * 登录失效恢复：
 * - 第一次被踢：等待 10 分钟，再尝试刷新；失败则通知/前台弹验证码。
 * - 连续被踢 3 次：停止自动恢复，要求手动登录。
 * - 验证码通过后自动使用保存的账号密码登录。
 */
public class SessionRecoveryManager {
    public static final String STATE_VALID = "valid";
    public static final String STATE_WAITING = "waiting";
    public static final String STATE_READY = "ready";
    public static final String STATE_VERIFYING = "verifying";
    public static final String STATE_MANUAL = "manual";

    private static final long RECOVERY_DELAY_MS = 10 * 60 * 1000L;
    private static final long STABLE_RESET_MS = 15 * 60 * 1000L;
    private static final int MAX_KICKS = 3;
    private static final int RECOVERY_REQUEST_CODE = 30021;

    private static SessionRecoveryManager instance;

    private final Context context;
    private final PrefsManager prefs;
    private final SessionManager session;
    private final CredentialStore credentials;
    private final AuthRepository auth;
    private final NotificationHelper notifier;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean sheetShowing;

    private SessionRecoveryManager(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new PrefsManager(this.context);
        this.session = new SessionManager(this.context);
        this.credentials = new CredentialStore(this.context);
        this.auth = new AuthRepository(this.context);
        this.notifier = new NotificationHelper(this.context);
    }

    public static synchronized SessionRecoveryManager get(Context context) {
        if (instance == null) {
            instance = new SessionRecoveryManager(context.getApplicationContext());
        }
        return instance;
    }

    public synchronized void onAuthExpired() {
        String state = prefs.getAuthState();
        if (STATE_WAITING.equals(state) || STATE_READY.equals(state)
                || STATE_VERIFYING.equals(state) || STATE_MANUAL.equals(state)) {
            return;
        }

        long now = System.currentTimeMillis();
        long last = prefs.getLastKickAt();
        if (last > 0 && now - last > STABLE_RESET_MS) {
            prefs.setKickCount(0);
        }
        int kickCount = prefs.getKickCount() + 1;
        prefs.setKickCount(kickCount);
        prefs.setLastKickAt(now);
        prefs.setAuthExpiredAt(now);
        prefs.setMonitorPausedByAuth(true);
        prefs.setRecoveryFailCount(0);
        MonitorService.pauseForAuth(context);

        if (kickCount >= MAX_KICKS) {
            prefs.setAuthState(STATE_MANUAL);
            session.markSessionInvalid();
            notifier.showSessionRecovery(
                    "自动恢复已停止",
                    "账号多次被其他设备顶下线，请手动登录后继续监控",
                    true);
            Activity current = AppVisibility.getCurrentActivity();
            if (current != null) {
                mainHandler.post(this::startLoginActivity);
            }
            return;
        }

        prefs.setAuthState(STATE_WAITING);
        notifyAuthStateChanged();
        scheduleRecovery();
    }

    private void notifyAuthStateChanged() {
        Activity current = AppVisibility.getCurrentActivity();
        if (current instanceof MainActivity) {
            mainHandler.post(((MainActivity) current)::onAuthStateChanged);
        }
    }

    private void scheduleRecovery() {
        try {
            cancelRecoveryAlarm();
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(context, RecoveryReceiver.class);
            intent.setAction(RecoveryReceiver.ACTION_RECOVERY);
            PendingIntent pi = PendingIntent.getBroadcast(context, RECOVERY_REQUEST_CODE, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            long trigger = System.currentTimeMillis() + RECOVERY_DELAY_MS;
            boolean useExact = prefs.isExactAlarmEnabled()
                    && (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || am.canScheduleExactAlarms());
            if (!useExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, trigger, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    private void cancelRecoveryAlarm() {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            Intent intent = new Intent(context, RecoveryReceiver.class);
            intent.setAction(RecoveryReceiver.ACTION_RECOVERY);
            PendingIntent pi = PendingIntent.getBroadcast(context, RECOVERY_REQUEST_CODE, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (am != null) am.cancel(pi);
        } catch (Throwable ignored) {
        }
    }

    public void onRecoveryTimer() {
        onRecoveryTimer(null);
    }

    public void onRecoveryTimer(final Runnable done) {
        String state = prefs.getAuthState();
        if (!STATE_WAITING.equals(state) && !STATE_READY.equals(state)) {
            if (done != null) done.run();
            return;
        }
        new Thread(() -> {
            boolean refreshed = auth.refreshToken();
            if (refreshed) {
                prefs.setAuthState(STATE_VALID);
                prefs.setMonitorPausedByAuth(false);
                prefs.setNeedsResumeOnOpen(false);
                prefs.setRecoveryFailCount(0);
                notifier.cancelSessionRecovery();
                MonitorService.resumeAfterAuth(context, true);
                Activity current = AppVisibility.getCurrentActivity();
                if (current instanceof MainActivity) {
                    mainHandler.post(((MainActivity) current)::onAuthRecovered);
                }
            } else {
                prefs.setAuthState(STATE_READY);
                notifyAuthStateChanged();
                showRecoveryEntry();
            }
            if (done != null) done.run();
        }).start();
    }

    private void showRecoveryEntry() {
        Activity activity = AppVisibility.getCurrentActivity();
        if (activity == null || activity.isFinishing()) {
            notifier.showSessionRecovery(
                    "登录状态已失效",
                    "点击完成安全验证，App 将自动恢复活动监控",
                    false);
            return;
        }
        mainHandler.post(() -> showCaptchaSheet(activity));
    }

    public void showRecoveryEntryForCurrentActivity() {
        String state = prefs.getAuthState();
        if (STATE_MANUAL.equals(state)) {
            startLoginActivity();
            return;
        }
        if (!STATE_READY.equals(state)) {
            return;
        }
        Activity activity = AppVisibility.getCurrentActivity();
        if (activity != null && !activity.isFinishing()) {
            showCaptchaSheet(activity);
        } else {
            startLoginActivity();
        }
    }

    private void showCaptchaSheet(Activity activity) {
        if (sheetShowing || activity.isFinishing()) return;
        if (!credentials.hasCredentials()) {
            startLoginActivity();
            return;
        }
        String tenant = session.getTenantId();
        if (tenant.isEmpty()) tenant = credentials.getTenantId();
        if (tenant.isEmpty()) {
            startLoginActivity();
            return;
        }
        sheetShowing = true;
        prefs.setAuthState(STATE_VERIFYING);
        CaptchaBottomSheet.show(activity, tenant, new CaptchaBottomSheet.Listener() {
            @Override
            public void onVerified(String captchaVerification) {
                sheetShowing = false;
                prefs.setAuthState(STATE_VERIFYING);
                loginWithStoredCredentials(activity, captchaVerification);
            }

            @Override
            public void onCancelled() {
                sheetShowing = false;
                prefs.setAuthState(STATE_READY);
                notifyAuthStateChanged();
            }
        });
    }

    private void loginWithStoredCredentials(Activity activity, String captchaVerification) {
        if (!credentials.hasCredentials()) {
            startLoginActivity();
            return;
        }
        String tenantId = credentials.getTenantId();
        if (tenantId.isEmpty()) tenantId = session.getTenantId();
        final String loginTenant = tenantId;
        new Thread(() -> {
            AuthRepository.LoginResult result = auth.login(
                    credentials.getTenantName(),
                    credentials.getUsername(),
                    credentials.getPassword(),
                    captchaVerification,
                    loginTenant);
            mainHandler.post(() -> {
                if (result.success) {
                    prefs.setAuthState(STATE_VALID);
                    prefs.setMonitorPausedByAuth(false);
                    prefs.setNeedsResumeOnOpen(false);
                    prefs.setRecoveryFailCount(0);
                    notifier.cancelSessionRecovery();
                    MonitorService.resumeAfterAuth(context, true);
                    if (activity != null && !activity.isFinishing()) {
                        if (activity instanceof MainActivity) {
                            ((MainActivity) activity).onAuthRecovered();
                        } else if (activity instanceof ActivityDetailActivity) {
                            activity.recreate();
                        }
                        Toast.makeText(activity, "登录成功，监控已恢复", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    int fails = prefs.getRecoveryFailCount() + 1;
                    prefs.setRecoveryFailCount(fails);
                    if (fails >= 2) {
                        prefs.setAuthState(STATE_MANUAL);
                        session.markSessionInvalid();
                        notifier.showSessionRecovery(
                                "自动恢复失败",
                                "请手动登录后继续监控",
                                true);
                        Activity current = AppVisibility.getCurrentActivity();
                        if (current != null) {
                            mainHandler.post(this::startLoginActivity);
                        }
                    } else {
                        prefs.setAuthState(STATE_READY);
                        notifyAuthStateChanged();
                        if (activity != null && !activity.isFinishing()) {
                            Toast.makeText(activity,
                                    result.message == null ? "自动登录失败，请重试" : result.message,
                                    Toast.LENGTH_LONG).show();
                        }
                        mainHandler.post(this::showRecoveryEntry);
                    }
                }
            });
        }).start();
    }

    public void onManualLoginSuccess() {
        prefs.resetRecoveryState();
        notifier.cancelSessionRecovery();
        MonitorService.resumeAfterAuth(context, true);
    }

    public void startLoginActivity() {
        try {
            Intent intent = new Intent(context, LoginActivity.class);
            intent.putExtra(LoginActivity.EXTRA_FORCE_LOGIN, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    /** 设备重启后恢复尚未执行的 10 分钟计时。 */
    public void rescheduleIfNeeded() {
        String state = prefs.getAuthState();
        if (STATE_WAITING.equals(state)) {
            scheduleRecovery();
        } else if (STATE_READY.equals(state)) {
            notifier.showSessionRecovery(
                    "登录状态已失效",
                    "点击完成安全验证，App 将自动恢复活动监控",
                    false);
        }
    }

    public boolean isPaused() {
        String state = prefs.getAuthState();
        return STATE_WAITING.equals(state) || STATE_READY.equals(state)
                || STATE_VERIFYING.equals(state) || STATE_MANUAL.equals(state)
                || prefs.isMonitorPausedByAuth();
    }

    public boolean isManualRequired() {
        return STATE_MANUAL.equals(prefs.getAuthState());
    }

    public String getState() {
        return prefs.getAuthState();
    }
}
