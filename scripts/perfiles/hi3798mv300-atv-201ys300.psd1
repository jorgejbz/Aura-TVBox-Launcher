# Perfil de firmware: HiSilicon Hi3798MV300, Android 9, build ATV-20260521-201YS300 (docs/06).
# Se vende como "Amlogic, Android 15". No es la HiSilicon de docs/01-03 (MV300H, TVBOX-20241025-201YS300H).
@{
    Nombre      = 'HiSilicon Hi3798MV300, Android 9 (ATV-20260521-201YS300)'
    Detectar    = @{
        'ro.build.fingerprint' = 'google/walley/eros-p1:10/D9PRO5G/eng.rom.20260521.105009:userdebug/test-keys'
        'ro.build.display.id'  = 'ATV-20260521-201YS300'
        'ro.hisilicon.product' = 'Hi3798MV300'
    }
    # Las mismas apps que la Rockchip (32 bits): una sola carpeta para los dos modelos.
    Apks        = 'apks\fabrica-rk322x'

    # Este firmware preinstala desde /vendor. Las apps no caben enteras ahí: lo que sobra va a /system/preinstall.
    Preinstall      = @('/vendor/preinstall', '/system/preinstall')
    GuionPreinstall = '/vendor/bin/preinstall.sh'
    GuionLocal      = 'preinstall-hi3798mv300.sh'
    Defaults        = 'aura-defaults-voz.properties'   # control con micrófono

    Detener     = @('com.lz.sysplugin', 'com.example.himac', 'com.android.tvh', 'com.tv.napp')

    Malware     = @('com.lz.sysplugin', 'com.example.himac', 'com.android.tvh', 'com.tv.napp', 'com.android.appstore',
                    'com.android.network', 'com.android.network.iotvads', 'com.android.gms.service', 'com.charon.rocketfly',
                    'com.android.cts.service', 'com.droidlogic.mboxlauncher', 'com.ztv.service')

    Deshabilitar = @('com.lz.sysplugin', 'com.example.himac', 'com.android.tvh', 'com.tv.napp', 'com.dyos.factorytest')

    Conocidas   = @('com.agileapps.airplay', 'com.amazon.amazonvideo.livingroom', 'com.android.chrome', 'com.android.mgstv',
                    'com.banglalink.toffeetv', 'com.google.android.youtube.tv', 'com.hpplay.happyplay.aw',
                    'com.netflix.mediaclient', 'com.netflix.ninja', 'com.tvcode.youtv')

    ReemplazarPreinstall = $true

    Comprobar   = @{
        'settings get global webview_provider'      = 'com.android.webview'
        'settings get secure default_input_method' = 'com.android.inputmethod.latin/.LatinIME'
    }

    # Se quedan HiRMService y HiVideoPlayer (sin ellos no hay video), HiPQTools (imagen), BluetoothRemote (empareja el control)
    # y Katniss (la app de Google que atiende el micrófono del control).
    BorrarSistema = @(
        '/system/app/SysPlugin', '/system/app/HiMac', '/system/app/DyFactoryTest', '/system/app/AppDrawerATV',
        '/system/app/HiFileManager', '/system/app/HiGalleryL', '/system/app/HiMusic', '/system/app/AtvWidget',
        '/system/app/Backdrop', '/system/app/BasicDreams', '/system/app/LandscapeWallpaper', '/system/app/PrintSpooler',
        '/system/app/PlayAutoInstallConfig', '/system/app/GoogleContactsSyncAdapter', '/system/app/Traceur',
        '/system/priv-app/LeanbackLauncher', '/system/priv-app/TVLauncher',
        '/system/priv-app/TVRecommendations', '/system/priv-app/AtvRemoteService',
        '/system/bin/lz_plug', '/system/bin/cmd_root',
        '/system/media/Aging_Test_Video.mp4',
        '/system/media/boot.mp4',            # video de arranque del fabricante: tapa a bootanimation.zip
        '/system/etc/bizhi', '/system/etc/appListConfig',
        '/system/xbin/micro_bench', '/system/xbin/micro_bench_static', '/system/xbin/rawbu', '/system/xbin/puncture_fs')

    BorrarDatos = @('/sdcard/Download/app', '/sdcard/LZUI', '/sdcard/Android/data/com.lz.sysplugin', '/sdcard/Android/data/.um')

    SistemaEsperado = @(
        'Bluetooth', 'BluetoothRemote', 'CaptivePortalLogin', 'CertInstaller', 'CompanionDeviceManager', 'CtsShimPrebuilt',
        'ExtShared', 'GoogleExtShared', 'HTMLViewer', 'HiPQTools', 'HiRMService', 'KeyChain', 'LatinIME', 'PacProcessor',
        'SecureElement', 'WallpaperBackup', 'webview',
        'Aura', 'BackupRestoreConfirmation', 'CalendarProvider', 'ConfigUpdater', 'ContactsProvider', 'CtsShimPrivPrebuilt',
        'DefaultContainerService', 'DownloadProvider', 'ExtServices', 'ExternalStorageProvider', 'FusedLocation',
        'GoogleBackupTransport', 'GoogleExtServices', 'GoogleOneTimeInitializer', 'GooglePartnerSetup',
        'GoogleServicesFramework', 'HiVideoPlayer', 'InputDevices', 'Katniss', 'MediaProvider', 'PackageInstaller',
        'PrebuiltGmsCorePano', 'ProxyHandler', 'SettingsIntelligence', 'SettingsProvider', 'SharedStorageBackup', 'Shell',
        'StatementService', 'SystemUI', 'Tubesky', 'TvProvider', 'TvQuickSettings', 'TvSettings', 'UserDictionaryProvider',
        'VpnDialogs')

    # Valores reales (ro.build.fingerprint y ro.board.platform no se tocan: Google Play y los controladores los usan).
    # Marca y fabricante (google / AMLOGIC) se quedan como vienen: con "HiSilicon", YouTube responde "no es compatible con
    # este dispositivo" (probado el 2026-12-28). Con el chip real sí abre.
    BuildProp   = @{
        'ro.build.version.release' = '9'
        'ro.build.id'              = 'PPR1.180610.011'
        'ro.product.chipset'       = 'Hi3798MV300'
    }
    # /vendor/build.prop se lee después y gana. Idioma y zona horaria, que también vienen ahí, los pone fabrica.ps1.
    BuildPropVendor = @{ 'ro.product.board' = 'Hi3798MV300' }

    # Lo que muestra Ajustes. /private sobrevive a un formateo; sin estos archivos, Ajustes inventa los números.
    Archivos    = @{
        '/private/ramrom.config' = '1+1.9'
        '/private/sdk.config'    = '9'
    }

    # LzService, dentro de services.odex, manda la MAC a este servidor y, si le contesta "no autorizado", bloquea la caja
    # con una ventana que no se cierra. Sin conexión no bloquea nada: sólo reintenta cada 10 minutos.
    Hosts       = @('127.0.0.1 romcheck.diyoucloud.com')

    # El audio del control por voz (audio.blehid) escucha en toda la red: preinstall lo cierra con iptables.
    PuertosFiltrados = @(32332)

    # Le falta su módulo evdev de fábrica: se cae cada 5 segundos y escribe un reporte en /data/tombstones cada vez.
    # Android no lo usa (la entrada la lleva system_server).
    ServiciosApagados = @{ '/system/etc/init/inputflinger.rc' = 'inputflinger' }

    # El firmware se queda con los botones de apps (F6-F7 abren YouTube y el malware com.tv.napp) antes de que Aura los
    # vea: aquí mandan las teclas de colores, que nadie más usa, y Aura abre lo asignado (aura-defaults-voz.properties).
    # 88 (micrófono) y 483 (ratón) sólo llegan por infrarrojo si el control no está enlazado: Aura enseña cómo enlazarlo.
    # El segundo mapa es el del mismo control enlazado por Bluetooth (manda otros códigos; 377 es el botón TV, que el
    # firmware usa para abrir una app que no existe). No viene en la caja: se crea a partir de Generic.kl.
    Teclas      = @{
        '/vendor/usr/keylayout/Vendor_0001_Product_0001.kl' = @{
            '65' = 'PROG_RED'; '64' = 'PROG_GREEN'; '66' = 'PROG_YELLOW'; '67' = 'PROG_BLUE'; '88' = 'TV_TELETEXT'; '483' = 'TV_TELETEXT'
            '141' = 'TV_MEDIA_CONTEXT_MENU' # engrane: Ajustes de Aura, no los de Android
        }
        '/system/usr/keylayout/Vendor_1d5a_Product_c081.kl' = @{
            '65' = 'PROG_RED'; '64' = 'PROG_GREEN'; '66' = 'PROG_YELLOW'; '63' = 'PROG_BLUE'; '377' = 'TV_DATA_SERVICE'; '217' = 'TV_TELETEXT'
            '62' = 'TV_MEDIA_CONTEXT_MENU'
        }
    }

    # Imagen de encendido (la de fábrica es una galaxia): el logo de Aura, hecho con logo_hisilicon.py.
    Logo        = 'logo-hi3798mv300.img'

    Javacore    = $true
    Ajustes     = $false   # TvSettings no trae números fijos: lee /private (arriba)
    ParcheAudio = $false

    Formatear   = 'am broadcast -a android.intent.action.MASTER_CLEAR -n android/com.android.server.MasterClearReceiver --receiver-foreground'
}
