"""Standard industrial chassis for the exhibition."""
def chassis(x,y,z):
    for dx in range(-1,2):
        for dz in range(-1,2):
            yield (x+dx,y-2,z+dz), "polished_blackstone"
            if dx == dz == 0:
                material = "lineworks:hv_winding"
            elif dx and dz:
                material = "lineworks:hv_radiator"
            else:
                material = "lineworks:hv_bushing"
            yield (x+dx,y-1,z+dz), material


def housings(blocks,equipment):
    for (x,y,z),name in equipment.items():
        if not name.startswith(("lineworks:transformer_", "lineworks:programmable_")):
            continue
        blocks.update(chassis(x,y,z))
    for (x,y,z),name in equipment.items():
        key = name.split("[")[0].removeprefix("lineworks:")
        if key == "traverse":
            for i in (1,2):
                blocks[x,y-i,z] = "lineworks:hv_lattice"
            for j in (-1,1):
                blocks[x,y-1,z+j] = "lineworks:hv_bushing"
        centre = {"junction_box_hv":"bus", "disconnect_hv":"drive",
                  "breaker_hv":"relay", "terminal_hv":"bushing"}.get(key)
        if centre:
            for j in ([0] if centre=="bushing" else [-1,0,1]):
                blocks[x,y-2,z+j] = "polished_blackstone"
                blocks[x,y-1,z+j] = "lineworks:hv_"+(centre if j==0 else "bushing")
