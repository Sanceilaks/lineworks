"""Площадки уроков Ponder и разрез трансформаторной будки. Требуется nbtlib 2.0.4."""
import gzip
from pathlib import Path
from nbtlib import Compound, File, Int, List, String

root = Path(__file__).resolve().parents[1] / "src/main/resources/assets/lineworks/ponder"
root.mkdir(exist_ok=True)
palette = ["polished_deepslate", "deepslate_tiles", "waxed_cut_copper", "smooth_stone", "ochre_froglight"]


def floor(x, z, n):
    if x in (0, n-1) or z in (0, n-1):
        return 2 if (x+z) % 4 == 0 else 1
    if z in (2, n-3):
        return 4 if x in (2, n-3) else 2
    return 3 if abs(z - n//2) <= 1 else 0


def booth(blocks):
    # Северная сторона и крыша сняты. Оборудование на x=9..11, z=8 ставит PowerPonder.
    # Защитная полоса на полу очерчивает помещение даже до появления стен.
    for x in range(8, 13):
        for z in range(6, 11):
            rim = x in (8, 12) or z in (6, 10)
            blocks[x, 0, z] = "waxed_cut_copper" if rim else "smooth_stone"
    # Укороченная стена не задевает диагональ от крайнего гнезда коробки.
    for x in range(8, 12):
        post = x in (8, 11)
        blocks[x, 1, 10] = "deepslate_bricks"
        blocks[x, 2, 10] = "polished_deepslate" if post else "light_blue_stained_glass"
        blocks[x, 3, 10] = "ochre_froglight" if post else "light_blue_stained_glass"
        blocks[x, 4, 10] = "waxed_cut_copper" if post else "waxed_oxidized_cut_copper"
    for x in (8, 12):
        # Оставляем свободными ввод СН по z=8 и оба расходящихся выхода НН.
        for z in (6, 7, 9):
            blocks[x, 1, z] = "waxed_oxidized_cut_copper" if z == 6 else "deepslate_bricks"
    blocks[12, 1, 10] = "deepslate_bricks"
    for z in (5, 11):
        for x in range(14, 17):
            blocks[x, 0, z] = "smooth_stone" if x < 16 else "waxed_cut_copper"
        blocks[13, 0, z] = "ochre_froglight"


for name, size in (("workshop", 11), ("substation", 17), ("booth", 17)):
    blocks = {(x, 0, z): palette[floor(x, z, size)] for x in range(size) for z in range(size)}
    if name == "booth":
        booth(blocks)
    states = palette + sorted(set(blocks.values()) - set(palette))
    structure = File({
        "DataVersion": Int(3955),
        "size": List[Int]([size, 8, size]),
        "palette": List[Compound]([Compound(Name=String("minecraft:" + block)) for block in states]),
        "entities": List[Compound]([]),
        "blocks": List[Compound]([
            Compound(pos=List[Int](pos), state=Int(states.index(block)))
            for pos, block in blocks.items()
        ]),
    })
    with gzip.GzipFile(root / (name + ".nbt"), "wb", mtime=0) as out:
        structure.write(out)
