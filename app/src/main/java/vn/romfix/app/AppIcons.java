package vn.romfix.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;

final class AppIcons {
    private AppIcons() {}

    static Drawable icon(Context context, String pkg) {
        try {
            return context.getPackageManager().getApplicationIcon(pkg);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    static Drawable islandLogo(Context context, String pkg) {
        Drawable logo = pkg.equals(context.getPackageName()) ? null : icon(context, pkg);
        return logo != null ? logo : context.getDrawable(R.drawable.ic_brand);
    }

    // Send System UI a small, self-contained image, including both layers of adaptive icons.
    static Icon notificationLogo(Context context, String pkg) {
        Drawable logo = islandLogo(context, pkg);
        int size = 96;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        logo.setBounds(0, 0, size, size);
        logo.draw(new Canvas(bitmap));
        return Icon.createWithBitmap(bitmap);
    }

    static String label(Context context, String pkg) {
        try {
            PackageManager pm = context.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (PackageManager.NameNotFoundException e) {
            // Default targets can be configured before the apps are installed.
            return switch (pkg) {
                case "com.zing.zalo" -> "Zalo";
                case "com.facebook.orca" -> "Messenger";
                case "org.telegram.messenger" -> "Telegram";
                case "com.google.android.gm" -> "Gmail";
                case "com.facebook.katana" -> "Facebook";
                case "com.instagram.android" -> "Instagram";
                default -> pkg;
            };
        }
    }
}
