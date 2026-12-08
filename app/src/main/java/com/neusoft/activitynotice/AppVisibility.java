package com.neusoft.activitynotice;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import java.lang.ref.WeakReference;

/**
 * 跟踪当前前台 Activity，用于决定恢复验证码用前台 BottomSheet 还是通知栏。
 */
public final class AppVisibility implements Application.ActivityLifecycleCallbacks {
    private static WeakReference<Activity> current = new WeakReference<>(null);
    private static int started;

    public static void register(Application application) {
        application.registerActivityLifecycleCallbacks(new AppVisibility());
    }

    public static Activity getCurrentActivity() {
        Activity activity = current.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return null;
        }
        return activity;
    }

    public static boolean isForeground() {
        return started > 0 && getCurrentActivity() != null;
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
    }

    @Override
    public void onActivityStarted(Activity activity) {
        current = new WeakReference<>(activity);
        started++;
    }

    @Override
    public void onActivityResumed(Activity activity) {
        current = new WeakReference<>(activity);
    }

    @Override
    public void onActivityPaused(Activity activity) {
    }

    @Override
    public void onActivityStopped(Activity activity) {
        started = Math.max(0, started - 1);
        if (started == 0) current = new WeakReference<>(null);
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
        if (current.get() == activity) current = new WeakReference<>(null);
    }
}
