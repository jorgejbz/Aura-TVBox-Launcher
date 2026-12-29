"""Guarda system y vendor de un respaldo de fábrica como "maestro" del modelo (respaldo rápido de preparar.ps1).

Uso: python crear_maestro.py <respaldo> <carpeta backups\\maestro-<perfil>>
Escribe maestro.txt: partición, SHA-256 de la imagen y SHA-256 de su lista de archivos (tamaño, fecha y ruta), igual a
la que saca la caja con find + stat. El respaldo tiene que ser de una caja sin tocar. Lee ext4 sin montarlo.
"""
import hashlib, mmap, os, shutil, struct, sys


class E:
    def __init__(s,p):
        f=open(p,'rb'); s.m=mmap.mmap(f.fileno(),0,access=mmap.ACCESS_READ); b=s.m[1024:2048]
        s.bs=1024<<struct.unpack('<I',b[24:28])[0]; s.ipg=struct.unpack('<I',b[40:44])[0]; s.isz=struct.unpack('<H',b[88:90])[0]
        inc=struct.unpack('<I',b[96:100])[0]; s.ds=struct.unpack('<H',b[254:256])[0] if inc&0x80 else 32; s.first=struct.unpack('<I',b[20:24])[0]
    def ino(s,n):
        g,i=divmod(n-1,s.ipg); d=(s.first+1)*s.bs+g*s.ds; t=struct.unpack('<I',s.m[d+8:d+12])[0]
        if s.ds>=64: t|=struct.unpack('<I',s.m[d+40:d+44])[0]<<32
        o=t*s.bs+i*s.isz; return s.m[o:o+s.isz]
    def ext(s,h):
        n,_,dep=struct.unpack('<HHH',h[2:8])
        for k in range(n):
            e=h[12+k*12:24+k*12]
            if dep==0:
                lb,ln,hi,lo=struct.unpack('<IHHI',e)
                yield lb,(ln if ln<=32768 else ln-32768),(hi<<32|lo),ln>32768
            else:
                lb,lo,hi,_=struct.unpack('<IIHH',e); b=(hi<<32|lo)*s.bs; yield from s.ext(s.m[b:b+s.bs])
    def size(s,i): return struct.unpack('<I',i[4:8])[0]|struct.unpack('<I',i[108:112])[0]<<32
    def blocks(s,i):
        if struct.unpack('<I',i[32:36])[0]&0x80000: yield from s.ext(i[40:100]); return
        n=(s.size(i)+s.bs-1)//s.bs; p=struct.unpack('<15I',i[40:100]); q=s.bs//4
        def lst(b): return struct.unpack('<%dI'%q,s.m[b*s.bs:(b+1)*s.bs]) if b else (0,)*q
        L=list(p[:12])
        if n>12: L+=lst(p[12])
        if n>12+q:
            for x in lst(p[13]):
                if len(L)>=n: break
                L+=lst(x)
        for k,b in enumerate(L[:n]):
            if b: yield k,1,b,False
    def data(s,i):
        z=s.size(i); o=bytearray(z)
        for lb,ln,pb,un in s.blocks(i):
            if un: continue
            a=lb*s.bs; l=min(ln*s.bs,z-a)
            if l>0: o[a:a+l]=s.m[pb*s.bs:pb*s.bs+l]
        return bytes(o)
    def walk(s,n=2,p=''):
        d=s.data(s.ino(n)); k=0
        while k+8<=len(d):
            i,r,l,t=struct.unpack('<IHBB',d[k:k+8]); nm=d[k+8:k+8+l].decode('utf8','replace'); k+=max(r,8)
            if not i or nm in('.','..','lost+found'): continue
            x=s.ino(i); mo=struct.unpack('<H',x[:2])[0]; q=p+'/'+nm; ty=mo>>12
            ug=(struct.unpack('<H',x[2:4])[0],struct.unpack('<H',x[24:26])[0]); mt=struct.unpack('<I',x[16:20])[0]; z=s.size(x)
            if ty==4: yield q,('d',oct(mo),ug,mt,0,''); yield from s.walk(i,q)
            elif ty==10: yield q,('l',oct(mo),ug,mt,z,x[40:40+z].decode() if z<60 else s.data(x).decode())
            elif ty==8: yield q,('f',oct(mo),ug,mt,z,hashlib.sha256(s.data(x)).hexdigest())
            else: yield q,('?',oct(mo),ug,mt,z,'')


def main(src, dst):
    os.makedirs(dst, exist_ok=True)
    out = []
    for n in ('system', 'vendor'):
        img = os.path.join(dst, n + '.img')
        shutil.copyfile(os.path.join(src, n + '.img'), img)
        h = hashlib.sha256()
        with open(img, 'rb') as f:
            while b := f.read(1 << 24):
                h.update(b)
        lines = []
        for path, v in E(img).walk():
            # "system" trae la raíz (/system está dentro); "vendor" se monta en /vendor.
            full = path if n == 'system' else '/vendor' + path
            if v[0] == 'f' and full.startswith('/' + n + '/'):
                lines.append(f'{v[4]} {v[3]} {full}\n'.encode())
        lista = b''.join(sorted(lines))
        open(os.path.join(dst, n + '.lista.txt'), 'wb').write(lista)
        out.append(f'{n} {h.hexdigest().upper()} {hashlib.sha256(lista).hexdigest()}\n')
        print(n, len(lines), 'archivos')
    open(os.path.join(dst, 'maestro.txt'), 'w', newline='\n').write(''.join(out))


if __name__ == '__main__':
    main(*sys.argv[1:3])
