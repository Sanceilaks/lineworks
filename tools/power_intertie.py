"""As-built intertie plan for the local exhibition. No network or world writes on import."""

from power_housing import chassis

V = "lineworks:"
B = "polished_blackstone"
lattice = V + "hv_lattice"
poles = {}
device = {}
edges = []
gates = []
down = []
taps = []


def put(p, b):
    previous = poles.setdefault(p, b)
    assert previous == b, (p, b, previous)


def node(x, y, z, b):
    p = (x, y, z)
    assert p not in device
    device[p] = V + b
    return p


def foot(x, y, z, h=71):
    for a in range(h + 1, y):
        put((x, a, z), B if a == h + 1 else lattice)


def mast(x, y, z, h=71, axis="z", tier="hv"):
    foot(x, y, z, h)
    for j in [-1, 1]:
        put((x, y - 1, z + j) if axis == "z" else (x + j, y - 1, z), V + "hv_bushing")
    return node(x, y, z, "traverse_ehv" if tier == "ehv" else "traverse")


def hv(x, y, z, kind, axis="z", base=71):
    for j in [-1, 0, 1]:
        a, b = (x + j, z) if axis == "x" else (x, z + j)
        if not j:
            foot(a, y - 2, b, base)
        put((a, y - 2, b), B)
        put(
            (a, y - 1, b),
            V
            + "hv_"
            + (
                "bushing"
                if j
                else {"breaker": "relay", "junction_box": "bus", "disconnect": "drive"}[
                    kind
                ]
            ),
        )
    p = node(x, y, z, kind + "_hv")
    if kind == "disconnect":
        gates.append(p)
    return p


def mv(x, y, z, b="junction_box", base=71):
    foot(x, y, z, base)
    return node(x, y, z, b + "_mv")


def xf(x, y, z, t="lv"):
    for p, b in chassis(x, y, z):
        put(p, b)
    p = node(x, y, z, "transformer_" + t + "[step_up=false]")
    down.append(p)
    return p


def path(t, *ps):
    for a, b in zip(ps, ps[1:]):
        edges.append((t, a, b))


def tap(z, face):
    p = node(147, 74, z, "terminal_hv[facing=" + face + "]")
    taps.append(p)
    return p


north = tap(39, "south")
south = tap(41, "north")
for x, k, z, q in [(151, -44, -38, 22), (155, -28, -36, 23)]:
    a = hv(x, 78, q, "disconnect", "x")
    foot(x, 76, 15)
    for p, material in chassis(x, 78, 15):
        put(p, material)
    up = node(x, 78, 15, "transformer_hv[step_up=true]")
    path("hv", north, a, up)
    foot(64, 77, k)
    step_down = xf(64, 79, k, "hv")
    path("ehv", up, mast(x, 92, -9, axis="x", tier="ehv"),
         mast(110, 92, k, tier="ehv"), step_down)
    f = hv(56, 74, z, "breaker", "x")
    path("hv", step_down, mast(54, 78, -44 if k == -44 else -30, axis="x"), f, (62, 74, -37))
west = hv(150, 78, 56, "disconnect", "x")
bus = hv(114, 90, 55, "junction_box", "z")
sub = xf(26, 74, 54, "mv")
path("hv", south, west, bus, mast(85, 90, 55), mast(48, 87, 55), sub)
northwest = hv(114, 83, -16, "junction_box", "z")
path("hv", bus, mast(114, 90, 21, axis="x"), northwest)
for x in [56, 87]:
    t = xf(x, 74, -21, "mv")
    if x == 87:
        path("hv", northwest, t)
    else:
        path("hv", northwest, mast(75, 84, -15), t)
    path("mv", t, (x + 6 if x == 56 else 94, 74, -21))
demos = [8, 20, 30, 36, 48, 62]
j = {z: mv(26, 79, z) for z in demos}
path("mv", sub, j[48], j[36], j[30], j[20], j[8])
path("mv", sub, j[62])
for z in demos:
    t = xf(34, 75, z)
    for i in [-1, 0, 1]:
        put((34 + i, 72, z), B)
    path("mv", j[z], t)
    b = node(36, 75, z, "breaker")
    foot(36, 75, z)
    path(
        "lv",
        t,
        b,
        {
            8: (44, 78, 8),
            20: (44, 77, 20),
            30: (43, 75, 30),
            36: (44, 76, 36),
            48: (40, 75, 48),
            62: (40, 75, 62),
        }[z],
    )
factory = node(55, 75, 94, "junction_box_mv")
corner = mv(49, 77, 94, "breaker")
wall = node(52, 75, 94, "suspension_insulator")
path("mv", j[62], corner, wall, factory)
path("mv", factory, node(61, 75, 94, "disconnect_mv"), (74, 79, 94))
fault = xf(28, 92, 84)
path("mv", j[62], mv(25, 92, 83, "breaker", 89), fault)
path("lv", fault, (37, 91, 84))


def coords(p):
    return " ".join(map(str, p))


for z in [81, 87]:
    for p, b in chassis(46, 91, z):
        put(p, b)
    node(
        46,
        91,
        z,
        'programmable_load{Voltage:"lv",Rate:550,Amps:6,Pattern:"constant",Signal:"ignore"}',
    )
for x in [25, 26]:
    put((x, 89, 83), B)
put((49, 71, 94), B)
for z in range(92, 97):
    put((49, 70, z), "waxed_cut_copper")
for x in [49, 50]:
    put((x, 70, 94), "waxed_cut_copper")
retire = {}
for z in demos + [94]:
    x = 55 if z == 94 else 34
    for i, b in [
        (-2, "create:creative_motor"),
        (-1, "create:shaft"),
        (0, "create_new_age:generator_coil"),
        (1, "create_new_age:carbon_brushes"),
        (2, V + "terminal"),
    ]:
        retire[x + i, 75, z] = b
    for y in range(73, 78):
        for j in range(-2, 3):
            if max(abs(j), abs(y - 75)) == 2:
                retire[x, y, z + j] = "create_new_age:layered_magnet"
for x, z in [(56, -37), (56, -21), (87, -21)]:
    retire[x, 74, z] = V + "programmable_source"
for x, z in [(56, -38), (56, -36), (57, -21), (88, -21)]:
    retire[x, 74, z] = V + ("terminal_hv" if z < -30 else "terminal_mv")
retire[31, 91, 84] = V + "terminal"
retire[30, 91, 84] = "ochre_froglight"
retire[61, 75, 94] = V + "transformer_lv"
for i in [-1, 0, 1]:
    put((56 + i, 73, -37), "waxed_cut_copper")

# Parallel legs preserve the player's demand and keep the original switches usable.

for z, j in [(-27, -24), (-15, -18)]:
    foot(100, 74, z)
    path("lv", (94, 74, -21), node(100, 74, z, "breaker"), (110, 74, j))
path(
    "mv",
    (56, 74, -21),
    mv(62, 74, -18, "breaker"),
    mv(67, 74, -18, "disconnect"),
    (76, 74, -21),
)
path("hv", (111, 74, -38), hv(114, 74, -37, "junction_box"), (111, 74, -36))

# Access platforms on the outgoing side, below the cable sag.
walk = {}
for lo, hi, z, direction in [(150, 156, 22, -1), (149, 151, 56, 1)]:
    for x in range(lo, hi + 1):
        for dz in [1, 2, 3]:
            if (x, 76, z + dz * direction) not in poles:
                walk[x, 76, z + dz * direction] = (
                    "polished_deepslate" if dz < 3 else "yellow_concrete"
                )
    for x in [lo, hi]:
        for y in range(72, 76):
            walk[x, y, z + 3 * direction] = "polished_blackstone"
        walk[x, 77, z + 3 * direction] = "lantern"
    for dy in range(5):
        for x in range((lo + hi) // 2 - 1, (lo + hi) // 2 + 2):
            walk[x, 76 - dy, z + (4 + dy) * direction] = (
                "polished_andesite_stairs[facing="
                + ("south" if direction < 0 else "north")
                + "]"
            )
assert not set(poles) & set(device)
assert not set(walk) & (set(poles) | set(device))


def labels(panel):
    panel(
        56.5,
        75.7,
        -35.25,
        "СЕВЕР   /   ДВА ВВОДА",
        "АЭС → 2 × 8192 В → 2048 В.",
        "Оба автомата питают общие шины.",
        yaw=0,
    )
    panel(
        111.5,
        75.7,
        -35.25,
        "ВН   /   НАГРУЗКА",
        "75 000 FE/т. Перемычка делит ток.",
        "ПКМ по нагрузке для настройки.",
        yaw=0,
    )
    panel(
        67.5,
        75.5,
        -20.0,
        "СН   /   ПАРАЛЛЕЛЬНЫЕ ЛИНИИ",
        "Оба рубильника питают одну нагрузку.",
        "Для отключения разомкни оба.",
        yaw=0,
    )
    panel(
        94.5,
        75.65,
        -20.0,
        "СН → НН   /   ДВА ЦЕХА",
        "Две пары автоматов, по паре на цех.",
        "Отключи один и сравни токи в Jade.",
        yaw=0,
    )
    panel(
        81.5,
        74.55,
        -30.5,
        "2048 В   /   ДВА ПУТИ",
        "75 000 FE/т требуют больше 40 А.",
        "Сравни нагрев одной и двух линий.",
        yaw=0,
    )
    panel(
        93.5,
        75.55,
        -40,
        "2   /   ЗАЩИТА",
        "Один путь несёт больше 40 А.",
        "Для теста выбери уставку 35 А.",
        yaw=0,
    )
    panel(
        81.5,
        74.3,
        -13.5,
        "08   /   ПОЛИГОН АЭС",
        "Два ввода СВН и две подстанции СН.",
        "Начни с жёлтого рубильника.",
        yaw=0,
    )
    panel(
        32.96,
        73.22,
        4.5,
        "01   /   МЕДЬ",
        "От подстанции к двигателю",
        "Проследи путь энергии",
    )
    panel(
        91.5,
        74,
        79.8,
        "07   /   ЗАВОД «КАСКАД»",
        "← Ввод от АЭС   •   Цех →",
        "Через подстанцию 512 → 128 В",
    )
    panel(59.5, 76.4, 86.9, "01   /   ВВОД АЭС", "К заводу приходит линия 512 В.")
    panel(
        56.5,
        73.6,
        91.85,
        "СН   /   512 В",
        "Западная подстанция принимает 2048 В.",
        "Автомат на вводе снаружи.",
    )
    panel(
        61.5,
        73.55,
        93.94,
        "ВВОДНОЙ РУБИЛЬНИК",
        "ПКМ отключает завод от магистрали.",
        "Цех поработает от запаса энергии.",
    )
    panel(
        31.5, 92.6, 84.5, "АЭС   /   ПЕРЕГРУЗКА", "2 × 550 FE/т. Провод может сгореть!"
    )
    panel(
        152.5,
        76,
        41.5,
        "УСКОРИТЕЛЬ   /   2048 В",
        "ПКМ отключает все 12 секций.",
        "Другие линии останутся под током.",
    )
    panel(
        153.5,
        79.6,
        20.5,
        "СЕВЕР   /   ПОЛИГОН ВН",
        "Два рубильника над площадкой.",
        "Для отключения разомкни оба.",
    )
    panel(
        150.5,
        79.6,
        57.5,
        "ЗАПАД   /   СЕТЬ 2048 В",
        "Завод, учебная площадка и стенды СН.",
        "Рубильник наверху.",
        yaw=0,
    )
    panel(
        147.5,
        76.5,
        40.5,
        "АЭС «ПОЛЮС»   /   360 000 FE/т",
        "Север — полигон ВН. Восток — ускоритель.",
        "Юг — западная сеть. Общий источник.",
        yaw=-90,
    )
