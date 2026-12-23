#!/bin/sh
set -eu
ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT="$ROOT/.selfcheck"
rm -rf "$OUT"
mkdir -p "$OUT"
javac -d "$OUT" "$ROOT/app/src/main/java/vn/romfix/app/FixRules.java" "$ROOT/selfcheck/FixRulesCheck.java"
java -cp "$OUT" vn.romfix.app.FixRulesCheck
ASSETS="$ROOT/app/src/main/assets"
for theme in viethoa lemon lemon_glass kinhlong; do
  unzip -l "$ASSETS/$theme.mtz" | grep -q 'preview/.*\.jpg'
done
python3 - "$ASSETS" <<'PY'
import io, sys, zipfile
root = sys.argv[1]
for theme in ("viethoa", "hypervn", "lemon", "lemon_glass", "kinhlong"):
    z = zipfile.ZipFile(root + "/" + theme + ".mtz")
    inner = zipfile.ZipFile(io.BytesIO(z.read("com.android.settings")))
    xml = inner.read("theme_values.xml").decode("utf-8")
    night = inner.read("nightmode/theme_values.xml").decode("utf-8")
    if "Thiết bị của tôi" not in xml or "Quản lý tài khoản, dịch vụ đám mây" not in xml:
        raise SystemExit(theme + " settings overlay is not Vietnamese")
    if "Thiết bị của tôi" not in night:
        raise SystemExit(theme + " night settings overlay is not Vietnamese")
    if xml.count("<string ") < 10000:
        raise SystemExit(theme + " settings overlay is too small")
print("theme overlays ok")
PY
echo "selfcheck ok"
