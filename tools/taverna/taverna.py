"""Taverna dos Amigos, desenhada a partir do ícone do servidor.
Frente = sul (z maior); quem chega está em z=+27 a olhar para norte. y=0 é o primeiro bloco acima do chão.
taverna() devolve {(x,y,z): bloco}; 'air' limpa."""
import math, random
def S(m,f,h='bottom'): return f'{m}_stairs[facing={f},half={h}]'
def L(m,t='bottom'): return f'{m}_slab[type={t}]'
def T(m,f,h='bottom',o='true'): return f'{m}_trapdoor[facing={f},half={h},open={o}]'
def A(m,a): return f'{m}[axis={a}]'
LANT='lantern[hanging=false]'; HANG='lantern[hanging=true]'; SOUL='soul_lantern[hanging=true]'
CH='iron_chain[axis=y]'; DL='dark_oak_log'; DP='dark_oak_planks'; SP='spruce_planks'
R=random.Random(7)
def pick(*p): return R.choice(p)
PEDRA=lambda:pick('stone_bricks','stone_bricks','cobblestone','andesite','cracked_stone_bricks','mossy_stone_bricks','cobbled_deepslate')
TELHA=lambda:pick('deepslate_tiles','deepslate_tiles','deepslate_tiles','cracked_deepslate_tiles','deepslate_bricks')
class W(dict):
    def box(s,x0,x1,y0,y1,z0,z1,b):
        for x in range(x0,x1+1):
            for y in range(y0,y1+1):
                for z in range(z0,z1+1): s[x,y,z]=b() if callable(b) else b
    def livre(s,x,y,z,b):
        if s.get((x,y,z),'air')=='air': s[x,y,z]=b
MAIN={0:22,1:20,2:18,3:16,4:14,5:12,6:10,7:8,8:6,9:5,10:4,11:3}
ANEXO={0:14,1:12,2:10,3:8,4:6,5:4,6:3}; ACX=13
DORM={0:15,1:13,2:11,3:9}; DZ=-15
F0,F1=3,-22              # beiral da frente e de trás
def campo(x,z):
    """(altura, quem, inclinação para onde sobe, passo) do telhado em cada coluna"""
    c=[]
    a=abs(x)
    if a in MAIN and F1<=z<=F0: c.append((MAIN[a],'main','west' if x>0 else 'east' if x<0 else None,a))
    a=abs(x-ACX)
    if a in ANEXO and -16<=z<=-1 and x>=0: c.append((ANEXO[a],'anexo','west' if x>ACX else 'east' if x<ACX else None,a))
    a=abs(z-DZ)
    if a in DORM and -9<=x<=0: c.append((DORM[a],'dorm','north' if z>DZ else 'south' if z<DZ else None,a))
    return max(c,key=lambda q:q[0]) if c else None
def telhado(w):
    for x in range(-11,20):
        for z in range(F1,F0+1):
            q=campo(x,z)
            if not q: continue
            h,k,f,a=q
            borda=(k=='main' and z in(F0,F1)) or (k=='anexo' and z in(-1,-16)) or (k=='dorm' and x==-9)
            passo=2 if (k=='main' and a<8) or (k=='anexo' and a<5) or k=='dorm' else 1
            full=(lambda:'dark_prismarine') if borda else TELHA
            st='dark_prismarine' if borda else pick('deepslate_tile','deepslate_tile','deepslate_tile','deepslate_brick')
            top=h+(1 if borda else 0)          # empena levantada: dá sombra na borda do telhado
            if f is None:
                w[x,h,z]=full(); w[x,h-1,z]=full(); w[x,h+1,z]=L('dark_prismarine' if borda else 'polished_blackstone_brick') if not borda else 'dark_prismarine'
                if not borda: w[x,h-2,z]=A(DL,'z' if k!='dorm' else 'x')
                continue
            for y in range(h-passo+1,top): w[x,y,z]=full()
            w[x,top,z]=S(st,f)
            ult=(k=='main' and a==11)or(k=='anexo' and a==6)
            if ult: w[x,top,z]=L('dark_prismarine','top') if not borda else S('dark_prismarine',f)
            elif not borda and passo==2:           # forro de madeira e caibros
                for y in(h-2,h-3): w[x,y,z]=SP if z%4 else A(DL,'y')
            elif not borda: w[x,h-1,z]=S('dark_oak',{'west':'east','east':'west'}.get(f,f),'top')
            elif passo==2: w[x,h-1,z]='dark_prismarine'
            nerv=not borda and not ult and ((k=='main' and z in(-4,-12,-20)) or (k=='anexo' and z in(-6,-11) and a))
            if nerv: w[x,top,z]='dark_prismarine'; w[x,top+1,z]=S('dark_prismarine',f)
            elif k=='main' and a==7 and not borda: w[x,top,z]=S('dark_prismarine',f)      # friso azul onde o telhado quebra
    # remates cruzados na cumeeira, como proas
    for z in(F0,F1):
        for s in(-1,1):
            w[s,23,z]=S('dark_prismarine','west' if s<0 else 'east'); w[2*s,24,z]=S('dark_prismarine','west' if s<0 else 'east'); w[2*s,23,z]=S('dark_prismarine','east' if s<0 else 'west','top')
            w[3*s,25,z]='dark_prismarine_slab[type=bottom]'; w[3*s,24,z]=S('dark_prismarine','east' if s<0 else 'west','top')
    w[ACX,16,-1]='lightning_rod[facing=up]'; w[-9,17,DZ]='lightning_rod[facing=up]'
    # telha nova e musgo: manchas
    for p in list(w):
        if w[p] in('deepslate_tiles',) and R.random()<.05: w[p]='cobbled_deepslate'
def sob(x,y,z):
    q=campo(x,z); return q and y<q[0]-1
def janela(w,cx,y0,z,larg,alt,frente=1,quarto=False):
    """janela em arco virada para a frente, recuada, com peitoril, portadas e floreira"""
    h=larg//2
    for x in range(cx-h,cx+h+1):
        for y in range(y0,y0+alt):
            w[x,y,z]='yellow_stained_glass_pane' if (x-cx)%2==0 and y<y0+alt-1 else 'orange_stained_glass_pane'
        w[x,y0-1,z+frente]=L('spruce','top')
        w[x,y0,z+frente]=pick('potted_poppy','potted_fern','potted_red_tulip','potted_orange_tulip') if x!=cx or larg==1 else 'air'
    if larg>=3:
        w[cx-h,y0+alt-1,z]=S('dark_oak','west','top'); w[cx+h,y0+alt-1,z]=S('dark_oak','east','top')
def corpo(w):
    # chão, fundação e paredes do salão
    w.box(-7,7,-3,-1,-20,0,'cobblestone')
    for x in range(-6,7):
        for z in range(-19,0): w[x,-1,z]=DP if x in(-6,6) or z in(-19,-1) else ('stripped_spruce_log[axis=z]' if (x+z//3)%2 else SP)
    for z in range(-20,1):
        for x in(-7,7):
            post=z%4==0
            for y in range(0,8):
                if sob(x,y,z) or y<7: w[x,y,z]=DL if post else PEDRA() if y<2 else 'stripped_spruce_log[axis=y]' if y in(2,) else SP if y!=5 else A(DL,'z')
    for z,lado in((0,1),(-20,-1)):
        for x in range(-7,8):
            for y in range(0,21):
                if y>5 and not sob(x,y,z) : continue
                post=x in(-7,-2,2,7) and y<6
                w[x,y,z]=DL if post else PEDRA() if y<2 else SP if y<6 else A(DL,'x') if y==6 else 'air'
    # empena: madeira com travamento escuro, 1 bloco à frente do térreo
    for z in(1,-20):
        for x in range(-7,8):
            for y in range(7,21):
                if not sob(x,y,z): continue
                w[x,y,z]=DL if x in(-4,4) or (x==0 and y>14) else A(DL,'x') if y in(13,) else pick('stripped_dark_oak_log[axis=y]','mangrove_planks','mangrove_planks','mangrove_planks')
    for x in range(-8,9): w[x,6,1]='stripped_dark_oak_log[axis=x]'
    for x in(-7,-5,-2,2,5,7): w[x,6,2]=A(DL,'z')
    # colunas de pedra que saem da parede e seguram o andar de cima
    for x in(-7,-2,2,7):
        for y in range(0,5): w[x,y,1]='polished_andesite' if y==0 else 'stone_brick_wall' if y<4 else 'chiseled_stone_bricks'
        w[x,5,1]=DL; w[x,0,2]=S('stone_brick','north'); w[x,5,2]=S('dark_oak','north','top')
    for x in range(-6,7):
        if x not in(-2,2) and abs(x)>2: w[x,5,1]=S('spruce','north','top')
        if abs(x)>2: w[x,0,1]=S('cobblestone','north') if x%3 else S('mossy_stone_brick','north')
    # porta em arco, aberta
    w.box(-1,1,0,4,0,0,'air'); w[-1,4,0]=S('dark_oak','west','top'); w[1,4,0]=S('dark_oak','east','top'); w[0,5,0]='chiseled_stone_bricks'; w[0,5,1]=S('dark_oak','north','top'); 
    for x in(-1,1): w[x,5,1]=S('dark_oak','north','top')
    w.box(-1,1,-1,-1,0,1,'polished_andesite'); w[0,4,0]=HANG
    for s in(-1,1):
        janela(w,4*s,1,0,3,4)
        w[4*s,1,1]='potted_blue_orchid'
        for y in(2,3): 
            w[6*s,y,1]=T('spruce','south')
        w[3*s,4,1]=HANG
    # janelão de cima e óculo
    for x in range(-2,3):
        for y in range(8,13):
            if abs(x)==2 and y==12: w[x,y,1]=S('dark_oak','west' if x<0 else 'east','top'); continue
            w[x,y,1]='yellow_stained_glass_pane' if abs(x)<2 and y<12 else 'orange_stained_glass_pane'
    for y in(8,9,10): w[0,y,1]='yellow_stained_glass_pane'
    for x in(-3,3):
        for y in(8,9,10,11): w[x,y,2]=T('spruce','south')
    w[0,16,1]=w[0,15,1]='orange_stained_glass_pane'; w[-1,15,1]=w[1,15,1]='orange_stained_glass_pane'; w[-1,14,1]=S('dark_oak','west'); w[1,14,1]=S('dark_oak','east'); w[0,14,1]='orange_stained_glass_pane'
    for x in range(-3,4): w[x,13,2]=S('deepslate_tile','north')            # pala sobre o janelão
    for x in(-3,3): w[x,12,2]=S('dark_oak','north','top')
    # varanda
    for x in range(-4,5):
        w[x,6,2]=SP if x not in(-2,2) else A(DL,'z'); w[x,6,3]=L('spruce','top'); w[x,7,3]='dark_oak_fence' if x%4 else DL
    for x in(-4,4): w[x,7,2]='dark_oak_fence'; w[x,8,3]=LANT
    w[0,8,3]=LANT
    for x in(-3,-1,1,3): w[x,5,3]=T('dark_oak','north','top')
    for x in(-2,2): w[x,5,3]=CH; w[x,4,3]=HANG; w[x,5,2]=S('dark_oak','north','top')
    w[0,7,1]='dark_oak_door[facing=south,half=lower,hinge=left]'; w[0,8,1]='dark_oak_door[facing=south,half=upper,hinge=left]'
    # laterais: janelas, lenha, pipas
    for z in(-2,-14,-18):
        for x in(-7,7):
            if x==7 and z==-14: continue
            for y in(2,3): w[x,y,z]='orange_stained_glass_pane'; 
            e=x+(1 if x>0 else -1); w[e,1,z]=L('spruce','top'); f='east' if x>0 else 'west'
            w[e,4,z]=S('dark_oak','west' if x>0 else 'east','top')
    for x in(-10,10):
        for z in range(-20,1,4):
            if x==10 and -16<=z<=-1: continue
            if x==-10 and z==-8: continue
            for y in range(0,3 if True else 0): w[x,y,z]='dark_oak_fence' if y else 'cobblestone_wall'
            w[x,3,z]=A(DL,'z')
    for z in range(-19,-11):                  # lenha empilhada
        for y in range(0,2 if z%3 else 3): w.livre(-8,y,z,A(pick('spruce_log','oak_log'),'x'))
    for x,y,z,b in((8,0,0,'barrel[facing=up]'),(8,0,1,'barrel[facing=south]'),(8,1,0,LANT),(9,0,0,'composter'),(-8,0,0,'barrel[facing=south]'),(-9,0,0,'hay_block'),(-8,1,0,'pumpkin'),(8,0,-19,'barrel[facing=east]'),(8,0,-18,'barrel[facing=up]')): w[x,y,z]=b
    # fundos
    for x in(-4,4):
        for y in(2,3): w[x,y,-20]='orange_stained_glass_pane'
    for y in(8,9,10):
        for x in(-1,0,1): w[x,y,-20]='orange_stained_glass_pane'
    for x in range(-6,7): w[x,5,-21]=S('spruce','south','top'); w[x,0,-21]=S('cobblestone','south')
    for x in(-7,-2,2,7):
        for y in range(0,5): w[x,y,-21]='stone_brick_wall' if y else 'polished_andesite'
        w[x,5,-21]=DL
def lareira(w):
    # boca dentro do salão, chaminé grossa por fora
    for y in range(-1,27):
        g=2 if y<5 else 1
        for z in range(-8-g,-8+g+1):
            for x in range(-10 if y<5 else -9,-7):
                if y>=7 and x==-8 and False: continue
                w[x,y,z]=PEDRA()
    for z in(-10,-6):
        for x in(-10,-9): w[x,5,z]=S('stone_brick','south' if z<-8 else 'north')
    for z in range(-9,-6): w[-10,5,z]=S('stone_brick','east')
    for x in range(-10,-6):
        for z in range(-10,-5):
            if x in(-10,-6-1) or z in(-10,-6): w[x,25,z]=S('stone_brick','east' if x==-10 else 'west' if x==-7 else 'south' if z==-10 else 'north','top')
    for x in(-9,-8):
        for z in(-9,-8,-7): w[x,27,z]='air'
    w[-9,26,-8]=w[-8,26,-8]='campfire[lit=true]'; w[-9,25,-8]=w[-8,25,-8]='hay_block'
    for z in(-9,-7):
        for x in(-9,-8): w[x,26,z]='stone_brick_wall'
    w.box(-8,-7,0,2,-9,-7,'air'); w.box(-8,-8,0,0,-9,-7,'campfire[lit=true]'); w.box(-8,-7,-1,-1,-10,-6,'polished_blackstone_bricks')
    for z in(-10,-6):
        for y in range(0,4): w[-7,y,z]='stone_bricks'; w[-6,y,z]='stone_brick_wall' if y<3 else S('stone_brick','west','top')
    for z in range(-10,-5): w[-7,3,z]='chiseled_stone_bricks' if z==-8 else 'stone_bricks'; w[-6,4,z]=L('dark_oak'); w[-6,3,z]=S('stone_brick','west','top'); w[-7,4,z]=w[-7,5,z]=PEDRA(); w[-6,-1,z]='polished_blackstone_bricks'
    for z,b in((-10,'candle[candles=3,lit=true]'),(-9,'potted_fern'),(-8,'decorated_pot'),(-7,'candle[candles=2,lit=true]'),(-6,'lantern[hanging=false]')): w[-6,5,z]=b
    w[-6,4,-8]=SP
def anexo(w):
    x0,x1=9,17
    w.box(8,17,-3,-1,-14,-3,'cobblestone')
    for x in range(8,17):
        for z in range(-13,-3): w[x,-1,z]='polished_andesite' if (x+z)%2 else 'stone_bricks'
    for z in range(-14,-2):
        for y in range(0,6):
            w[17,y,z]=DL if z in(-14,-11,-6,-3) else PEDRA() if y<2 else A(DL,'z') if y==5 else SP
        for x in(8,9): 
            for y in range(0,6):
                if sob(x,y,z) : w[x,y,z]='air' if -14<z<-3 else (PEDRA() if y<2 else SP)
    for z in(-3,-14):
        for x in range(8,18):
            for y in range(0,13):
                if not sob(x,y,z): continue
                w[x,y,z]=DL if x in(9,17) else PEDRA() if y<2 else A(DL,'x') if y in(5,) else (pick('mangrove_planks','stripped_dark_oak_log[axis=y]') if y>5 else SP)
    janela(w,13,1,-3,3,4)
    for x in(11,15):
        for y in(2,3): w[x,y,-2]=T('spruce','south')
    for x in(12,13,14): w[x,5,-2]=S('dark_oak','north','top'); w[x,6,-2]=S('deepslate_tile','north')
    for x in(9,17):
        for y in range(0,5): w[x,y,-2]='stone_brick_wall' if y else 'polished_andesite'
        w[x,5,-2]=S('dark_oak','north','top')
    for y in(8,9): w[13,y,-3]='yellow_stained_glass_pane'
    w[12,8,-3]=w[14,8,-3]='orange_stained_glass_pane'; w[13,7,-2]=L('spruce','top'); w[13,8,-2]='potted_red_tulip'
    for z in(-9,-8):
        for y in(2,3): w[17,y,z]='orange_stained_glass_pane'
        w[18,1,z]=L('spruce','top'); w[18,2,z]='potted_fern'
    for z in range(-13,-3): w[18,0,z]=S('cobblestone','west') if z%5 else 'barrel[facing=east]'
    # passagem para o salão
    w.box(7,8,0,3,-10,-6,'air'); w.box(7,8,-1,-1,-10,-6,'polished_andesite')
    for x in(7,8): w[x,3,-10]=S('dark_oak','north','top'); w[x,3,-6]=S('dark_oak','south','top')
    for z in range(-11,-4): w[7,4,z]=A(DL,'z')
    # sala dos caminhos: um arco para cada vila
    for cx,b,c in((11,'light_blue','sea_lantern'),(15,'orange','shroomlight')):
        for x in range(cx-1,cx+2):
            for y in range(0,5): w[x,y,-13]='polished_blackstone_bricks' ; 
        for y in range(0,3): w[cx,y,-13]=f'{b}_stained_glass'; w[cx,y,-14]=c
        w[cx,3,-13]='chiseled_polished_blackstone'; w[cx,4,-13]='gold_block'
        for x in(cx-1,cx+1): w[x,4,-13]=S('polished_blackstone_brick','east' if x<cx else 'west'); w[x,0,-12]='polished_blackstone_brick_wall'; w[x,1,-12]='soul_lantern[hanging=false]' if b=='light_blue' else LANT
        w[cx,-1,-12]='gold_block'
        w[cx,0,-12]=f'{b}_carpet'
    w[13,0,-13]='chiseled_bookshelf'; w[13,1,-13]='bookshelf'; w[13,2,-13]='bookshelf'; w[13,3,-13]=L('dark_oak')
    w[13,0,-8]='cartography_table'; w[12,0,-8]='lectern[facing=south]'; w[14,0,-8]='barrel[facing=up]'; w[14,1,-8]='candle[candles=3,lit=true]'
    for z in(-5,-6,-11): w[16,0,z]='bookshelf'; w[16,1,z]='bookshelf' if z!=-11 else 'decorated_pot'
    w[16,0,-8]=S('spruce','east'); w[16,0,-9]=S('spruce','east')
    for y in range(6,12): w[13,y,-8]=CH
    w[13,5,-8]='dark_oak_fence'
    for a,b in((1,0),(-1,0),(0,1),(0,-1)): w[13+a,5,-8+b]='dark_oak_fence'; w[13+a,4,-8+b]=HANG
    for x in range(10,17): 
        if x!=13: w[x,6,-6]=w.get((x,6,-6),'air')
def salao(w):
    Y=6
    # mezanino ao fundo e galerias
    for x in range(-6,7):
        for z in range(-19,0):
            fundo=z<=-13; gal=abs(x)>=4; frente=z>=-2
            if fundo or gal or frente: w[x,Y,z]=SP if (x+z)%5 else DP
    for x in range(-3,4): w[x,Y,-13]=A(DL,'x'); w[x,Y+1,-13]='dark_oak_fence'; w[x,Y,-2]=A(DL,'x'); w[x,Y+1,-2]='dark_oak_fence'
    for z in range(-12,-2):
        for x in(-4,4): w[x,Y,z]=A(DL,'z'); w[x,Y+1,z]='dark_oak_fence'
    for x in(-4,4):
        for z in(-2,-7,-13):
            for y in range(0,Y+2): w[x,y,z]=DL
            w[x,Y+2,z]=LANT
            i=1 if x<0 else -1
            w[x+i,Y-1,z]=S('dark_oak','west' if i>0 else 'east','top')
    # escada à direita, ao fundo
    for i in range(0,7):
        z=-11-i
        for x in(5,6):
            for y in range(0,i): w[x,y,z]=SP if y<i-1 else S('spruce','south','top') if False else SP
            w[x,i,z]=S('dark_oak','north')
            for y in range(i+1,Y+3):
                if y<=Y+2 and not(y==Y+2 and x==6): w[x,y,z]='air'
    for z in range(-16,-10): w[4,Y+1,z]='dark_oak_fence'
    w[4,Y+1,-16]='dark_oak_fence'; w[5,Y+1,-10]=w[6,Y+1,-10]='dark_oak_fence'
    # balcão do bar sob o mezanino
    for x in range(-6,3): w[x,0,-14]='stripped_dark_oak_log[axis=y]' if x%3 else 'barrel[facing=south]'; w[x,1,-14]=L('dark_oak'); w[x,0,-13]=w.get((x,0,-13),'air')
    for x in range(-5,3,2): w[x,0,-13]=w[x,0,-13] if w[x,0,-13]==DL else 'spruce_fence'; 
    for x in range(-5,3,2):
        if w[x,0,-13]=='spruce_fence': w[x,1,-13]='red_carpet'
    w[-4,0,-13]=DL
    w[2,0,-15]='dark_oak_fence_gate[facing=south]' if False else 'air'
    for x,b in((-6,'potted_cactus'),(-3,'candle[candles=2,lit=true]'),(0,'decorated_pot'),(2,LANT)): w[x,1,-14]=DP if False else L('dark_oak','double'); w[x,2,-14]=b
    for x in range(-6,3):                     # pipas e prateleiras atrás do balcão
        for y in(0,1): w[x,y,-19]='barrel[facing=south]'
        w[x,2,-19]=L('dark_oak','top') if x%3 else DP
        w[x,3,-19]=pick('decorated_pot','potted_azalea_bush','candle[candles=3,lit=true]','decorated_pot','brewing_stand','potted_brown_mushroom')
        w[x,4,-19]=A(DL,'x')
    for x,b in((-6,'smoker[facing=east,lit=true]'),): 
        w[x,0,-17]=b; w[x,0,-16]='water_cauldron[level=3]'; w[x,0,-18]='crafting_table'
    for x in(-5,-2,1): w[x,5,-14]=CH; w[x,4,-14]=HANG
    w[3,0,-19]='barrel[facing=up]'; w[3,1,-19]='barrel[facing=south]'; w[4,0,-19]='barrel[facing=south]'
    # mesas compridas e bancos
    for cx in(-3,3):
        for z in range(-10,-2):
            if z in(-7,-6): continue
            w[cx,0,z]=L('spruce','top') if z not in(-10,-8,-5,-3) else 'stripped_spruce_log[axis=y]'
            for d in(-1,1):
                if w.get((cx+d,0,z),'air')=='air': w[cx+d,0,z]=S('dark_oak','west' if d<0 else 'east')
        for z,b in((-10,'cake'),(-9,'candle[candles=3,lit=true]'),(-8,'potted_dandelion'),(-5,'potted_fern'),(-4,'candle[candles=4,lit=true]'),(-3,'potted_oxeye_daisy')): w[cx,1,z]=b
    for z in range(-12,0): w[0,0,z]='red_carpet'
    for z in range(-12,0,1):
        for x in(-1,1): w[x,0,z]='orange_carpet' if z%4==0 else 'red_carpet'
    # lustres de roda
    for z in(-4,-10):
        for y in range(12,20): w[0,y,z]=CH
        w[0,11,z]=DL
        for a in range(-2,3):
            for b in range(-2,3):
                if max(abs(a),abs(b))==2 and abs(a)+abs(b)<4 or (a==0)!=(b==0): w[a,11,z+b]='dark_oak_fence'
        for a,b in((2,0),(-2,0),(0,2),(0,-2)): w[a,10,z+b]=HANG; w[a,12,z+b]='air'
    w[0,10,-8]='air'
    # tesouras do telhado
    for z in(-8,-16): 
        for x in range(-4,5): w[x,13,z]=A('stripped_dark_oak_log','x')
        w[0,12,z]=CH; w[0,11,z]=HANG
    # luz atrás das janelas (o brilho âmbar do ícone)
    for s in(-1,1):
        w[4*s,5,-1]='shroomlight'; w[5*s,4,-1]=HANG; w[5*s,5,-1]=DP
    for x in(-1,1): w[x,13,0]='shroomlight'; w[x,12,0]=HANG
    w[0,13,0]=DP; w[-2,7,0]=LANT; w[2,7,0]=LANT
    # mezanino: sala de estar, estantes, camas no canto da água-furtada
    for x in range(-3,4): w[x,7,-19]='bookshelf' if x else 'jukebox'; w[x,8,-19]='bookshelf' if abs(x)>1 else w.get((x,8,-19),'air')
    w.box(-2,2,7,7,-17,-15,'red_carpet'); w[0,7,-16]='stripped_spruce_log[axis=y]'; w[0,8,-16]='candle[candles=4,lit=true]'
    w[-3,7,-16]=S('dark_oak','west'); w[3,7,-16]=S('dark_oak','east'); w[-3,7,-15]=S('dark_oak','west'); w[3,7,-15]=S('dark_oak','east')
    w[-5,7,-18]='chest[facing=east]'; w[-5,7,-19]='barrel[facing=up]'; w[-5,8,-19]=LANT
def agua_furtada(w):
    for z in range(DZ-2,DZ+3):
        for y in range(7,14):
            q=campo(-7,z)
            if q and y<q[0]-1: w[-7,y,z]='mangrove_planks' if abs(z-DZ)<2 else DL
        for x in(-6,-5):
            for y in range(7,14):
                q=campo(x,z)
                if q and y<q[0]-1 and abs(z-DZ)<3: w[x,y,z]='air'
    for y in(9,10,11): w[-7,y,DZ]='yellow_stained_glass_pane'
    for z in(DZ-1,DZ+1):
        for y in(9,10): w[-7,y,z]='orange_stained_glass_pane'
    for z in range(DZ-1,DZ+2): w[-6,7,z]=S('spruce','west'); w[-8,8,z]=L('spruce','top') if w.get((-8,8,z),'air')=='air' else w[-8,8,z]
    w[-5,11,DZ]=HANG; w[-5,12,DZ]=CH; w[-5,13,DZ]=CH
def pipa(w,cx=-15,cz=-4):
    """tonel gigante deitado, com torneira: por dentro cabe uma mesa"""
    cy=3
    for z in range(cz-4,cz+4):
        for x in range(cx-5,cx+6):
            for y in range(-1,cy+6):
                d=math.hypot(x-cx,y-cy)
                r=4.4 if z in(cz-2,cz+1) else 4.0 if z not in(cz-4,cz+3) else 3.6
                if d<=r:
                    casca=d>r-1.05
                    if z in(cz-4,cz+2): w[x,y,z]='stripped_spruce_log[axis=y]' if (x-cx)%2 else SP
                    elif z==cz+3: 
                        if casca: w[x,y,z]=DP
                    elif casca: w[x,y,z]='waxed_weathered_cut_copper' if z in(cz-2,cz+1) else SP if (x+y)%2 else 'stripped_spruce_log[axis=z]'
                    else: w[x,y,z]='air'
    w.box(cx-1,cx+1,0,2,cz+2,cz+2,'air'); w[cx-1,2,cz+2]=S('spruce','west','top'); w[cx+1,2,cz+2]=S('spruce','east','top')
    w[cx,4,cz+3]='waxed_copper_block'; w[cx,4,cz+4]='lever[face=wall,facing=south]'; w[cx,3,cz+3]=HANG
    w[cx,0,cz-2]=L('spruce','top'); w[cx,1,cz-2]='candle[candles=3,lit=true]'
    for d in(-1,1): w[cx+d,0,cz-2]=S('dark_oak','west' if d<0 else 'east')
    w[cx,5,cz-1]=HANG
    w.box(cx-1,cx+1,-1,-1,cz-3,cz+3,SP)
AROZ=13
def aro(w):
    """o aro do ícone: pedra por fora, ouro e pedra negra no meio, cobre por dentro e cristais azuis"""
    cy=9
    for x in range(-15,16):
        for y in range(-5,26):
            d=math.hypot(x,y-cy); a=math.degrees(math.atan2(x,y-cy))   # 0 = topo
            if not 9.6<d<=13.6: continue
            for z in range(AROZ-1,AROZ+2):
                meio=z==AROZ
                if d>12.6: b=pick('stone_bricks','andesite','polished_andesite','cracked_stone_bricks') if meio else None
                elif d>11.5: b=pick('polished_blackstone_bricks','polished_blackstone_bricks','gilded_blackstone','stone_bricks')
                elif d>10.5:
                    k=int(round(abs(a)/7.5))
                    b='raw_gold_block' if k%4==0 else 'gold_block' if k%4==2 else 'polished_blackstone_bricks'
                    if meio: b='polished_blackstone'
                else: b=pick('waxed_cut_copper','waxed_cut_copper','waxed_exposed_cut_copper') if meio else None
                if b: w[x,y,z]=b
    def gema(a,t):
        ca,sa=math.cos(math.radians(a)),math.sin(math.radians(a)); X,Y=11.6*sa,11.6*ca
        for x in range(-15,16):
            for y in range(-13,14):
                u,v=(x-X)*sa+(y-Y)*ca,(x-X)*ca-(y-Y)*sa; k=abs(u)/2.2+abs(v)/t
                for z in(AROZ-1,AROZ,AROZ+1):
                    if k<=.62: w[x,cy+y,z]='sea_lantern' if z==AROZ else 'diamond_block' if k<.3 else 'light_blue_stained_glass'
                    elif k<=1.02: w[x,cy+y,z]=('gold_block' if k>.95 or abs(u)<.6 else 'raw_gold_block') if z!=AROZ else 'polished_blackstone'
    for g in(58,-58,118,-118): gema(g,3.9)
    # garra e gema do topo
    for z in(AROZ-1,AROZ,AROZ+1):
        for x in range(-3,4):
            for y in range(cy+10,cy+16):
                k=abs(x)+abs(y-(cy+12.6))*.8
                if k<=1.5: w[x,y,z]='sea_lantern' if z==AROZ else 'diamond_block' if k<1 else 'light_blue_stained_glass'
                elif k<=2.8 and z==AROZ or k<=2.5: w[x,y,z]='polished_andesite'
    for s in(-1,1):
        w[s*2,cy+16,AROZ]='andesite_wall'; w[s*1,cy+16,AROZ]=S('polished_andesite','west' if s>0 else 'east')
    w[0,cy+16,AROZ]='polished_andesite'; w[0,cy+17,AROZ]='lightning_rod[facing=up]'
    # apoios
    for s in(-1,1):
        for x in range(8,14):
            for z in range(AROZ-2,AROZ+3):
                h=2-(abs(z-AROZ)==2)-(x in(8,13))
                for y in range(-2,h): w.livre(s*x,y,z,PEDRA())
        for z in(AROZ-2,AROZ+2):
            w[s*12,1,z]='stone_brick_wall'; w[s*12,2,z]='soul_lantern[hanging=false]'
def arvore(w,cx=2,cz=-30):
    """a árvore velha por trás do telhado, com lanternas azuis"""
    T_='dark_oak_wood'
    def no(x,y,z,r):
        for a in range(int(x-r)-1,int(x+r)+2):
            for b in range(int(y-r)-1,int(y+r)+2):
                for c in range(int(z-r)-1,int(z+r)+2):
                    if (a-x)**2+(b-y)**2+(c-z)**2<=r*r: w[a,b,c]=pick(T_,T_,T_,'spruce_wood')
    def folha(x,y,z,r):
        for a in range(int(x-r)-1,int(x+r)+2):
            for b in range(int(y-r*.6)-1,int(y+r*.6)+2):
                for c in range(int(z-r)-1,int(z+r)+2):
                    d=((a-x)**2+((b-y)/.6)**2+(c-z)**2)/r/r
                    if d<=1 and (d<.72 or R.random()<.55) and w.get((a,b,c),'air')=='air' : w[a,b,c]=pick('dark_oak_leaves','dark_oak_leaves','spruce_leaves','spruce_leaves')+'[persistent=true]'
    pts=[(cx+math.sin(y/9)*1.6,y,cz+math.cos(y/11)*1.2-1.2) for y in range(-3,31)]
    for i,(x,y,z) in enumerate(pts): no(x,y,z,3.3-1.7*(i/34) if i>5 else 4.1-.14*i)
    for k in range(7):                       # raízes
        a=k*math.tau/7+.3
        for t in range(3,9): no(cx+math.cos(a)*t,1.6-t*.38,cz+math.sin(a)*t*.8,1.25-t*.05)
    fl=[]
    for k,(a,y0,n,up) in enumerate(((.2,19,11,.35),(1.3,22,8,.5),(2.4,18,9,.45),(3.1,20,12,.35),(4.2,23,9,.45),(5.3,21,9,.5),(.9,27,8,.6),(3.6,27,8,.6))):
        x,_,z=pts[y0+3]; y=y0
        for t in range(n): x+=math.cos(a+.05*t); z+=math.sin(a+.05*t)*.8; y+=up; no(x,y,z,1.45-t*.07)
        fl.append((x,y,z))
    fl.append((*pts[-1][:1],33,pts[-1][2]))
    for x,y,z in fl: folha(x,y+1.5,z,6.2); folha(x+R.uniform(-3,3),y+3.5,z+R.uniform(-3,3),4.5)
    # lanternas azuis nas pontas
    for x,y,z in fl[:8]:
        for dx,dz in((0,0),(3,2),(-3,1)):
            a,c=round(x+dx),round(z+dz); b=int(y)
            while w.get((a,b,c),'air')!='air' and b>y-8: b-=1
            if w.get((a,b+1,c),'air')=='air': continue
            n=R.randint(1,3)
            if all(w.get((a,b-i,c),'air')=='air' for i in range(n+1)):
                for i in range(n): w[a,b-i,c]=CH
                w[a,b-n,c]=SOUL
ALT=lambda x,z:0          # quanto o terreno à volta fica acima do chão da taverna; muda conforme o sítio
def alt(x,z):
    d=dentro(x,z); t=min(1,max(0,(d-.62)/.36),max(0,(math.hypot(x,z-26)-6)/7)); return round(ALT(x,z)*t*t*(3-2*t)) if d<=1 else 0
def pinheiro(w,x,z,h):
    g=alt(x,z); k=W(); pinheiro_(k,x,z,h)
    for (a,y,b),v in k.items(): w.livre(a,y+g,b,v)
def pinheiro_(w,x,z,h):
    for y in range(-1,h): w[x,y,z]='spruce_log[axis=y]'
    for y in range(3,h+1):
        f=(h+1-y)/(h-2); r=max(1.0 if (h-y)%2 or y<h-3 else 0,f*4.3*(.62,1.0,.8)[(h-y)%3])
        for a in range(-5,6):
            for b in range(-5,6):
                d=math.hypot(a,b)
                if d<=r and (d<r-.7 or r<1.5 or R.random()<.85): w.livre(x+a,y,z+b,'spruce_leaves[persistent=true]')
    for y in(h,h+1,h+2): w.livre(x,y,z,'spruce_leaves[persistent=true]')
def caneca(w,x=-11,z=5):
    """a caneca de hidromel pendurada à esquerda do caminho"""
    p=x+4
    for y in range(0,8): w[p,y,z]=DL if y else 'chiseled_stone_bricks'
    for a in range(-1,6): w[x+a,8,z]=A(DL,'x')
    w[p-1,7,z]=S('dark_oak','east','top'); w[p+1,7,z]=HANG; w[p,9,z]=L('dark_oak')
    for a in range(0,3):
        for y in(3,4,5): w[x+a,y,z]='honeycomb_block'
        w[x+a,2,z]=S('spruce','south','top'); w[x+a,6,z]='white_wool'
    w[x+1,7,z]=CH; w[x,7,z]='white_carpet'; w[x+2,7,z]='air' if False else 'white_carpet'
    w[x-1,6,z]=L('white_concrete' if False else 'quartz')
    w[x-1,5,z]=S('spruce','east','top'); w[x-2,5,z]=S('spruce','east'); w[x-2,4,z]=SP; w[x-2,3,z]=S('spruce','east','top'); w[x-1,3,z]=S('spruce','east')
    w[x-1,5,z]=L('spruce','top'); w[x-1,3,z]=L('spruce','bottom')
def poste(w,x,z,s=1):
    w[x,0,z]='cobblestone_wall'; w[x,1,z]=w[x,2,z]='dark_oak_fence'; w[x,3,z]='dark_oak_fence'; w[x+s,3,z]='dark_oak_fence'; w[x+s,2,z]=HANG
RX,RZ=23,34; CZ=-3
def dentro(x,z):
    a=math.atan2(z-CZ,x); return math.hypot(x/RX,(z-CZ)/RZ)+.035*math.sin(5*a)+.02*math.sin(9*a+1)
def jardim(w):
    curva=lambda z:1.6*math.sin((z-2)/6.5) if 2<z<27 else 0
    for x in range(-26,27):
        for z in range(-40,34):
            d=dentro(x,z)
            if d>1: continue
            g=alt(x,z)
            if (x,-1,z) not in w:
                p=abs(x-curva(z)); b='grass_block'
                if z>1 and p<2.2: b=pick('dirt_path','dirt_path','gravel','coarse_dirt','cobblestone','mossy_cobblestone')
                elif z>1 and p<3.2 and R.random()<.5: b=pick('coarse_dirt','podzol','moss_block')
                elif math.hypot(x,z-26)<4.2: b=pick('polished_andesite','stone_bricks','mossy_stone_bricks','cobblestone')
                elif R.random()<.10: b=pick('podzol','moss_block','coarse_dirt')
                w[x,g-1,z]=b
            for y in range(-4,g-1): w.livre(x,y,z,'dirt')
    # praça de chegada
    for x in range(-5,6):
        for z in range(21,32):
            r=math.hypot(x,z-26)
            if r<=5.2: w[x,-1,z]='gold_block' if r<.5 else 'polished_blackstone_bricks' if r<1.6 else 'polished_andesite' if r<2.6 else pick('stone_bricks','mossy_stone_bricks','andesite') if r<4.3 else 'polished_andesite'
    for x,z in((-6,22),(6,22),(-6,30),(6,30)):
        for y in range(0,4): w[x,y,z]='stone_brick_wall' if y else 'chiseled_stone_bricks'
        w[x,4,z]='soul_lantern[hanging=false]' if z==22 else LANT
    for x,f in((-6,'west'),(6,'east')):
        for z in(25,26,27): w[x,0,z]=S('spruce',f)
    for x,z,s in((-4,17,1),(4,18,-1),(-4,7,1),(5,5,-1)): poste(w,x,z,s)
    # esplanada à direita, debaixo da janela do anexo
    for x in range(9,18):
        for z in range(0,6):
            if (x,z)!=(9,0): w[x,-1,z]=pick('cobblestone','stone_bricks','mossy_cobblestone','gravel')
    for cx,cz in((11,3),(16,2)):
        w[cx,0,cz]='barrel[facing=up]'; w[cx,1,cz]='candle[candles=3,lit=true]'
        for a,b,f in((1,0,'east'),(-1,0,'west'),(0,1,'south'),(0,-1,'north')): w[cx+a,0,cz+b]=S('spruce',f)
    # carroça de barris à direita
    q=W(); qx=20
    for x in range(-11,-6):
        for z in (6,7,8): q[x,1,z]=L('spruce','bottom')
    for x in(-10,-8):
        for z in(5,9): q[x,0,z]=S('dark_oak','north' if z==9 else 'south'); q[x,1,z]=T('dark_oak','south' if z==9 else 'north')
    for x,z in((-11,6),(-11,8),(-11,7),(-7,6),(-7,8)): q[x,2,z]='spruce_fence'
    q[-10,2,7]=q[-9,2,7]='barrel[facing=up]'; q[-9,2,6]='hay_block'; q[-10,2,8]='barrel[facing=south]'; q[-9,3,7]='barrel[facing=south]'; q[-8,2,8]=LANT
    for x in(-6,-5): q[x,1,7]='spruce_fence'
    for (x,y,z),b in q.items(): w[x+qx,y,z+2]=b
    # pinheiros dos dois lados e atrás
    for x,z,h in((-20,3,17),(-22,-9,21),(-18,-17,18),(-14,-24,24),(-19,12,13),(20,5,15),(21,-19,23),(16,-22,19),(-12,-33,18),(15,-31,22),(18,13,12),(-14,19,11),(14,21,10),(22,-5,14)): 
        if dentro(x,z)<.99: pinheiro(w,x,z,h)
    # luz invisível: aquece a fachada e não deixa nascer monstros
    LZ=lambda x,y,z,n:w.livre(x,y,z,f'light[level={n}]')
    for x,y,z,n in((-4,2,4,15),(4,2,4,15),(0,10,5,15),(0,16,4,14),(-7,8,4,13),(7,8,4,13),(-9,5,7,12),(0,14,16,9),(-8,9,16,10),(8,9,16,10),(13,3,1,12),(13,9,0,11),(-15,3,3,11),(-10,8,-15,11),(0,3,10,9),(0,2,17,8),(-9,2,17,8),(9,2,17,8),(-18,2,-12,8),(20,2,-12,8),(0,2,-24,9),(-10,2,-26,8),(10,2,-26,8),(-20,2,8,8),(19,2,9,8),(-12,2,24,8),(12,2,24,8),
        (0,3,-4,14),(0,3,-9,14),(-2,3,-16,12),(-5,3,-3,14),(5,3,-3,14),(0,15,-6,11),(0,15,-14,11),(-4,9,-17,14),(4,9,-17,14),(13,3,-6,14),(13,9,-8,10),(0,9,-4,14),(0,9,-10,14)): LZ(x,y,z,n)
    # mato, flores e luz
    for x in range(-26,27):
        for z in range(-40,34):
            g=alt(x,z)
            if w.get((x,g-1,z)) in('grass_block','podzol','moss_block') and (x,g,z) not in w:
                r=R.random()
                if r<.30: w[x,g,z]=pick('short_grass','short_grass','fern','short_grass','bush','leaf_litter')
                elif r<.36 and w[x,g-1,z]!='podzol': w[x,g,z]=pick('poppy','cornflower','allium','oxeye_daisy','red_tulip','azure_bluet')
                elif r<.375: w[x,g,z]=pick('pumpkin','mossy_cobblestone','azalea','flowering_azalea','sweet_berry_bush[age=3]')
def taverna():
    global R
    R.seed(7); w=W()
    telhado(w); corpo(w); anexo(w); lareira(w); salao(w); agua_furtada(w); pipa(w); aro(w); caneca(w); arvore(w); jardim(w)
    return {p:b for p,b in w.items() if b!='air' or p[1]<30}
if __name__=='__main__':
    m=taverna(); print(len(m),[(min(p[i] for p in m),max(p[i] for p in m)) for i in range(3)])
