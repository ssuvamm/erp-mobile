#!/usr/bin/env bash
# Drive the preview app on a connected phone.
#   phone.sh install          build and install the preview
#   phone.sh open             start the app from scratch
#   phone.sh tap "Label"      tap the first element with this text or description
#   phone.sh at x y           tap a point, for tabs the dump leaves without a place
#   phone.sh shot name        screenshot into screenshots/ (ignored by git)
#   phone.sh back | up | text "words"
set -euo pipefail
cd "$(dirname "$0")/.."
export MSYS_NO_PATHCONV=1
app=io.github.ssuvamm.erpmobile${ID_SUFFIX-.preview}
# With several devices attached, use the first one that is not an emulator. ANDROID_SERIAL overrides this.
export ANDROID_SERIAL="${ANDROID_SERIAL:-$(adb devices | awk '$2 == "device" && $1 !~ /^emulator/ {print $1; exit}')}"

# Wake the phone and swipe the lock screen away, if it has no code.
wake() {
    if adb shell dumpsys window | grep -q "mCurrentFocus.*NotificationShade"; then
        adb shell input keyevent KEYCODE_WAKEUP; sleep 0.6
        adb shell input swipe 540 2000 540 500 180; sleep 0.8
    fi
}

tap() {
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb exec-out cat /sdcard/ui.xml | python -c '
import re, sys
want, xml = sys.argv[1], sys.stdin.buffer.read().decode("utf8")
nodes = [(re.search(k + "=\"([^\"]*)\"", n).group(1), n) for n in re.findall(r"<node [^>]*>", xml) for k in ("text", "content-desc")]
nodes = [(v, n) for v, n in nodes if "[0,0][0,0]" not in n]
hits = [n for v, n in nodes if v == want] or [n for v, n in nodes if want.lower() in v.lower()]
if not hits:
    sys.exit("not on screen: " + want)
x1, y1, x2, y2 = map(int, re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", hits[0]).groups())
print((x1 + x2) // 2, (y1 + y2) // 2)' "$1" | tr -d '\r' | { read -r x y; adb shell input tap "$x" "$y"; }
}

# Only ever touch or photograph this app. A stray Back can land in someone's other apps.
ours() {
    for _ in 1 2 3 4; do
        adb shell dumpsys window | grep mCurrentFocus | grep -qE "$app/|InputMethod|PopupWindow" && return
        sleep 0.7; wake
    done
    echo "Another app is in front. Nothing done." >&2
    exit 3
}

[[ "$1" == install ]] || wake
[[ "$1" == install || "$1" == open ]] || ours
case "$1" in
    install)
        (cd android && bash gradlew :app:assembleSideloadDebug -q -PidSuffix="${ID_SUFFIX:-.preview}")
        adb install -r android/app/build/outputs/apk/sideload/debug/app-sideload-debug.apk | tail -1 ;;
    open)
        adb shell am force-stop $app
        adb shell am start -W -n $app/in.lumevo.erp.MainActivity | grep TotalTime ;;
    tap) tap "$2" ;;
    text) adb shell input text "${2// /%s}" ;;
    back) adb shell input keyevent KEYCODE_BACK ;;
    at) adb shell input tap "$2" "$3" ;;
    up) adb shell input swipe 540 1900 540 700 250 ;;
    shot) mkdir -p screenshots; adb exec-out screencap -p > "screenshots/$2.png" ;;
esac
