package vn.romfix.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class DetailDialog {
    private DetailDialog() {}

    static void showRows(Dialog dialog, String[][] rows) {
        dialog.findViewById(R.id.dialog_text).setVisibility(View.GONE);
        LinearLayout details = dialog.findViewById(R.id.details);
        details.removeAllViews();
        for (String[] row : rows) {
            if (row[1].isEmpty()) continue;
            View item = dialog.getLayoutInflater().inflate(R.layout.detail_row, details, false);
            ((TextView) item.findViewById(R.id.detail_label)).setText(row[0]);
            ((TextView) item.findViewById(R.id.detail_value)).setText(row[1]);
            details.addView(item);
        }
    }

    static Dialog create(Activity activity, String title, String text) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_content);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
        android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        int width = Math.min((int) (metrics.widthPixels * 0.92), (int) (480 * metrics.density));
        window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        ((TextView) dialog.findViewById(R.id.dialog_title)).setText(title);
        ((TextView) dialog.findViewById(R.id.dialog_text)).setText(text);
        dialog.findViewById(R.id.close).setOnClickListener(v -> dialog.dismiss());
        return dialog;
    }

    static Dialog confirm(Activity activity, String title, String text,
                          String negative, String positive, View.OnClickListener onPositive) {
        Dialog dialog = create(activity, title, text);
        ((Button) dialog.findViewById(R.id.close)).setText(negative);
        Button ok = dialog.findViewById(R.id.apply);
        ok.setText(positive);
        ok.setVisibility(View.VISIBLE);
        ok.setOnClickListener(onPositive);
        return dialog;
    }
}
