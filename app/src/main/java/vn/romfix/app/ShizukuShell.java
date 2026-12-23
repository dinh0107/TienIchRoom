package vn.romfix.app;

import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import rikka.shizuku.Shizuku;

final class ShizukuShell {
    private ShizukuShell() {}

    static boolean binderAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean granted() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean ready() {
        return LocalAdb.ready() || (binderAlive() && granted());
    }

    static String run(String command) throws Exception {
        if (LocalAdb.ready()) return LocalAdb.run(command);
        if (!binderAlive() || !granted()) throw new IllegalStateException("Chưa kết nối thiết bị");
        // API 13.1.5 keeps newProcess private; UserService would be more code for the same shell.
        Method method = Shizuku.class.getDeclaredMethod(
                "newProcess", String[].class, String[].class, String.class);
        method.setAccessible(true);
        Process process = (Process) method.invoke(
                null, new Object[]{new String[]{"sh", "-c", command}, null, null});
        String out = read(process.getInputStream());
        String err = read(process.getErrorStream());
        int code = process.waitFor();
        if (code != 0 && out.isEmpty()) {
            throw new IllegalStateException(err.isEmpty() ? ("lệnh lỗi " + code) : err.trim());
        }
        return (out + (err.isEmpty() ? "" : "\n" + err)).trim();
    }

    static String runQuiet(String command) {
        try {
            return run(command);
        } catch (Exception e) {
            return "";
        }
    }

    private static String read(java.io.InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
