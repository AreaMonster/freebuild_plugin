"""GUI resource pack helper. Needs: pip install pillow pyyaml

  python tools/gui_pack.py new      create/complete the starter pack in gui-pack/ (never overwrites an existing image)
  python tools/gui_pack.py check    look for wrong sizes, missing files and other mistakes
  python tools/gui_pack.py zip      check, then make gui-pack/dist/FreebuildGui.zip (for players) and print its SHA-1
  python tools/gui_pack.py guide    write gui-pack/Artist guide.html from tools/gui_guide.html and the current images
  python tools/gui_pack.py starter  make gui-pack/dist/FreebuildGui-artist.zip (pack + templates + guide)

Everything comes from freebuild-worlds-plugin/src/main/resources/gui-registry.yml.
"""
import base64
import hashlib
import io
import json
import sys
import zipfile
from pathlib import Path

import yaml
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
REGISTRY = ROOT / "freebuild-worlds-plugin/src/main/resources/gui-registry.yml"
OUT = ROOT / "gui-pack"
PACK = OUT / "FreebuildGui"
ASSETS = PACK / "assets/freebuild"
BACKGROUNDS = ASSETS / "textures/gui/menu"
ICONS = ASSETS / "textures/item/gui"
TEMPLATES = OUT / "templates"
DIST = OUT / "dist"

# Minecraft's chest window, measured in the 26.3 client (ContainerScreen / AbstractContainerScreen)
WIDTH = 176
ASCENT = 13  # puts the top of the image exactly on the top of the window
# 46 = Minecraft 1.21.4 (first with item definitions), 97 = 26.3. Both old and new fields are needed for this range.
FORMATS = (46, 97)


def height(rows):
    return 17 + rows * 18 + 96


def chest_slot(i):
    """Top-left pixel of the 16x16 icon area of a menu slot."""
    return 8 + 18 * (i % 9), 18 + 18 * (i // 9)


def inventory_slots(rows):
    """The player's own inventory below the menu: 3 rows + hotbar."""
    top = 31 + 18 * rows
    return [(8 + 18 * c, top + 18 * r) for r in range(3) for c in range(9)] + [(8 + 18 * c, top + 58) for c in range(9)]


def registry():
    data = yaml.safe_load(REGISTRY.read_text(encoding="utf-8"))
    icons = {i: dict(v, group=g) for g, group in data["icons"].items() for i, v in group.items()}
    for m in data["menus"].values():
        slots = {}
        for key, what in m["slots"].items():
            a, _, b = str(key).partition("-")
            for s in range(int(a), int(b or a) + 1):
                slots[s] = what
        m["slots"] = slots
    return data["menus"], icons


def write_json(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2, ensure_ascii=True) + "\n", encoding="utf-8", newline="\n")


# ------------------------------------------------------------------ placeholder art (our own, meant to be replaced)

TEXT, PANEL, EDGE_HI, EDGE_LO, WELL, WELL_HI, WELL_LO = \
    (64, 64, 64), (30, 44, 52), (74, 100, 112), (14, 22, 27), (21, 32, 38), (48, 68, 78), (10, 16, 20)
GREEN, BLUE = (94, 231, 160), (63, 184, 255)
GROUP_COLOURS = {
    "navigation": (120, 134, 142), "main": (62, 168, 120), "create": (126, 150, 62), "browser": (52, 138, 190),
    "settings": (176, 130, 56), "flags": (150, 104, 60), "customize": (58, 158, 160), "levels": (142, 104, 190),
    "achievements": (190, 150, 50), "report": (186, 80, 80), "staff": (140, 70, 96),
}
FONT = {  # 3x5 pixel letters
    "A": "757 55", "B": "656 56", "C": "744 47", "D": "655 56", "E": "746 47", "F": "746 44", "G": "745 57", "H": "557 55",
    "I": "722 27", "J": "111 57", "K": "556 55", "L": "444 47", "M": "577 55", "N": "655 55", "O": "755 57", "P": "757 44",
    "Q": "755 71", "R": "756 55", "S": "747 17", "T": "722 22", "U": "555 57", "V": "555 52", "W": "557 75", "X": "552 55",
    "Y": "557 22", "Z": "712 47",
}


def letter(d, x, y, ch, colour):
    for r, bits in enumerate(FONT[ch].replace(" ", "")):
        for c in range(3):
            if int(bits) & (4 >> c):
                d.point((x + c, y + r), colour)


def well(d, x, y):
    d.rectangle((x - 1, y - 1, x + 16, y + 16), WELL)
    d.line((x - 1, y - 1, x + 16, y - 1), WELL_LO)
    d.line((x - 1, y - 1, x - 1, y + 16), WELL_LO)
    d.line((x, y + 16, x + 16, y + 16), WELL_HI)
    d.line((x + 16, y, x + 16, y + 16), WELL_HI)


def placeholder_background(menu):
    rows, h = menu["rows"], height(menu["rows"])
    im = Image.new("RGBA", (WIDTH, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle((0, 0, WIDTH - 1, h - 1), PANEL)
    d.line((0, 0, WIDTH - 1, 0), EDGE_HI)
    d.line((0, 0, 0, h - 1), EDGE_HI)
    d.line((0, h - 1, WIDTH - 1, h - 1), EDGE_LO)
    d.line((WIDTH - 1, 0, WIDTH - 1, h - 1), EDGE_LO)
    for x in range(4, WIDTH - 4):  # green-to-blue line under the title
        t = (x - 4) / (WIDTH - 9)
        d.point((x, 15), tuple(round(a + (b - a) * t) for a, b in zip(GREEN, BLUE)))
    for slot, what in menu["slots"].items():
        if what != "filler":
            well(d, *chest_slot(slot))
    # the strip with the word "Inventory" has the colour of that word, which hides it
    y = 18 * rows + 18
    d.rectangle((1, y, WIDTH - 2, y + 10), TEXT)
    for x, y in inventory_slots(rows):
        well(d, x, y)
    for x, y in ((0, 0), (1, 0), (0, 1), (WIDTH - 1, 0), (WIDTH - 2, 0), (WIDTH - 1, 1), (0, h - 1), (1, h - 1), (0, h - 2),
                 (WIDTH - 1, h - 1), (WIDTH - 2, h - 1), (WIDTH - 1, h - 2)):
        im.putpixel((x, y), (0, 0, 0, 0))
    return im


def placeholder_icon(icon_id, icon):
    im = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    if icon_id == "filler":
        return im
    d = ImageDraw.Draw(im)
    c = GROUP_COLOURS[icon["group"]]
    d.rectangle((1, 1, 14, 14), c)
    d.line((1, 1, 14, 1), tuple(min(255, v + 45) for v in c))
    d.line((1, 14, 14, 14), tuple(v // 2 for v in c))
    parts = icon_id.split("_")
    if parts[0] in ("flag", "achievement", "template", "tier", "category", "time", "weather", "reason", "type") and len(parts) > 1:
        parts = parts[1:]
    code = (parts[0][0] + (parts[1][0] if len(parts) > 1 else parts[0][1])).upper()
    for i, ch in enumerate(code):
        letter(d, 4 + 5 * i, 6, ch, (255, 255, 255))
    return im


def template(rows, slots=None):
    """Outlines for a layer on top of the artwork: magenta = menu slots, cyan = the player's inventory."""
    im = Image.new("RGBA", (WIDTH, height(rows)), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    for s in range(rows * 9):
        if slots is None or slots.get(s, "filler") != "filler":
            x, y = chest_slot(s)
            d.rectangle((x - 1, y - 1, x + 16, y + 16), outline=(255, 0, 200, 255))
    for x, y in inventory_slots(rows):
        d.rectangle((x - 1, y - 1, x + 16, y + 16), outline=(0, 190, 255, 255))
    return im


# ------------------------------------------------------------------ commands

def new():
    menus, icons = registry()
    made = 0
    lo, hi = FORMATS
    write_json(PACK / "pack.mcmeta", {"pack": {
        "description": "Freebuild menu artwork", "pack_format": lo,
        "supported_formats": {"min_inclusive": lo, "max_inclusive": hi}, "min_format": lo, "max_format": hi}})
    providers = [{"type": "space", "advances": {"\uf001": -8, "\uf002": 8 - WIDTH - 1}}]
    for mid, m in menus.items():
        providers.append({"type": "bitmap", "file": f"freebuild:gui/menu/{mid}.png", "ascent": ASCENT,
                          "height": height(m["rows"]), "chars": [m["char"]]})
        BACKGROUNDS.mkdir(parents=True, exist_ok=True)
        f = BACKGROUNDS / f"{mid}.png"
        if not f.exists():
            placeholder_background(m).save(f)
            made += 1
        TEMPLATES.mkdir(parents=True, exist_ok=True)
        template(m["rows"], m["slots"]).save(TEMPLATES / f"{mid}.png")
    for rows in (3, 4, 5, 6):
        template(rows).save(TEMPLATES / f"_all_slots_{rows}_rows.png")
    write_json(ASSETS / "font/gui.json", {"providers": providers})
    ICONS.mkdir(parents=True, exist_ok=True)
    for iid, icon in icons.items():
        write_json(ASSETS / f"items/gui/{iid}.json", {"model": {"type": "minecraft:model", "model": f"freebuild:gui/{iid}"}})
        write_json(ASSETS / f"models/gui/{iid}.json", {"parent": "minecraft:item/generated", "textures": {"layer0": f"freebuild:item/gui/{iid}"}})
        f = ICONS / f"{iid}.png"
        if not f.exists():
            placeholder_icon(iid, icon).save(f)
            made += 1
    logo = PACK / "pack.png"
    if not logo.exists():
        placeholder_background(menus["main"]).crop((0, 0, 128, 128)).save(logo)
    print(f"{len(menus)} menus, {len(icons)} icons; {made} placeholder images created, existing ones kept.")


def check():
    menus, icons = registry()
    errors, notes, placeholders = [], [], 0
    expected = {f"{m}.png" for m in menus} | {f"{i}.png" for i in icons}

    def load(path):
        if not path.exists():
            errors.append(f"missing: {path.relative_to(PACK)}")
            return None
        try:
            im = Image.open(path)
            if im.format != "PNG":
                raise ValueError(f"is a {im.format}, not a PNG")
            return im.convert("RGBA")
        except Exception as e:
            errors.append(f"{path.name}: {e}")

    for mid, m in menus.items():
        im = load(BACKGROUNDS / f"{mid}.png")
        if im is None:
            continue
        want = (WIDTH, height(m["rows"]))
        if im.size != want:
            errors.append(f"menu/{mid}.png is {im.width}x{im.height}, must be {want[0]}x{want[1]}")
        elif not im.getchannel("A").crop((WIDTH - 1, 0, WIDTH, im.height)).getbbox():
            errors.append(f"menu/{mid}.png: the right-most column is completely transparent, which shifts the title")
        if im.tobytes() == placeholder_background(m).tobytes():
            placeholders += 1
    for iid, icon in icons.items():
        path = ICONS / f"{iid}.png"
        im = load(path)
        if im is None:
            continue
        animated = path.with_name(path.name + ".mcmeta").exists()
        if im.width != im.height and not (animated and im.height % im.width == 0):
            errors.append(f"item/gui/{iid}.png is {im.width}x{im.height}, must be square")
        elif im.width not in (16, 32, 64, 128):
            errors.append(f"item/gui/{iid}.png is {im.width} px wide, use 16, 32 or 64")
        if iid == "filler":
            if im.getchannel("A").getbbox():
                notes.append("filler.png is not transparent: it covers the background in the top and bottom bars")
        elif im.tobytes() == placeholder_icon(iid, icon).tobytes():
            placeholders += 1
    for f in PACK.rglob("*"):
        rel = f.relative_to(PACK).as_posix()
        if rel != rel.lower() or " " in rel:
            errors.append(f"{rel}: names must be lower case without spaces")
        elif f.suffix == ".png" and f.name != "pack.png" and f.name not in expected:
            notes.append(f"{rel} is not used by any menu")
    for n in notes:
        print("note:   " + n)
    for e in errors:
        print("ERROR:  " + e)
    total = len(menus) + len(icons) - 1
    print(f"{total - placeholders} of {total} images drawn, {placeholders} still placeholders, {len(errors)} errors.")
    return not errors


def data_uri(im):
    buf = io.BytesIO()
    im.save(buf, "PNG", optimize=True)
    return "data:image/png;base64," + base64.b64encode(buf.getvalue()).decode()


def guide():
    menus, icons = registry()
    usage = {i: [] for i in icons}
    for mid, m in menus.items():
        for what in m["slots"].values():
            for x in what.split("|"):
                if x in usage and mid not in usage[x]:
                    usage[x].append(mid)
    usage["empty"], usage["all_done"] = ["browse", "warps", "leaderboard"], ["reports", "trash"]
    size, per_row = 32, 16  # one picture with all icons
    sheet = Image.new("RGBA", (per_row * size, -(-len(icons) // per_row) * size), (0, 0, 0, 0))
    for n, iid in enumerate(icons):
        im = Image.open(ICONS / f"{iid}.png").convert("RGBA")
        sheet.paste(im.crop((0, 0, im.width, im.width)).resize((size, size), Image.NEAREST), (n % per_row * size, n // per_row * size))
    data = {
        "menus": [{"id": mid, "rows": m["rows"], "h": height(m["rows"]), "title": m["title"], "use": m["use"], "priority": m["priority"],
                   "note": m.get("note", ""), "slots": m["slots"], "bg": data_uri(Image.open(BACKGROUNDS / f"{mid}.png").convert("RGBA"))}
                  for mid, m in menus.items()],
        "icons": [{"id": i, "name": v["name"], "group": v["group"], "item": v["item"].replace("_", " ").lower(), "note": v.get("note", ""),
                   "menus": usage[i], "priority": min(menus[m]["priority"] for m in usage[i])} for i, v in icons.items()],
        "sheet": data_uri(sheet), "perRow": per_row,
    }
    page = (ROOT / "tools/gui_guide.html").read_text(encoding="utf-8")
    page = page.replace("{{MENUS}}", str(len(menus))).replace("{{ICONS}}", str(len(icons) - 1))
    page = page.replace("/*DATA*/null", json.dumps(data, ensure_ascii=False, separators=(",", ":")).replace("</", "<\\/"))
    out = OUT / "Artist guide.html"
    out.write_text(page, encoding="utf-8", newline="\n")
    print(f"{out} ({out.stat().st_size // 1024} KB)")


def add(z, path, name):
    info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))  # fixed date: same files = same SHA-1
    info.compress_type = zipfile.ZIP_DEFLATED
    z.writestr(info, path.read_bytes())


def files(folder):
    return sorted(f for f in folder.rglob("*") if f.is_file() and f.name not in (".DS_Store", "Thumbs.db", "desktop.ini"))


def make_zip():
    if not check():
        sys.exit("Fix the errors first.")
    DIST.mkdir(parents=True, exist_ok=True)
    out = DIST / "FreebuildGui.zip"
    with zipfile.ZipFile(out, "w") as z:
        for f in files(PACK):
            if f.suffix in (".png", ".json", ".mcmeta"):
                add(z, f, f.relative_to(PACK).as_posix())
    print(f"{out} ({out.stat().st_size // 1024} KB)\nsha1: {hashlib.sha1(out.read_bytes()).hexdigest()}")


def starter():
    if not check():
        sys.exit("Fix the errors first.")
    guide()
    DIST.mkdir(parents=True, exist_ok=True)
    out = DIST / "FreebuildGui-artist.zip"
    with zipfile.ZipFile(out, "w") as z:
        for part in (PACK, TEMPLATES):
            for f in files(part):
                add(z, f, f.relative_to(OUT).as_posix())
        add(z, OUT / "Artist guide.html", "Artist guide.html")
    print(f"{out} ({out.stat().st_size // 1024} KB)")


if __name__ == "__main__":
    commands = {"new": new, "check": check, "zip": make_zip, "guide": guide, "starter": starter}
    if len(sys.argv) != 2 or sys.argv[1] not in commands:
        sys.exit(__doc__)
    if commands[sys.argv[1]]() is False:
        sys.exit(1)
