package com.neusoft.activitynotice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 定时扫描触发器 - 由 AlarmManager 唤醒
 */
public class ScanReceiver extends BroadcastReceiver {
    public static final String ACTION_SCAN = "com.neusoft.activitynotice.SCAN";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_SCAN.equals(intent.getAction())) return;

        PrefsManager prefs = new PrefsManager(context);
        if (!prefs.isMonitorEnabled()) return;
        if (SessionRecoveryManager.get(context).isPaused()) return;

        // 启动前台服务执行扫描
        Intent svc = new Intent(context, MonitorService.class);
        svc.setAction(MonitorService.ACTION_DO_SCAN);
        try {
            context.startForegroundService(svc);
        } catch (Throwable ignored) {
            // Android 12+ 后台启动限制时不要崩溃；下次打开应用会重新调度。
            new PrefsManager(context).setNeedsResumeOnOpen(true);
        }
    }
}
