# Convierte la configuración actual en "de fábrica": tras un formateo la caja arranca en Aura con tus apps.
#  - Aura -> /system/priv-app/Aura (launcher desde el primer arranque, puede reactivar los botones)
#  - Tus apps -> /system/preinstall (*.apk sueltos o carpetas con APK divididos)
#  - preinstall.sh propio (instala también apps divididas) + favoritas/botones en /system/etc/aura
# Sólo funciona si el firmware trae el mecanismo de preinstalación y permite `adb root`; si no, se detiene.
# Haz antes .\respaldar.ps1.
#
# Uso: .\fabrica.ps1 -Serial <IP_TVBOX>:3222 [-Apks ..\apks\fabrica] [-Probar]
#      [-Bind carpeta] [-ParcheAudio] [-Idioma es-MX] [-ZonaHoraria America/Mexico_City] [-Overscan 100]
#  -Apks: carpeta con las apps (puedes llenarla con -CopiarDeLaCaja paquete1,paquete2 ...)
# BORRA el contenido de /system/preinstall: para sólo actualizar Aura en una caja ya lista, ver la guía.
param(
    [Parameter(Mandatory)] [string] $Serial,
    [string] $Apks = (Join-Path $PSScriptRoot '..\apks\fabrica'),
    [string[]] $CopiarDeLaCaja = @(),
    # Carpeta opcional con APK parcheados, nombrados priv-app@Carpeta@App.apk (ver patch_settings.py).
    [string] $Bind = '',
    # Rockchip RK322x: el HDMI informa estéreo y YouTube deja de elegir audio 5.1 (ver patch_audiopolicy.py).
    [switch] $ParcheAudio,
    # Animación de arranque (''  para conservar la del firmware).
    [string] $Animacion = (Join-Path $PSScriptRoot 'bootanimation.zip'),
    # Se escriben en build.prop, así que sobreviven a un formateo. Vacío = no tocar.
    [string] $Idioma = '',           # ej. es-MX
    [string] $ZonaHoraria = '',      # ej. America/Mexico_City
    [ValidateRange(0, 100)] [int] $Overscan = 0,   # 100 = imagen completa; 0 = no tocar
    # Dónde preinstala el firmware. Con varias carpetas, las apps se reparten según el espacio de cada partición.
    [string[]] $Preinstall = @('/system/preinstall'),
    [string] $GuionPreinstall = '/system/bin/preinstall.sh',
    [string] $GuionLocal = (Join-Path $PSScriptRoot 'preinstall.sh'),
    [string] $Defaults = (Join-Path $PSScriptRoot 'aura-defaults.properties'),   # favoritas y botones de fábrica
    [switch] $Probar,
    [switch] $SinConfirmar
)
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..')
# PowerShell 5.1 turns anything adb writes to stderr into a terminating error under 'Stop'.
function Sh($c) { $ErrorActionPreference = 'Continue'; (adb -s $Serial shell $c 2>&1 | Out-String).Trim() }

adb -s $Serial root | Out-Null; Start-Sleep 4
if ($Serial -match ':') { adb connect $Serial | Out-Null; Start-Sleep 2 }
if ((Sh 'id -u') -ne '0') { throw 'adb root no está disponible: este firmware no permite modificar /system.' }
if ((Sh "ls -d $($Preinstall[0]) 2>/dev/null") -ne $Preinstall[0] -or -not (Sh "grep -rl 'service preinstall' /init*.rc /vendor/etc/init /system/etc/init 2>/dev/null")) {
    throw "Este firmware no tiene $($Preinstall[0]) ni el servicio `"preinstall`". Hay que adaptar el método (ver docs/GUIA-NUEVA-TVBOX.md)."
}

# 1. Reunir las apps
New-Item -ItemType Directory -Force $Apks | Out-Null
foreach ($pkg in $CopiarDeLaCaja) {
    $paths = @(adb -s $Serial shell pm path $pkg | ForEach-Object { ($_ -replace '^package:', '').Trim() })
    if (-not $paths) { Write-Warning "$pkg no está instalado"; continue }
    $label = ($pkg -split '\.')[-1]
    if ($paths.Count -eq 1) { adb -s $Serial pull $paths[0] (Join-Path $Apks "$label.apk") | Out-Null }
    else { $d = Join-Path $Apks $label; New-Item -ItemType Directory -Force $d | Out-Null; foreach ($p in $paths) { adb -s $Serial pull $p (Join-Path $d (Split-Path $p -Leaf)) | Out-Null } }
    "copiado $pkg ($($paths.Count) apk)"
}
$aura = Get-ChildItem (Join-Path $root 'build\Aura*.apk') | Sort-Object LastWriteTime | Select-Object -Last 1
if (-not $aura) { throw 'No hay build\Aura.apk: compila Aura primero (ver README).' }
# OneDrive "sólo en línea": adb push salta en silencio los archivos que aún no están en la PC (le pasó a los
# split_config.armeabi_v7a de YouTube y AirScreen, que luego no abren). Leerlos los descarga.
$apkFiles = @(Get-ChildItem $Apks -Recurse -File)
foreach ($f in $apkFiles | Where-Object { [int]$_.Attributes -band 0x441000 }) {   # OFFLINE | RECALL_ON_OPEN | RECALL_ON_DATA_ACCESS
    "descargando de OneDrive: $($f.Name)"
    $st = [IO.File]::OpenRead($f.FullName); try { $st.CopyTo([IO.Stream]::Null) } finally { $st.Dispose() }
}

# 2. Confirmar
"`nSe va a escribir en /system:"
"  Aura: $($aura.Name)"
Get-ChildItem $Apks | ForEach-Object { "  preinstall: $($_.Name)" }
"Contenido actual de $($Preinstall -join ', ') (se BORRA):"
(Sh "ls $($Preinstall -join ' ') 2>/dev/null") -split "`n" | ForEach-Object { "  - $_" }
if (-not $SinConfirmar -and (Read-Host '¿Continuar? (s/n)') -ne 's') { 'Cancelado.'; exit 0 }

# 3. Escribir (dispositivo de bloque en rw solo mientras dura)
# adb escribe su progreso en stderr: con 'Stop' y la salida redirigida, PowerShell 5.1 lo trataría como error fatal.
$ErrorActionPreference = 'Continue'
# system-as-root mounts it on /; older firmwares (e.g. Rockchip Android 7) mount it on /system with a rootfs on /.
$sysmnt = if (Sh "mount | grep ' /system '") { '/system' } else { '/' }
$sysdev = Sh "mount | grep ' $sysmnt ' | cut -d' ' -f1"
if ($sysdev -eq '/dev/root') { $sysdev = Sh 'readlink -f /dev/block/by-name/system 2>/dev/null || ls /dev/block/platform/*/by-name/system' }
Sh "blockdev --setrw $sysdev; mount -o remount,rw $sysmnt" | Out-Null
if (-not (Sh "mount | grep ' $sysmnt ' | grep '[(,]rw[,)]'")) { adb -s $Serial remount | Out-Null }
if (-not (Sh "mount | grep ' $sysmnt ' | grep '[(,]rw[,)]'")) { throw "No pude montar $sysmnt en escritura." }
$enVendor = @(@($Preinstall) + $GuionPreinstall | Where-Object { $_ -like '/vendor/*' }).Count -gt 0
if ($enVendor -and (Sh "grep ' /vendor ' /proc/mounts") -and -not (Sh "grep ' /vendor ext4 rw' /proc/mounts")) {
    Sh "blockdev --setrw `$(ls /dev/block/by-name/vendor /dev/block/platform/*/by-name/vendor 2>/dev/null | head -n 1); mount -o remount,rw /vendor" | Out-Null
    if (-not (Sh "grep ' /vendor ext4 rw' /proc/mounts")) { throw 'No pude montar /vendor en escritura.' }
}
foreach ($d in $Preinstall) { Sh "mkdir -p $d; rm -rf $d/*" | Out-Null }
Sh 'mkdir -p /system/etc/aura /system/priv-app/Aura' | Out-Null
# Reparto: de la app más grande a la más chica, cada una en la primera carpeta donde quepa (con margen para el sistema).
$libre = @{}; foreach ($d in $Preinstall) { $libre[$d] = 1KB * [long](((Sh "df -k $d | tail -n 1") -split '\s+')[3]) - $(if ($d -like '/vendor/*') { 6MB } else { 25MB }) }
$destino = @{}
$apps = Get-ChildItem $Apks | ForEach-Object {
    [pscustomobject]@{ Item = $_; Bytes = [long](Get-ChildItem $_.FullName -Recurse -File | Measure-Object Length -Sum).Sum } } | Sort-Object Bytes -Descending
foreach ($a in $apps) {
    $d = $Preinstall | Where-Object { $libre[$_] -ge $a.Bytes * 1.01 } | Select-Object -First 1
    if (-not $d) { throw "No cabe $($a.Item.Name) ($([math]::Round($a.Bytes/1MB)) MB) en $($Preinstall -join ' ni en ')." }
    $libre[$d] -= [long]($a.Bytes * 1.01); $destino[$a.Item.Name] = $d
    "  $($a.Item.Name) -> $d"
    adb -s $Serial push $a.Item.FullName "$d/" | Select-Object -Last 1
}
# Comprobar que llegó cada archivo completo (una app dividida sin su parte del procesador se instala pero no abre).
$faltan = @(foreach ($f in $apkFiles) {
    $rel = $f.FullName.Substring((Resolve-Path $Apks).Path.TrimEnd('\').Length + 1) -replace '\\', '/'
    if ((Sh "stat -c %s '$($destino[($rel -split '/')[0]])/$rel' 2>/dev/null") -ne "$($f.Length)") { $rel }
})
if ($faltan) { throw "No llegaron completos a la caja: $($faltan -join ', ')" }
# Overwrite in place: init runs the script under its own SELinux label (e.g. preinstall_exec), which must be kept.
adb -s $Serial push $GuionLocal /data/local/tmp/preinstall.sh | Out-Null
Sh "cat /data/local/tmp/preinstall.sh > $GuionPreinstall" | Out-Null
adb -s $Serial push $Defaults /system/etc/aura/defaults.properties | Out-Null
# Patched firmware screens (see patch_settings.py); preinstall.sh mounts them after each boot.
if ($Bind -and (Test-Path $Bind)) {
    Sh 'mkdir -p /system/etc/aura/bind' | Out-Null
    Get-ChildItem $Bind -File | ForEach-Object { adb -s $Serial push $_.FullName /system/etc/aura/bind/ | Select-Object -Last 1 }
    # Android's accent colour becomes Aura's lavender (static overlay, see overlay-tema/). Android ignores it if broken.
    $tema = Join-Path (Split-Path $PSScriptRoot) 'overlay-tema\AuraTema.apk'
    if (Test-Path $tema) {
        adb -s $Serial push $tema /data/local/tmp/AuraTema.apk | Out-Null
        Sh ('mkdir -p /system/vendor/overlay && chmod 755 /system/vendor/overlay && chcon u:object_r:system_file:s0 /system/vendor/overlay && ' +
            'cp /data/local/tmp/AuraTema.apk /system/vendor/overlay/AuraTema.apk && chmod 644 /system/vendor/overlay/AuraTema.apk && ' +
            'chcon u:object_r:system_file:s0 /system/vendor/overlay/AuraTema.apk; rm -f /data/local/tmp/AuraTema.apk; sync') | Out-Null
    }
}
# The firmware adds the HDMI device without a channel list; YouTube reads that as 8 channels and stutters on 5.1.
if ($ParcheAudio) {
    $lib = '/system/lib/libaudiopolicymanagerdefault.so'
    $tmp = Join-Path $env:TEMP 'aura-audiopolicy'
    New-Item -ItemType Directory -Force $tmp | Out-Null
    adb -s $Serial pull $lib (Join-Path $tmp 'original.so') | Out-Null
    python (Join-Path $PSScriptRoot 'patch_audiopolicy.py') (Join-Path $tmp 'original.so') (Join-Path $tmp 'parcheado.so') | Select-Object -Last 1
    switch ($LASTEXITCODE) {
        0 {
            adb -s $Serial push (Join-Path $tmp 'parcheado.so') /data/local/tmp/audiopolicy.so | Out-Null
            Sh ("cp /data/local/tmp/audiopolicy.so $lib.new && chown root:root $lib.new && chmod 644 $lib.new && " +
                "chcon u:object_r:system_file:s0 $lib.new && mv $lib.new $lib; rm -f /data/local/tmp/audiopolicy.so; sync") | Out-Null
            'Audio: biblioteca parcheada (el HDMI informa estéreo).'
        }
        3 { 'Audio: la biblioteca ya estaba parcheada.' }
        default { Write-Warning 'Audio: firmware desconocido, no se parcheó nada (ver docs/04).' }
    }
    Remove-Item -Recurse -Force $tmp
}
adb -s $Serial push $aura.FullName /data/local/tmp/Aura.apk | Out-Null
Sh 'cp /data/local/tmp/Aura.apk /system/priv-app/Aura/Aura.apk.new && mv /system/priv-app/Aura/Aura.apk.new /system/priv-app/Aura/Aura.apk' | Out-Null
$dirs = "$($Preinstall -join ' ') /system/etc/aura /system/priv-app/Aura"
Sh ("chown -R root:root $dirs; find $dirs -type d -exec chmod 755 {} \; ; find $dirs -type f -exec chmod 644 {} \; ; " +
    "chown root:shell $GuionPreinstall; chmod 755 $GuionPreinstall; chcon -R u:object_r:system_file:s0 $dirs") | Out-Null
foreach ($d in $Preinstall | Where-Object { $_ -like '/vendor/*' }) { Sh "chcon -R u:object_r:vendor_file:s0 $d" | Out-Null }
Sh "sync; ls -lR $($Preinstall -join ' ') /system/priv-app/Aura; df -h $sysmnt $($Preinstall[0])"

# 3b. Arranque y ajustes de la caja
function Set-BuildProp($clave, $valor) {
    Sh "grep -q '^$clave=' /system/build.prop && sed -i 's#^$clave=.*#$clave=$valor#' /system/build.prop || echo '$clave=$valor' >> /system/build.prop" | Out-Null
    "build.prop: $clave=$valor"
}
if ($Animacion -and (Test-Path $Animacion)) {
    adb -s $Serial push $Animacion /data/local/tmp/bootanimation.zip | Out-Null
    Sh ('cp /data/local/tmp/bootanimation.zip /system/media/bootanimation.zip.new && chown root:root /system/media/bootanimation.zip.new && ' +
        'chmod 644 /system/media/bootanimation.zip.new && chcon u:object_r:system_file:s0 /system/media/bootanimation.zip.new && ' +
        'mv /system/media/bootanimation.zip.new /system/media/bootanimation.zip; rm -f /data/local/tmp/bootanimation.zip') | Out-Null
    'Animación de arranque instalada.'
}
if ($Idioma) { Set-BuildProp 'ro.product.locale' $Idioma }
if ($ZonaHoraria) { Set-BuildProp 'persist.sys.timezone' $ZonaHoraria }
# Algunos firmwares traen idioma y zona horaria en /vendor/build.prop, que se lee después y gana.
if ($enVendor) {
    $vp = @{}
    if ($ZonaHoraria) { $vp['persist.sys.timezone'] = $ZonaHoraria }
    if ($Idioma -match '^(\w+)-(\w+)$') { $vp['persist.sys.language'] = $matches[1]; $vp['persist.sys.country'] = $matches[2] }
    foreach ($k in $vp.Keys) {
        if (Sh "grep '^$k=' /vendor/build.prop") { Sh "sed -i 's#^$k=.*#$k=$($vp[$k])#' /vendor/build.prop" | Out-Null; "vendor/build.prop: $k=$($vp[$k])" }
    }
}
if ($Overscan) { Set-BuildProp 'persist.sys.overscan.main' "overscan $Overscan,$Overscan,$Overscan,$Overscan" }
Sh 'sync' | Out-Null

# 4. Probar sin formatear (reinstala encima, conserva datos)
if ($Probar) {
    Sh "logcat -c; rm -f /data/local/symbol_thirdpart_apks_installed; sh $GuionPreinstall; logcat -d -s preinstall"
}
"`nListo. Reinicia la caja para que Aura pase a ser app del sistema."
