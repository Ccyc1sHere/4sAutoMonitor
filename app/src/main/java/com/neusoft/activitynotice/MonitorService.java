package com.neusoft.activitynotice;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import androidx.core.content.ContextCompat;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 前台监控服务 - 定时扫描活动并发送通知
 * 针对小米 OS4 / 高版本 Android 做了前台服务兼容性加固
 */
public class MonitorService extends Service {
    public static final String ACTION_START = "com.neusoft.activitynotice.START";
    public static final String ACTION_DO_SCAN = "com.neusoft.activitynotice.DO_SCAN";
    public static final String ACTION_STOP = "com.neusoft.activitynotice.STOP";
    private static final String TAG = "MonitorService";

    private PrefsManager prefs;
    private SessionManager session;
    private ActivityRepository repo;
    private NotificationHelper notif;
    private AlarmManager alarmManager;
    private boolean foregroundStarted = false;
    private final AtomicBoolean scanning = new AtomicBoolean(false);

    /** 登录失效时暂停扫描并停止前台服务。 */
    public static void pauseForAuth(Context context) {
        try {
            cancelScanAlarm(context);
            context.stopService(new Intent(context, MonitorService.class));
        } catch (Throwable ignored) {
        }
    }

    /** 恢复后重新启动服务并立即扫描。 */
    public static void resumeAfterAuth(Context context, boolean immediateScan) {
        try {
            if (!new PrefsManager(context).isMonitorEnabled()) return;
            Intent intent = new Intent(context, MonitorService.class);
            intent.setAction(immediateScan ? ACTION_DO_SCAN : ACTION_START);
            ContextCompat.startForegroundService(context, intent);
        } catch (Throwable t) {
            try {
                new PrefsManager(context).setNeedsResumeOnOpen(true);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void cancelScanAlarm(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            Intent intent = new Intent(context, ScanReceiver.class);
            intent.setAction(ScanReceiver.ACTION_SCAN);
            PendingIntent pi = PendingIntent.getBroadcast(context, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (am != null) am.cancel(pi);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            prefs = new PrefsManager(this);
            session = new SessionManager(this);
            repo = new ActivityRepository(this);
            notif = new NotificationHelper(this);
            alarmManager = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        } catch (Throwable t) {
            Log.e(TAG, "onCreate 异常", t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            cancelAlarm();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (prefs != null && prefs.isMonitorPausedByAuth()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        // 关键修复：严格保护 startForeground，失败不能导致进程崩溃
        startForegroundSafely();
        final boolean lowPower = prefs != null && prefs.isLowPowerMode();

        try {
            if (ACTION_DO_SCAN.equals(action)) {
                if (scanning.compareAndSet(false, true)) {
                    new Thread(() -> {
                        try {
                            performScan();
                            if (prefs != null && !prefs.isMonitorPausedByAuth()) {
                                scheduleNext();
                            }
                        } finally {
                            scanning.set(false);
                            if (lowPower) stopLowPowerService();
                        }
                    }, "ActivityNotice-Scan").start();
                }
            } else if (prefs != null && !prefs.isMonitorPausedByAuth()) {
                scheduleNext();
                if (lowPower) stopLowPowerService();
            }
        } catch (Throwable t) {
            Log.e(TAG, "onStartCommand 异常", t);
        }
        return lowPower ? START_NOT_STICKY : START_STICKY;
    }

    private void stopLowPowerService() {
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        stopSelf();
    }

    /**
     * 安全启动前台服务：兼容 Android 14+ 前台服务类型要求
     */
    private void startForegroundSafely() {
        try {
            if (notif == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Android 14+ 必须指定 foregroundServiceType
                startForeground(NotificationHelper.ID_MONITOR,
                        notif.buildForegroundNotification(buildStatusDesc()),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NotificationHelper.ID_MONITOR,
                        notif.buildForegroundNotification(buildStatusDesc()));
            }
            foregroundStarted = true;
        } catch (Throwable t) {
            Log.e(TAG, "startForeground 失败（降级为普通服务）", t);
            // 小米 OS4 上前台服务可能被限制，降级为普通服务继续工作
            foregroundStarted = false;
        }
    }

    private void performScan() {
        try {
            if (prefs != null && prefs.isMonitorPausedByAuth()) {
                Log.d(TAG, "登录失效，暂停扫描");
                return;
            }
            if (!isInScanWindow()) {
                Log.d(TAG, "不在扫描时段内");
                return;
            }
            if (session == null || !session.isLoggedIn()) {
                Log.d(TAG, "未登录，跳过扫描");
                return;
            }

            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock wl = null;
            if (prefs.isScanWakeLock() && pm != null) {
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ActivityNotice::scan");
                try { wl.acquire(30000); } catch (Throwable ignore) { }
            }

            try {
                ActivityRepository.ScanResult result = repo.scan();
                if (result.success) {
                    prefs.setLastScanSuccess(System.currentTimeMillis());
                    prefs.setMonitorPausedByAuth(false);
                    ScanNotifier.notifyResult(this, result, prefs);
                    if (foregroundStarted) notif.updateForeground(buildStatusDesc());
                } else {
                    prefs.incrementFailCount();
                    if (result.sessionExpired) {
                        SessionRecoveryManager.get(this).onAuthExpired();
                    } else {
                        ScanNotifier.notifyFailure(this, prefs, result.message, prefs.getFailCount());
                    }
                }
            } finally {
                if (wl != null && wl.isHeld()) {
                    try { wl.release(); } catch (Throwable ignore) { }
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "performScan 异常", t);
        }
    }

    private synchronized void scheduleNext() {
        try {
            cancelAlarm();
            if (prefs == null || !prefs.isMonitorEnabled()) return;

            int interval = prefs.getScanInterval();
            Calendar next = Calendar.getInstance();
            next.add(Calendar.MINUTE, interval);

            int startH = prefs.getStartHour();
            int endH = prefs.getEndHour();
            int nextHour = next.get(Calendar.HOUR_OF_DAY);
            boolean inWindow;
            if (startH == endH) {
                inWindow = true;
            } else if (startH < endH) {
                inWindow = nextHour >= startH && nextHour < endH;
            } else {
                // 跨天时段，例如 22:00–06:00
                inWindow = nextHour >= startH || nextHour < endH;
            }

            if (!inWindow) {
                next.set(Calendar.HOUR_OF_DAY, startH);
                next.set(Calendar.MINUTE, 0);
                next.set(Calendar.SECOND, 0);
                if (next.getTimeInMillis() <= System.currentTimeMillis()) {
                    next.add(Calendar.DAY_OF_YEAR, 1);
                }
            }

            Intent intent = new Intent(this, ScanReceiver.class);
            intent.setAction(ScanReceiver.ACTION_SCAN);
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            long triggerAt = next.getTimeInMillis();
            boolean useExact = prefs.isExactAlarmEnabled()
                    && (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || (alarmManager != null && alarmManager.canScheduleExactAlarms()));
            if (!useExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                // 用户关闭精确闹钟或没有权限时，使用更省电的非精确闹钟。
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
        } catch (Throwable t) {
            Log.e(TAG, "scheduleNext 异常", t);
        }
    }

    private synchronized void cancelAlarm() {
        try {
            Intent intent = new Intent(this, ScanReceiver.class);
            intent.setAction(ScanReceiver.ACTION_SCAN);
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (alarmManager != null) alarmManager.cancel(pi);
        } catch (Throwable ignore) { }
    }

    private boolean isInScanWindow() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int start = prefs.getStartHour();
        int end = prefs.getEndHour();
        if (start == end) return true;
        if (start < end) return h >= start && h < end;
        return h >= start || h < end;
    }

    private String buildStatusDesc() {
        long last = prefs.getLastScanSuccess();
        String lastStr = last > 0 ? new java.text.SimpleDateFormat("HH:mm", Locale.CHINA).format(last) : "尚未扫描";
        int start = prefs.getStartHour();
        int end = prefs.getEndHour();
        String window = start == end
                ? "全天"
                : String.format(Locale.CHINA, "%02d:00–%02d:00" +
                (start > end ? "（跨天）" : ""), start, end);
        return String.format(Locale.CHINA, "上次扫描 %s · 每 %d 分钟 · %s",
                lastStr, prefs.getScanInterval(), window);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
