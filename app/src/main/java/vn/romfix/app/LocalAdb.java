package vn.romfix.app;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Consumer;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.android.AdbMdns;

/** Wireless debugging on this phone only. No host or command comes from an intent. */
final class LocalAdb {
    private static final String LOOPBACK = "127.0.0.1";
    private static final String KEY = "rom-local-adb-tls";
    private static final String PAIRED = "adb_paired";
    private static final String PORT = "adb_port";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArraySet<Runnable> listeners = new CopyOnWriteArraySet<>();
    private static final AtomicBoolean busy = new AtomicBoolean();
    private static volatile Session active;

    private LocalAdb() {}

    private static final class Session extends AbsAdbConnectionManager {
        private final PrivateKey key;
        private final Certificate certificate;

        Session() throws Exception {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (!store.containsAlias(KEY)) {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
                generator.initialize(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN)
                        .setKeySize(2048)
                        // Conscrypt prepares TLS signatures and delegates signing to the keystore.
                        .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384,
                                KeyProperties.DIGEST_SHA512)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                                KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                        .build());
                generator.generateKeyPair();
            }
            key = (PrivateKey) store.getKey(KEY, null);
            certificate = store.getCertificate(KEY);
            setHostAddress(LOOPBACK);
            setApi(Build.VERSION.SDK_INT);
            setThrowOnUnauthorised(true);
            setTimeout(4, TimeUnit.SECONDS);
        }

        @Override protected PrivateKey getPrivateKey() { return key; }
        @Override protected Certificate getCertificate() { return certificate; }
        @Override protected String getDeviceName() { return "TienIchROM"; }
    }

    static boolean paired(Context context) {
        return Repair.prefs(context).getBoolean(PAIRED, false);
    }

    static boolean ready() {
        Session session = active;
        return session != null && session.isConnected();
    }

    static boolean connecting() { return busy.get(); }
    static void watch(Runnable listener) { listeners.add(listener); }
    static void unwatch(Runnable listener) { listeners.remove(listener); }

    private static void changed() {
        MAIN.post(() -> { for (Runnable listener : listeners) listener.run(); });
    }

    // mDNS keeps stale records and old ports can stay in TIME_WAIT after disconnect,
    // so verify a live listener on loopback rather than bind().
    private static boolean listeningLocally(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(LOOPBACK, port), 250);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    private static int discover(Context context, String type, long waitMs) throws InterruptedException {
        CountDownLatch found = new CountDownLatch(1);
        AtomicInteger port = new AtomicInteger();
        AdbMdns discovery = new AdbMdns(context, type, (host, value) -> {
            if (value > 0 && value <= 65535 && listeningLocally(value)
                    && port.compareAndSet(0, value)) found.countDown();
        });
        try {
            discovery.start();
            found.await(waitMs, TimeUnit.MILLISECONDS);
        } finally {
            discovery.stop();
        }
        return port.get();
    }

    static void restore(Context context) {
        if (paired(context) && !ShizukuShell.ready() && !connecting()
                && !"0".equals(ToolAccess.developerSetting(context)) && !ToolAccess.wirelessOff(context)) {
            connect(context, null, 0, 0, null);
        }
    }

    static void connect(Context context, String code, int pairingPort, int connectPort,
                        Consumer<String> done) {
        Context app = context.getApplicationContext();
        if (!busy.compareAndSet(false, true)) {
            if (done != null) done.accept(app.getString(R.string.adb_busy));
            return;
        }
        changed();
        new Thread(() -> {
            int result;
            try {
                result = establish(app, code, pairingPort, connectPort);
            } catch (Exception | LinkageError e) {
                // Pairing codes and command output must stay out of logs and preferences.
                Log.w("LocalAdb", "Connection failed: " + e.getClass().getSimpleName());
                result = code == null ? R.string.adb_no_connect : R.string.adb_bad_pair;
            }
            int message = result;
            busy.set(false);
            changed();
            if (done != null) MAIN.post(() -> done.accept(app.getString(message)));
        }, "local-debugging").start();
    }

    private static int establish(Context context, String code, int pairingPort, int connectPort)
            throws Exception {
        if ("0".equals(ToolAccess.developerSetting(context))) return R.string.need_developer;
        if (ready()) return R.string.adb_ready;
        Session session = new Session();
        try {
            if (code != null) {
                int port = pairingPort > 0 ? pairingPort : discover(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING, 2500);
                if (port == 0) return R.string.adb_no_pair_port;
                if (!session.pair(port, code)) return R.string.adb_bad_pair;
                Repair.prefs(context).edit().putBoolean(PAIRED, true).remove(PORT).apply();
            }
            if (!paired(context)) return R.string.need_pair;
            int attempts = connectPort > 0 ? 1 : 4;
            for (int attempt = 0; attempt < attempts; attempt++) {
                if (attempt > 0) {
                    if ("0".equals(ToolAccess.developerSetting(context)) || ToolAccess.wirelessOff(context)) break;
                    Thread.sleep(350);
                }
                int port = connectPort;
                if (port == 0) port = discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, 1200);
                if (port == 0) {
                    int saved = Repair.prefs(context).getInt(PORT, 0);
                    if (saved > 0 && listeningLocally(saved)) port = saved;
                }
                if (port == 0) continue;
                try {
                    if (session.connect(port) && session.isConnected()) {
                        active = session;
                        Repair.prefs(context).edit().putInt(PORT, port).apply();
                        return R.string.adb_ready;
                    }
                } catch (AdbPairingRequiredException e) {
                    Repair.prefs(context).edit().remove(PAIRED).remove(PORT).apply();
                    return R.string.need_pair;
                } catch (IOException e) {
                    Log.w("LocalAdb", "Local connection failed: " + e.getClass().getSimpleName());
                    try { session.disconnect(); } catch (IOException ignored) {}
                }
            }
            return code == null ? R.string.adb_no_connect : R.string.adb_paired;
        } finally {
            if (active != session) {
                try { session.disconnect(); } catch (IOException ignored) {}
            }
        }
    }

    static String run(String command) throws Exception {
        Session session = active;
        if (session == null || !session.isConnected()) throw new IOException("Mất kết nối gỡ lỗi");
        // AdbStream may signal EOF by throwing on the next read. Delimit the exit
        // status explicitly so a truncated reply can never count as a success.
        try (AdbStream stream = session.openStream("shell:" + command + "\nprintf '\\n%s\\036' \"$?\"")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            while (true) {
                int count = stream.read(buffer, 0, buffer.length);
                if (count < 0) throw new IOException("Thiếu kết quả lệnh");
                if (count == 0) continue;
                boolean end = buffer[count - 1] == 0x1e;
                bytes.write(buffer, 0, end ? count - 1 : count);
                if (end) break;
            }
            String data = bytes.toString("UTF-8").replace("\r\n", "\n");
            int split = data.lastIndexOf('\n');
            if (split < 0 || !"0".equals(data.substring(split + 1).trim())) {
                throw new IOException("Lệnh trên thiết bị không thành công");
            }
            return data.substring(0, split).trim();
        } finally {
            if (!session.isConnected()) changed();
        }
    }
}
