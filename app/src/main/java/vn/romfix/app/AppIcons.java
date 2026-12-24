package vn.romfix.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;

final class AppIcons {
    private AppIcons() {}

    static Drawable icon(Context context, String pkg) {
        try {
            return context.getPackageManager().getApplicationIcon(pkg);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @android.annotation.TargetApi(26)
    static Icon notificationLogo(Context context, String pkg) {
        return notificationLogo(context, pkg, true);
    }

    @android.annotation.TargetApi(26)
    static Icon notificationLogo(Context context, String pkg, boolean adaptiveIcon) {
        Drawable logo;
        try {
            PackageManager pm = context.getPackageManager();
            var app = pm.getApplicationInfo(pkg, 0);
            logo = pm.getResourcesForApplication(app).getDrawable(app.icon, null);
        } catch (PackageManager.NameNotFoundException | android.content.res.Resources.NotFoundException e) {
            logo = icon(context, pkg);
        }
        if (logo == null) logo = context.getDrawable(R.drawable.ic_launcher);
        int size = 144;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        if (!adaptiveIcon) {
            float radius = size * 0.30f;
            Path clip = new Path();
            clip.addRoundRect(0, 0, size, size, radius, radius, Path.Direction.CW);
            canvas.clipPath(clip);
            if (logo instanceof AdaptiveIconDrawable adaptive) {
                int bleed = size / 4;
                for (Drawable layer : new Drawable[]{adaptive.getBackground(), adaptive.getForeground()}) {
                    if (layer == null) continue;
                    layer.setBounds(-bleed, -bleed, size + bleed, size + bleed);
                    layer.draw(canvas);
                }
            } else {
                logo.setBounds(0, 0, size, size);
                logo.draw(canvas);
            }
            return Icon.createWithBitmap(bitmap);
        }
        // Adaptive icons show the middle 72 of 108 dp. Fill only the 4 tiny corners (no outer margin).
        int inset = size / 6;
        if (logo instanceof AdaptiveIconDrawable adaptive) {
            for (Drawable layer : new Drawable[]{adaptive.getBackground(), adaptive.getForeground()}) {
                if (layer == null) continue;
                layer.setBounds(0, 0, size, size);
                layer.draw(canvas);
            }
        } else {
            logo.setBounds(inset, inset, size - inset, size - inset);
            logo.draw(canvas);
        }
        float radius = (size - 2 * inset) * 0.25f;
        Path corners = new Path();
        corners.addRoundRect(inset, inset, size - inset, size - inset, radius, radius, Path.Direction.CW);
        corners.setFillType(Path.FillType.INVERSE_WINDING);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (Build.VERSION.SDK_INT >= 37) {
            paint.setShader(new LinearGradient(0, size / 2f, 0, size,
                    context.getColor(android.R.color.system_neutral2_900),
                    context.getColor(android.R.color.system_neutral1_800), Shader.TileMode.CLAMP));
        } else {
            paint.setColor(Build.VERSION.SDK_INT >= 31 ? context.getColor(android.R.color.system_neutral1_900) : 0xff202020);
        }
        canvas.drawPath(corners, paint);
        return Icon.createWithAdaptiveBitmap(bitmap);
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
