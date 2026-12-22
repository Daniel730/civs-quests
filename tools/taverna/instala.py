"""Coloca a taverna no servidor ligado, por RCON, sem reiniciar. Espera até não haver ninguém online.
uso: instala.py <pasta do servidor> <tavpack.tgz> [--agora]     (corre como o dono do servidor)"""
import sys,os,re,time,socket,struct,tarfile,threading,queue,subprocess
SRV,PACK=sys.argv[1:3]; AGORA='--agora' in sys.argv
pr=dict(l.strip().split('=',1) for l in open(SRV+'/server.properties') if '=' in l and l[0]!='#')
CX,CZ=2143,-1846
class RC:
    def __init__(s):
        s.s=socket.create_connection(('127.0.0.1',int(pr['rcon.port']))); s.s.settimeout(180); s.p(3,pr['rcon.password'])
    def p(s,t,b):
        d=struct.pack('<ii',1,t)+b.encode()+b'\0\0'; s.s.sendall(struct.pack('<i',len(d))+d)
        n,=struct.unpack('<i',s.r(4)); d=s.r(n)
        if t==3 and d[:4]==b'\xff\xff\xff\xff': raise SystemExit('senha do rcon recusada')
        return d[8:-2].decode('utf8','replace')
    def r(s,n):
        b=b''
        while len(b)<n:
            c=s.s.recv(n-len(b))
            if not c: raise ConnectionError('rcon fechou')
            b+=c
        return b
    def __call__(s,c): return s.p(2,c)
def diz(*a): print(time.strftime('%H:%M:%S'),*a,flush=True)
def online(r): return int(re.search(r'There are (\d+)',re.sub('§.','',r('minecraft:list'))).group(1))
def varios(cmds,n=16):
    q=queue.Queue(); [q.put(c) for c in cmds]; ruins=[]
    def t():
        r=RC()
        while True:
            try: c=q.get_nowait()
            except queue.Empty: return
            a=r(c)
            if re.search('Incorrect|Unknown|Invalid|rror|not loaded|Expected',a): ruins.append((c,a[:160]))
    T=[threading.Thread(target=t) for _ in range(n)]; [x.start() for x in T]; [x.join() for x in T]
    if q.qsize() : raise SystemExit('parou a meio: faltam %d comandos'%q.qsize())
    return ruins
fim=time.time()+6*3600; zero=0
while not AGORA:
    try: zero=zero+1 if online(RC())==0 else 0
    except (OSError,AttributeError): zero=0
    if zero>=2: break
    if time.time()>fim: diz('DESISTIU: sempre houve alguém online'); sys.exit(3)
    time.sleep(20)
linhas=[]
with tarfile.open(PACK) as t:
    for n in sorted(m.name for m in t if m.name.endswith('.mcfunction')): linhas+=t.extractfile(n).read().decode().split('\n')
diz('a começar,',len(linhas),'comandos'); r=RC(); r('minecraft:save-all flush')
bk=os.path.expanduser(time.strftime('~/backups/pre-taverna-%Y%m%d-%H%M.tar.gz')); os.makedirs(os.path.dirname(bk),exist_ok=True)
D='world/dimensions/minecraft/overworld'
arq=[f'{D}/{k}/r.4.-4.mca' for k in('region','entities','poi') if os.path.exists(f'{SRV}/{D}/{k}/r.4.-4.mca')]
if subprocess.run(['tar','czf',bk,'-C',SRV,*arq]).returncode: diz('ERRO no backup, nada foi mudado'); sys.exit(4)
diz('backup',bk,os.path.getsize(bk))
regra=r('gamerule log_admin_commands'); r('gamerule log_admin_commands false')
area=f'{CX-48} {CZ-60} {CX+48} {CZ+48}'
try:
    diz(r('forceload add '+area)); time.sleep(5)
    fases=[[],[],[],[],[]]                 # limpar; blocos; ligados; correntes; pendurados e soltos
    for c in linhas:
        if c.startswith('fill'): fases[0].append(c); continue
        n=c.split(' ',4)[4].split('[')[0]
        solto=n=='light' or any(k in n for k in('lantern','carpet','candle','potted','trapdoor','campfire','cake','short_grass','fern','bush','litter','poppy','cornflower','allium','daisy','tulip','bluet','lever','azalea','rod'))
        fases[3 if 'chain' in n else 4 if solto and n!='sea_lantern' else 2 if any(k in n for k in('stairs','pane','fence','_wall','_door')) else 1].append(c)
    for i,f in enumerate(fases):
        ruins=varios(f,1 if i==3 else 16); diz('fase',i,len(f),'erros',len(ruins),ruins[:3])
    box=f'x={CX-30},y=55,z={CZ-46},dx=60,dy=60,dz=80'
    diz('itens soltos:',r(f'minecraft:kill @e[type=item,{box}]')); r('minecraft:save-all flush')
finally:
    r('forceload remove '+area); r('gamerule log_admin_commands '+('false' if 'false' in regra else 'true'))
diz('FEITO')
