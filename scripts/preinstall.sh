#!/system/bin/sh
# Reinstalls the user's apps after a factory reset (replaces the firmware's preinstall.sh).
# /system/preinstall/*.apk      -> single APKs
# /system/preinstall/<dir>/*.apk -> split apps (base + config splits), installed as one session
# The mark lives in /data, so it is wiped by a factory reset and the apps come back.

MARK=/data/local/symbol_thirdpart_apks_installed
PKGS=/system/preinstall

mylog() {
    log -p i -t "preinstall" "$@"
}

# Thermal brake (Rockchip RK322x). The firmware's device tree only slows the CPU down at 115 °C (target-temp), and the
# chip resets itself at 120 °C (tsadc-ht-temp), so in practice it never brakes: a box with poor heatsink contact goes
# from 80 to 118 °C in seconds when an app opens and resets (a test box, 2026-12-15). At 95 °C the kernel's own limiter
# holds a full 4-core load at 87-90 °C (696-912 MHz) and normal use never reaches it (live TV in the Xupers: 76-87 °C,
# hardware decoder), so nothing changes until the chip is really hot. Runtime only: a reboot without this script
# brings back 115.
BRAKE=/sys/dvfs/cpu_temp_target
if [ -w $BRAKE ]; then
    echo 95 > $BRAKE
    mylog "cpu thermal target: $(cat $BRAKE)"
fi

# Runs on every boot, after PackageManager has verified the untouched APKs in /system.
# /system/etc/aura/bind/priv-app@Foo@Foo.apk is mounted over /system/priv-app/Foo/Foo.apk: firmware
# screens that show fake data are patched without their vendor signature (see patch_settings.py).
# If anything fails the original stays in place: the box still boots, showing the old numbers.
for f in /system/etc/aura/bind/*; do
    [ -f "$f" ] || continue
    target=/system/$(basename "$f" | tr '@' '/')
    [ -f "$target" ] || continue
    mylog "bind $target: $(mount -o bind "$f" "$target" 2>&1 && echo ok)"
    # An app already running (the keyboard starts before this script) keeps the original APK open:
    # end it so Android starts it again from the patched one (the keyboard comes back by itself).
    case "$target" in
        */LatinIME.apk) pkg=com.android.inputmethod.latin ;;
        */TvSettings.apk) pkg=com.android.tv.settings ;;
        */Settings.apk) pkg=com.android.settings ;;
        *) pkg= ;;
    esac
    if [ -n "$pkg" ]; then
        for pid in $(pidof "$pkg"); do kill "$pid" && mylog "restarted $pkg ($pid)"; done
    fi
done
# Rockchip firmware recreates /data/cifsmanager world-writable (0777) on every boot, and its "cifsmanager" init
# service runs /data/cifsmanager/cifsmanager.sh as root. With SELinux permissive, any app could plant a script there.
# Nothing uses it once the vendor file manager is gone: empty it and make it root-only on every boot.
if [ -d /data/cifsmanager ]; then
    rm -rf /data/cifsmanager/*
    chown root:root /data/cifsmanager
    chmod 0700 /data/cifsmanager
    mylog "cifsmanager closed: $(ls -ld /data/cifsmanager)"
fi
# Install sessions left half-done by root or adb (a first-boot install cut short by a power cut, or an adb install stuck
# waiting for Play Store's broken verifier) keep a full copy of the APK in /data/app/vmdl*.tmp: 70-180 MB each.
# Android prunes them after 3 days, but these boxes boot without a clock, so it never happens. Nothing installs as
# root or shell this early in a boot, so they are all dead: drop them. Sessions of apps (Play Store, Aura) are kept.
SESSIONS=/data/system/install_sessions.xml
if [ -f $SESSIONS ]; then
    # toybox sed: alternation only with -E.
    for sid in $(sed -nE 's/.*sessionId="([0-9]+)"[^>]*installerUid="(0|2000)".*/\1/p' $SESSIONS); do
        mylog "stale install session $sid: $(pm install-abandon $sid 2>&1)"
    done
fi
# Apps already running keep the old code; a plain kill does not leave them in the "stopped" state.
for p in com.android.settings com.android.tv.settings; do
    pid=$(pidof "$p") && kill $pid
done

[ -e $MARK ] && exit 0
mylog "first boot after reset: installing apps from $PKGS"

# Gently: the first boot after a reset also has Google Play Services compiling, and six installs in a row with
# dex2oat on every core took an RK3228A to 112 °C in 3 minutes (a test box, 2026-12-04; it resets at 120 and
# its storage fails from ~109). So each app waits until the chip is below COOL °C (at most 5 minutes), and app
# compiling uses 2 cores for the first 15 minutes of this boot (Google's compile included), then all again.
COOL=90
temp() {
    for s in /sys/devices/11150000.tsadc/temp0_input /sys/class/thermal/thermal_zone0/temp; do
        [ -r $s ] || continue
        v=$(cat $s 2>/dev/null)
        case "$v" in ''|*[!0-9]*) continue ;; esac
        [ $v -gt 1000 ] && v=$((v / 1000))
        echo $v
        return
    done
    echo 0
}
cool() {
    n=0
    while [ $(temp) -ge $COOL ] && [ $n -lt 30 ]; do
        [ $n -eq 0 ] && mylog "$(temp) C: waiting below $COOL C before $1"
        sleep 10
        n=$((n + 1))
    done
}
threads=$(getprop dalvik.vm.dex2oat-threads)
setprop dalvik.vm.dex2oat-threads 2
(sleep 900; setprop dalvik.vm.dex2oat-threads "${threads:-$(grep -c ^processor /proc/cpuinfo)}") &

for f in $PKGS/*.apk; do
    [ -f "$f" ] || continue
    cool "$f"
    mylog "install $f ($(temp) C): $(pm install -r "$f" 2>&1)"
done

for d in $PKGS/*/; do
    [ -d "$d" ] || continue
    total=0
    for a in "$d"*.apk; do total=$((total + $(stat -c %s "$a"))); done
    sid=$(pm install-create -r -S $total | sed -n 's/.*\[\([0-9]*\)\].*/\1/p')
    [ -n "$sid" ] || { mylog "no session for $d"; continue; }
    cool "$d"
    i=0
    for a in "$d"*.apk; do
        pm install-write -S $(stat -c %s "$a") $sid "split$i" "$a" >/dev/null
        i=$((i + 1))
    done
    mylog "install $d: $(pm install-commit $sid 2>&1)"
done

touch $MARK
mylog "done"
