package com.sshdaemon.util;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Preference keys and access to the settings file. Keys are fixed constants and must
 * never be derived from (translated) string resources.
 */
public final class AppSettings {

    public static final String KEY_NETWORK_INTERFACE = "network_interface";
    public static final String KEY_PORT = "port";
    public static final String KEY_USER = "user";
    public static final String KEY_SFTP_ROOT_PATH = "sftp_root_path";
    public static final String KEY_PASSWORD_AUTH_ENABLED = "password_auth_enabled";
    public static final String KEY_READ_ONLY = "read_only";
    public static final String KEY_KEEP_SCREEN_ON = "keep_screen_on";
    public static final String KEY_START_ON_LAUNCH = "start_on_launch";
    public static final String KEY_BATTERY_OPTIMIZATION_PROMPTED = "battery_optimization_prompted";

    private static final String PREFS_NAME = "settings";
    // Pre-2.1.52 file: translated keys and possibly a plain-text password. Deliberately
    // dropped instead of migrated; users reset their settings once.
    private static final String LEGACY_PREFS_NAME = "com.sshdaemon.MainActivity";

    private AppSettings() {
    }

    public static SharedPreferences prefs(Context context) {
        context.deleteSharedPreferences(LEGACY_PREFS_NAME);
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
