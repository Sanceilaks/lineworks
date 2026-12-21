"""Install the industrial range north of the exhibition on a local server.

Run from the server parent directory with tools on PYTHONPATH. The site must
be loaded and empty. Never replace existing blocks or run automatically.
"""
import time
from power_factory import box, put, panel, route, commands, equipment, panels, links, coords
from power_factory import steel, beam, lamp, trim, copper, blocks

teal = "waxed_oxidized_cut_copper"
white = "smooth_stone"
yellow = "yellow_concrete"
modes = []


def device(x, z, kind, tier, y=74, facing="north"):
    pos = x,y,z
    box(x,72,z,x,y-1,z,beam)
    put(x,72,z,{"hv": "purple_terracotta", "mv": teal, "lv": copper}[tier])
    suffix = "" if tier=="lv" or kind=="transformer_lv" else "_"+tier
    equipment[pos] = f"lineworks:{kind}{suffix}[facing={facing}]"
    return pos


def bench(x, z, source, tier, rate, amps, paired=False):
    pos = x,74,z
    box(x,72,z,x,73,z,steel)
    put(x,73,z,lamp)
    kind = "source" if source else "load"
    equipment[pos] = (f'lineworks:programmable_{kind}'
                      f'{{Voltage:"{tier}",Rate:{rate},Amps:{amps},Pattern:"constant",Signal:"ignore"}}')
    contacts = []
    faces = [(0,-1,"south"), (0,1,"north")] if paired else (
        [(1,0,"west")] if source else [(-1,0,"east")])
    for dx,dz,facing in faces:
        contact = device(x+dx,z+dz,"terminal",tier,facing=facing)
        modes.append(f"lineworks mode {coords(contact)} " + ("from_machine" if source else "to_machine"))
        contacts.append(contact)
    return contacts if paired else contacts[0]


def flooring():
    # The original platform ends at z=-6.
    box(52,71,-46,115,71,-13,steel)
    box(53,71,-45,114,71,-14,white)
    for x in range(53,115,5):
        box(x,69,-45,x,70,-14,beam)
    for z in (-46,-13):
        box(52,70,z,115,70,z,teal)
        box(52,72,z,115,72,z,"iron_bars")
        for x in range(53,115,5):
            put(x,72,z,beam)
            put(x,73,z,"lantern")
    for x in (52,115):
        box(x,70,-46,x,70,-13,teal)
        box(x,72,-46,x,72,-13,"iron_bars")
    box(78,71,-13,84,71,-7,steel)
    box(79,72,-13,83,73,-13,None)
    for x in (78,84):
        box(x,72,-13,x,72,-7,"iron_bars")
    for x in (79,83):
        box(x,71,-17,x,71,-7,teal)
    for z in (-16,-27,-37):
        box(53,71,z-1,114,71,z+1,steel)
        for x in range(55,114,4):
            put(x,71,z,lamp)
    for z,color in ((-21,teal),(-33,yellow),(-41,"cyan_concrete")):
        box(55,71,z,112,71,z,color)
    panel(81.5,74.3,-13.5,"08   /   ПОЛИГОН   •   100 000 FE/т",
          "Слева — 512 В. Справа — понижение до 128 В.",
          "Дальше — две параллельные линии на 2048 В.",yaw=0)


def high_voltage():
    # Two contacts on each programmable machine share a single FE budget.
    sources = bench(56,-37,True,"hv",105000,70,True)
    loads = bench(111,-37,False,"hv",100000,70,True)
    left = device(62,-37,"junction_box","hv")
    right = device(105,-37,"junction_box","hv")
    for i,z in enumerate((-41,-33)):
        switch = device(73,z,"disconnect","hv")
        breaker = device(93,z,"breaker","hv")
        for x in (81,86):
            box(x,72,z,x,77,z,steel)
            put(x,75,z,copper)
            put(x,77,z,teal)
        towers = [(x,78,z) for x in (81,86)]
        for p in towers:
            equipment[p] = "lineworks:traverse[facing=north]"
        path = [sources[i],left,switch,*towers,breaker,right,loads[i]]
        for a,b in zip(path,path[1:]):
            route(a,b,"hv")
    panel(56.5,75.7,-35.25,"ВН   /   ИСТОЧНИК","105 000 FE/т с запасом на потери.",
          "Две клеммы делят мощность одного блока.",yaw=0)
    panel(111.5,75.7,-35.25,"ВН   /   НАГРУЗКА","Запрос 100 000 FE/т. ПКМ для измерения.",
          "После отключения ещё работает буфер.",yaw=0,color="#7de8dc")
    panel(73.5,75.55,-32.0,"1   /   СНИМИ РЕЗЕРВ","Разомкни жёлтую линию пустой рукой.",
          "Ток в голубой линии вырастет выше 40 А.",yaw=0,color="#ffdc68")
    panel(93.5,75.55,-40.0,"2   /   ЗАЩИТА","При 61 А сработает защита.",
          "Shift + ПКМ по автомату. Выбери 35 А для теста.",yaw=0,color="#85efff")
    panel(81.5,74.55,-30.5,"2048 В   /   ДВА ПУТИ","100 000 FE/т требуют больше 40 А.",
          "Сравни нагрев одной и двух линий.",yaw=0,color="#e1c4ff")


def medium_voltage():
    line = [bench(56,-21,True,"mv",3500,10),device(62,-21,"breaker","mv"),
            device(67,-21,"disconnect","mv"),device(72,-21,"junction_box","mv"),
            bench(77,-21,False,"mv",3000,10)]
    for a,b in zip(line,line[1:]):
        route(a,b,"mv")
    panel(67.5,75.5,-20.0,"СН   /   3000 FE/т","На меди это около 29 А. На СН около 7,3 А.",
          "ПКМ по нагрузке справа меняет спрос.",yaw=0,color="#74ebdd")
    up = bench(87,-21,True,"mv",1200,10)
    down = device(94,-21,"transformer_lv","lv")
    modes.append(f"lineworks step {coords(down)} down")
    route(up,down,"mv")
    for z in (-24,-18):
        breaker = device(100,z,"breaker","lv")
        route(down,breaker)
        route(breaker,bench(111,z,False,"lv",400,5))
        box(100,71,z,111,71,z,copper)
    panel(94.5,75.65,-20.0,"СН → НН   /   ДВА ЦЕХА","Два выхода по 400 FE/т.",
          "Один общий медный провод перегрузился бы.",yaw=0)


def install(command):
    for z,Z in ((-46,-27),(-26,-7)):
        reply = command(f"execute if blocks 52 66 {z} 115 85 {Z} 52 180 {z} all")
        if "Test passed" not in reply:
            raise RuntimeError(f"Site occupied or not loaded: {reply}")
    flooring()
    medium_voltage()
    high_voltage()
    from power_housing import housings
    housings(blocks, equipment)
    assert not blocks.keys() & equipment.keys()
    for i,cmd in enumerate(commands()):
        result = command(cmd)
        if not result.startswith(("Successfully","Changed")):
            raise RuntimeError((cmd,result))
        if i%20 == 0:
            time.sleep(.05)
    time.sleep(.5)
    for cmd in modes+links:
        result = command(cmd)
        print(cmd,result.strip())
        if cmd in links and "Span installed" not in result:
            raise RuntimeError(result)
    for cmd in panels:
        reply = command(cmd.replace("vs_factory","vs_range"))
        if "Summoned" not in reply:
            raise RuntimeError(reply)
    print(command("lineworks check"))


if __name__ == "__main__":
    from power_showcase import command
    install(command)
