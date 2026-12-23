package vn.romfix.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.text.InputFilter;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

final class WirelessSetup {
    static final int NOTIFICATION_REQUEST = 1003;
    private final Activity activity;
    private final Consumer<String> report;
    private final Button primary, manual, pairAgain;
    private final TextView status, help;

    WirelessSetup(Activity activity, Consumer<String> report) {
        this.activity = activity;
        this.report = report;
        primary = activity.findViewById(R.id.adb_primary);
        manual = activity.findViewById(R.id.adb_manual);
        pairAgain = activity.findViewById(R.id.adb_repair);
        status = activity.findViewById(R.id.setup_adb_status);
        help = activity.findViewById(R.id.setup_adb_help);
        primary.setOnClickListener(v -> {
            if (LocalAdb.paired(activity)) LocalAdb.connect(activity, null, 0, 0, this::show);
            else pair();
        });
        manual.setOnClickListener(v -> enter(!LocalAdb.paired(activity)));
        pairAgain.setOnClickListener(v -> pair());
    }

    void render(ToolAccess.Connection connection, boolean devOff) {
        boolean reconnect = connection == ToolAccess.Connection.RECONNECT;
        boolean legacy = connection == ToolAccess.Connection.LEGACY;
        boolean ready = connection == ToolAccess.Connection.READY;
        boolean busy = LocalAdb.connecting();
        status.setText(ready ? "Đã kết nối" : busy ? "Đang kết nối…" : legacy ? "Android dưới 11"
                : reconnect ? "Đã ghép đôi" : "Chưa ghép đôi");
        help.setVisibility(ready || devOff ? View.GONE : View.VISIBLE);
        help.setText(legacy ? R.string.legacy_access
                : reconnect ? R.string.adb_reconnect_help : R.string.adb_pair_help);
        int visible = ready || devOff || legacy ? View.GONE : View.VISIBLE;
        primary.setVisibility(visible);
        primary.setEnabled(!busy);
        primary.setText(busy ? R.string.adb_busy : reconnect ? R.string.adb_connect : R.string.adb_pair);
        manual.setVisibility(visible);
        manual.setEnabled(!busy);
        manual.setText(reconnect ? R.string.adb_connect_port : R.string.adb_manual);
        pairAgain.setVisibility(reconnect && !devOff && !busy ? View.VISIBLE : View.GONE);
    }

    private void pair() {
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
            return;
        }
        openSettings();
    }

    void openSettings() {
        if (!PairingReceiver.prompt(activity)) {
            show(activity.getString(R.string.adb_alert_disabled));
            return;
        }
        try {
            activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            show("Mở Tùy chọn nhà phát triển rồi chọn Gỡ lỗi không dây.");
        }
    }

    private EditText field(LinearLayout form, String hint, int digits) {
        EditText field = new EditText(activity);
        field.setHint(hint);
        field.setTextSize(15);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setSaveEnabled(false);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(digits)});
        if (Build.VERSION.SDK_INT >= 26) field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        form.addView(field, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        return field;
    }

    private void enter(boolean pairing) {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(22 * activity.getResources().getDisplayMetrics().density);
        form.setPadding(padding, 0, padding, 0);
        EditText pairPort = pairing ? field(form, "Cổng ghép đôi (tự tìm nếu để trống)", 5) : null;
        EditText code = pairing ? field(form, "Mã 6 số", 6) : null;
        EditText port = field(form, pairing ? "Cổng kết nối (có thể để trống)" : "Cổng kết nối", 5);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(pairing ? R.string.adb_manual : R.string.adb_connect_port)
                .setMessage(pairing ? "Dùng chế độ chia đôi màn hình để giữ hộp thoại mã mở. Cổng ghép đôi nằm cạnh mã 6 số."
                        : "Trong Gỡ lỗi không dây, nhập số sau dấu hai chấm ở dòng Địa chỉ IP và cổng.")
                .setView(form).setNegativeButton("Hủy", null)
                .setPositiveButton(pairing ? "Ghép đôi" : "Kết nối", null).create();
        if (pairing) dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String digits = code == null ? null : code.getText().toString();
            int pairingPort = pairPort == null || pairPort.length() == 0 ? 0 : FixRules.localPort(pairPort.getText().toString());
            int connectPort = pairing && port.length() == 0 ? 0 : FixRules.localPort(port.getText().toString());
            if (pairingPort < 0) { pairPort.setError("Cổng không hợp lệ"); return; }
            if (pairing && !FixRules.validPairCode(digits)) { code.setError("Nhập đủ 6 số"); return; }
            if (connectPort < 0) { port.setError("Cổng không hợp lệ"); return; }
            dialog.dismiss();
            LocalAdb.connect(activity, digits, pairingPort, connectPort, this::show);
        });
    }

    private void show(String text) {
        if (!activity.isDestroyed() && !activity.isFinishing()) report.accept(text);
    }
}
