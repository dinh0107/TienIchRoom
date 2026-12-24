package vn.romfix.app;

// Run on Android with the debug APK on the classpath for the platform XML parser.
public class IslandPopupsCheck {
    public static void main(String[] args) throws Exception {
        String xml = "<hierarchy><node package='com.android.settings' class='android.widget.Switch' "
                + "content-desc='Thông báo nổi Cho phép thông báo nổi' enabled='true' clickable='true' "
                + "checked='true' bounds='[37,1146][1163,1360]'/>"
                + "<node package='com.android.settings' resource-id='com.android.settings:id/action_bar_title_expand' "
                + "text='Zalo'/></hierarchy>UI hierchary dumped to: /dev/stdout";
        check("input tap 600 1253".equals(IslandPopups.popupTap(xml, "Zalo", false)));
        check("".equals(IslandPopups.popupTap(xml, "Zalo", true)));
        String off = xml.replace("checked='true'", "checked='false'");
        check("".equals(IslandPopups.popupTap(off, "Zalo", false)));
        check("input tap 600 1253".equals(IslandPopups.popupTap(off, "Zalo", true)));
        check(IslandPopups.popupTap(xml, "Facebook", false) == null);
        check(IslandPopups.popupTap(xml.replace("Thông báo nổi", "Âm thanh"), "Zalo", false) == null);
        check(IslandPopups.popupTap(xml.replace("com.android.settings", "other.app"), "Zalo", false) == null);
        check(IslandPopups.popupTap(xml.replace("enabled='true'", "enabled='false'"), "Zalo", false) == null);
        System.out.println("Popup switches OK");
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
}
