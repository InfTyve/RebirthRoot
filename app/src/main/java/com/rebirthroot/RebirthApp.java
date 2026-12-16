package com.rebirthroot;

import android.app.Application;

public class RebirthApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        EngineManager.get(this);
    }
}
