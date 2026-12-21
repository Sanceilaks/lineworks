"""Generate one-shot construction functions for the clear site south of Zarya."""
from pathlib import Path
import json
from power_housing import chassis

base = []
equipment = []
labels = []
links = []
v = "lineworks:"
steel = "polished_deepslate"
beam = "polished_blackstone"
copper = "waxed_cut_copper"
lamp = "sea_lantern"


def coords(p):
    return " ".join(map(str, p))


def fill(x, y, z, a, b, c, material):
    base.append(f"fill {x} {y} {z} {a} {b} {c} {material} keep")


def put(x, y, z, block):
    equipment.append(f"setblock {x} {y} {z} {block} keep")
    return x, y, z


def panel(x, y, z, text, color, size=1.0):
    line = json.dumps({"text": text, "color": color, "bold": True}, ensure_ascii=False)
    labels.append(f"""summon text_display {x} {y} {z} {{Tags:["distance_demo"],text:'{line}',line_width:450,billboard:"vertical",view_range:0.6f,background:-535556060,brightness:{{sky:15,block:15}},transformation:{{scale:[{size}f,{size}f,{size}f],translation:[0f,0f,0f],left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f]}}}}""")


def route(tier, *points):
    for a, b in zip(points, points[1:]):
        links.append(f"lineworks link {coords(a)} {coords(b)} {tier}")


def column(x, z, module, head, y=78):
    put(x, y-2, z, beam)
    put(x, y-1, z, v+"hv_"+module)
    return put(x, y, z, v+head)


def mast(x, y, z, tier="hv", floor=70, axis=1):
    for h in range(floor+1, y):
        put(x, h, z, v+"hv_lattice")
    for dx in (-1, 1):
        put(x+dx*(1-axis), y-1, z+dx*axis, v+"hv_bushing")
    return put(x, y, z, v+("traverse" if tier == "hv" else "traverse_ehv"))


def platform(x, a):
    fill(x, 74, 113, a, 74, 145, beam)
    fill(x, 75, 113, a, 75, 145, "smooth_stone")
    for z in [112, 146]:
        fill(x, 75, z, a, 75, z, copper)
        fill(x, 76, z, a, 76, z, "iron_bars")
    for k in range(x, a, 5):
        for z in [114, 125, 135, 144]:
            base.append(f"setblock {k} 75 {z} {lamp}")


platform(152, 180)
platform(465, 478)
# Access stairs from the existing reactor apron.
for dz in range(4):
    fill(156, 71+dz, 108+dz, 160, 71+dz, 108+dz, steel)
    fill(156, 72+dz, 108+dz, 160, 72+dz, 108+dz, "polished_deepslate_stairs[facing=south]")
base.append("fill 156 76 112 160 76 112 air replace iron_bars")
# The shared HV manifold is fed from the free pin of the reactor's south terminal.
bus = column(155, 129, "bus", "junction_box_hv")
for dx in [-1, 1]:
    column_x = 155 + dx
    put(column_x, 76, 129, beam)
    put(column_x, 77, 129, v+"hv_bushing")
route("hv", (147, 74, 41), mast(147, 88, 63, floor=71, axis=0), mast(147, 85, 106, floor=71, axis=0), bus)
panel(166, 82, 129, "ПОЛИГОН   /   300 м   ×   3 800 FE/t", "#FFDC89", 2)
panel(166, 81, 129, "Shift + ПКМ по рубильнику   •   сравни КПД сети", "#9CE8FF", 1.15)
for z, tier, title, tint, stripe in [
    (118, "mv", "01   СН   /   512 В", "#7DE8DA", "cyan_concrete"),
    (129, "hv", "02   ВН   /   2 048 В", "#CEACFF", "purple_concrete"),
    (140, "ehv", "03   СВН   /   8 192 В", "#FFCC67", "yellow_concrete"),
]:
    for x, a in [(163, 180), (465, 478)]:
        fill(x, 76, z+2, a, 76, z+2, stripe.replace("_concrete", "_carpet"))
    inlet = column(169, z, "winding", "station_input_"+("ehv" if tier == "ehv" else "hv"))
    outlet = column(170, z, "bus", "station_output_"+tier+"{LineLimit:3800}")
    if tier == "ehv":
        for p, material in chassis(162, 78, z):
            put(*p, material)
        up = put(162, 78, z, v+"transformer_hv[step_up=true]")
        route("hv", bus, up)
        route("ehv", up, inlet)
    else:
        route("hv", bus, inlet)
    switch = column(175, z, "drive", "disconnect_"+tier)
    if tier != "mv":
        for dz in [-1, 1]:
            put(175, 76, z+dz, beam)
            put(175, 77, z+dz, v+"hv_bushing")
    panel(175.5, 80, z+.5, title, tint, 1.35)
    panel(175.5, 79.45, z+.5, "ПКМ   /   разомкнуть линию", "#D0DFEE")
    points = [outlet, switch]
    for x in range(234, 470, 59):
        if tier == "mv" and x == 411:
            # Short final bay keeps the sag above an existing copper roof.
            fill(399, 70, 117, 401, 70, 119, steel)
            for h in range(71, 78):
                put(400, h, z, v+"hv_lattice")
            points.append(put(400, 78, z, v+"suspension_insulator"))
        if tier == "mv":
            for y in range(71, 78):
                put(x, y, z, v+"hv_lattice")
            points.append(put(x, 78, z, v+"suspension_insulator"))
        else:
            points.append(mast(x, 78, z, tier))
    for p, material in chassis(471, 78, z):
        put(*p, material)
    points.append(put(470, 78, z, v+"terminal_"+tier+"[facing=east]"))
    put(471, 78, z, v+"programmable_load{Voltage:\""+tier+"\",Rate:3800,Amps:10,Pattern:\"constant\",Signal:\"ignore\"}")
    links.append(f"lineworks mode 470 78 {z} to_machine")
    route(tier, *points)
    panel(471, 80, z+.5, title, tint, 1.3)

for x in range(234, 470, 59):
    fill(x-1, 69, 116, x+1, 69, 142, beam)
    fill(x-1, 70, 116, x+1, 70, 142, steel)
    for z in (116, 124, 134, 142):
        fill(x, 71, z, x, 71, z, lamp)
    panel(x, 74, 124, f"{x-170} м", "#CEE5F7", 1.4)

if __name__ == "__main__":
    pack = Path("run/world/datapacks/lineworks_distance")
    directory = pack / "data/lineworks_distance/function"
    directory.mkdir(parents=True, exist_ok=True)
    (pack / "pack.mcmeta").write_text(json.dumps({"pack":{"pack_format":48,"description":"Zarya / line losses"}}))
    for name, commands in [("build",base+equipment+labels),("connect",links)]:
        (directory/(name+".mcfunction")).write_text("\n".join(commands)+"\n")
