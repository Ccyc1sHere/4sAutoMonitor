package com.neusoft.activitynotice;

import android.content.Context;

/**
 * 统一处理新活动、报名状态变化和扫描失败通知，确保设置页开关真正生效。
 */
public final class ScanNotifier {
    private ScanNotifier() {
    }

    public static void notifyResult(Context context, ActivityRepository.ScanResult result,
                                    PrefsManager prefs) {
        if (result == null || !result.success) return;
        NotificationHelper notifier = new NotificationHelper(context);
        NotifStore store = new NotifStore(context);
        int baseId = (int) (System.currentTimeMillis() % 90000);

        if (prefs.notifyNew() && result.newActivities != null) {
            int index = 0;
            for (ActivityRepository.ActivityItem item : result.newActivities) {
                String text = item.name + "\n主办：" + item.org
                        + "\n报名：" + item.signupStart + " ~ " + item.signupEnd;
                notifier.send(baseId + (index++), NotificationHelper.CHANNEL_NEW,
                        "发现新活动", text, true);
                store.add("发现新活动", text, "new");
                prefs.incrementNotifCount();
            }
        }

        if (prefs.notifyStatus() && result.statusChanges != null) {
            int index = 20;
            for (ActivityRepository.StatusChange change : result.statusChanges) {
                String text = change.item.name + "\n报名状态："
                        + statusLabel(change.oldStatus) + " → " + statusLabel(change.newStatus);
                notifier.send(baseId + (index++), NotificationHelper.CHANNEL_NEW,
                        "报名状态变更", text, true);
                store.add("报名状态变更", text, "status");
                prefs.incrementNotifCount();
            }
        }
    }

    public static void notifyFailure(Context context, PrefsManager prefs,
                                     String message, int failCount) {
        if (!prefs.notifyError() || failCount < 3 || failCount % 3 != 0) return;
        NotificationHelper notifier = new NotificationHelper(context);
        String text = message == null || message.isEmpty() ? "活动扫描失败" : message;
        notifier.send(NotificationHelper.ID_ERROR, NotificationHelper.CHANNEL_ALERT,
                "活动扫描失败", text, false);
        new NotifStore(context).add("活动扫描失败", text, "error");
    }

    public static String statusLabel(String status) {
        if ("4".equals(status)) return "未报名";
        if ("0".equals(status)) return "审核中";
        if ("1".equals(status)) return "已报名";
        if ("2".equals(status)) return "报名失败";
        if ("3".equals(status)) return "取消报名";
        return "未知";
    }
}
