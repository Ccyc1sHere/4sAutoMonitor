package com.neusoft.activitynotice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 10 分钟恢复计时器。接收后尝试静默刷新，失败则通知/前台弹验证码。
 */
public class RecoveryReceiver extends BroadcastReceiver {
    public static final String ACTION_RECOVERY = "com.neusoft.activitynotice.RECOVERY";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_RECOVERY.equals(intent.getAction())) return;
        final PendingResult pendingResult = goAsync();
        SessionRecoveryManager.get(context).onRecoveryTimer(() -> {
            try {
                pendingResult.finish();
            } catch (Throwable ignored) {
            }
        });
    }
}
