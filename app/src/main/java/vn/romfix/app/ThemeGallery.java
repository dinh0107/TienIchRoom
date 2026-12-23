package vn.romfix.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class ThemeGallery {
    private final Activity activity;
    private final LinearLayout grid;
    private final Consumer<ThemeFix.Item> open;
    private final Consumer<String> report;

    ThemeGallery(Activity activity, LinearLayout grid, Consumer<ThemeFix.Item> open, Consumer<String> report) {
        this.activity = activity;
        this.grid = grid;
        this.open = open;
        this.report = report;
    }

    void load() {
        new Thread(() -> {
            try {
                List<ThemeFix.Item> items = ThemeFix.list(activity);
                List<Bitmap> covers = new ArrayList<>();
                for (ThemeFix.Item item : items) covers.add(decode(item.cover, 540));
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed()) return;
                    activity.findViewById(R.id.themes_progress).setVisibility(View.GONE);
                    LinearLayout row = null;
                    for (int i = 0; i < items.size(); i++) {
                        if (i % 2 == 0) {
                            row = new LinearLayout(activity);
                            row.setBaselineAligned(false);
                            row.setPadding(0, dp(14), 0, 0);
                            grid.addView(row);
                        } else {
                            row.addView(new View(activity), dp(12), 1);
                        }
                        ThemeFix.Item item = items.get(i);
                        View cell = activity.getLayoutInflater().inflate(R.layout.theme_item, row, false);
                        ImageView image = cell.findViewById(R.id.cover);
                        image.setClipToOutline(true);
                        image.setImageBitmap(covers.get(i));
                        image.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                            int h = Math.round((r - l) * 2.16f);
                            if (h != v.getLayoutParams().height) {
                                v.getLayoutParams().height = h;
                                v.post(v::requestLayout);
                            }
                        });
                        ((android.widget.TextView) cell.findViewById(R.id.theme_title)).setText(item.title);
                        cell.setOnClickListener(v -> open.accept(item));
                        cell.setOnLongClickListener(v -> {
                            preview(item);
                            return true;
                        });
                        row.addView(cell);
                    }
                    if (items.size() % 2 == 1) {
                        row.addView(new View(activity), dp(12), 1);
                        row.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
                    }
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    activity.findViewById(R.id.themes_progress).setVisibility(View.GONE);
                    report.accept("Không tải được chủ đề.");
                });
            }
        }).start();
    }

    private void preview(ThemeFix.Item item) {
        Dialog dialog = DetailDialog.create(activity, item.title,
                activity.getString(R.string.theme_note));
        LinearLayout shots = dialog.findViewById(R.id.shots);
        int height = Math.min(dp(420), Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.48f));
        View preview = dialog.findViewById(R.id.preview);
        preview.setVisibility(View.VISIBLE);
        preview.getLayoutParams().height = height + dp(12);
        Button openButton = dialog.findViewById(R.id.apply);
        openButton.setText(R.string.theme_open);
        openButton.setVisibility(View.VISIBLE);
        openButton.setOnClickListener(v -> {
            dialog.dismiss();
            open.accept(item);
        });
        dialog.show();
        new Thread(() -> {
            try {
                List<byte[]> images = ThemeFix.previews(activity, item.asset);
                for (int i = 0; i < images.size(); i++) {
                    Bitmap bitmap = decode(images.get(i), 720);
                    int index = i;
                    activity.runOnUiThread(() -> {
                        if (!dialog.isShowing()) return;
                        ImageView shot = new ImageView(activity);
                        shot.setImageBitmap(bitmap);
                        shot.setContentDescription(item.title + " " + (index + 1));
                        shot.setBackgroundResource(R.drawable.preview_mask);
                        shot.setClipToOutline(true);
                        int width = Math.round(height * bitmap.getWidth() / (float) bitmap.getHeight());
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, height);
                        lp.setMarginEnd(dp(10));
                        shots.addView(shot, lp);
                    });
                }
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    if (dialog.isShowing()) {
                        dialog.dismiss();
                        report.accept("Không tải được ảnh xem trước.");
                    }
                });
            }
        }).start();
    }

    private static Bitmap decode(byte[] data, int width) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (options.outWidth / options.inSampleSize > width) options.inSampleSize *= 2;
        return BitmapFactory.decodeByteArray(data, 0, data.length, options);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
