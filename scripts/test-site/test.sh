#!/usr/bin/env bash
# Run the real-save tests on a phone against the throwaway site, in the `.look` copy of the app, which
# signs itself in there. An argument runs a single test: test.sh makeAProduct
# `test.sh offline` cuts the connection, saves without it, and looks at what happens afterwards.
set -euo pipefail
cd "$(dirname "$0")/../.."
export MSYS_NO_PATHCONV=1
export ANDROID_SERIAL="${ANDROID_SERIAL:-$(adb devices | awk '$2 == "device" && $1 !~ /^emulator/ {print $1; exit}')}"
(cd android && bash gradlew :app:assembleSideloadDebug :app:assembleSideloadDebugAndroidTest -q -PidSuffix=.look)
for apk in debug/app-sideload-debug androidTest/sideload/debug/app-sideload-debug-androidTest; do
    [[ $apk == debug/* ]] && apk=sideload/$apk
    adb install -r "android/app/build/outputs/apk/$apk.apk" | tail -1
done
adb reverse tcp:8099 tcp:8099 >/dev/null
adb shell input keyevent KEYCODE_WAKEUP
(cd android && bash gradlew --stop >/dev/null)
run() {
    adb shell am instrument -w "$@" io.github.ssuvamm.erpmobile.look.test/androidx.test.runner.AndroidJUnitRunner | grep --line-buffered -vE '^\s+at (org.junit|java\.|android|androidx|kotlin|jdk)'
}
if [[ "${1:-}" != offline ]]; then
    run -e class "in.lumevo.erp.TestSiteTest${1:+#$1}"
    exit
fi
step() { echo "== $1"; run -e step "$1" -e class "in.lumevo.erp.TestSiteTest#step${1^}"; }
bench() { docker compose -p erp-mobile-test exec -T web "$@" </dev/null; }
# What an interrupted run left waiting would be counted too.
adb shell pm clear io.github.ssuvamm.erpmobile.look >/dev/null
step before
adb reverse --remove tcp:8099
step offline
bench bench --site test.localhost execute frappe.db.sql --args "['update tabToDo set priority=\"High\", modified=now(6) where description like \"%Count the screws%\"']" || true
adb reverse tcp:8099 tcp:8099 >/dev/null
step online
bench bench --site test.localhost destroy-all-sessions
step expired
