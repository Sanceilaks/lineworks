"""District retrofit for the existing exhibition after power_intertie. Pure layout data."""
from power_intertie import coords, demos

blocks = {}
replace = {}
links = []
stations = []
feeders = []


def cabinet(p, part, unit, face="north"):
    x, y, z = p
    blocks[x, y - 2, z] = "polished_blackstone"
    blocks[x, y - 1, z] = "lineworks:hv_" + part
    blocks[p] = f"lineworks:{unit}[facing={face}]"
    return p


def station(p, source, target, east=True):
    x, y, z = p
    face = "north" if east else "south"
    a = cabinet(p, "winding", "station_input_" + source, face)
    b = cabinet((x + (1 if east else -1), y, z), "bus", "station_output_" + target, face)
    stations.append((a, b))
    return a, b


def feeder(p, tier):
    feeders.append(p)
    return cabinet(p, "relay", "feeder_" + tier)


def wire(tier, *points):
    for a, b in zip(points, points[1:]):
        links.append((tier, a, b))


# Each accelerator hall keeps its own instantaneous breaker and manual switch.
for z in range(-4, 85, 8):
    old = (168, 74, z)
    replace[old] = "transformer_mv"
    a, b = station(old, "hv", "mv")
    wire("hv", (164, 74, z // 16 * 16 + (16 if z % 16 == 12 else 0)), a)
    wire("mv", b, feeder((171, 74, z), "mv"), (174, 74, z))

# Each incoming circuit has its own full-size HV distribution point.
for z, turn in [(-38, -44), (-36, -28)]:
    old = (56, 74, z)
    replace[old] = "breaker_hv"
    blocks[old] = "lineworks:breaker_hv"
    a, b = station((58, 74, z), "hv", "hv")
    wire("hv", (54, 78, -44 if turn == -44 else -30), old, a)
    wire("hv", b, feeder((60, 74, z), "hv"), (62, 74, -37))

# Do not restrict the overload demonstrations to the nominal MV or LV rating.
old = (114, 83, -16)
replace[old] = "junction_box_hv"
blocks[old] = "lineworks:junction_box_hv"
wire("hv", (114, 90, 21), old)
for z, end in [(-19, (87, 74, -21)), (-14, (75, 84, -15))]:
    a, b = station((106, 74, z), "hv", "hv", False)
    wire("hv", old, a)
    route = []
    if z == -19:
        # Lift the conductors clear of the LV test bay.
        for y in range(72, 80):
            blocks[95, y, -18] = "lineworks:hv_lattice"
        for side in (-19, -17):
            blocks[95, 79, side] = "lineworks:hv_bushing"
        blocks[95, 80, -18] = "lineworks:traverse"
        route.append((95, 80, -18))
    wire("hv", b, feeder((102, 74, z), "hv"), *route, end)

old = (26, 74, 54)
replace[old] = "transformer_mv"
a, b = station(old, "hv", "mv", False)
wire("hv", (48, 87, 55), a)
for z, end in [(51, 48), (57, 62)]:
    wire("mv", b, feeder((26, 74, z), "mv"), (26, 79, end))

for z in demos:
    replace[34, 75, z] = "transformer_lv"
    a, b = station((33, 75, z), "mv", "lv")
    wire("mv", (26, 79, z), a)
    wire("lv", b, feeder((35, 75, z), "lv"), (36, 75, z))

old = (88, 75, 94)
replace[old] = "transformer_lv"
a, b = station(old, "mv", "lv")
blocks[90, 72, 94] = "polished_deepslate"
wire("mv", (74, 79, 94), a)
wire("lv", b, feeder((90, 75, 94), "lv"), (92, 74, 94))

# A second 5 A LV circuit for the press. The MV disconnect upstream gates both motors.
replace[74,79,94] = "suspension_insulator"
blocks[74,79,94] = "lineworks:junction_box_mv"
wire("mv", (61,75,94), (74,79,94))
for x in [88,89,90,92]:
    blocks[x,72,91] = "polished_blackstone"
blocks[85,74,93] = "polished_blackstone"
blocks[85,75,93] = "lineworks:suspension_insulator"
a, b = station((88,75,91), "mv", "lv")
wire("mv", (74,79,94), (85,75,93), a)
blocks[92,73,91] = blocks[92,74,91] = "polished_blackstone"
blocks[92,75,91] = "lineworks:disconnect"
replace[95,74,90] = "breaker"
blocks[95,74,90] = "lineworks:breaker"
wire("lv", b, feeder((90,75,91), "lv"), (92,75,91), (95,74,90), (104,74,90))
