# Pone en la foto del control las etiquetas reales del control de las cajas y genera las dos imágenes de Aura:
#   res/drawable-nodpi/remote_photo.jpg  (diálogo «Botones › ¿Cómo funciona?»)
#   res/drawable-nodpi/remote_clean.webp (bienvenida: el control recortado, sin la mesa)
# Parte de backups/remote_photo_antes_etiquetas.jpg (408x1160). Uso: python scripts/etiquetar-control.py [vista.png]
# Etiquetas: botón transparente "NF"; rojo SETUP, verde APP, amarillo VOL-, azul VOL+; abajo de SETUP una casita
# con chimenea a la derecha; arriba del 3 un mouse;
# a la izquierda del 0 silencio (bocina con x) y a la derecha borrar texto.
import sys
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter, ImageFont
from scipy import ndimage
from scipy.spatial import ConvexHull

RAIZ = Path(__file__).resolve().parent.parent
ORIGEN = RAIZ / "backups" / "remote_photo_antes_etiquetas.jpg"
RES = RAIZ / "launcher" / "app" / "src" / "main" / "res" / "drawable-nodpi"
FUENTE = "C:/Windows/Fonts/arialbd.ttf"
S = 4  # se dibuja a 4x y se reduce, para orillas suaves

BLANCO = (238, 238, 240)
OSCURO = (52, 54, 60)

# Botones de texto: (caja del ícono a borrar x0, y0, x1, y1), centro, texto, color, alto de letra, ancho máximo.
TEXTOS = [
    ((302, 76, 346, 111), (324, 94), "NF", OSCURO, 17, 44),
    ((80, 218, 118, 244), (100, 231), "SETUP", BLANCO, 13, 54),
    ((152, 218, 190, 244), (171, 231), "APP", BLANCO, 14, 50),
    ((228, 218, 266, 244), (247, 231), "VOL-", OSCURO, 14, 52),
    ((300, 218, 342, 244), (321, 231), "VOL+", BLANCO, 14, 52),
]
# Botones de ícono: (caja a borrar), centro, ícono.
ICONOS = [
    ((77, 291, 111, 325), (93, 308), "casa"),
    ((289, 579, 327, 617), (308, 600), "mouse"),
    ((72, 881, 116, 917), (94, 899), "silencio"),
    ((257, 880, 305, 916), (281, 898), "borrar"),
]


def borrar(img, caja):
    """Quita el ícono: marca lo que se aparta del color del botón y lo reconstruye con su alrededor."""
    x0, y0, x1, y1 = caja
    zona = img[y0:y1, x0:x1].astype(int)
    base = np.median(zona.reshape(-1, 3), axis=0)
    dif = np.abs(zona - base).sum(axis=2)
    marca = np.zeros(img.shape[:2], np.uint8)
    marca[y0:y1, x0:x1] = (dif > 45).astype(np.uint8) * 255
    marca = cv2.dilate(marca, np.ones((3, 3), np.uint8), iterations=2)
    return cv2.inpaint(img, marca, 4, cv2.INPAINT_TELEA)


def capa():
    return Image.new("RGBA", (408 * S, 1160 * S), (0, 0, 0, 0))


def texto(d, centro, t, color, alto, ancho_max):
    size = alto * S
    while True:
        f = ImageFont.truetype(FUENTE, int(size / 0.72))
        b = d.textbbox((0, 0), t, font=f)
        if b[2] - b[0] <= ancho_max * S or size < 6 * S:
            break
        size -= S // 2
    cx, cy = centro[0] * S, centro[1] * S
    d.text((cx - (b[0] + b[2]) / 2, cy - (b[1] + b[3]) / 2), t, font=f, fill=(*color, 255))


def icono(d, centro, cual):
    cx, cy = centro[0] * S, centro[1] * S
    u = S  # 1 px de la foto
    w = int(2.6 * u)
    col = (*BLANCO, 255)
    if cual == "mouse":
        # Cuerpo redondeado, la división de los botones y la rueda.
        bw, bh = 9 * u, 13 * u
        d.rounded_rectangle((cx - bw, cy - bh, cx + bw, cy + bh), radius=9 * u, outline=col, width=w)
        d.line((cx, cy - bh, cx, cy - 2 * u), fill=col, width=w)
        d.line((cx - bw, cy - 2 * u, cx + bw, cy - 2 * u), fill=col, width=w)
        d.rounded_rectangle((cx - 1.6 * u, cy - 9 * u, cx + 1.6 * u, cy - 5 * u), radius=1.6 * u, fill=col)
    elif cual == "casa":
        # Casita: techo de dos aguas con la chimenea a la derecha, paredes y puerta.
        tx, ty = cx, cy - 12 * u            # punta del techo
        al, ar, ay = cx - 13 * u, cx + 13 * u, cy - 1 * u  # aleros
        d.rectangle((cx + 5 * u, cy - 11 * u, cx + 9 * u, cy - 4 * u), fill=col)  # chimenea
        d.line([(al, ay), (tx, ty), (ar, ay)], fill=col, width=w, joint="curve")
        wl, wr, wb = cx - 9 * u, cx + 9 * u, cy + 11 * u
        d.line([(wl, cy - 4 * u), (wl, wb), (wr, wb), (wr, cy - 4 * u)], fill=col, width=w, joint="curve")
        d.rectangle((cx - 3 * u, cy + 3 * u, cx + 3 * u, wb), fill=col)  # puerta
    elif cual == "silencio":
        # Bocina rellena y una x a su derecha.
        x = cx - 13 * u
        d.polygon([(x, cy - 4 * u), (x + 6 * u, cy - 4 * u), (x + 13 * u, cy - 11 * u), (x + 13 * u, cy + 11 * u),
                   (x + 6 * u, cy + 4 * u), (x, cy + 4 * u)], fill=col)
        xx, r = cx + 8 * u, 5.5 * u
        d.line((xx - r, cy - r, xx + r, cy + r), fill=col, width=w)
        d.line((xx - r, cy + r, xx + r, cy - r), fill=col, width=w)
    elif cual == "borrar":
        # Tecla de retroceso: flecha con punta a la izquierda y una x dentro.
        l, r, t, b = cx - 16 * u, cx + 15 * u, cy - 10 * u, cy + 10 * u
        d.line([(l + 9 * u, t), (r, t), (r, b), (l + 9 * u, b), (l, cy), (l + 9 * u, t)], fill=col, width=w,
               joint="curve")
        xx, k = cx + 4 * u, 4.5 * u
        d.line((xx - k, cy - k, xx + k, cy + k), fill=col, width=w)
        d.line((xx - k, cy + k, xx + k, cy - k), fill=col, width=w)


def etiquetar():
    img = cv2.imread(str(ORIGEN))
    for caja, *_ in TEXTOS + ICONOS:
        img = borrar(img, caja)
    foto = Image.fromarray(cv2.cvtColor(img, cv2.COLOR_BGR2RGB)).convert("RGBA")
    c = capa()
    d = ImageDraw.Draw(c)
    for _, centro, t, color, alto, ancho in TEXTOS:
        texto(d, centro, t, color, alto, ancho)
    for _, centro, cual in ICONOS:
        icono(d, centro, cual)
    c = c.resize(foto.size, Image.LANCZOS)
    # Un poco de suavidad, como lo impreso en la foto.
    c = c.filter(ImageFilter.GaussianBlur(0.35))
    return Image.alpha_composite(foto, c).convert("RGB")


def recortar(im):
    """El control sin la mesa: fondo café quitado, silueta convexa, orilla suave; más contraste y nitidez."""
    a = np.asarray(im).astype(int)
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    lum = (r * 299 + g * 587 + b * 114) // 1000
    madera = (lum > 28) & (r - b > 14)
    lab, _ = ndimage.label(madera)
    orilla = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))) - {0}
    fg = ndimage.binary_opening(~np.isin(lab, list(orilla)), iterations=3)
    lab2, n2 = ndimage.label(fg)
    fg = lab2 == (np.argmax(ndimage.sum(fg, lab2, range(1, n2 + 1))) + 1)
    ys, xs = np.where(ndimage.binary_fill_holes(fg))
    pts = np.c_[xs, ys]
    m = Image.new("L", im.size, 0)
    ImageDraw.Draw(m).polygon([tuple(p) for p in pts[ConvexHull(pts).vertices]], fill=255)
    mk = ndimage.binary_erosion(np.asarray(m) > 0, iterations=3)
    mascara = Image.fromarray((mk * 255).astype("uint8")).filter(ImageFilter.GaussianBlur(1.4))
    e = ImageEnhance.Contrast(im).enhance(1.15)
    e = ImageEnhance.Sharpness(e).enhance(1.5).filter(ImageFilter.UnsharpMask(radius=2, percent=55, threshold=2))
    arr = np.asarray(e).astype(float)
    oscuro = (arr.mean(axis=2) < 70)[..., None]
    arr = np.where(oscuro, arr * np.array([0.95, 0.98, 1.06]), arr).clip(0, 255).astype("uint8")
    out = Image.fromarray(arr).convert("RGBA")
    out.putalpha(mascara)
    yy, xx = np.where(mk)
    out = out.crop((xx.min() - 2, yy.min() - 2, xx.max() + 3, yy.max() + 3))
    return out.resize((out.width * 1400 // out.height, 1400), Image.LANCZOS)


def main():
    foto = etiquetar()
    foto.save(RES / "remote_photo.jpg", quality=92)
    limpio = recortar(foto)
    limpio.save(RES / "remote_clean.webp", quality=90, method=6)
    print("remote_photo.jpg", foto.size, "· remote_clean.webp", limpio.size)
    if len(sys.argv) > 1:
        v = Image.new("RGB", (1000, 1200), (22, 24, 34))
        v.paste(foto.resize((408, 1160)), (20, 20))
        p = limpio.resize((limpio.width * 1160 // limpio.height, 1160), Image.LANCZOS)
        v.paste(p, (520, 20), p)
        v.save(sys.argv[1])


main()
