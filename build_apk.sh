#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
HUD_DIR="$SCRIPT_DIR/hud"
BUILD="$SCRIPT_DIR/build"

# Locate Android SDK (prefers ANDROID_HOME, then common local paths)
if [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME" ]; then
  SDK_BASE="$ANDROID_HOME"
elif [ -d "$HOME/.local/android-dev/sdk" ]; then
  SDK_BASE="$HOME/.local/android-dev/sdk"
elif [ -d "$HOME/Android/Sdk" ]; then
  SDK_BASE="$HOME/Android/Sdk"
else
  echo "ERROR: Android SDK not found. Set ANDROID_HOME to your Android SDK directory." >&2
  exit 1
fi

# Locate build-tools (prefers 35.0.0, falls back to newest installed)
if [ -d "$SDK_BASE/build-tools/35.0.0" ]; then
  BT="$SDK_BASE/build-tools/35.0.0"
else
  BT="$(ls -d "$SDK_BASE/build-tools/"* 2>/dev/null | sort -V | tail -n 1 || true)"
fi

# Locate platform android.jar (prefers android-35, falls back to newest installed)
if [ -f "$SDK_BASE/platforms/android-35/android.jar" ]; then
  PLATFORM="$SDK_BASE/platforms/android-35/android.jar"
else
  PLATFORM="$(ls "$SDK_BASE/platforms/android-"*/android.jar 2>/dev/null | sort -V | tail -n 1 || true)"
fi

if [ -z "$BT" ] || [ ! -x "$BT/aapt2" ] || [ -z "$PLATFORM" ] || [ ! -f "$PLATFORM" ]; then
  echo "ERROR: Missing Android build-tools (aapt2/d8/zipalign/apksigner) or platform android.jar in $SDK_BASE." >&2
  exit 1
fi

# Locate JDK (prefers JAVA_HOME, then local jdk, then system PATH)
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
  export PATH="$JAVA_HOME/bin:$BT:$PATH"
elif [ -x "$HOME/.local/android-dev/jdk/bin/javac" ]; then
  export PATH="$HOME/.local/android-dev/jdk/bin:$BT:$PATH"
else
  export PATH="$BT:$PATH"
fi

if ! command -v javac >/dev/null 2>&1 || ! command -v keytool >/dev/null 2>&1; then
  echo "ERROR: JDK 11+ (javac & keytool) not found. Install OpenJDK or set JAVA_HOME." >&2
  exit 1
fi

rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/obj" "$BUILD/dex" "$BUILD/res_flat" "$BUILD/assets/web/assets" \
         "$SCRIPT_DIR/res/mipmap-xxxhdpi" "$SCRIPT_DIR/res/mipmap-xxhdpi" "$SCRIPT_DIR/res/mipmap-xhdpi"

# Bundle verbatim offline Web HUD & optimized WebP artwork inside APK for 100% Pure-BLE HUD
cp "$HUD_DIR/index.html" "$BUILD/assets/web/index.html"
cp "$HUD_DIR/style.css"  "$BUILD/assets/web/style.css"
cp "$HUD_DIR/app.js"     "$BUILD/assets/web/app.js"

# Generate crisp CCG Doujima launcher icons + bundled WebP assets from local hud/assets/
python3 - "$HUD_DIR/assets" "$SCRIPT_DIR/res" "$BUILD/assets/web/assets" << 'PY'
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageOps

assets_src = Path(sys.argv[1])
res_dir = Path(sys.argv[2])
webp_out = Path(sys.argv[3])

amon_path = assets_src / "amon.jpg"
if amon_path.exists():
    img = Image.open(amon_path).convert("RGBA")
    for folder, size in [("mipmap-xxxhdpi", 192), ("mipmap-xxhdpi", 144), ("mipmap-xhdpi", 96)]:
        framed = ImageOps.fit(img, (size, size), method=Image.Resampling.LANCZOS)
        draw = ImageDraw.Draw(framed)
        bw = max(3, size // 28)
        draw.rectangle([0, 0, size - 1, size - 1], outline=(229, 9, 20, 255), width=bw)
        out = res_dir / folder / "ic_launcher.png"
        framed.save(out, "PNG")
        print(f"[icon] generated {out.name} ({size}x{size})")

specs = [
    ("amon.jpg", "amon.webp", (640, 640)),
    ("amon_rain_awake.jpg", "amon_rain_awake.webp", (640, 400)),
    ("amon_rain_dormant.jpg", "amon_rain_dormant.webp", (640, 400)),
    ("Amon%27s_Doujima.webp", "amons_doujima.webp", (640, 360)),
    ("doujima_core.jpg", "doujima_core.webp", (640, 507)),
    ("Screenshot_20261020_163744_mpv.jpg", "screenshot_20261020_163744_mpv.webp", (640, 400)),
]
for src_name, dst_name, max_sz in specs:
    p = assets_src / src_name
    if not p.exists():
        continue
    im = Image.open(p).convert("RGB")
    im.thumbnail(max_sz, Image.Resampling.LANCZOS)
    im.save(webp_out / dst_name, "WEBP", quality=78, method=6)
    print(f"[asset] bundled web/assets/{dst_name}")
PY

echo "[1/5] Compiling resources with aapt2..."
"$BT/aapt2" compile --dir "$SCRIPT_DIR/res" -o "$BUILD/res.zip"

echo "[2/5] Linking APK resources & generating R.java..."
"$BT/aapt2" link \
  -I "$PLATFORM" \
  --manifest "$SCRIPT_DIR/AndroidManifest.xml" \
  -A "$BUILD/assets" \
  --java "$BUILD/gen" \
  -o "$BUILD/unaligned.apk" \
  "$BUILD/res.zip"

echo "[3/5] Compiling Java sources..."
javac -source 11 -target 11 \
  -classpath "$PLATFORM" \
  -d "$BUILD/obj" \
  "$BUILD/gen/com/ccg/doujima/R.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/EspFinder.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/SoundSynth.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/DoujimaBleClient.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/DoujimaQuickApi.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/DoujimaActions.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/DoujimaTacticalWidget.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/QuickActionActivity.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/DoujimaMirrorService.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/DoujimaTiles.java" \
  "$SCRIPT_DIR/src/com/ccg/doujima/MainActivity.java"

echo "[4/5] Converting bytecode to DEX (d8)..."
"$BT/d8" --min-api 26 --lib "$PLATFORM" --output "$BUILD/dex" \
  $(find "$BUILD/obj" -name '*.class')

# Add classes.dex to APK cleanly
(cd "$BUILD/dex" && zip -q "$BUILD/unaligned.apk" classes.dex)

echo "[5/5] Aligning & signing Doujima-S23.apk..."
"$BT/zipalign" -f -p 4 "$BUILD/unaligned.apk" "$BUILD/aligned.apk"

KEYSTORE="$SCRIPT_DIR/doujima_debug.jks"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass doujima12 \
    -keypass doujima12 \
    -alias doujima \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=CCG Doujima, OU=Quinque, O=CCG, C=TR" >/dev/null 2>&1
fi

"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias doujima \
  --ks-pass pass:doujima12 \
  --key-pass pass:doujima12 \
  --out "$BUILD/Doujima-S23.apk" \
  "$BUILD/aligned.apk"

"$BT/apksigner" verify "$BUILD/Doujima-S23.apk"
ls -lh "$BUILD/Doujima-S23.apk"
echo "APK_BUILD_SUCCESS: $BUILD/Doujima-S23.apk"
