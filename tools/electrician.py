"""Generate the electrician's 4x vanilla armor UV sheets and inventory sprites."""
from pathlib import Path
from random import Random
from PIL import Image, ImageDraw, ImageFilter

root = Path(__file__).resolve().parents[1] / 'src/main/resources/assets/lineworks/textures'
armor = root / 'models/armor'
armor.mkdir(parents=True, exist_ok=True)
rng = Random(53)
ink, dark, graphite, slate, trim = '#121417', '#292d31', '#565b60', '#73797d', '#a2aaad'
rust, orange, gold, light = '#624719', '#ca8c16', '#ffcf21', '#fff48a'
steel, ice, white = '#858e91', '#c2cbcd', '#f0f5f4'


def face(w, h, color=graphite):
    global im, draw
    im = Image.new('RGBA', (w, h), color)
    draw = ImageDraw.Draw(im)
    rect(0, 0, w-1, h-1, dark)
    rect(1, 0, w-2, h-2, color)
    rect(1, 0, 1, h-3, slate)
    rect(2, 0, w-3, 0, trim)


def rect(x, y, r, b, color):
    draw.rectangle((x, y, r, b), color)


def band(y, w):
    for i, c in enumerate([dark, graphite, gold, ice, white, steel, gold, graphite, dark]):
        rect(0, y+i, w-1, y+i, c)


def bolt(x, y):
    draw.polygon([(x+5,y),(x+10,y),(x+6,y+6),(x+10,y+6),
                  (x+1,y+15),(x+4,y+8),(x,y+8)], fill="#ffffff")
    rect(x+5,y+1,x+6,y+3,white)


def twin_bolts(y, center=None):
    small = center is not None
    points = ([(3,0),(7,0),(4,3),(7,3),(0,8),(3,4),(0,4)] if small else
              [(5,0),(10,0),(6,6),(10,6),(0,17),(4,8),(0,8)])
    for offset in ((center-9,center+1) if small else (4,17)):
        draw.polygon([(offset+x,y+dy) for x,dy in points], fill="#ffffff")
        if not small:
            draw.line((offset+6,y+1,offset+4,y+4), fill=white)


def pocket(x, y, w):
    rect(x,y,x+w-1,y+9,ink)
    rect(x+1,y+1,x+w-2,y+8,slate)
    rect(x+1,y+3,x+w-2,y+4,dark)
    rect(x+1,y,x+w-2,y,trim)
    rect(x+w//2-1,y+2,x+w//2,y+3,ice)


def helmet(side):
    face(32,32,slate)
    for y,c in enumerate([ice,steel,slate,slate,graphite,graphite,graphite,dark,dark,steel,trim,ink]):
        rect(0,y,31,y,c)
    rect(0,12,31,31,dark)
    if side == 1:
        rect(0,12,31,29,ink)
        for y,c in enumerate(['#592e28','#803716','#ad5110','#d4730c','#fca51c','#ffca41','#ffdc68']):
            rect(2,13+2*y,29,14+2*y,c)
        for x in (4,7,23):
            draw.line((x,23,x+5,13),fill='#fff5b4',width=2)
        rect(2,27,29,27,rust)
        rect(1,0,30,9,dark)
        rect(11,1,20,8,ink)
        rect(12,2,19,6,steel)
        rect(13,3,18,5,white)
        rect(6,30,25,30,trim)
    else:
        rect(0,13,31,16,steel)
        rect(0,14,31,14,white)
        if side == 3:
            for x in range(6,28,4):
                rect(x,20,x+1,26,ink)
        else:
            x = 9 if side == 0 else 5
            rect(x-2,0,x+19,9,ink)
            twin_bolts(1, center=x+9)
            rect(x,10,x+17,28,ink)
            rect(x+2,12,x+15,26,rust)
            rect(x+3,13,x+14,24,orange)
            rect(x+5,14,x+12,15,light)
            rect(x+7,18,x+10,21,steel)
            rect(29 if side == 0 else 0,12,31 if side == 0 else 2,26,gold)


def eagle():
    # Wearer's left breast, above the pocket. Silver wings and a gold beak.
    crest = [
        ".....www.....",
        "w..ggwks....w",
        "ww...ws....ww",
        "sww.swws..wws",
        "wsswwwwwsswsw",
        ".wwswwwsswww.",
        "..swswswsws..",
        "...s.sws.s...",
        "....g.s.g....",
        ".....wsw.....",
    ]
    colors = {'w': white, 's': steel, 'g': gold}
    rect(18,0,31,11,ink)
    for y, row in enumerate(crest):
        for x, pixel in enumerate(row):
            if pixel in colors:
                draw.point((18+x,1+y), fill=colors[pixel])


def jacket(w, side):
    face(w,48)
    band(24,w)
    if w == 32:
        for x in (4,22):
            for i,c in enumerate([dark,gold,steel,white,ice,dark]):
                rect(x+i,0,x+i,23,c)
        if side == 1:
            for x in (2,19):
                pocket(x,12,11)
            for x in (13,17):
                rect(x,0,x+1,36,ink)
            for y in range(3,36,2):
                rect(15,y,16,y,steel)
            rect(13,2,18,5,trim)
            rect(20,18,27,19,gold)
            eagle()
        else:
            rect(3,2,28,23,trim)
            rect(4,3,27,22,ink)
            twin_bolts(4)
    rect(0,37,w-1,44,ink)
    rect(0,38,w-1,38,trim)
    if side == 1:
        rect(10,37,21,44,steel)
        rect(11,38,20,42,dark)
        rect(14,39,17,41,gold)
    elif w == 16:
        pocket(1,35,13)
        rect(5,32,7,37,orange)


def limb(part, side):
    face(16,48)
    if part == 'arm':
        rect(0,0,15,7,dark)
        rect(0,1,15,4,slate)
        rect(2,2,13,2,ice)
        rect(0,6,15,6,gold)
        if side == 0:
            rect(1,8,14,24,ink)
            bolt(3,9)
        elif side == 3:
            pocket(2,12,12)
        band(25,16)
        rect(0,35,15,47,ink)
        rect(1,36,14,38,rust)
        rect(2,36,13,37,orange)
        for x in range(2,15,4):
            rect(x,41,x+1,45,slate)
    elif part == 'legs':
        if side == 0:
            pocket(1,6,14)
            rect(3,16,12,17,orange)
        if side == 1:
            rect(1,16,14,29,ink)
            for y in (18,21,24,27):
                rect(3,y,12,y+1,trim if y==18 else slate)
        band(30,16)
    else:
        rect(0,0,15,24,(0,0,0,0))
        rect(0,25,15,47,ink)
        band(25,16)
        rect(1,34,14,42,dark)
        if side == 1:
            for y in (34,36,38):
                rect(4,y,11,y,steel)
            rect(1,40,14,41,trim)
        rect(0,43,15,43,rust)
        for x in range(1,16,4):
            rect(x,45,x+1,46,slate)


def sheet(layer):
    atlas = Image.new('RGBA',(256,128))
    def box(u,v,w,d,h,part):
        for i in range(2):
            face(w,d, slate if part=='helmet' else dark)
            if part=='helmet':
                for x in (6,14,22):
                    rect(x,1,x+3,30,graphite)
                    rect(x,1,x+1,29,ice)
            atlas.paste(im,(u+d+w*i,v))
        x = u
        for side,width in enumerate((d,w,d,w)):
            if part=='helmet':
                helmet(side)
            elif part=='body':
                jacket(width,side)
            elif part=='waist':
                face(width,h)
            else:
                limb(part,side)
            atlas.paste(im,(x,v+d))
            x += width
    if layer == 1:
        box(0,0,32,32,32,'helmet')
        box(160,64,16,16,48,'arm')
    box(64,64,32,16,48,'body' if layer==1 else 'waist')
    box(0,64,16,16,48,'boots' if layer==1 else 'legs')
    for x in range(256):
        for y in range(128):
            r,g,b,a = atlas.getpixel((x,y))
            if a:
                n = rng.randint(-5,5)
                atlas.putpixel((x,y),(r+n,g+n,b+n,a))
    atlas.save(armor/f'electrician_layer_{layer}.png')
    return atlas


outer, inner = sheet(1), sheet(2)
for name in ['helmet','chestplate','leggings','boots']:
    icon = Image.new('RGBA',(64,64))
    def piece(x,y,w,h,src=outer):
        return src.crop((x,y,x+w,y+h))
    if name == 'helmet':
        icon.paste(piece(32,32,32,32).resize((48,44),0),(8,11))
        ImageDraw.Draw(icon).rectangle((5,25,58,26),fill=steel)
    elif name == 'chestplate':
        icon.paste(piece(80,80,32,48),(16,8))
        for x in (2,46):
            icon.paste(piece(176,80,16,48).resize((16,38),0),(x,9))
        ImageDraw.Draw(icon).rectangle((26,8,37,13), fill=(0,0,0,0))
    else:
        for x in (8,34):
            if name=='leggings':
                icon.paste(piece(16,80,16,40,inner).resize((22,46),0),(x,10))
                ImageDraw.Draw(icon).rectangle((10,7,53,16),fill=dark)
            else:
                icon.paste(piece(16,105,16,23).resize((22,34),0),(x,15))
                ImageDraw.Draw(icon).rectangle((x-4,40,x+21,51),fill=ink)
    edge = Image.new('RGBA', icon.size, ink)
    edge.putalpha(icon.getchannel('A').filter(ImageFilter.MaxFilter(5)))
    edge.alpha_composite(icon)
    edge.save(root/f'item/electrician_{name}.png')

# Flat front/back projections for checking the seams between armor slots.
preview = Image.new('RGB',(202,152),'#101824')
for x, back in [(46,False),(155,True)]:
    def panel(sheet, u, v, w, h, dx, dy, mirror=False):
        tile = sheet.crop((u,v,u+w,v+h))
        if mirror:
            tile = tile.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
        preview.paste(tile,(x+dx,dy+12),tile)
    panel(outer,96 if back else 32,32,32,32,-16,0)
    panel(outer,128 if back else 80,80,32,48,-16,32)
    for i in [0,1]:
        panel(outer,208 if back else 176,80,16,48,48*i-32,32,i==1)
        panel(inner,48 if back else 16,80,16,48,16*i-16,80,i==1)
        panel(outer,48 if back else 16,105,16,23,16*i-16,105,i==1)
# Both helmet profiles, aligned above the ear protectors.
for u, y in [(0, 29), (64, 91)]:
    preview.paste(outer.crop((u,32,u+32,64)), (85,y))
preview.resize((808,608),0).save(root.parents[5]/'docs/electrician.png')
