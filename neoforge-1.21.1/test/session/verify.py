"""Verify the two-client lobby, match and vehicle run using captured client/server logs."""
import argparse
import gzip
import re
from collections import Counter
from pathlib import Path


def check(condition, message):
    if not condition:
        raise ValueError(message)


def text(file):
    return file.read_text(encoding="utf-8-sig", errors="replace")


def check_chat(run):
    clients = [text(run / name / "chat-first.txt") for name in ("Berkut", "Sokol")]
    messages = [Counter(re.findall(r"SESSION CHAT ([^\r\n]+)", client)) for client in clients]
    both = (1, 1)
    first = (1, 0)
    second = (0, 1)
    # Check receipt, absence on the other client and duplicate delivery independently.
    required = {
        "[Общий] <Sokol> Где собираемся?": both,
        "[Общий] <Berkut> У оружейной, слева от входа.": both,
        "[Команда] <Berkut> Занимаю правый фланг.": first,
        "[Команда] <Sokol> Прикройте левый вход.": second,
        "[Общий] <Berkut> Всем удачи!": both,
        "[Общий] <Sokol> Взаимно!": both,
        "После ! напишите сообщение": first,
        "[Команда] <Berkut> Вижу проход справа.": both,
        "[Команда] <Sokol> Принял, прикрываю.": both,
        "[Команда] <Berkut> Держим позицию у окна.": first,
        "[Общий] <Sokol> Наблюдаю за матчем.": both,
        "[Команда] <Sokol> Зелёные, собираемся у дома.": second,
        "[Команда] <Berkut> Синие, остаёмся на точке.": first,
        "[Команда] <Berkut> Оборона держит флаг.": first,
        "[Команда] <Sokol> Атака у дороги.": second,
        "[Общий] <Berkut> Общее сообщение CTF.": both,
        "[Команда] <Sokol> Перешёл к защите.": both,
        "[Команда] <Berkut> Защита, приём.": both,
        "[Общий] <Sokol> Смотрю CTF.": both,
        "[Команда] <Berkut> План защиты.": first,
        "Команда пока не назначена. Для общего чата начните сообщение с !": second,
        "[Общий] <Sokol> Попрошу назначить сторону.": both,
    }
    for line, expected in required.items():
        # A duplicated message with a different channel or no prefix is also a leak.
        body = line.split("> ", 1)[-1]
        received = tuple(m[line] for m in messages)
        all_channels = tuple(sum(count for msg, count in m.items() if body in msg) for m in messages)
        check(received == all_channels == expected, (line, received, all_channels, expected))
    for client, inbox in zip(clients, messages):
        check(not any("Контроль игрока без команды." in msg for msg in inbox), "Unassigned CTF leak")
        check(not any("> !" in msg for msg in inbox), "Command prefix visible")
        check("ADVENTURE ChestMenu first=1 tacz:modern_kinetic_gun" in client, "Armory inaccessible")
    check("SURVIVAL ChestMenu first=1 minecraft:map" in clients[0], "Game spawn chest inaccessible")
    check(any("шепчет вам: Проверка личного сообщения" in msg for msg in messages[1]), "Whisper lost")
    print(f"PASS {len(required)} delivery/visibility cases on two clients, /tell and spawn containers")


def check_tab(run):
    expected = [("red", "blue"), ("blue", "red"), ("blue", "red"), ("red", "green"),
                ("green", "blue"), ("blue", "red"), ("blue", "gray"), ("blue", "red")]
    for player in ("Berkut", "Sokol"):
        lines = text(run / player / "test.out")
        tabs = re.findall(r"SESSION TAB (\w+) \1=(\w+)", lines)
        colors = {name: [color for who, color in tabs if name == who] for name in ("Berkut", "Sokol")}
        pairs = list(zip(colors["Berkut"], colors["Sokol"]))
        check(pairs[:len(expected)] == expected, (player, pairs))
    print("PASS CTF swap, Trigger rotation, spectator and return in both TAB lists")


def check_collisions(run):
    def scans(role):
        raw = text(run / role / "test.out")
        values = {}
        for label, blocks in re.findall(r"LAB SCAN (\w+) \{([^}]*)\}", raw):
            check(label not in values, f"Ambiguous scan {label}")
            values[label] = {key: int(n) for key, n in re.findall(r"minecraft:(\w+)=(\d+)", blocks)}
        return values

    game, lobby = scans("game"), scans("lobby")
    # The first seven independent walls are leaves, panes, stained panes, glass, logs, planks, bars.
    matrix = ["air"] * 7 + ["stone_bricks", "stone_brick_stairs", "stone_slab",
                            "cobblestone_wall", "white_concrete"]
    for vehicle in ("m1", "t90_matrix", "bmp", "truck"):
        for i, block in enumerate(matrix):
            key = f"{vehicle}_{i}"
            check(game[key] == {block: 12}, (key, game[key]))
    check(game["t90_stone"] == {"stone_bricks": 6}, "Mixed lane stone damage")
    for scanset, prefix in ((game, "base"), (lobby, "lobby")):
        for label, block in (("pane", "glass_pane"), ("log", "oak_log"), ("bars", "iron_bars")):
            key = f"{prefix}_{label}"
            check(scanset[key] == {block: 6}, (key, scanset[key]))
    for scanset, prefix, size, protected in ((game, "open", 77, False), (game, "safe_wood", 77, True),
                                             (game, "safe_rim_in", 35, True), (game, "safe_rim_out", 42, False),
                                             (lobby, "lobby_wood", 77, True)):
        before, after = scanset[prefix + "_before"], scanset[prefix + "_after"]
        check(before == {"oak_planks": size}, (prefix, before))
        if protected:
            check(after == before, (prefix, after))
        else:
            destroyed = after.get("air", 0)
            check(destroyed > 0 and destroyed + after.get("oak_planks", 0) == size, (prefix, after))
            print(f"{prefix}: {destroyed}/{size} destroyed")
    print("PASS 4 vehicles x 12 materials, protected base, boundary and lobby")


def check_lobby_script(run):
    # A diagnostic, deliberately not a contract: builders may change this behavior.
    for log in sorted((run / "lobby/logs").glob("*.log.gz")):
        if log.name.startswith("debug"):
            continue
        with gzip.open(log, "rt", encoding="utf-8", errors="replace") as stream:
            data = [l.strip() for l in stream if "-2, -60, -2 has the following block data:" in l]
        if len(data) >= 2 and "minecraft:apple" in data[0] and data[-1].endswith("[]"):
            print("NOTE lobby script cleared the ordinary test barrel after opening")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path)
    folder = parser.parse_args().run
    check_chat(folder)
    check_tab(folder)
    check_collisions(folder)
    check_lobby_script(folder)
