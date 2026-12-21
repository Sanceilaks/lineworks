"""Generate paired substation bays and outgoing breaker cabinets (Pillow)."""
import json

from PIL import Image, ImageDraw
from power_models import root, plinth, post, ceramic, box, head, screw, write

resources = root.parents[1]
loot = resources / "data/lineworks/loot_table/blocks"
recipes = resources / "data/lineworks/recipe/power"
tiers = {"lv": ("copper", "glass"), "mv": ("iron", "enamel"), "hv": ("brass", "china")}


def schematic(incoming):
    # Flow is right to left when looking at the front of the assembly.
    image = Image.new("RGB", (32, 16), "#121724")
    draw = ImageDraw.Draw(image)
    draw.rectangle((1, 1, 30, 14), "#202d38", "#47606a")
    color = "#ffb14f" if incoming else "#60ffda"
    draw.line((4, 7, 27, 7), color, 2)
    draw.polygon([(18, 4), (13, 7), (13, 8), (18, 11)], color)
    draw.rectangle((5, 4, 6, 11), color)
    for y in (4, 10):
        draw.rectangle((3, y, 4, y+1), "#ffedba")
    draw.ellipse((23, 5, 28, 10), "#142635", color)
    if incoming:
        draw.rectangle((3, 4, 7, 11), "#202d38")
        draw.rectangle((4, 6, 7, 9), color)
    image.resize((32, 32), Image.Resampling.NEAREST).save(root / f"textures/block/grid_{'incoming' if incoming else 'outgoing'}.png")


def station(tier, incoming):
    trim, ceramic_color = tiers[tier]
    plinth()
    box("enamel", .5, 1.5, 2, 15.5, 8, 14, south="grille")
    for x in (1, 15):
        box("iron", x-.5, 1.5, 1, x+.5, 8, 2)
    # Cooling bank and the common pair of tie bars between adjacent cabinets.
    for x in range(2, 15, 2):
        box("dark", x-.5, 2, 14, x+.5, 7.5, 15.5)
    for y in (3, 6):
        x = 14 if incoming else 0
        box("copper", x, y, 4, x+2, y+1, 12)
    box("dark", .125, 8, .75, 15.875, 9, 15.75)
    box(trim, .5, 9, 6.75, 15.5, 9.5, 11.25)
    for x in (2.75, 6.25, 9.75, 13.25):
        ceramic(x, 9, 1.625, 9.5, 14.25, ceramic_color)
        post("copper", x, 9, 1.35, 14.25, 15.75)
        post("bolt", x, 9, .875, 15.75, 16)
    box(trim, 2, 2, 1, 14, 7.75, 2, north="incoming" if incoming else "outgoing")
    if incoming:
        for x in (4, 12):
            box("dark", x-2.5, 9, 1, x+2.5, 14, 4.5, north="meter")
    else:
        for x in (3, 8, 13):
            box("dark", x-2, 9, 1.5, x+2, 12.5, 4.5, north="grille")
            box(trim, x-1.5, 12.5, 2, x+1.5, 13, 4)


def feeder(tier, opened):
    trim, ceramic_color = tiers[tier]
    plinth()
    box("enamel", 1, 1.5, 4, 15, 8, 14, south="grille")
    box("dark", .5, 8, 3.75, 15.5, 9, 14.5)
    for x in (4, 12):
        ceramic(x, 9, 2.5, 9, 14, ceramic_color)
        post("copper", x, 9, 1.75, 14, 15.75)
        post("bolt", x, 9, 1, 15.75, 16)
        box(trim, x-.75, 2, 14, x+.75, 8, 15)
    for x in (2, 14):
        box("dark", x-1, 2, 3, x+1, 11, 4)
        for y in (3, 5, 7, 9):
            box(trim, x-.75, y, 2.75, x+.75, y+1, 3)
    box("dark", 3, 4, 3.5, 13, 10, 4)
    for x in (4.5, 11.5):
        box("iron", x-.875, 6.5, 2.75, x+.875, 9.5, 3.5)
        screw(x, 8, 2.75)
    box("red" if opened else "green", 5, 2, 3, 11, 3.5, 4)
    box(trim, 5.5, 10, 2.75, 10.5, 15, 4.5, north="meter")


def register(kind, tier, component, extra):
    name = kind + "_" + tier
    is_breaker = kind == "feeder"
    for opened in ([False, True] if is_breaker else [False]):
        if is_breaker:
            feeder(tier, opened)
        else:
            station(tier, kind == "station_input")
        head(name + ("_open" if opened else ""), "breaker" if is_breaker else None, item=not opened)
    template = "breaker_hv" if is_breaker else "junction_box_hv"
    source = (root / f"blockstates/{template}.json").read_text()
    write("blockstates/" + name, json.loads(source.replace(template, name)))
    (loot / f"{name}.json").write_text((loot / "breaker_hv.json").read_text().replace("breaker_hv", name))
    base = component if tier == "lv" else component + "_" + tier
    recipe = {"type": "minecraft:crafting_shaped", "category": "misc",
              "pattern": [" I ", "CBC", " X "],
              "key": {"I": {"item": "minecraft:iron_ingot"}, "C": {"item": "minecraft:copper_ingot"},
                      "B": {"item": "lineworks:" + base}, "X": {"item": "minecraft:" + extra}},
              "result": {"id": "lineworks:" + name, "count": 1}}
    (recipes / f"{name}.json").write_text(json.dumps(recipe, indent=2) + "\n")


schematic(True)
schematic(False)
for tier in tiers:
    if tier != "lv":
        register("station_input", tier, "terminal", "comparator")
    register("station_output", tier, "junction_box", "repeater")
    register("feeder", tier, "breaker", "redstone_torch")
