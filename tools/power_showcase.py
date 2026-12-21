"""Оформление существующего стенда vs_demo на локальном сервере."""
import json
import socket
import struct
from pathlib import Path

props = dict(line.split("=", 1) for line in Path("run/server.properties").read_text().splitlines() if "=" in line)
sock = socket.create_connection(("127.0.0.1", int(props["rcon.port"])), timeout=10)
stream = sock.makefile("rb")


def command(text, kind=2):
    body = struct.pack("<ii", 1, kind) + text.encode() + b"\0\0"
    sock.sendall(struct.pack("<i", len(body)) + body)
    size, = struct.unpack("<i", stream.read(4))
    reply = stream.read(size)
    if reply[:4] != struct.pack("<i", 1):
        raise RuntimeError("Сервер отклонил команду")
    return reply[8:-2].decode()


command(props["rcon.password"], 3)
target = "@e[type=text_display,tag=vs_demo]"
stations = [
    (4, "01   /   МЕДЬ", "От щёток к двигателю", "Проследи путь энергии", "#ffac69"),
    (16, "02   /   РАЗВИЛКА", "Один ввод, два мотора", "Найди распределитель", "#62e6db"),
    (28, "03   /   КОНТАКТ", "Разомкни рубильник", "ПКМ по рукоятке", "#ffcf62"),
    (38, "04   /   РАЗРЫВ", "Верни питание мотору", "Замкни рубильник", "#ff896e"),
    (44, "05   /   СРЕДНЕЕ", "Изолированная линия", "Найди трансформатор", "#83dcff"),
    (58, "06   /   ВЫСОКОЕ", "Три жилы на траверсе", "Проследи спуск к мотору", "#d4b4ff"),
]


def panel(x, z, dest, title, line, hint, accent, yaw=90):
    center = 34.75 if x == 36 else x + .5
    selector = f"@e[tag=vs_demo,type=text_display,x={center},y=76,z={z+.5},distance=..4.2,sort=nearest,limit=1]"
    text = json.dumps({"text": title, "bold": True, "color": accent, "extra": [
        {"text": "\n" + line, "bold": False, "color": "#f3f6fa"},
        {"text": "\n" + hint, "bold": False, "color": "#b1c6cf"},
    ]}, ensure_ascii=False).replace("\\", "\\\\")
    data = (f"""{{text:'{text}',billboard:"fixed",view_range:0.20f,shadow:0b,see_through:0b,"""
            """background:-267249375,line_width:190,brightness:{sky:15,block:15},"""
            """transformation:{scale:[0.75f,0.75f,0.75f],translation:[0f,0f,0f],"""
            """left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f]}}""")
    print(command(f"data merge entity {selector} {data}"))
    print(command(f"tp {selector} {dest} {yaw} 0"))


if __name__ == "__main__":
    for z, *content in stations:
        panel(36, z, f"32.96 73.22 {z+.5}", *content)
        # Не заменяем оборудование или постройки игрока.
        for k in range(z - 1, z + 2):
            command(f"setblock 33 73 {k} minecraft:polished_blackstone keep")
            command(f"setblock 33 74 {k} minecraft:waxed_cut_copper_slab keep")
        for k in (z - 1, z + 1):
            command(f"setblock 33 72 {k} minecraft:polished_blackstone_wall keep")
        command(f"setblock 33 72 {z} minecraft:ochre_froglight keep")
    panel(24, 8, "24.5 74.4 8.5", "LINEWORKS   /   ЭНЕРГИЯ", "Шесть опытов с током", "На юг по медной дорожке", "#ffbc72", 180)
    panel(28, 8, "28.5 73.3 8.5", "МОНТАЖ", "Катушки и кусачки", "Инструменты в сундуке", "#ffbc72", 180)
    panel(53, 8, "53.5 74 8.5", "ПРИВОД", "От энергии к вращению", "Проверь вал двигателя", "#62e6db")
