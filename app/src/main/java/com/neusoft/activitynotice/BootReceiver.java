package com.neusoft.activitynotice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机自启 - 恢复监控
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        PrefsManager prefs = new PrefsManager(context);
        SessionRecoveryManager recovery = SessionRecoveryManager.get(context);
        recovery.rescheduleIfNeeded();
        if (!prefs.isMonitorEnabled()) return;
        if (recovery.isPaused()) return;
        try {
            Intent svc = new Intent(context, MonitorService.class);
            svc.setAction(MonitorService.ACTION_START);
            context.startForegroundService(svc);
        } catch (Exception e) {
            // 后台启动限制，忽略
        }
    }
}
