"""One-shot build beside the local power exhibition. Refuses an occupied site."""
import json
import time
from itertools import product

blocks = {}
equipment = {}
panels = []
links = []
steel = "polished_deepslate"
beam = "polished_blackstone"
copper = "waxed_cut_copper"
roof = "waxed_oxidized_cut_copper"
lamp = "ochre_froglight"
glass = "light_blue_stained_glass"
brick = "bricks"
trim = "polished_andesite"


def box(x, y, z, X, Y, Z, block):
    for p in product(range(x, X+1), range(y, Y+1), range(z, Z+1)):
        if block:
            blocks[p] = block
        else:
            blocks.pop(p, None)


def put(x, y, z, block):
    blocks[x, y, z] = block


def panel(x, y, z, title, *lines, yaw=180, color="#ffc077"):
    text = json.dumps(dict(text=title, bold=True, color=color, extra=[
        dict(text="\n"+line, bold=False, color="#eff7ff") for line in lines
    ]), ensure_ascii=False).replace("\\", "\\\\")
    panels.append(f"""summon minecraft:text_display {x} {y} {z} """
                  f"""{{Tags:["vs_factory"],text:'{text}',Rotation:[{yaw}f,0f],"""
                  """background:-267249375,line_width:240,view_range:0.35f,"""
                  """brightness:{sky:15,block:15},billboard:"fixed"}""")


def route(a, b, voltage="lv"):
    links.append(f"lineworks link {coords(a)} {coords(b)} {voltage}")


def coords(p):
    return " ".join(map(str, p))


def deck():
    # Copper-edged viaduct and a short pedestrian bridge to the exhibition.
    box(50,71,79,119,71,106,steel)
    box(51,71,80,118,71,105,"smooth_stone")
    for x in range(51,119,6):
        box(x,69,80,x,70,105,beam)
    for z in (79,106):
        box(50,70,z,119,70,z,copper)
        box(50,72,z,119,72,z,"iron_bars")
        for x in range(51,119,6):
            put(x,72,z,beam)
            put(x,73,z,"lantern")
    for x in (50,119):
        box(x,70,79,x,70,106,copper)
        box(x,72,79,x,72,106,"iron_bars")
    box(88,71,75,94,71,85,steel)
    box(89,72,79,93,73,79,None)
    for x in (88,94):
        box(x,72,75,x,72,79,"iron_bars")
    for x in (89,93):
        box(x,71,75,x,71,85,copper)
    box(51,71,81,118,71,84,steel)
    for z in (81,84):
        box(51,71,z,118,71,z,copper)
        for x in range(54,118,6):
            put(x,71,z,lamp)
    panel(91.5,74,79.8,"07   /   ЗАВОД «КАСКАД»","← Генераторная     ↓ Подстанция     Цех →",
          "Пройди вдоль чёрного провода от генератора")


def hall(x, X, z, Z, h, glass_roof=False):
    box(x,71,z,X,71,Z,trim)
    for a in (x,X):
        box(a,72,z,a,h,Z,brick)
        box(a,73,z+1,a,h-1,Z-1,glass)
        for b in range(z,Z+1,4):
            box(a,72,b,a,h,b,beam)
    for b in (z,Z):
        box(x,72,b,X,h,b,brick)
        box(x+1,73,b,X-1,h-1,b,glass)
        for a in (x,x+4,X-4,X):
            box(a,72,b,a,h,b,beam)
        box(x,72,b,X,72,b,steel)
        box(x-1,h,b,X+1,h,b,copper)
        box(x+5,72,b,X-5,75,b,None)
        for a in (x+4,X-4):
            put(a,75,b,lamp)
    box(x-1,h+1,z-1,X+1,h+1,Z+1,roof)
    for b in range(z+2,Z,4):
        box(x+1,h+1,b,X-1,h+1,b+1,glass)
        box(x+1,h,b,X-1,h,b,steel)
        for a in (x+2,X-2):
            put(a,h-1,b,"lantern[hanging=true]")
        if glass_roof:
            box(x,h+2,b+1,X,h+2,b+1,glass)
            box(x,h+2,b+2,X,h+2,b+2,roof)
            box(x,h+3,b+1,X,h+3,b+2,"waxed_oxidized_cut_copper_slab")
    for a in (x+1,X-1):
        for b in (z+1,Z-1):
            put(a,71,b,lamp)


def power(x,y,z,kind,props="facing=north"):
    box(x,72,z,x,y-1,z,steel)
    equipment[x,y,z] = f"lineworks:{kind}[{props}]"
    return x,y,z


def generator():
    hall(52,65,87,101,79)
    box(65,74,93,65,78,95,None)
    # Visible demo drive, identical generator geometry to the existing first lesson.
    for x in range(53,58):
        box(x,72,94,x,74,94,beam)
    for dz in (-2,0,2):
        for dy in (-2,2):
            put(55,75+dy,94+dz,"create_new_age:layered_magnet")
    for z in (92,96):
        box(55,74,z,55,76,z,"create_new_age:layered_magnet")
        put(55,72,z,copper)
    equipment[53,75,94] = "create:creative_motor[facing=east]{ScrollValue:128}"
    equipment[54,75,94] = "create:shaft[axis=x]"
    equipment[55,75,94] = "create_new_age:generator_coil[axis=x]"
    equipment[56,75,94] = "create_new_age:carbon_brushes[facing=east]"
    source = power(57,75,94,"terminal","facing=west")
    up = power(61,75,94,"transformer_lv")
    route(source,up)
    panel(59,76.4,86.9,"01   /   ГЕНЕРАТОРНАЯ","Вращение → щётки → 128 В")
    panel(56,73.6,91.85,"ПРИВОД   /   128 об/мин","Здесь крутит творческий мотор.",
          "В выживании подключи вал от парового двигателя.")
    panel(61.5,73.55,93.94,"↑   128 → 512 В","При той же мощности ток в 4 раза меньше.",
          "На таком же проводе потери в 16 раз меньше.")
    # Offset mast keeps the route through the suspension insulator clear.
    box(74,72,96,74,80,96,beam)
    box(74,80,94,74,80,96,copper)
    put(74,81,96,"lantern")
    equipment[74,79,94]="lineworks:suspension_insulator[facing=north]"
    route(up,(74,79,94),"mv")


def substation():
    hall(85,99,86,102,77)
    box(85,74,93,85,76,95,None)
    down = power(88,75,94,"transformer_lv","facing=north,step_up=false")
    main = power(92,74,94,"disconnect")
    junction = power(95,74,94,"junction_box")
    route((74,79,94),down,"mv")
    route(down,main)
    route(main,junction)
    for z in (90,98):
        box(99,73,z-1,99,75,z+1,None)
        box(102,73,z-1,102,75,z+1,None)
        breaker = power(95,74,z,"breaker","facing=west")
        route(junction,breaker)
        route(breaker,(104,74 if z==90 else 73,z))
        box(93,71,z,98,71,z,"yellow_terracotta" if z==90 else "cyan_terracotta")
        panel(94.94,73.3,z+.5,"А  /  ПРЕСС" if z==90 else "Б  /  ЖЕРНОВА",
              "ПКМ по автомату",yaw=90,color="#ffda71" if z==90 else "#79efde")
    panel(92.5,76.1,85.93,"02   /   ПОДСТАНЦИЯ","512 В → 128 В   •   2 линии",color="#81e8dc")
    panel(88.5,73.55,93.92,"↓   512 → 128 В","Сюда приходит чёрный провод.",
          "К двигателям идёт медь.")
    panel(92.5,73.2,93.94,"ОБЩИЙ РУБИЛЬНИК","ПКМ отключает весь цех.",
          "Справа автоматы отдельных линий.")
    # Walk-through opening separate from live wires.
    for x in (99,102):
        box(x,72,92,x,75,96,None)


def workshop():
    hall(102,117,86,102,78,True)
    panel(110,76.3,85.91,"03   /   МЕХАНИЧЕСКИЙ ЦЕХ","А   Листовой металл      Б   Гравий")
    for z,y in ((90,74),(98,73)):
        power(104,y,z,"terminal","facing=east")
        box(105,72,z,105,y-1,z,beam)
        equipment[105,y,z]="createaddition:electric_motor[facing=east]{ScrollValue:32}"
        for x in range(106,110):
            equipment[x,y,z]="create:shaft[axis=x]"
        box(103,71,z,115,71,z,"yellow_terracotta" if z==90 else "cyan_terracotta")
    equipment[110,72,90]="create:depot"
    equipment[110,74,90]="create:mechanical_press[facing=east]"
    equipment[112,72,90]='barrel[facing=up]{Items:[{Slot:0b,id:"minecraft:iron_ingot",count:32},{Slot:1b,id:"minecraft:copper_ingot",count:32}]}'
    panel(110.5,75.2,90.98,"А   /   ПРОКАТ","Положи слиток из бочки на депо под прессом.",
          "ПКМ по депо забирает лист.",yaw=0,color="#ffda71")
    equipment[110,73,98]="create:gearbox[axis=z]"
    equipment[110,74,98]="create:cogwheel[axis=y]"
    equipment[112,73,98]="barrel[facing=north]"
    equipment[111,73,98]="hopper[facing=east]"
    equipment[111,74,98]="create:millstone"
    equipment[111,75,98]="hopper[facing=down]"
    stock = ",".join(f'{{Slot:{i}b,id:"minecraft:cobblestone",count:64}}' for i in range(9))
    equipment[111,76,98] = "barrel[facing=north]{Items:[" + stock + "]}"
    for x in (110,112):
        put(x,72,98,beam)
    panel(111.5,77.1,97.93,"Б   /   ДРОБЛЕНИЕ","Верхняя бочка принимает булыжник.",
          "Гравий забирай из нижней справа.",color="#79efde")


def commands():
    # Merge runs along all three axes and place structure before machines.
    while blocks:
        p = next(iter(blocks))
        block = blocks[p]
        q = list(p)
        for i in (0,2,1):
            while True:
                q[i] += 1
                face = [range(p[j],q[j]+1) if j!=i else (q[i],) for j in range(3)]
                if any(blocks.get(v)!=block for v in product(*face)):
                    q[i] -= 1
                    break
        for v in product(*(range(a,b+1) for a,b in zip(p,q))):
            del blocks[v]
        yield f"fill {coords(p)} {coords(q)} {block} keep"
    for p,block in equipment.items():
        yield f"setblock {coords(p)} {block} keep"


def build():
    from power_showcase import command
    for z,Z in ((75,96),(97,106)):
        result = command(f"execute if blocks 50 66 {z} 119 85 {Z} 50 180 {z} all")
        if "Test passed" not in result:
            raise RuntimeError(f"Check the site before building: {result}")
    deck()
    generator()
    workshop()
    substation()
    from power_housing import housings
    housings(blocks, equipment)
    assert not blocks.keys() & equipment.keys()
    for i,cmd in enumerate(commands()):
        result = command(cmd)
        if not result.startswith(("Successfully","Changed")):
            print(cmd,result.strip())
        if i%20 == 0:
            time.sleep(.05)
    time.sleep(1)
    for cmd in ["lineworks mode 57 75 94 from_machine","lineworks mode 104 74 90 to_machine",
                "lineworks mode 104 73 98 to_machine","lineworks step 61 75 94 up",
                "lineworks step 88 75 94 down",*links]:
        print(cmd,command(cmd).strip())
    time.sleep(1)
    print(command('summon item 110.5 73.1 90.5 {Item:{id:"minecraft:iron_ingot",count:1},PickupDelay:60s}'))
    for cmd in panels:
        result = command(cmd)
        if "Summoned" not in result:
            print(result)


if __name__ == "__main__":
    build()
