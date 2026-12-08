package com.neusoft.activitynotice;

import android.app.Application;

/**
 * Application - 初始化全局崩溃捕获
 */
public class MyApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        new CrashHandler(this).init();
        AppVisibility.register(this);
        SessionRecoveryManager.get(this);
    }
}
