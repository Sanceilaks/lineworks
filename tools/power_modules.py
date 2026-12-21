"""Generate substation components using the mod's bevelled material atlas."""
from power_models import parts, post, box, model_data, write, root, prefix
import json

parts.clear()
def module(name, ingredient, count=1):
    name="hv_"+name
    write("models/block/"+name,model_data(parts))
    write("models/item/"+name,{"parent":prefix+name})
    write("blockstates/"+name,{"variants":{"":{"model":prefix+name}}})
    parts.clear()
    path=root.parents[1]/"data/lineworks"
    for folder in ["loot_table/blocks","recipe"]:
        p=path/folder/(name+".json")
        p.parent.mkdir(parents=True,exist_ok=True)
        if folder.startswith("loot"):
            p.write_text((p.parent/"breaker_hv.json").read_text().replace("breaker_hv",name))
        else:
            p.write_text(json.dumps({"type":"minecraft:crafting_shaped","category":"misc",
                "pattern":[" I ","CXC"," I "],"key":{k:{"item":"minecraft:"+v} for k,v in
                 [("I","iron_ingot"),("C","copper_ingot"),("X",ingredient)]},
                "result":{"id":"lineworks:"+name,"count":count}},indent=2)+"\n")


def deck():
    for y in (0,15):
        box("dark",0,y,0,16,y+0.75 if y else 1,16)
        for x in (1,15):
            for z in (1,15):
                if y:
                    post("bolt", x, z, .65, 15.75, 16)

def panel(x,y,w,h,texture):
    for z in (.5,15):
        box("brass",x,y,z,x+w,y+h,z+.5,north=texture,south=texture)

def stack(x,z,r):
    post("brass",x,z,r*.55,1.25,14.75)
    for y in range(2,14,2):
        post("china",x,z,r,y,y+.9)
        post("china",x,z,r*.64,y+.9,y+1.5)
    for y in (1,13.8):
        post("copper",x,z,r*.83,y,y+1.2)

deck()
stack(8,8,6)
for x in (1,15):
    for z in (1,15):post("iron",x,z,.6,1,15)
module("bushing","quartz",2)

deck()
for x in (1,15):
    for z in (1,15):post("iron",x,z,.9,1,15)
for axis in ("x","z"):
    for n in (1,15):
        for angle in (-45,45):
            if axis=="x":box("bolt",n-.5,7.5,0,n+.5,8.5,16)
            else:box("bolt",0,7.5,n-.5,16,8.5,n+.5)
            parts[-1]["rotation"]={"origin":[8,8,8],"axis":axis,"angle":angle,"rescale":True}
post("brass",8,8,1,1,15)
module("lattice","iron_bars",3)

deck()
for k in range(1,16,2):
    box("enamel",k-.58,1.125,.6,k+.58,14.875,15.4)
    box("enamel",.5,1,k-.58,15.5,15,k+.58)
for y in (2,12):
    box("copper",0,y,0,16,y+1.2,16)
post("dark",8,8,4,1.25,14.75)
module("radiator","iron_trapdoor",4)

deck()
for x in (3,8,13):
    stack(x,8,2.4)
for y in (3,7,11):
    for z in (2,13):
        box("copper",0,y,z,16,y+1.5,z+1)
        for x in (2,12):
            box("bolt",x,y-.4,z-.4,x+2,y+2,z+1.4)
module("bus","copper_block")

deck()
box("enamel",.6,1,1,15.4,15,15)
panel(1,8,7,6,"meter")
panel(9,8,6,6,"warning")
panel(1,2,9,5,"grille")
for x,m in [(11,"red"),(13,"green")]:
    for z in (.25,15):box(m,x,4,z,x+1.5,6,z+.75)
module("relay","comparator")

deck()
box("dark",1,1,3,15,15,13)
for x in (2,14):
    for z in (2,14):
        post("bolt",x,z,.94,1,15)
        for y in (2,5,8,11):post("brass",x,z,1.45,y,y+1)
for z in (1.25,13.25):
    box("iron",4,2,z,12,14,z+1.5)
    box("red",6,4,z-.5,10,12,z+2)
    box("dark",3.85,7,z-.7,12.15,9,z+2.2)
module("drive","piston")

deck()
for y in range(1,15,2):
    post("copper",8,8,6.8,y,y+1.6)
for x in (2,14):
    for z in (2,14):post("iron",x,z,1.1,1.125,14.875)
panel(5,5,6,6,"warning")
module("winding","gold_ingot")
