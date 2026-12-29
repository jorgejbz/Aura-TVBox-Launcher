# HiSilicon Hi3798MV300 con control de voz (ATV-20260521-201YS300)

Tercer modelo que maneja Aura. No es la HiSilicon de `docs/01`–`03` (Hi3798MV300H, `TVBOX-20241025-201YS300H`).
Perfil: `scripts/perfiles/hi3798mv300-atv-201ys300.psd1`. Se prepara con `Preparar-TVBox.bat`, que la reconoce sola.

## Datos reales

| Dice | Es |
|---|---|
| Amlogic, Android 15 | HiSilicon Hi3798MV300, Android 9 (parche de seguridad 2019-03) |
| Más memoria | 1 GB de RAM, 1,9 GB para apps |

- `adb root` funciona, pero **no hay `su`** en la caja: Aura quita el `su 0` de sus órdenes (`StaleSessions.runCommand`).
- `/system` va en la raíz: `blockdev --setrw` sobre la partición y `mount -o remount,rw /`. `/vendor` se monta aparte.
- Marca y fabricante (google / AMLOGIC) **no se tocan**: con otros, YouTube dice que el dispositivo no es compatible.
- Nunca `dumpsys media.audio_flinger`: tumba el audio de la caja.
- Al editar archivos de `/system` o `/vendor`, `sed -i` pierde la etiqueta SELinux: escribir con `cat > archivo`.

## Imagen de encendido

Particiones `logo` y `logobak`. `scripts/logo_hisilicon.py` hace la imagen; el perfil (`Logo`) la escribe y la comprueba.

## Resolución

`hidisp setfmt N` funciona sin root. `/proc/msp/disp1` nombra el modo `1080p60` (la otra HiSilicon, `1080P_60`):
`Hdmi.hisiMode` entiende las dos formas. Los nombres de 4K salen del firmware; falta verlos en una tele 4K.

## Control

Por infrarrojo es «Hi keyboard»; enlazado por Bluetooth es otro teclado (VID 1d5a, PID c081) que manda otros códigos.
Los dos mapas están en `Teclas`. El firmware abre apps por su cuenta con F6–F10, por eso se mandan las teclas de colores.

| Botón | Hace |
|---|---|
| YouTube, Netflix, Prime Video, Google Play | La app que se elija en «Botones» |
| TV | Xuper TV (sólo enlazado: por infrarrojo no manda nada) |
| Engrane | Ajustes de Aura |
| Micrófono | Enlazado: la voz. Sin enlazar: la ayuda para enlazarlo (OK + VOL−, una sola vez) |

El ratón necesita el mismo enlace.

## Voz

`VoiceActivity` escucha con el reconocedor de Google (Katniss, sin cuenta) y `VoiceCommands` decide: abrir una app, TV en
vivo, Ajustes, Red, Tutoriales, ayuda o inicio. Lo demás (clima, videos, preguntas) se lo pasa a Google.

- No usa la ventana de dictado de Google (`RECOGNIZE_SPEECH`): con el control real oía bien pero no devolvía el texto.
- Necesita `RECORD_AUDIO`. `preinstall-hi3798mv300.sh` se lo da a Aura en cada arranque (un formateo lo quita).
- «Abre archivos», «abre botones», «abre sistema» y «revisión de apps» abren las opciones de Aura.
- Prueba sin hablar: `setprop persist.aura.prueba.voz "abre super tv"` (vacío para volver al micrófono).

## Calor

Con TV en vivo no hay problema (81–84 °C con Xuper TV, Xuper GM, X1X y Telelatino). Lo que calienta es el círculo de
carga cuando un canal no entra o no hay internet: redibuja toda la pantalla hasta 60 veces por segundo. `Animations`
apaga las animaciones de Android (`animator_duration_scale` 0) en este modelo y en las Rockchip RK322x; Aura conserva
las suyas. Prueba: Xuper TV en un canal y luego su internet cortado unos 100 s.

| Caja | Con canal | Sin señal, antes | Sin señal, con 1.6.5 |
|---|---|---|---|
| Hi3798MV300 (esta) | 83 °C | 98 °C y subiendo | 82 °C |
| RK3228A, con ventilador | 85 °C | 110 °C y subiendo | 71 °C |
| Hi3798MV300H (`docs/01`) | 60 °C | 75 °C | no se aplica: no lo necesita |

## Corriente y reinstalación de apps

- El adaptador es de **12 V 1 A**. Con el de las Rockchip (5 V 2 A) enciende a medias; una caja se quedó trabada al
  reiniciar (LED verde, sin señal ni red). Nunca al revés: 12 V en una Rockchip la puede quemar.
- Tras un formateo, `preinstall-hi3798mv300.sh` intenta cada app hasta 3 veces. Antes, una copia dañada
  (`SHA-256 digest of contents did not verify`) dejaba la caja sin esa app.
- El ADB viene abierto de fábrica; Aura lo cierra al terminar la bienvenida.

## Respaldo rápido

`system` y `vendor` vienen idénticos de fábrica en este modelo (comparados archivo por archivo en dos cajas y por su
lista de archivos en una tercera), y copiarlos era casi todo el respaldo. `crear_maestro.py` guarda una vez los de una
caja sin tocar en `backups\maestro-<perfil>\` (sólo en la PC); `preparar.ps1` compara cada caja con él en 2 segundos y,
si coincide, sólo copia las demás particiones (`private` y `deviceinfo` son distintas en cada caja). Menos de 1 minuto en
vez de 5. Sin maestro, o con cualquier diferencia, el respaldo es completo. Para reparar una caja hacen falta los dos.

## Tutorial propio

En `tutoriales/tutoriales-v2.json`, el campo `voz` de un tutorial cambia su video sólo en las cajas con este control.
Las Auras anteriores a la 1.6.5 no lo leen y siguen mostrando el de siempre.
