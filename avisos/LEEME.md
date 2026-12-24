# Avisos de «¿No funciona?»

Aura 1.4.3 o más nueva lee `no-funciona.json` de esta carpeta (rama `main`) y lo muestra en
la pantalla **¿No funciona?** de todas las TV Box, sin necesidad de actualizar Aura.

- Las cajas lo revisan al encender y cada hora mientras están prendidas (GitHub puede tardar
  unos 5 minutos en entregar el cambio).
- Sin internet, cada caja muestra lo último que descargó.
- Lo que no pongas en el archivo se queda con el texto que ya trae Aura.
- Si el archivo queda mal escrito (una coma o comilla de más), las cajas lo ignoran y siguen
  con lo anterior. Puedes revisarlo en https://jsonlint.com antes de guardar.

## Publicar una novedad

Edita `no-funciona.json` en GitHub (ícono del lápiz), cambia los textos y guarda («Commit changes»):

```json
{
  "novedad": {
    "id": "2026-11-28",
    "titulo": "Xuper Crystal Clear ya funciona de noche",
    "texto": "Desde hoy Xuper Crystal Clear ya no se cae a las 10:00 p.m. Si notas algo raro, escríbenos."
  }
}
```

- Sale como una tarjeta ámbar hasta arriba de **¿No funciona?**
- El botón **¿No funciona?** muestra un punto ámbar (●) hasta que la persona abre la pantalla.
- Cambia el `id` (por ejemplo, la fecha) cada vez que publiques una novedad nueva, para que el
  punto vuelva a salir.
- Para quitar la novedad, deja `"texto": ""`.

## Que salga como aviso flotante y en qué horario (Aura 1.4.8 o más nueva)

Agrega a la novedad:

```json
    "flotante": true,
    "horario": "12:00-19:00",
    "desde": "2026-11-28 08:00",
    "hasta": "2026-11-30 19:00"
```

- `flotante`: sale en una ventana al encender (después de la «Guía de uso») y al regresar de una
  app, con los botones «Entendido» y «Ver más» (abre «¿No funciona?»). La casilla «No volver a
  mostrar» viene sin marcar: si el cliente la marca, ya no le flota, pero el mensaje sigue en «¿No funciona?».
- `horario`: horas del día en que existe el mensaje (en «¿No funciona?» y flotante). Fuera de ese
  horario desaparece y vuelve al día siguiente. Conviene terminar a las 19:00, cuando empieza el
  aviso nocturno.
- `solo_con` (opcional, desde 1.6.4): lista de paquetes; el mensaje solo sale en las cajas que tienen instalada al
  menos una de esas apps, por ejemplo `["com.xuper.crystalclear", "com.android.mgstv"]`. Las versiones anteriores lo
  ignoran (se lo muestran a todas). Paquetes: Xuper TV `com.fczx.xuper`, Xuper X1X `com.xutv.x1x`, Xuper GM
  `com.gm.xuper`, Telelatino GM `com.gm.telelatino`, Stremio `com.stremio.one`.
- `desde` / `hasta` (opcionales, `AAAA-MM-DD HH:MM`): fechas entre las que puede flotar.
- Las versiones de Aura anteriores a la 1.4.8 ignoran estos campos: muestran la tarjeta en
  «¿No funciona?» a cualquier hora, sin ventana flotante.

## El aviso nocturno (Aura 1.4.9 o más nueva)

El aviso que sale en la noche («Desde las 10:00 p.m. Xuper Crystal Clear y Magis TV pueden dejar
de funcionar…») también se controla desde aquí, junto a `novedad`:

```json
  "aviso_nocturno": {
    "activo": true,
    "horario": "19:00-08:00",
    "titulo": "Aviso de horario",
    "texto": "Desde las 10:00 p.m. …"
  }
```

- `"activo": false` lo apaga en todas las cajas (por ejemplo, si el servicio ya no se cae).
- `horario`: horas en que sale (cuenta la hora, no los minutos). Conviene que empiece cuando
  termina el `horario` de la novedad.
- `titulo` y `texto`: si no los pones, se queda el texto que trae Aura.
- Sin esta sección, el aviso nocturno sigue exactamente como hasta ahora.

### Desde Aura 1.5.7 (Xuper TV y Xuper GM)

`aviso_nocturno` solo sale en las cajas que todavía tienen Xuper Crystal Clear o Magis TV instaladas.
En las que solo tienen Xuper TV y Xuper GM el aviso nocturno está **apagado**, y se enciende con su
propia sección (mismas claves; sin `"activo": true` no sale):

```json
  "aviso_nocturno_v2": {
    "activo": true,
    "horario": "22:00-08:00",
    "titulo": "Aviso de horario",
    "texto": "Por la noche, Xuper TV y Xuper GM pueden dejar de funcionar…"
  }
```

Si no pones `texto`, sale el que trae Aura («Por la noche, Xuper TV y Xuper GM pueden dejar de
funcionar por fallas de su servicio; si pasa, normalmente vuelven solas más tarde…»).

## Cambiar los textos de horarios (opcional)

Puedes agregar cualquiera de estas claves junto a `novedad`:

| Clave | Qué cambia |
|---|---|
| `xuper_pasos` | Lista de pasos de Xuper Crystal Clear / Magis TV, por ejemplo `["Paso 1", "Paso 2"]` |
| `xuper_importante` | El recuadro «Actualiza solo si Aura te lo pide» |
| `xuper2_pasos` | Desde 1.5.7: los pasos de Xuper TV / Xuper GM |
| `xuper2_importante` | Desde 1.5.7: su recuadro «Actualiza solo si Aura te lo pide» |
| `telelatino_texto` | Desde 1.6.4: el texto de Telelatino GM |
| `telelatino_importante` | Desde 1.6.4: su recuadro «Actualiza solo si Aura te lo pide» |
| `porque` | Los párrafos de «¿Por qué pasa?», como lista |

Si no pones estas claves, desde 1.6.4 los textos que trae Aura nombran solo las apps instaladas en cada caja. Si las
pones, salen tal cual: escribe «otra de tus apps» en lugar de nombrar una que quizá no tengan.

## Plantillas listas (avisos/plantillas)

Para activar una, copia su contenido a `avisos/no-funciona.json` y cambia `AAAA-MM-DD` del `id` por
la fecha de hoy (un `id` nuevo hace que el aviso vuelva a salir aunque alguien marcó «No volver a mostrar»).

| Plantilla | Aviso de servicio | Aviso nocturno |
|---|---|---|
| `1-sin-servicio.json` | «Aviso de servicio»: Xuper Crystal Clear y Magis TV / Xuper siguen sin funcionar, usar otra de las apps instaladas. Flotante, todo el día | Apagado |
| `2-restablecido-con-nocturno.json` | «Servicio restablecido». Flotante de 12:00 a 19:00 | Encendido (el que trae Aura) |
| `3-restablecido-sin-nocturno.json` | «Servicio restablecido». Flotante, todo el día | Apagado |

Auras anteriores a 1.4.9 no leen `aviso_nocturno`; Auras anteriores a 1.4.8 no leen `flotante` ni `horario`.
