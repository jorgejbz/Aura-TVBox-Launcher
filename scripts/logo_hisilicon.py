"""Build Aura's power-on picture for HiSilicon boxes (partitions logo and logobak), shown before Android starts.

Usage: python logo_hisilicon.py <original logo.img> <bootanimation.zip> <output.img>   (requires Pillow)
Format: a header "###\\0" + LOGO_TABLE with the JPEG's size at byte 120, and the JPEG (1920x1080, baseline) at 8192.
The output holds only header + JPEG: written over the partition, what follows it is never read.
"""
import io
import struct
import sys
import zipfile

from PIL import Image

SIZE_AT, JPEG_AT = 120, 8192

original, animation, output = sys.argv[1:4]
head = bytearray(open(original, "rb").read(JPEG_AT + 3))
if head[:4] != b"###\0" or b"LOGO_KEY_LEN" not in head or head[JPEG_AT:] != b"\xff\xd8\xff":
    sys.exit("Not a logo partition of the known format")
with zipfile.ZipFile(animation) as z:
    last = max(n for n in z.namelist() if n.startswith("part0/") and n.endswith(".png"))
    frame = Image.open(io.BytesIO(z.read(last))).convert("RGB")
picture = Image.new("RGB", (1920, 1080))
picture.paste(frame, ((1920 - frame.width) // 2, (1080 - frame.height) // 2))  # Where the animation will be.
jpeg = io.BytesIO()
picture.save(jpeg, "JPEG", quality=92, subsampling="4:2:0")
struct.pack_into("<I", head, SIZE_AT, jpeg.tell())
open(output, "wb").write(bytes(head[:JPEG_AT]) + jpeg.getvalue())
