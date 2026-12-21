"""Генерация моделей электросети. Требуется Pillow."""
import json
from pathlib import Path
from random import Random
from PIL import Image, ImageDraw

root = Path(__file__).resolve().parents[1] / "src/main/resources/assets/lineworks"
prefix = "lineworks:block/"
palette = {
    "iron": "263042 415064 596b7a 748591 8799a0 a7b7b8 ced6c7",
    "dark": "10101b 1a1d2a 242937 2c3442 384352 4a5666 66778a",
    "bolt": "354053 54657a 8295a0 a4b7ba c7d3cb dfe5d5 fffbe4",
    "copper": "532632 86372b b45230 d87238 ec9352 ffb974 ffe0a3",
    "brass": "543129 885025 b17530 d69a41 e9b75a f4d888 fff0b5",
    "china": "706563 988877 bfb19b ddd2b9 ede5cc f9f2db fffff7",
    "glass": "123643 155463 20777c 359793 60c5b2 9ee8cf e3ffed",
    "red": "471c28 792330 a82e2d cf4130 e76039 ff8b53 ffc988",
    "green": "153039 285741 409b56 6dd764 9bee76 ccff9d f6ffcb",
    "enamel": "102530 1a3942 20474e 285960 326e70 4a8983 85b5a2",
}

# Для каждой пропорции грани есть своя рамка. Так фаска остаётся узкой
# и на длинной балке, и на торце винта. Координаты даны в пикселях атласа.
tiles = ((0, 4), (4, 8), (12, 16), (28, 32))


def finish(material, colors):
    image = Image.new("RGB", (64, 64), colors[2])
    rng = Random(material)
    for u, w in tiles:
        for v, h in tiles:
            draw = ImageDraw.Draw(image)
            draw.rectangle((u, v, u+w-1, v+h-1), colors[0])
            for y in range(h-1):
                # Блик на полированной арматуре, более матовая краска на корпусах.
                level = 3
                if material not in ("dark", "iron", "enamel"):
                    level = 5 if y == h//3 else 4 if y < h//2 else 3 if y < h*.75 else 2
                for x in range(w-1):
                    if x == 0 or rng.randrange(5) == 0:
                        tone = rng.choice((0, 0, 0, -1, 1))
                    shade = level + tone
                    if x == w-2 or y == h-2:
                        shade = 1 if min(w, h) > 4 else 2
                    if x == 0 or y == 0:
                        shade = 6 if x < w//3 or y == 1 else 5
                    image.putpixel((u+x, v+y), colors[shade])
            if material == "glass" and w >= 8:
                draw.line((u+2, v+1, u+2, v+h//2), colors[6])
            if material == "enamel" and min(w, h) >= 16:
                for x, y in ((u+2, v+2), (u+w-5, v+h-4)):
                    draw.line((x, y, x+1, y), "#978470")
                    draw.point((x, y+1), colors[5])
    return image


for material, colors in palette.items():
    ramp = [tuple(bytes.fromhex(c)) for c in colors.split()]
    finish(material, ramp).save(root / f"textures/block/grid_{material}.png")


def instrument(name, background):
    image = Image.new("RGB", (16, 16), "#151a24")
    d = ImageDraw.Draw(image)
    d.rounded_rectangle((1, 1, 14, 14), 2, background, "#88704b")
    if name == "meter":
        d.rectangle((3, 3, 12, 6), "#fff1cb")
        for x, y in ((3, 6), (5, 5), (7, 4), (9, 4), (11, 5)):
            d.line((x, y, x, y+1), "#362d33" if x < 10 else "#ca3922")
        d.line((8, 11, 10, 6), "#b52b1c")
        d.rectangle((7, 10, 9, 12), "#343039")
        d.point((8, 11), "#a47739")
    elif name == "warning":
        d.polygon(((7, 3), (11, 3), (8, 7), (11, 7), (5, 13), (7, 9), (4, 9)), "#302333")
    elif name == "coil":
        for y in range(0, 16, 4):
            for i, color in enumerate(("#983c28", "#f8944a", "#cd5f2e")):
                d.line((0, y+i, 15, y+i), color)
            d.line((3, y+1, 5, y+1), "#ffe39f")
            d.line((12, y+2, 15, y+2), "#873124")
            d.line((0, y+3, 15, y+3), "#48202a")
    elif name == "grille":
        for y in (3, 6, 9, 12):
            d.line((3, y-1, 12, y-1), "#65918a")
            d.line((3, y, 12, y), "#10141f", 2)
    image.save(root / f"textures/block/grid_{name}.png")


instrument("warning", "#eeb24c")
instrument("meter", "#e3ce9d")
instrument("coil", "#77302a")
instrument("grille", "#29494c")


terminal_modes = ("off", "from_machine", "to_machine", "both")


def indicator(mode):
    image = Image.new("RGB", (16, 16), "#10141e")
    d = ImageDraw.Draw(image)
    d.rounded_rectangle((0, 0, 15, 15), 2, "#192433", "#66778a")

    def arrow(x, outward, color, highlight):
        for row, width in enumerate((1, 3, 5, 7, 7, 3, 3, 3, 3, 3, 3, 3)):
            y = 2 + row if outward else 13 - row
            d.line((x-width//2, y, x+width//2, y), color)
            d.point((x-width//2, y), highlight)

    if mode == "off":
        for y in range(3, 13):
            for x in (y, 15-y):
                d.line((x-1, y, x+1, y), "#a5adb6")
    if mode in ("from_machine", "both"):
        arrow(4 if mode == "both" else 7, True, "#ffac12", "#fff3a1")
    if mode in ("to_machine", "both"):
        arrow(11 if mode == "both" else 8, False, "#22ccff", "#c1faff")
    image.save(root / f"textures/block/grid_terminal_{mode}.png")


def transformer_indicator(step_up):
    """Стрелка на щитке трансформатора. Вверх — повышение, вниз — понижение."""
    image = Image.new("RGB", (16, 16), "#10141e")
    d = ImageDraw.Draw(image)
    d.rounded_rectangle((0, 0, 15, 15), 2, "#192433", "#66778a")
    color, highlight = ("#ffac12", "#fff3a1") if step_up else ("#22ccff", "#c1faff")

    def arrow(x, outward):
        for row, width in enumerate((1, 3, 5, 7, 7, 3, 3, 3, 3, 3, 3, 3)):
            y = 2 + row if outward else 13 - row
            d.line((x-width//2, y, x+width//2, y), color)
            d.point((x-width//2, y), highlight)

    arrow(8, step_up)
    image.save(root / f"textures/block/grid_transformer_{'up' if step_up else 'down'}.png")


transformer_indicator(True)
transformer_indicator(False)


def write(path, data):
    target = root / (path + ".json")
    target.parent.mkdir(parents=True, exist_ok=True)
    text = json.dumps(data, indent=2) + "\n"
    if not target.exists() or target.read_text() != text:
        target.write_text(text)
    assert json.loads(target.read_text()) == data


parts = []


def tile(size):
    return min(tiles, key=lambda region: abs(region[1] - 2*size))


def box(m, x, y, z, a, b, c, **decals):
    assert -16 <= x < a <= 32 and 0 <= y < b <= 24 and -4 <= z < c <= 16
    faces = {}
    for sides, width, height in (("north south", a-x, b-y), ("east west", c-z, b-y),
                                 ("up down", a-x, c-z)):
        u, w = tile(width)
        v, h = tile(height)
        for side in sides.split():
            uv = [0, 0, 16, 16] if side in decals else [u/4, v/4, (u+w)/4, (v+h)/4]
            faces[side] = {"texture": "#" + decals.get(side, m), "uv": uv}
    parts.append({"from": [x, y, z], "to": [a, b, c], "faces": faces})


def post(m, x, z, r, low, high):
    box(m, x-r, low, z-r, x+r, high, z+r)


def model_data(elements):
    textures = {f["texture"][1:]: prefix + "grid_" + f["texture"][1:]
                for p in elements for f in p["faces"].values()}
    return {"parent": "minecraft:block/block",
            "textures": dict(textures, particle=prefix+"grid_iron"), "elements": elements}


moving = {}


def rotor(name):
    moving[name] = parts.copy()
    write("models/block/moving/" + name, model_data(parts))
    parts.clear()


def save(name, opened=False):
    model = name + ("_open" if opened else "")
    data = model_data(parts)
    if name == "terminal":
        data["textures"]["indicator"] = prefix+"grid_terminal_off"
    if name.startswith("transformer"):
        data["textures"]["indicator"] = prefix+"grid_transformer_up"
    write("models/block/" + model, data)
    if name.startswith("transformer"):
        write("models/block/" + name + "_down", {
            "parent": prefix + name,
            "textures": {"indicator": prefix+"grid_transformer_down"}
        })
    if not opened and not name.endswith("_hv"):
        extra = moving.get("fan" if name.startswith("transformer") else name)
        item = model_data(parts + extra) if extra else {"parent": prefix + name}
        if extra and name.startswith("transformer"):
            item["textures"]["indicator"] = prefix+"grid_transformer_up"
        write("models/item/" + name, item)
    parts.clear()
    if opened or name.endswith("_hv"):
        return
    variants = {}
    for i, direction in enumerate("north east south west up down".split()):
        rotation = {"y": i*90} if i < 4 else {}
        if i >= 4 and name == "terminal":
            rotation = {"x": 270 if direction == "up" else 90}
        if name == "terminal":
            for mode in terminal_modes:
                model = "terminal" if mode == "off" else "terminal_" + mode
                variants[f"facing={direction},mode={mode}"] = dict(rotation, model=prefix+model)
            continue
        for state in (["false", "true"] if name in ("breaker", "disconnect") else [""]):
            key = "facing=" + direction + (",open="+state if state else "")
            variants[key] = dict(rotation, model=prefix+name+("_open" if state == "true" else ""))
    if name in ("traverse", "transformer_mv"):
        variants = {key + ",mast=0": value for key, value in variants.items()}
        for mast in range(1, 5):
            variants[f"mast={mast}"] = {"model": prefix+name+"_hv", "y": (mast-1)*90}
    if name.startswith("transformer"):
        expanded = {}
        for key, value in variants.items():
            for step_up, suffix in (("true", ""), ("false", "_down")):
                expanded[key + ",step_up=" + step_up] = dict(value, model=value["model"] + suffix)
        variants = expanded
    write("blockstates/" + name, {"variants": variants})


def screw(x, y, z, size=.5):
    box("bolt", x-size, y-size, z-.375, x+size, y+size, z)
    box("dark", x-size*.7, y-.125, z-.4375, x+size*.7, y+.125, z-.375)


def skirt(material, x, z, r, y):
    post(material, x, z, r, y, y+.625)
    post(material, x, z, r-.5, y+.625, y+1)


# Машина примыкает к плоскости z=0, гнёзда выходят в сторону +Z.
box("dark", 3, 3, 0, 13, 13, 1)
box("enamel", 3.5, 3.5, 1, 12.5, 12.5, 2)
for x in (4.5, 11.5):
    for y in (4.5, 11.5):
        box("bolt", x-.5, y-.5, 2, x+.5, y+.5, 2.5)
box("brass", 5, 5, 2, 11, 11, 2.75)
box("china", 6, 6, 2.75, 10, 10, 6.5)
for z, r in ((3, 3.25), (5, 2.875)):
    box("china", 8-r, 8-r, z, 8+r, 8+r, z+.75)
    box("china", 5.5, 5.5, z+.75, 10.5, 10.5, z+1.125)
box("brass", 5.5, 5.5, 6.5, 10.5, 10.5, 7)
box("brass", 3.75, 3.75, 7, 12.25, 12.25, 7.5)
box("enamel", 4, 4, 7.5, 12, 12, 12)
for x in (6, 10):
    box("china", x-1.625, 8.625, 12, x+1.625, 11.875, 12.5)
    box("copper", x-1.375, 8.875, 12.5, x+1.375, 11.625, 13.75)
    box("brass", x-1.5, 8.75, 13.75, x+1.5, 11.75, 14)
    box("dark", x-.875, 9.375, 14, x+.875, 11.125, 14.125)
box("brass", 5, 4, 12, 11, 8.5, 12.25, south="indicator")
# На торце стрелка указывает вверх к гнёздам, на боках — вдоль оси клеммы.
for face, rotation, bounds in (
    ("up", 180, (5.75, 12, 7.5, 10.25, 12.25, 12)),
    ("down", 0, (5.75, 3.75, 7.5, 10.25, 4, 12)),
    ("east", 270, (12, 5.75, 7.5, 12.25, 10.25, 12)),
    ("west", 90, (3.75, 5.75, 7.5, 4, 10.25, 12)),
):
    box("brass", *bounds, **{face: "indicator"})
    parts[-1]["faces"][face]["rotation"] = rotation
for mode in terminal_modes:
    indicator(mode)
    if mode != "off":
        write("models/block/terminal_" + mode, {"parent": prefix+"terminal",
              "textures": {"indicator": prefix+"grid_terminal_"+mode}})
save("terminal")

for hanging in (False, True):
    post("dark", 8, 8, 4, *((15, 16) if hanging else (0, 1)))
    post("iron", 8, 8, 3, *((14, 15) if hanging else (1, 2)))
    post("brass", 8, 8, 2.5, *((13, 14) if hanging else (2, 3)))
    post("enamel" if hanging else "china", 8, 8, 1.625, *((4, 13) if hanging else (3, 11)))
    for y in ([5, 7, 9, 11] if hanging else [3.5, 6, 8.5]):
        skirt("glass" if hanging else "china", 8, 8, 3.75 if hanging else 4.5-(y-3.5)/4, y)
    low = 1 if hanging else 11
    post("copper", 8, 8, 2.5, low+.5, low+2.5)
    post("brass", 8, 8, 3, low, low+.5)
    post("bolt", 8, 8, 3, low+2.5, low+3)
    for x in (6, 10):
        post("dark", x, 8, .375, low+3, low+3.5)
        box("brass", x-.375, low+.625, 5, x+.375, low+2.375, 11)
    save("suspension_insulator" if hanging else "insulator")

post("dark", 8, 8, 5, 0, 2)
post("enamel", 8, 8, 2, 3.5, 12.5)
for x in (6, 10):
    for z in (6, 10):
        post("iron", x, z, .5, 3.25, 12.75)
for y in (2, 12.5):
    post("dark", 8, 8, 3, y, y+1.5)
    post("brass", 8, 8, 3.125, y+.5, y+1)
post("copper", 8, 8, 2.75, 7, 9)
box("brass", 6.5, 6.5, 4.75, 9.5, 9.5, 5.25, north="warning")
post("iron", 8, 8, 4, 14, 16)
for x in (4, 11):
    for z in (4, 11):
        post("bolt", x+.5, z+.5, .375, 2, 3)
save("terminal_stand")

def phases(z, base):
    for x in (3, 8, 13):
        post("brass", x, z, 2, base, base+.75)
        post("china", x, z, 1.4, base+.75, 11.75)
        for y in range(base+1, 11, 2):
            skirt("glass", x, z, 2.25, y)
        post("dark", x, z, 1, 11.75, 12.5)
        post("copper", x, z, 2.1, 12.5, 15)
        for dz in (-2, 1):
            box("dark", x-2.25, 15, z+dz, x+2.25, 15.6, z+dz+1)
            box("brass", x-2.25, 11.75, z+dz, x+2.25, 12.5, z+dz+1)
            for dx in (-1.5, 1.5):
                post("bolt", x+dx, z+dz+.5, .375, 15.6, 16)


def heavy_head(z):
    # Двутавр и три независимых фарфоровых ввода с обжимными башмаками.
    for y in (9, 11):
        box("iron", -4, y, z-3.5, 20, y+1, z+3.5)
    box("dark", -3.5, 10, z-1, 19.5, 11, z+1)
    for x in (-3, 3, 12, 18):
        box("brass", x, 9.875, z-3, x+1, 11.125, z+3)
    for x in (0, 8, 16):
        screw(x, 10.5, z-1, .4375)
    for x in (0, 8, 16):
        post("brass", x, z, 3, 12, 12.75)
        post("china", x, z, 1.75, 12.75, 18)
        for y in (13, 14.75, 16.5):
            post("enamel", x, z, 3, y, y+.375)
            skirt("glass", x, z, 3.5, y+.375)
        post("dark", x, z, 3, 18, 18.75)
        post("copper", x, z, 2.75, 18.75, 23)
        post("iron", x, z, 3, 23, 23.5)
        for dx in (-2.25, 2.25):
            post("bolt", x+dx, z, .5, 23.5, 24)
            box("brass", x+dx-.375, 19, z-3, x+dx+.375, 22.75, z+3)


post("dark", 8, 8, 3, 0, 1)
post("enamel", 8, 8, 2, 1, 3)
post("brass", 8, 8, 2.5, 1.25, 2)
for y in (3, 5):
    box("iron", 0, y, 4, 16, y+1, 12)
box("dark", 0, 4, 6, 16, 5, 10)
for x in (1, 5, 10, 14):
    for z in (5.5, 10):
        box("brass", x, 4, z, x+1, 5, z+.5)
for x in (3, 8, 13):
    screw(x, 4.5, 6, .4375)
phases(8, 6)
save("traverse")
post("dark", 8, 8, 5, 0, 1)
post("enamel", 8, 8, 3, 1, 9)
box("iron", 6.5, 3.5, 4.75, 9.5, 6.5, 5, north="warning")
for y in (2, 7):
    post("brass", 8, 8, 3.5, y, y+.75)
for x in (1, 11):
    box("dark", x, 7.75, 6, x+4, 9, 10)
heavy_head(8)
save("traverse_hv")

# Ось X проходит через (8, 5, 2). В закрытом положении ножи входят
# между латунными губками. При повороте на -65° ручка выходит к игроку.
for x in (5, 11):
    box("copper", x-.625, 4.5, 1.5, x+.625, 11.5, 2.5)
    box("brass", x-.75, 9.5, 1, x+.75, 11, 1.5)
box("dark", 3.5, 9.5, .25, 12.5, 11, 1)
box("red", 4.5, 9.25, 0, 11.5, 11.25, 1.25)
for x in (3.75, 11.5):
    box("brass", x, 9.375, .125, x+.75, 11.125, 1.125)
rotor("disconnect")

# Нейтральное положение автомата вдоль -Z, ось X через (8, 8, 3).
box("iron", 5.75, 7.375, .25, 10.25, 8.625, 3)
box("brass", 5.25, 7, 0, 10.75, 9, .75)
box("red", 4.5, 6.875, -1, 11.5, 9.125, .5)
for x in (4, 11.5):
    box("dark", x, 6.75, -1.125, x+.5, 9.25, .625)
box("china", 6.25, 7.75, -1.125, 9.75, 8.25, -1)
rotor("breaker")

# Четыре лопасти со смещённой кромкой. Радиус меньше 3, чтобы при
# любом угле поворота вокруг Z через (8, 5, 1) не задевать кожух.
for material, x, y, a, b, depth in (("iron", -.625, 1, .625, 2.25, .125),
                                    ("bolt", -.375, 2.25, 1.25, 2.625, .25)):
    for _ in range(4):
        box(material, 8+x, 5+y, 1-depth, 8+a, 5+b, 1+depth)
        x, y, a, b = -b, x, -y, a
box("brass", 7, 4, .5, 9, 6, 1.5)
screw(8, 5, .5)
rotor("fan")


def cabinet(name, opened):
    box("dark", 1, 0, 5, 15, 13.75, 13)
    box("enamel", 1.5, 1, 4, 14.5, 14, 13.5, south="grille")
    for x in (1, 13):
        box("iron", x, 1.125, 4.5, x+2, 13.875, 5)
        for y in (2, 12.75):
            screw(x+1.375 if x == 1 else x+.625, y, 4)
    box("iron", 1, 14, 4.5, 15, 14.75, 13.5)
    box("brass", 2, .5, 4, 14, 1, 5)
    if name == "junction_box":
        for x in (2.75, 6.25, 9.75, 13.25):
            post("china", x, 9, 1.5, 14.75, 15.125)
            post("copper", x, 9, 1.125, 15.125, 15.75)
            post("brass", x, 9, 1.25, 15.75, 15.9375)
            post("dark", x, 9, .75, 15.9375, 16)
        return
    for x in (4, 12):
        post("china", x, 9, 1.875, 14.75, 15.125)
        post("copper", x, 9, 1.375, 15.125, 15.875)
        post("brass", x, 9, 1.5, 15.875, 16)
    box("dark", 5.75, 1.5, 3.375, 10.25, 3, 4)
    box("red" if opened else "green", 6.25, 1.75, 3.125, 9.75, 2.75, 3.375)


for name in ("junction_box", "breaker", "disconnect"):
    for opened in ([False] if name == "junction_box" else [False, True]):
        cabinet(name, opened)
        if name == "junction_box":
            box("dark", 3.5, 2, 3, 12.5, 13, 4)
            box("iron", 4, 2.5, 2.75, 12, 12.5, 3)
            box("brass", 5.5, 7, 2.375, 10.5, 12, 2.75, north="warning")
            for y in (3.5, 5):
                box("dark", 5, y, 2.5, 11, y+1, 2.75)
                box("bolt", 5, y+.625, 2.25, 11, y+1, 2.5)
            for y in (4, 9):
                box("brass", 3, y, 2.25, 4.25, y+2.5, 3.75)
            box("dark", 11.5, 6, 2, 13, 9, 3.75)
            screw(12.25, 7.5, 2)
        elif name == "breaker":
            box("dark", 4, 4, 3.625, 12, 10, 4)
            box("brass", 6, 10, 3, 10, 14, 4, north="meter")
            for x in (4, 10.5):
                box("iron", x, 6.25, 2.5, x+1.5, 9.75, 3.625)
                screw(x+.75, 8, 2.5)
            for y in (5, 7.75, 10.5):
                box("china", 2.5, y, 3.625, 3.5, y+.5, 4)
        else:
            for x in (5, 11):
                box("dark", x-1.75, 3, 3.75, x+1.75, 13, 4)
                for y in (4, 10):
                    box("china", x-1.625, y-.5, 3, x+1.625, y+1.875, 3.75)
                    for dx in (-1.375, .75):
                        box("brass", x+dx, y+.125, 1.375, x+dx+.625, y+1.625, 3)
                box("iron", x-1.5, 4.75, 1.75, x+1.5, 5.25, 2.25)
            box("brass", 6.75, 6.5, 3.625, 9.25, 9, 4, north="warning")
        save(name, opened)

# Tier-specific states use the original facing and open/closed properties.
for tier in ("mv", "hv"):
    for device in ("terminal", "junction_box", "breaker", "disconnect"):
        states = json.loads((root / "blockstates" / (device+".json")).read_text())
        for variant in states["variants"].values():
            suffix = variant["model"].removeprefix(prefix+device)
            variant["model"] = prefix+device+"_"+tier+suffix
        write("blockstates/"+device+"_"+tier, states)


# Station heads are separate assemblies. Keep the physical contact centres and
# the lever/fan pivots shared with PowerCurve and MovingParts.
def head(name, motion=None, indicator=None, item=True):
    def data(geometry):
        d = model_data(geometry)
        if indicator:
            d["textures"]["indicator"] = prefix+"grid_"+indicator
        return d
    write("models/block/"+name, data(parts))
    if item:
        write("models/item/"+name, data(parts+moving[motion]) if motion else {"parent":prefix+name})
    parts.clear()


def plinth():
    box("dark", 0,0,0,16,1,16)
    box("iron", .4,1,.4,15.6,1.5,15.6)
    for x in (1,15):
        for z in (1,15):
            post("bolt",x,z,.48,1.5,1.92)


def ceramic(x,z,r,start,stop,material):
    post("brass",x,z,r,start,start+.65)
    post("china",x,z,r*.55,start+.65,stop)
    y=start+1
    while y+.72 < stop:
        post(material,x,z,r,y,y+.4)
        post(material,x,z,r*.78,y+.4,y+.72)
        y+=1.38


def switchyard(name,tier,opened):
    hv=tier=="hv"
    body="dark" if hv else "enamel"
    fin="china" if hv else "glass"
    plinth()
    if name=="junction_box":
        # Four individual ceramic columns on two exposed collector bars.
        for x in (1.25,14.75):
            for z in (3,13):
                post("iron",x,z,.57,1.5,8)
        for y in (3,5.75):
            for z in (3,13):
                box("copper",.5,y,z-.65,15.5,y+1,z+.65)
                for x in (2,7.5,13):
                    box("brass",x,y-.35,z-.9,x+1,y+1.35,z+.9)
        box(body,0,8,2,16,9,14)
        box("brass",5.5,2,.75,10.5,7.5,2.1,north="warning")
        for x in (2.75,6.25,9.75,13.25):
            ceramic(x,9,1.65,9,14.25,fin)
            post("copper",x,9,1.32,14.25,15.7)
            post("bolt",x,9,.9,15.7,16)
    else:
        breaker=name=="breaker"
        # Open contact rack, with a solid actuator behind the moving linkage.
        box(body,2,1.5,4,14,7.5,14,south="grille")
        box("iron",1,7.5,4,15,8.5,14)
        for x in (4,12):
            ceramic(x,9,2.65 if hv else 2.2,8.5,14,fin)
            post("copper",x,9,1.75,14,15.75)
            post("bolt",x,9,1.15,15.75,16)
            box("copper",x-.55,4,13.7,x+.55,9,15)
            for y in (3,5,6.875):
                box("iron",x-3,y,5,x-1,y+.5,13)
                box("iron",x+1,y,5,x+3,y+.5,13)
        box("dark",5,1.625,3.55,11,4,4.2)
        box("red" if opened else "green",6,2.25,3,10,3.25,3.55)
        if breaker:
            box("enamel",3,4,3.75,13,10,5)
            box("brass",5.5,10,2.7,10.5,14,4.25,north="meter")
            for x in (4.5,11.5):
                box("iron",x-.9,6.5,2.75,x+.9,9.5,3.8)
                screw(x,8,2.75)
        else:
            for x in (5,11):
                box("dark",x-1.6,3.5,3.75,x+1.6,12.25,5)
                for y in (5,10.4):
                    box("china",x-1.7,y-1,3,x+1.7,y+1,3.75)
                    for dx in (-1.25,1.25):
                        box("brass",x+dx-.4,y-.75,1.5,x+dx+.4,y+.75,3)
                screw(x,5,1.5)
    head(name+"_"+tier+("_open" if opened else ""), moving_key(name), item=not opened)


def moving_key(name):
    return name if name in moving else None


def inlet(tier):
    fin="china" if tier=="hv" else "glass"
    box("dark",2.5,2.5,0,13.5,13.5,1)
    for x in (4,12):
        for y in (4,12):
            box("bolt",x-.55,y-.55,1,x+.55,y+.55,1.75)
    box("copper",6,6,1,10,10,9)
    for z in (1.5,3.25,5,6.75):
        box(fin,4,4,z,12,12,z+.65)
        box(fin,5,5,z+.65,11,11,z+1)
    box("iron",3,3,8.5,13,13,9.25)
    box("enamel",3.25,3.25,9.25,12.75,12.75,11.75)
    for x in (6,10):
        box("brass",x-1.75,8.5,11.75,x+1.75,12,12.45)
        box("copper",x-1.45,8.8,12.45,x+1.45,11.7,13.8)
        box("bolt",x-.82,9.43,13.8,x+.82,11.07,14.125)
    box("dark",4.8,3.75,11.75,11.2,8.25,12.25,south="indicator")
    box("dark",5.5,12.75,8.6,10.5,13.1,12,up="indicator")
    parts[-1]["faces"]["up"]["rotation"]=180
    name="terminal_"+tier
    head(name,indicator="terminal_off")
    for mode in terminal_modes[1:]:
        write("models/block/"+name+"_"+mode,{"parent":prefix+name,
              "textures":{"indicator":prefix+"grid_terminal_"+mode}})


def transformer_head(mv,mast):
    plinth()
    box("enamel",1,1.5,2,15,7.75,14,south="grille")
    box("dark",.5,7.75,1,15.5,8.5,15)
    box("bolt",0,8.5,.5,16,9,15.5)
    # Finned oil pipes flank the spinning fan.
    for x in (2.4,13.6):
        post("copper",x,12,1.5,1.625,8)
        for j in range(5):
            box("iron",x-2,2+j,3,x+2,2.5+j,13)
        box("brass",x-1.8,2,.75,x+1.8,7.7,2,north="meter" if x<8 else "warning")
    box("dark",4.9,1.75,1.6,11.1,7.85,2)
    box("brass",5.25,8,.1,10.75,12.5,.5,north="indicator")
    if mv:
        if mast:
            heavy_head(11)
        else:
            phases(11,9)
    for x,z in ([(8,4)] if mv else [(4,8),(12,8)]):
        y=15.5 if mast else 14.25
        ceramic(x,z,2.85,9,y-1.25,"china" if x!=12 else "glass")
        post("copper",x,z,2,y-1.25,y+1.25)
        post("brass",x,z,2.3,y+1.25,y+1.75)
        screw(x,y,z-2,.67)
    name="transformer_mv" if mv else "transformer_lv"
    # Horizontal expansion vessel, steel straps and return pipes.
    side=-1 if mv else 1
    centre=8+side*15
    for z in (4,12):
        box("copper",min(centre,8),3.125,z-.75,max(centre,8),4.375,z+.75)
        post("copper",centre,z,1,1.25,5)
    box("enamel",centre-4,2,1,centre+4,9.875,15)
    box("enamel",centre-3,1,1.125,centre+3,11,14.875)
    for z in (3,11):
        box("iron",centre-4.25,1.8,z,centre+4.25,10.2,z+1.5)
        box("iron",centre-3.1,.8,z+.05,centre+3.1,11.2,z+1.45)
    box("brass",centre-2,4,.65,centre+2,8,1,north="meter")
    post("brass",centre,8,1.25,11,12)
    head(name+("_hv" if mast else ""),"fan","transformer_up",not mast)
    write("models/block/"+name+("_hv" if mast else "")+"_down",
          {"parent":prefix+name+("_hv" if mast else ""), "textures":{"indicator":prefix+"grid_transformer_down"}})
    if not mast:
        variants={}
        for i,direction in enumerate("north east south west up down".split()):
            key="facing="+direction+(",mast=0" if mv else "")
            variants[key]={"model":prefix+name,"y":i*90 if i<4 else 0}
        if mv:
            for i in range(4):
                variants[f"mast={i+1}"]={"model":prefix+name+"_hv","y":i*90}
        write("blockstates/"+name,{"variants":{
            key+",step_up="+step:dict(value,model=value["model"]+suffix)
            for key,value in variants.items() for step,suffix in (("true",""),("false","_down"))}})


def station_console(source):
    plinth()
    accent="copper" if source else "glass"
    box("dark",1,1.75,1,15,10,15)
    for x in (1,15):
        for z in (1,15):
            post("iron",x,z,.77,1.625,9.875)
    for z in (.5,15):
        box("brass",2,3,z,7.5,9,z+.5,north="meter",south="meter")
        box(accent,8.5,3,z,14,9,z+.5,north="indicator",south="indicator")
    box("iron",0,10,0,16,10.75,16)
    if source:
        for x in (4,12):
            post("brass",x,8,3.5,10.75,11.5)
            post("copper",x,8,3,11.5,15)
            for y in (12,13.5,15):
                post("dark",x,8,3.25,y,y+.4)
            post("bolt",x,8,2,15.4,16)
    else:
        for x in range(2,16,2):
            box("enamel",x-.5,10.75,1,x+.5,15,15)
        for z in (3,12):
            box("glass",1,14.85,z,15,15.5,z+1)
    head("programmable_source" if source else "programmable_load",
         indicator="terminal_from_machine" if source else "terminal_to_machine")


for tier in ("mv","hv"):
    inlet(tier)
    for name in ("breaker","disconnect","junction_box"):
        switchyard(name,tier,False)
        if name!="junction_box":
            switchyard(name,tier,True)
for mv,mast in ((False,False),(True,False),(True,True)):
    transformer_head(mv,mast)
for source in (True,False):
    station_console(source)
for mast in (False,True):
    plinth()
    for x in (3,13):
        for z in (5,11):
            post("iron",x,z,.85,1.5,9 if mast else 5.5)
    for y in (2,4.5):
        box("brass",1,y,4,15,y+.5,12)
    box("dark",5,1.5,3,11,5.8,4,north="warning")
    if mast:
        heavy_head(8)
    else:
        box("iron",0,5.5,4,16,6,12)
        phases(8,6)
    head("traverse_hv" if mast else "traverse",item=not mast)
