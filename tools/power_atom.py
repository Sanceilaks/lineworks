"""Generate the exhibition pack. Run structure functions once on the verified empty site."""
from pathlib import Path
import json
from math import hypot
from power_factory import box, put, panel, route, commands, equipment, panels, links, coords, blocks
from power_factory import steel, beam, lamp, copper, roof, glass, trim

pack = Path("run/world/datapacks/lineworks_atom")
out = pack / "data/lineworks_atom/function"
white = "white_concrete"
gold = "yellow_concrete"
light = "sea_lantern"
dark = "gray_concrete"
modes = []
effects = []
zs = list(range(-4, 88, 8))


def write(name, lines):
    (out / (name + ".mcfunction")).write_text("\n".join(lines)+"\n")


def sign(x,y,z,title,scale=2,color="#8dfff6"):
    panel(x,y,z,title,yaw=0,color=color)
    panels[-1] = panels[-1].replace('view_range:0.35f','view_range:1.5f').replace(', "extra": []','').replace('line_width:240',f'line_width:480,transformation:{{scale:[{scale}f,{scale}f,{scale}f],translation:[0f,0f,0f],left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f]}}')


def base():
    box(128,70,-15,222,71,107,steel)
    box(129,71,-14,221,71,106,"smooth_stone")
    for x in range(129,222,8):
        box(x,68,-15,x,69,107,beam)
        for z in (-15,107):
            box(x,70,z,x,71,z,copper)
            put(x,72,z,lamp)
    for x in (129,152,155,172,184,218):
        box(x,71,-14,x,71,106,dark)
        for z in range(-12,107,4):
            put(x,71,z,light)
    box(120,71,91,218,71,97,steel)
    for z in (91,97):
        box(120,71,z,218,71,z,gold)
        box(120,72,z,127,72,z,"iron_bars")
    for x in range(122,219,4):
        put(x,71,94,lamp)
    for x in (152,188):
        box(x,72,100,x+1,85,101,beam)
        box(x,73,102,x,83,102,copper)
    box(152,82,100,189,86,101,steel)
    for y in (82,86):
        box(152,y,102,189,y,102,light)
    sign(171,83,102.6,"симулятор электрика",5,"#ffcc59")
    sign(171,79,101,"АЭС   /   ПС-12   /   УСКОРИТЕЛЬ «ЗАРЯ»",2)
    panel(171,74,99,"ДИСПЕТЧЕРСКАЯ   /   38 400 FE/т",
          "Слева — реактор. Прямо — 12 трансформаторов.",
          "Справа — ускоритель. Отключи любой автомат",
          "и посмотри, какая секция погасла.",yaw=0)


def station():
    # Tier III, nine columns of cores. Controller faces the service balcony.
    box(131,72,33,145,73,47,steel)
    box(134,74,36,142,84,44,"createnuclear:reactor_casing")
    for y in range(75,84):
        for x in range(135,142):
            for z in range(37,44):
                part = 'core' if x%2==0 and z%2==0 else 'cooler'
                put(x,y,z,'createnuclear:reactor_'+part)
        for i in (-3,0,3):
            for x,z in [(138+i,36),(138+i,44),(134,40+i),(142,40+i)]:
                put(x,y,z,"createnuclear:reactor_frame")
    del blocks[138,79,44]
    equipment[138,79,44]="createnuclear:reactor_controller[facing=south]"
    box(132,77,45,144,77,48,trim)
    for x in (131,145):
        for z in (33,47):
            box(x,74,z,x,87,z,beam)
            box(x,81,z,x,83,z,gold)
            put(x,88,z,lamp)
    for r,y in [(8,86),(7,87),(6,88),(5,89),(4,90),(2,91)]:
        for x in range(-r,r+1):
            for z in range(-r,r+1):
                if hypot(x,z)<=r+.5:
                    put(138+x,y,40+z,copper if hypot(x,z)>r-.6 else glass)
    for y in (74,85):
        for z in (34,46):
            box(131,y,z,145,y,z,roof)
    sign(138.5,85,48.6,"01   /   АЭС «ПОЛЮС»",2)
    panel(138.5,78.5,48.5,"РЕАКТОР III   /   ХОЛОДНЫЙ СТЕНД",
          "Без топлива. Выдачу энергии имитирует",
          "источник на восточной стороне корпуса.",yaw=0)
    for cz in (5,75):
        for h in range(30):
            r=5.1+((h-19)/10)**2
            for x in range(-10,11):
                for z in range(-10,11):
                    if abs(hypot(x,z)-r)<.75 and (h>3 or (x+z)%3==0):
                        put(140+x,72+h,cz+z,"red_concrete" if h in (23,24,28,29) else white)
        for x in (137,143):
            box(x,74,min(cz,32 if cz<40 else 49),x+1,75,max(cz,32 if cz<40 else 49),copper)
        effects.append(f"particle minecraft:cloud 140 102 {cz} 2 0.6 2 0.04 12 normal")


def node(x,z,name,tier="hv",facing="south"):
    pos = x,74,z
    put(x,72,z,beam)
    put(x,73,z,copper if tier=="hv" else roof)
    equipment[pos]=f"lineworks:{name}_{tier}[facing={facing}]"
    return pos


def bench(x,z,source):
    kind,rate,amps,tier = ("source",360000,240,"hv") if source else ("load",3200,10,"mv")
    box(x,72,z,x,73,z,steel)
    signal = "high" if source else "ignore"
    equipment[x,74,z]=f'lineworks:programmable_{kind}{{Voltage:"{tier}",Rate:{rate},Amps:{amps},Pattern:"constant",Signal:"{signal}"}}'
    pos=node(x+(1 if source else -1),z,"terminal",tier,"west" if source else "east")
    modes.append(f"lineworks mode {coords(pos)} "+("from_machine" if source else "to_machine"))
    return pos


def grid():
    put(146,74,40,"redstone_block")
    source=bench(147,40,True)
    main=node(152,40,"disconnect")
    root=node(157,40,"junction_box")
    route(source,main,"hv")
    route(main,root,"hv")
    panel(152.5,76,41,"ГЛАВНЫЙ ВВОД   /   2048 В","ПКМ отключает все 12 секций.",yaw=0)
    for z in (8,40,72):
        bus=node(161,z,"junction_box")
        if z!=40:
            elbow=node(157,z,"junction_box")
            route(root,elbow,"hv")
            route(elbow,bus,"hv")
        else:
            route(root,bus,"hv")
        for mid in (z-8,z+8):
            pair=node(164,mid,"junction_box")
            route(bus,pair,"hv")
            for k in (mid-4,mid+4):
                t=node(168,k,"transformer","mv")
                modes.append(f"lineworks step {coords(t)} down")
                cut=node(174,k,"breaker","mv")
                switch=node(179,k,"disconnect","mv")
                route(pair,t,"hv")
                route(t,cut,"mv")
                route(cut,switch,"mv")
                route(switch,bench(190,k,False),"mv")
                n=zs.index(k)+1
                panel(176.5,76,k+.8,f"М-{n:02}   /   512 В","Автомат   •   Рубильник",yaw=0)
    for x in (159,181):
        for z in range(-8,89,8):
            box(x,72,z,x,81,z,steel)
            box(x,73,z,x,74,z,gold)
            box(x,79,z,x,80,z,copper)
            box(159,81,z,181,81,z,beam)
            box(162,80,z,178,80,z,light)
        box(x,82,-8,x,82,88,roof)
        box(x,77,-8,x,79,88,glass)
    box(160,82,-8,180,82,88,roof)
    for x in (163,170,177):
        box(x-1,82,-7,x+1,82,87,glass)
    for x in (159,181):
        box(x,72,88,x+6 if x==159 else x,80,88,steel)
    box(175,72,88,181,80,88,steel)
    box(159,78,88,181,81,88,steel)
    sign(170.5,79,89,"02   /   ПС-12",3)
    panel(165,74,89,"2048 → 512 В","Слева шины ВН, справа 12 линий СН.",
          "Каждая секция запрашивает 3 200 FE/т.",yaw=0)


def accelerator():
    box(192,71,-13,212,71,90,beam)
    for x in (194,210):
        box(x,72,-12,x+1,73,89,steel)
        box(x,74,-12,x+1,74,89,gold)
    for x in (201,203):
        box(x,81,-12,x,83,89,glass)
    for y in (81,83):
        box(202,y,-12,202,y,89,glass)
    for i,z in enumerate(zs,1):
        for x in (195,208):
            box(x,74,z-2,x+1,81,z+2,trim)
        box(191,74,z,195,74,z,copper)
        for dx in range(-9,10):
            for dy in range(-9,10):
                r=hypot(dx,dy)
                if 4.1<=r<9.3:
                    mat=steel if r>8 or r<5 else copper if r>6 else roof
                    box(202+dx,82+dy,z-2,202+dx,82+dy,z+2,mat)
                    if 5<=r<8 and (abs(dx)<2 or abs(dy)<2):
                        box(202+dx,82+dy,z-2,202+dx,82+dy,z+2,white)
                    if 4.1<=r<5:
                        put(202+dx,82+dy,z,light)
        sign(202.5,91.4,z+2.6,f"М-{i:02}",2)
        # Compare actual FE accepted, including the tail while buffers drain.
        key=f'm{i}'
        effects.extend([
            f'execute store result score {key} atom_fe run data get block 190 74 {z} TotalFE 0.0001',
            f'execute unless score {key} atom_fe = old{i} atom_fe run particle minecraft:end_rod 202.5 82.5 {z}.5 0.07 0.07 2 0.01 22 normal',
            f'execute unless score {key} atom_fe = old{i} atom_fe unless block 193 82 {z} sea_lantern run fill 193 81 {z} 193 83 {z} sea_lantern replace gray_concrete',
            f'execute if score {key} atom_fe = old{i} atom_fe if block 193 82 {z} sea_lantern run fill 193 81 {z} 193 83 {z} gray_concrete replace sea_lantern',
        ])
        for offset in range(-4,4):
            effects.append(f"execute unless score {key} atom_fe = old{i} atom_fe run particle minecraft:dust{{color:[0.12,0.89,1.0],scale:1.4}} 202.5 82.5 {z+offset+0.5} 0.02 0.02 0.1 0 2 normal")
        # Update the snapshot after all visual comparisons.
        effects.append(f"scoreboard players operation old{i} atom_fe = {key} atom_fe")
        box(193,81,z,193,83,z,dark)
    for dx in range(-10,11):
        for dy in range(-10,11):
            r=hypot(dx,dy)
            if r<=10:
                box(202+dx,82+dy,-14,202+dx,82+dy,-11,
                    "crying_obsidian" if r<3 else lamp if int(r)%3==0 else steel)
    sign(202.5,93,89,"03   /   ЗАРЯ",3)
    panel(202.5,76,90,"ЛИНЕЙНЫЙ УСКОРИТЕЛЬ",
          "12 магнитных секций × 3 200 FE/т",
          "Индикатор на боку и частицы в трубе",
          "показывают фактическое потребление.",yaw=0)


def viewing():
    # Climb from the promenade to the beam centreline.
    for h in range(10):
        box(213,72,100-h,215,72+h,100-h,trim)
        put(214,72+h,100-h,light)
    box(198,81,88,215,81,90,steel)
    box(213,81,91,215,81,91,steel)
    for x in range(198,213):
        put(x,82,90,"light_blue_stained_glass_pane")
    for x in (198,206,215):
        box(x,72,88,x,80,89,beam)
        put(x,80,89,lamp)
    for h in range(6):
        box(137,72,54-h,139,72+h,54-h,trim)
        put(138,72+h,54-h,copper)
    sign(202.5,84,90,"СМОТРОВАЯ   /   ОСЬ ПУЧКА",1)
    panel(132,75,94,"СИМУЛЯТОР ЭЛЕКТРИКА","Прямо — подстанция и ускоритель.",
          "Налево — реактор. Вход под большой вывеской.",yaw=90)


def generate():
    base()
    station()
    grid()
    accelerator()
    viewing()
    for z in (8,40,72):
        box(159,73,z,159,76,z,None)
    from power_housing import housings
    housings(blocks, equipment)
    assert not blocks.keys() & equipment.keys(), blocks.keys() & equipment.keys()
    out.mkdir(parents=True,exist_ok=True)
    (pack/"pack.mcmeta").write_text(json.dumps({"pack":{"pack_format":48,"description":"Void / Zarya"}}))
    cmds=list(commands())
    for i in range(0,len(cmds),350):
        write(f"build_{i//350}",cmds[i:i+350])
    (pack/"connections.txt").write_text("\n".join(modes+links)+"\n")
    write("labels",[p.replace('vs_factory','vs_atom') for p in panels])
    write("pulse",["schedule function lineworks_atom:pulse 5t replace",
        "execute if loaded 138 79 44 if block 138 79 44 createnuclear:reactor_controller[assembled=true] if block 146 74 40 polished_deepslate run setblock 146 74 40 redstone_block",
        "execute if loaded 138 79 44 unless block 138 79 44 createnuclear:reactor_controller[assembled=true] if block 146 74 40 redstone_block run setblock 146 74 40 polished_deepslate",
        "execute if loaded 190 74 -4 if loaded 190 74 84 if entity @a[x=170,y=76,z=40,distance=..150] run function lineworks_atom:lights"])
    write("lights",effects)
    write("online",["scoreboard objectives add atom_fe dummy","schedule function lineworks_atom:pulse 5t replace"])
    print(len(cmds),len(modes),len(links),len(panels))


if __name__=="__main__":
    generate()
