"""Anti-lag / anti-crash tuning for the Freebuild server configs.

Usage:  python -I tools/harden_configs.py "<server folder>"

Changes only the specific settings below (exact line replacements). Every file that is changed
gets a .bak copy next to it first (only if no .bak exists yet). Re-running is safe.
"""
import re
import shutil
import sys
from pathlib import Path


def edit(root: Path, rel: str, changes: list[tuple[str, str]]):
    """changes: (regex matching one whole line, replacement line). Indentation is kept."""
    f = root / rel
    if not f.is_file():
        print(f"  skip {rel} (missing)")
        return
    text = f.read_text(encoding="utf-8")
    original = text
    for pattern, replacement in changes:
        rx = re.compile(r"^(\s*)" + pattern + r"\s*$", re.M)
        if not rx.search(text):
            print(f"  ! {rel}: no line matches {pattern!r}")
            continue
        text = rx.sub(lambda m: m.group(1) + replacement, text, count=1)
    if text != original:
        bak = f.with_name(f.name + ".bak")
        if not bak.exists():
            shutil.copy2(f, bak)
        f.write_text(text, encoding="utf-8")
        print(f"  updated {rel}")
    else:
        print(f"  unchanged {rel}")


def insert_after(root: Path, rel: str, anchor: str, block: str, marker: str):
    """Inserts block (already indented) after the line matching anchor, unless marker is present."""
    f = root / rel
    if not f.is_file():
        return
    text = f.read_text(encoding="utf-8")
    if marker in text:
        return
    rx = re.compile(r"^" + anchor + r"\s*\n", re.M)
    m = rx.search(text)
    if not m:
        print(f"  ! {rel}: anchor {anchor!r} not found")
        return
    bak = f.with_name(f.name + ".bak")
    if not bak.exists():
        shutil.copy2(f, bak)
    f.write_text(text[: m.end()] + block + text[m.end():], encoding="utf-8")
    print(f"  extended {rel}")


def main(root: Path):
    print(f"Hardening {root}")

    # ---------------------------------------------------------------- server.properties
    edit(root, "server.properties", [
        (r"max-chained-neighbor-updates=.*", "max-chained-neighbor-updates=100000"),
        (r"view-distance=.*", "view-distance=12"),
        (r"simulation-distance=.*", "simulation-distance=6"),
    ])

    # ---------------------------------------------------------------- spigot.yml
    edit(root, "spigot.yml", [
        (r"max-tnt-per-tick: .*", "max-tnt-per-tick: 20"),
        (r"item: 0\.5", "item: 3.0"),
        (r"exp: -1\.0", "exp: 6.0"),
        (r"nerf-spawner-mobs: .*", "nerf-spawner-mobs: true"),
    ])

    # ---------------------------------------------------------------- bukkit.yml
    edit(root, "bukkit.yml", [
        (r"monsters: 70", "monsters: 30"),
        (r"ambient: 15", "ambient: 5"),
        (r"water-ambient: 20", "water-ambient: 8"),
    ])

    # ---------------------------------------------------------------- paper-world-defaults.yml
    edit(root, "config/paper-world-defaults.yml", [
        (r"max-entity-collisions: .*", "max-entity-collisions: 2"),
        (r"do-collision-entity-lookups: .*", "do-collision-entity-lookups: false"),
        (r"tick: true", "tick: false"),  # armor stands don't need to tick (first 'tick:' is armor-stands)
        (r"optimize-explosions: .*", "optimize-explosions: true"),
        (r"redstone-implementation: .*", "redstone-implementation: ALTERNATE_CURRENT"),
        (r"prevent-moving-into-unloaded-chunks: .*", "prevent-moving-into-unloaded-chunks: true"),
        (r"fix-items-merging-through-walls: .*", "fix-items-merging-through-walls: true"),
        (r"prevent-tnt-from-moving-in-water: .*", "prevent-tnt-from-moving-in-water: true"),
        (r"disable-unloaded-chunk-enderpearl-exploit: .*", "disable-unloaded-chunk-enderpearl-exploit: true"),
        (r"disable-move-event: .*", "disable-move-event: true"),
        (r"grass-spread: 1", "grass-spread: 4"),
        (r"mob-spawner: 1", "mob-spawner: 2"),
        (r"arrow: -1", "arrow: 16"),
        (r"ender_pearl: -1", "ender_pearl: 8"),
        (r"experience_orb: -1", "experience_orb: 32"),
        (r"fireball: -1", "fireball: 8"),
        (r"small_fireball: -1", "small_fireball: 8"),
        (r"snowball: -1", "snowball: 8"),
    ])
    # more entity types whose count per chunk is capped when the chunk is saved
    insert_after(root, "config/paper-world-defaults.yml", r"    snowball: 8",
                 "    item: 128\n    falling_block: 32\n    tnt: 16\n    egg: 8\n    splash_potion: 8\n    lingering_potion: 8\n"
                 "    wind_charge: 8\n    breeze_wind_charge: 8\n    firework_rocket: 16\n    tnt_minecart: 8\n",
                 "    falling_block: 32")

    # ---------------------------------------------------------------- paper-global.yml
    edit(root, "config/paper-global.yml", [
        (r"player-max-chunk-generate-rate: .*", "player-max-chunk-generate-rate: 60.0"),
    ])

    # ---------------------------------------------------------------- FastAsyncWorldEdit
    edit(root, "plugins/FastAsyncWorldEdit/config.yml", [
        (r"max-changes: 50000000", "max-changes: 5000000"),
        (r"max-checks: 50000000", "max-checks: 10000000"),
        (r"max-fails: 50000000", "max-fails: 10000000"),
        (r"max-entities: 1337", "max-entities: 200"),
        (r"max-radius: -1", "max-radius: 256"),
        (r"max-brush-radius: 100", "max-brush-radius: 50"),
        (r"max-history-mb: -1", "max-history-mb: 200"),
        (r"schem-file-size-limit: -1", "schem-file-size-limit: 50"),
        (r"schem-file-num-limit: -1", "schem-file-num-limit: 100"),
    ])

    # ---------------------------------------------------------------- AxiomPaper
    edit(root, "plugins/AxiomPaper/config.yml", [
        (r"max-chunk-sends-per-tick: 0", "max-chunk-sends-per-tick: 16"),
        (r"max-chunk-relights-per-tick: 0", "max-chunk-relights-per-tick: 16"),
        (r"max-chunk-load-distance: 256", "max-chunk-load-distance: 128"),
        (r"block-buffer-rate-limit: 0", "block-buffer-rate-limit: 40"),
        (r"infinite-reach-limit: 256", "infinite-reach-limit: 128"),
    ])


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(Path(sys.argv[1]))
