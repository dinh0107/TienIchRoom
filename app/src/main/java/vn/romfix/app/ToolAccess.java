package vn.romfix.app;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Build;
import android.provider.Settings;

import static android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED;

final class ToolAccess {
    private static final String WIRELESS = "adb_wifi_enabled";
    enum Connection {
        PAIR(R.string.need_pair), RECONNECT(R.string.need_connect),
        LEGACY(R.string.legacy_access), READY(0);

        final int problem;
        Connection(int problem) { this.problem = problem; }
    }

    private ToolAccess() {}

    static Connection connection(Context context) {
        if (ShizukuShell.ready()) return Connection.READY;
        if (Build.VERSION.SDK_INT < 30) return Connection.LEGACY;
        return LocalAdb.paired(context) ? Connection.RECONNECT : Connection.PAIR;
    }

    static void observe(Context context, ContentObserver observer) {
        try {
            context.getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(DEVELOPMENT_SETTINGS_ENABLED), false, observer);
            if (Build.VERSION.SDK_INT >= 30) {
                context.getContentResolver().registerContentObserver(
                        Settings.Global.getUriFor(WIRELESS), false, observer);
            }
        } catch (SecurityException ignored) {
            // Restricted ROMs are checked again on resume and by the periodic service.
        }
    }

    static String developerSetting(Context context) {
        return setting(context, DEVELOPMENT_SETTINGS_ENABLED);
    }

    static boolean wirelessOff(Context context) {
        return "0".equals(setting(context, WIRELESS));
    }

    private static String setting(Context context, String name) {
        try {
            String value = Settings.Global.getString(context.getContentResolver(), name);
            if ("1".equals(value) || "0".equals(value)) return value;
        } catch (SecurityException ignored) {
            // Restricted ROMs can still be queried through the authorized shell off the UI thread.
        }
        return null;
    }

    static String readOnWorker(Context context) {
        String value = developerSetting(context);
        return value != null ? value : ShizukuShell.runQuiet("settings get global " + DEVELOPMENT_SETTINGS_ENABLED);
    }

    // Only ask to turn on developer options when Android explicitly reports "off".
    static int problem(String developer, Connection connection) {
        if ("0".equals(developer)) return R.string.need_developer;
        if (connection != Connection.READY) return connection.problem;
        return "1".equals(developer) ? 0 : R.string.need_developer_check;
    }

    static int problemOnWorker(Context context) {
        Connection connection = connection(context);
        String developer = connection == Connection.READY ? readOnWorker(context) : developerSetting(context);
        return problem(developer, connection);
    }
}
