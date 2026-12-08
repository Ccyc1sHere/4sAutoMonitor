package com.neusoft.activitynotice;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;

/**
 * 通知管理器
 */
public class NotificationHelper {
    public static final String CHANNEL_MONITOR = "monitor_status";
    public static final String CHANNEL_NEW = "new_activity";
    public static final String CHANNEL_ALERT = "alert";
    public static final String CHANNEL_RECOVERY = "session_recovery";
    public static final String CHANNEL_UPDATE = "app_update";
    public static final int ID_MONITOR = 1001;
    public static final int ID_NEW = 2000;
    public static final int ID_SESSION = 3000;
    public static final int ID_ERROR = 4000;
    public static final int ID_RECOVERY = 3001;
    public static final int ID_UPDATE = 5001;

    private final Context context;
    private final NotificationManager nm;

    public NotificationHelper(Context context) {
        this.context = context;
        nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        createChannels();
    }

    private void createChannels() {
        try {
            if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(new NotificationChannel(
                        CHANNEL_MONITOR, "监控状态", NotificationManager.IMPORTANCE_LOW));
                NotificationChannel newCh = new NotificationChannel(
                        CHANNEL_NEW, "新活动提醒", NotificationManager.IMPORTANCE_HIGH);
                newCh.enableVibration(true);
                nm.createNotificationChannel(newCh);
                NotificationChannel alertCh = new NotificationChannel(
                        CHANNEL_ALERT, "重要提醒", NotificationManager.IMPORTANCE_HIGH);
                alertCh.enableVibration(true);
                nm.createNotificationChannel(alertCh);
                NotificationChannel recoveryCh = new NotificationChannel(
                        CHANNEL_RECOVERY, "登录恢复", NotificationManager.IMPORTANCE_HIGH);
                recoveryCh.enableVibration(true);
                nm.createNotificationChannel(recoveryCh);
                nm.createNotificationChannel(new NotificationChannel(
                        CHANNEL_UPDATE, "软件更新", NotificationManager.IMPORTANCE_HIGH));
            }
        } catch (Throwable t) {
            android.util.Log.e("NotificationHelper", "创建通知渠道失败", t);
        }
    }

    /** 前台服务常驻通知 */
    public Notification buildForegroundNotification(String desc) {
        Intent intent = new Intent(context, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(context, CHANNEL_MONITOR)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("活动监控运行中")
                .setContentText(desc)
                .setContentIntent(pi)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    public void updateForeground(String desc) {
        nm.notify(ID_MONITOR, buildForegroundNotification(desc));
    }

    /** 发送通知 */
    public void send(int id, String channel, String title, String text, boolean autoCancel) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.putExtra("open_tab", "notifications");
        PendingIntent pi = PendingIntent.getActivity(context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(autoCancel)
                .setPriority(channel.equals(CHANNEL_MONITOR) ? NotificationCompat.PRIORITY_LOW
                        : NotificationCompat.PRIORITY_HIGH)
                .build();
        nm.notify(id, n);
    }

    public void showSessionRecovery(String title, String text, boolean manual) {
        try {
            if (nm == null) return;
            Intent intent = manual
                    ? new Intent(context, LoginActivity.class)
                    : new Intent(context, MainActivity.class);
            if (!manual) {
                intent.putExtra(MainActivity.EXTRA_RECOVER_SESSION, true);
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(context, ID_RECOVERY, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new NotificationCompat.Builder(context, CHANNEL_RECOVERY)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .build();
            nm.notify(ID_RECOVERY, n);
        } catch (Throwable ignored) {
        }
    }

    public void cancelSessionRecovery() {
        try {
            if (nm != null) nm.cancel(ID_RECOVERY);
        } catch (Throwable ignored) {
        }
    }

    public void showUpdateReady() {
        try {
            if (nm == null) return;
            Intent intent = new Intent(context, MainActivity.class);
            intent.putExtra(MainActivity.EXTRA_INSTALL_UPDATE, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(context, ID_UPDATE, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new NotificationCompat.Builder(context, CHANNEL_UPDATE)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("更新包已下载完成")
                    .setContentText("点击安装新版本")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .build();
            nm.notify(ID_UPDATE, n);
        } catch (Throwable ignored) {
        }
    }

    public void cancelUpdate() {
        try {
            if (nm != null) nm.cancel(ID_UPDATE);
        } catch (Throwable ignored) {
        }
    }

    public void cancel(int id) { nm.cancel(id); }
}
