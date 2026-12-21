"""One-shot heavy transmission playground south of the 300 m comparison rig."""
from power_housing import chassis
from power_distance import (base, equipment, labels, links, panel, route, put,
                            column, mast, fill, steel, beam, lamp, copper, v)

# power_distance describes the existing installation. Emit only the extension.
start = tuple(map(len, (base, equipment, labels, links)))
controls = []
# Deck and stairway. Leave the old 300 m deck intact except for the gate.
fill(150, 80, 155, 178, 80, 191, beam)
fill(150, 81, 155, 178, 81, 191, "smooth_stone")
for z in [155, 191]:
    fill(150, 82, z, 178, 82, z, "yellow_carpet")
for x in [150, 178]:
    fill(x, 82, 156, x, 82, 190, "iron_bars")
for dz in range(10):
    h = min(81, 75 + dz)
    fill(155, h, 146+dz, 159, h, 146+dz, steel)
    if dz < 6:
        fill(155, h+1, 146+dz, 159, h+1, 146+dz, "polished_deepslate_stairs[facing=south]")
base.insert(start[0], "fill 155 76 146 159 76 146 air replace iron_bars")
for z in [157, 165, 174, 181, 190]:
    for x in range(152, 177, 6):
        base.append(f"fill {x} 81 {z} {x} 81 {z} {lamp} replace smooth_stone")

# HV direct. EHV has a separate, rate-limited primary so the surge test
# cannot pull 500 kFE/t through the ordinary HV supply.
fill(113, 76, 137, 115, 77, 139, steel)
primary = mast(114, 98, 138, floor=77)
secondary = mast(150, 94, 47, "ehv", floor=71, axis=0)
turn = mast(150, 98, 105, "ehv", floor=71, axis=0)
limiter = column(152, 176, "winding", "station_input_hv", 84)
limited = column(153, 176, "bus", "station_output_hv{LineLimit:56000}", 84)
for y, z, floor in [(79, 36, 71), (88, 172, 82)]:
    fill(150, floor+1, z, 150, y-3, z, v+"hv_lattice")
    for p, material in chassis(150, y, z):
        put(*p, material)
upstream_hv = put(150, 79, 36, v+"transformer_hv[step_up=true]")
downstream_hv = put(150, 88, 172, v+"transformer_hv[step_up=false]")
route("hv", (148, 74, 40), mast(154, 79, 38, floor=71), upstream_hv)
route("ehv", upstream_hv, secondary, turn, downstream_hv)
route("hv", downstream_hv, mast(156, 87, 166, floor=81, axis=0), limiter)
for p, material in chassis(160, 84, 176):
    put(*p, material)
transformer = put(160, 84, 176, v+"transformer_hv[step_up=true]")
route("hv", limited, transformer)

def tower(x, z, tier):
    return mast(x, 84, z, tier, floor=76)

for x in [273, 371]:
    fill(x-1, 75, 159, x+1, 75, 189, beam)
    fill(x-1, 76, 159, x+1, 76, 189, steel)
    for z in [159, 173, 189]:
        fill(x, 77, z, x, 77, z, lamp)

for z, tier, color, carpet, name in [(160, "hv", "#D6B0FF", "purple", "ВН  •  2048 В"),
                                     (176, "ehv", "#FFD66B", "yellow", "СВН  •  8192 В")]:
    inlet = column(169, z, "winding", "station_input_"+tier, 84)
    outlet = column(170, z, "bus", "station_output_"+tier+"{LineLimit:52000}", 84)
    if tier == "hv":
        # Replace the 300 m rig's straight traverse with an HV distribution box.
        base.extend(["setblock 147 85 106 air", "setblock 147 84 106 lineworks:hv_bus"])
        for x in range(146,149):
            base.append(f"setblock {x} 83 106 polished_blackstone")
        junction = put(147,85,106,v+"junction_box_hv")
        route("hv", (147,88,63), junction, (155,78,129))
        for k in (160,164):
            upstream = column(152,k,"winding","station_input_hv",84)
            local = column(153,k,"bus","station_output_hv{LineLimit:32000}",84)
            if k == 160:
                route(tier, (114,90,55), primary, upstream)
            else:
                fill(144,75,154,146,76,156,steel)
                route(tier, junction, mast(145,92,155,floor=76), upstream)
            route(tier,local,inlet)
    else:
        route(tier, transformer, inlet)
    switch = column(175, z, "drive", "disconnect_"+tier, 84)
    for dz in [-1, 1]:
        put(175, 82, z+dz, beam)
        put(175, 83, z+dz, v+"hv_bushing")
    path = [outlet, switch]
    # Two 201-block runs and a 12-block return bend.
    for x, dz in [(273, 0), (371, 0), (371, 12), (273, 12)]:
        path.append(tower(x, z+dz, tier))
    for p, material in chassis(169, 84, z+12):
        put(*p, material)
    put(169, 84, z+12, v+'programmable_load{Voltage:"'+tier+'",Rate:52000,Amps:80,Pattern:"constant",Signal:"ignore"}')
    path.append(put(170,84,z+12,v+"terminal_"+tier+"[facing=west]"))
    links.append(f"lineworks mode 170 84 {z+12} to_machine")
    assert sum(sum(abs(i-j) for i,j in zip(a,b)) for a,b in zip(path,path[1:])) == 414
    route(tier, *path)
    fill(166,82,z+2,177,82,z+2,carpet+"_carpet")
    fill(171,82,z+11,177,82,z+11,carpet+"_carpet")
    panel(175.5, 86, z+.5, name+"  /  414 м", color, 1.5)
    panel(175.5, 85.4, z+.5, "СТАРТ   •   Shift + ПКМ  →  КПД", "#B3DFFF")
    panel(169.5, 86, z+12.5, "ФИНИШ   /   "+name, color, 1.35)

panel(161, 87, 168, "ПОТЕРИ   /   2 × 414 М", "#86F2EA", 2)
panel(161, 86.1, 168, "Выбери отправку в FE/t   •   дай буферам зарядиться", "#BCE7FF", 1.05)
panel(161, 85.55, 168, "500к СВН • открой рубильник на 15 с, затем замкни.", "#FFDC86", 1.0)
for x, rate, color in [(155,4000,"#80EEDF"), (159,24000,"#B4DCFF"),
                       (163,52000,"#D6B0FF"), (167,500000,"#FFBC6C")]:
    normal = min(rate,52000)
    def change(a,b,key,value):
        return f"data merge block {a} 84 {b} {{{key}:{value}}}"
    actions = [change(170,160,'LineLimit',normal),change(169,172,'Rate',normal),
               change(170,176,'LineLimit',rate),change(169,188,'Rate',rate)]
    for j, action in enumerate(actions):
        kind = 'chain_command_block' if j else 'command_block'
        controls.append(f'setblock {x} {82-j} 168 {kind}[facing=down]{{Command:"{action}",auto:{int(j>0)}b,TrackOutput:0b}}')
    controls.append(f'setblock {x} 83 168 stone_button[face=floor] keep')
    panel(x+.5,84,168.5, f"{rate//1000}к"+(" СВН" if rate>52000 else ""), color, 1.35)

build, units, signs, connect = [a[n:] for a,n in zip((base,equipment,labels,links),start)]
signs = [s.replace("distance_demo","heavy_demo").replace('billboard:"vertical"', 'billboard:"vertical",alignment:"center"') for s in signs]
