package com.home.tvlauncher;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;

/**
 * The power button only puts a TV on standby, and it wakes up in whatever app was open. So the home screen comes to the
 * front as the screen goes off. Not as it goes on: that would flash the old app, and push away one that woke the TV to play.
 */
public final class HomeApp extends Application {
    static final String WAKE_HOME = "wakeHome";

    @Override public void onCreate() {
        super.onCreate();
        SharedPreferences prefs = getSharedPreferences("home", MODE_PRIVATE);
        registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (!prefs.getBoolean(WAKE_HOME, true)) return;
                try {
                    startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                            .setClass(HomeApp.this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (RuntimeException e) {
                    android.util.Log.w("TvHome", "Could not return home on standby", e);
                }
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }
}
