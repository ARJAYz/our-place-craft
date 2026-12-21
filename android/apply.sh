#!/usr/bin/env bash
# Applies the Our Place Craft changes on top of a Zalith Launcher 2 checkout.
# Usage: android/apply.sh <path-to-zalith-checkout>
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
Z="$1"
APP="$Z/ZalithLauncher"

# 1. our sources and resources
cp -R "$HERE/overlay/." "$Z/"

# 2. icon: replace the stock adaptive/webp launcher icon with ours
rm -f "$APP"/src/main/res/mipmap-anydpi-v26/ic_launcher.xml "$APP"/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml
rm -f "$APP"/src/main/res/mipmap-*/ic_launcher.webp "$APP"/src/main/res/mipmap-*/ic_launcher_round.webp

# 3. name and links
P="$APP/gradle.properties"
sed -i 's/^launcher_app_name=.*/launcher_app_name=Our Place Craft/' "$P"
sed -i 's/^launcher_short_name=.*/launcher_short_name=OPC/' "$P"
sed -i 's#^url_home=.*#url_home=https://github.com/ARJAYz/our-place-craft#' "$P"
if [ -n "${OPC_VERSION_NAME:-}" ]; then
  sed -i "s/^launcher_version_name=.*/launcher_version_name=${OPC_VERSION_NAME}/" "$P"
fi
if [ -n "${OPC_VERSION_CODE:-}" ]; then
  sed -i "s/^launcher_version_code=.*/launcher_version_code=${OPC_VERSION_CODE}/" "$P"
fi

# 4. own application id, so it installs next to the original Zalith Launcher
G="$APP/build.gradle.kts"
grep -q 'applicationId = zalithPackageName' "$G"
sed -i 's/applicationId = zalithPackageName/applicationId = "com.ourplacecraft.launcher"/' "$G"
sed -i '0,/applicationIdSuffix = ".v2"/{/applicationIdSuffix = ".v2"/d}' "$G"

# 5. manifest: our start screen becomes the launcher icon, Zalith's splash stays reachable
python3 - "$APP/src/main/AndroidManifest.xml" <<'PY'
import sys, re
p = sys.argv[1]
s = open(p, encoding="utf-8").read()
start = s.index('android:name=".ui.activities.SplashActivity"')
end = s.index("</activity>", start)
block = s[start:end]
assert '<category android:name="android.intent.category.LAUNCHER" />' in block
block = block.replace('\n\n                <category android:name="android.intent.category.LAUNCHER" />', '')
block = block.replace('<category android:name="android.intent.category.LAUNCHER" />', '')
s = s[:start] + block + s[end:]
opc = '''<activity
            android:name=".opc.OpcActivity"
            android:exported="true"
            android:theme="@style/AppTheme.ZalithLauncher"
            android:windowSoftInputMode="adjustResize"
            android:configChanges="keyboardHidden|orientation|screenSize|smallestScreenSize|screenLayout|keyboard|navigation"
            android:screenOrientation="sensorLandscape">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        '''
i = s.index("<activity", s.index("<application"))
s = s[:i] + opc + s[i:]
open(p, "w", encoding="utf-8").write(s)
PY
echo "Our Place Craft changes applied to $Z"
