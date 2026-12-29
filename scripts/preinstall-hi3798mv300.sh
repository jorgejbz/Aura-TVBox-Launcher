#!/system/bin/sh
# Reinstalls the user's apps after a factory reset (replaces the firmware's preinstall.sh).
# HiSilicon Hi3798MV300, ATV-20260521-201YS300: init runs /vendor/bin/preinstall.sh as root on every boot.
# <dir>/*.apk        -> single APKs
# <dir>/<name>/*.apk -> split apps (base + config splits), installed as one session
# The apps do not fit in /vendor alone, so they are shared between the two folders (see fabrica.ps1).
# The mark lives in /data, so it is wiped by a factory reset and the apps come back.

MARK=/data/local/symbol_thirdpart_apks_installed
PKGS="/vendor/preinstall /system/preinstall"

mylog() {
    log -p i -t "preinstall" "$@"
}

# The remote's voice audio driver (audio.blehid, inside the audio service) listens on every network interface.
# Nothing outside the box needs it: only the box itself may connect.
for ipt in iptables ip6tables; do
    $ipt -C INPUT ! -i lo -p tcp --dport 32332 -j DROP 2>/dev/null ||
        $ipt -I INPUT ! -i lo -p tcp --dport 32332 -j DROP
    mylog "$ipt: port 32332 closed to the network ($?)"
done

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

# The remote's microphone: Aura listens by itself, and a factory reset takes the permission away.
mylog "microphone for Aura: $(pm grant com.jajua.aura android.permission.RECORD_AUDIO 2>&1)"

[ -e $MARK ] && exit 0
mylog "first boot after reset: installing apps from $PKGS"

# Gently: the first boot after a reset also has Google Play Services compiling. Each app waits until the chip is
# below COOL C (at most 5 minutes), and app compiling uses 2 cores for the first 15 minutes, then all again.
COOL=90
temp() {
    v=$(sed -n 's/.*temperature = \([0-9]*\).*/\1/p' /proc/msp/pm_cpu 2>/dev/null)
    echo ${v:-0}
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

# Prints pm's answer; Success or Failure.
single() {
    pm install -r "$1" 2>&1
}
split() {
    total=0
    for a in "$1"*.apk; do total=$((total + $(stat -c %s "$a"))); done
    sid=$(pm install-create -r -S $total | sed -n 's/.*\[\([0-9]*\)\].*/\1/p')
    [ -n "$sid" ] || { echo "Failure: no session"; return; }
    i=0
    for a in "$1"*.apk; do
        pm install-write -S $(stat -c %s "$a") $sid "split$i" "$a" >/dev/null
        i=$((i + 1))
    done
    pm install-commit $sid 2>&1
}
# An app that fails gets two more tries: a box once damaged a copy ("SHA-256 digest of contents did not verify") and was
# left without that app for good, because the mark was set anyway. Before a retry the cached pages are dropped, so
# the APK is read from the chip again.
install() {
    try=1
    while [ $try -le 3 ]; do
        cool "$2"
        out=$($1 "$2")
        mylog "install $2 (try $try, $(temp) C): $out"
        case "$out" in *Success*) return 0 ;; esac
        sync
        echo 3 > /proc/sys/vm/drop_caches
        sleep 5
        try=$((try + 1))
    done
    return 1
}

for dir in $PKGS; do
    for f in $dir/*.apk; do
        [ -f "$f" ] && install single "$f"
    done
    for d in $dir/*/; do
        [ -d "$d" ] && install split "$d"
    done
done

# "Abre archivos" opens ZArchiver straight away, without its permission question.
for p in READ WRITE; do pm grant ru.zdevs.zarchiver android.permission.${p}_EXTERNAL_STORAGE 2>/dev/null; done

touch $MARK
mylog "done"
