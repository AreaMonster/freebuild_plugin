# Freebuild revamp: one world per player

The PlotSquared plot world is replaced by **FreebuildWorlds**, a custom Paper plugin
(source in `freebuild-worlds-plugin/`). Every player gets their own 1000×1000 world. A world is
only loaded while someone is in it, and unloads again after 2 minutes of being empty.

| Folder | What it is |
|---|---|
| `current freebuild server/` | Your old server, untouched. |
| `new freebuild server/` | The revamped server, ready to migrate (see below). |
| `freebuild-worlds-plugin/` | Plugin source. Build with `mvn package` (needs JDK 25). The FAWE, AxiomPaper and PlaceholderAPI jars the build compiles against go in `freebuild-worlds-plugin/libs/` as `fawe.jar`, `axiom.jar` and `placeholderapi.jar` (not in git; copy them from the server's `plugins/`). |
| `gui-pack/` | Resource pack for the menus: the pack itself (`FreebuildGui/`), outline layers and the artist guide. Made and checked by `tools/gui_pack.py`. |
| `velocity-pack-unloader/` | PackUnloader, a small plugin for the Velocity proxy. Removes a server's resource packs when a player switches servers, so they don't stay loaded on the rest of the network. No config. Build with `mvn package`. |

## What changed in `new freebuild server/`

- **World layout.** Paper 26 stores every extra world as a *dimension inside the main level
  folder*, so the level folder is now called `spawn/`:
  - `spawn/dimensions/minecraft/overworld/`: the new spawn, a floating hub generated
    automatically on first start (see *Spawn hub* below).
  - `spawn/dimensions/freebuild/museum/`: the old plot world, unchanged, read-only.
  - `spawn/dimensions/freebuild/island_<uuid>/`: one folder per player world.
  - `spawn/players/` and `spawn/data/` (inventories, stats, **map art**) carried over from `Freebuild/`.
- `server.properties`: `level-name=spawn`.
- `bukkit.yml`: the spawn world uses the `FreebuildWorlds:void` generator.
- PlotSquared moved to `plugins/_disabled/` (Paper ignores that folder). Its database is copied to
  `plugins/FreebuildWorlds/migration/storage.db` for the migration.
- `plugins/FreebuildWorlds-1.0.0.jar` added.
- TAB scoreboard: `%plotsquared_currentplot_owner%` / `_xy%` replaced by
  `%freebuild_world_owner%` / `%freebuild_world_visits%`.
- Skript `event.sk`: `/event join` now checks "standing in your own world" (`%freebuild_is_owner%`).
- Essentials `spawn.yml` points at the new spawn (0.5, 65, 9.5 in `spawn`, facing the fountain).
  Essentials also needs the world's internal ID, which only exists after the first start, so the
  plugin fills it in and reloads Essentials then. You'll see one harmless
  `No world value present` error from Essentials in that first startup log.

## Going live (cutover)

`new freebuild server/` was made from the live files of 4 December. Everything players did since then
has to come from the live server again (steps 2–4). Never run the old and the new server at the same
time: they share the Discord bot, the databases and the ports.

1. Stop the old server and keep a full copy of it. That copy is the way back if anything goes wrong.
2. **World.** Delete `spawn/` in the new folder first (it is the copy from 4 December). Copy the live
   `Freebuild/` folder to `spawn/`, then move `spawn/dimensions/minecraft/overworld` to
   `spawn/dimensions/freebuild/museum` (create `spawn/dimensions/freebuild/`). Delete `spawn/session.lock`.
3. **Plots.** Copy the live `plugins/PlotSquared/storage.db` to `plugins/FreebuildWorlds/migration/storage.db`.
4. **Player data.** Copy these from the live server over the ones in the new folder:
   - `usercache.json`, `ops.json`, `banned-players.json`, `banned-ips.json`, `whitelist.json`
   - `plugins/Essentials/`: `userdata/`, `usermap.bin`, `uuids.bin` (**not** `spawn.yml`)
   - `plugins/AdvancedBan/data/` (bans and mutes; delete the folder in the new server first)
   - `plugins/Skript/variables.csv`
   - `plugins/ajLeaderboards/cache.mv.db`
   - `plugins/FancyHolograms/holograms.yml` and `plugins/FancyNpcs/npcs.yml`

   LuckPerms and Plan use MySQL, so there is nothing to copy. If a plugin or config was changed on the
   live server after 4 December, make the same change in the new folder.
5. Start the new server and type `whitelist on` in the console, so players stay out for now.
6. In the console:
   - `fbadmin migrate dryrun`: shows what will happen and changes nothing.
   - `fbadmin migrate run`: copies every plot into its owner's world. On the test PC this took about
     **21 minutes for all 355 owners and 367 plots, with 0 failures**; a slower host takes longer. You can
     run `fbadmin migrate stop` and then `run` again later; owners that already have a world are skipped.
     A per-owner log is written to `plugins/FreebuildWorlds/migration/report.txt`.
   - The terrain templates are already in `plugins/FreebuildWorlds/templates/`. Only if
     `fbadmin template list` is empty, run `fbadmin template presets` (10–15 minutes).
7. Look over the generated spawn hub and change whatever you like (`/fbadmin bypass` lets admins
   build there). Re-create the 2 FancyHolograms that lived in the old `Freebuild` world.
8. `whitelist off`.

### How migrated plots look
- Each owner gets one **Flat** world. Their plot is pasted in the middle with everything copied:
  blocks, biomes, item frames (map art included), armor stands, paintings.
- Players who had several plots get all of them in the same world, side by side, 24 blocks apart.
  Merged plots stay together as one piece.
- PlotSquared trusted and helper players become **members** (can build). Denied players become **banned**.
- Plot aliases become the world name. The `pvp`, `explosion`, `time` and `weather` flags carry over.
- Everything is **public**, the default.

## Spawn hub

On first start the plugin generates the spawn in the void world:

- A floating island with a patterned plaza and a two-tier crystal fountain:
  - a wide basin with a ring of sea lanterns in its floor
  - a quartz pedestal with a cyan glass core that a beacon beam shines up through, visible
    from far away
  - an upper bowl whose water spills over its whole edge as a ring of water curtains
- Above the fountain: the FREEBUILD title with live numbers (players online, worlds, total visits).
- Four lantern-lit paths, each leading to a quartz gate. Walking through a gate:
  - **north, green:** *Your World*, your own world (or the create menu if you don't have one yet)
  - **east, blue:** *Visit Worlds*, the world browser
  - **west, purple:** *Random World*
  - **south, orange:** *Museum* (*Featured* worlds if the museum is off)
- Between the paths:
  - **Top Worlds podium:** gold, iron and copper pedestals with the owners' heads, showing the
    3 most-liked worlds.
  - **Featured podium:** featured worlds, or recently active ones when none are featured.
  - On both, the names and likes update every minute, and right-clicking a pedestal visits
    that world.
  - **"How it works" reading corner:** the text comes from `spawn.tips` in `config.yml`.
  - **A pond with sugar cane** whose stream runs off the island edge as a waterfall.
- Floating text labels, particle curtains, banners and end rods on the gates, a flowering cherry
  arch halfway along each path, a ring of lamp posts around the plaza, cherry petals and sparkles
  drifting around (`spawn.ambient-particles`), trees, flowers, dripstone under the island, and 8
  small floating islets around it.
- Joining at spawn shows a title. New players are pointed to the green gate; returning players see
  their world's visits and likes.
- Spawn is always midday with no weather and no mobs (`spawn:` in `config.yml`).

`/fbadmin buildspawn` regenerates it. **This replaces everything within 110 blocks of 0,0**, so
don't run it after you've built on it. The gate trigger boxes live in
`plugins/FreebuildWorlds/spawn-portals.yml`. If you build your own spawn, move the boxes to your
own portals and run `/fbadmin reload`. Actions: `home`, `browse`, `random`, `museum`, `featured`,
`menu`, or any command.

## Builder levels and tab list

The old Skript leveling (1 XP per block placed or broken, plus a MySQL write for every block) is
disabled (`-test_mysql_v2.sk`) and replaced by levels in the plugin (`levels:` in `config.yml`).
**Everyone starts at level 1.** Old levels are not carried over, and `/fbadmin levels reset all`
resets them again any time.

- **XP sources (nothing that can be farmed):**
  - **5 XP** per minute of real building: at least 8 blocks by hand, or any WorldEdit or Axiom
    edit, in a world you can build in
  - **1 XP** per active (non-AFK) minute online
  - **daily bonus:** 20 XP, plus 10 per day of login streak, up to 80 XP on day 7+
  - **3 XP** per different world you visit each day (max 15 a day)
  - **5 XP** per player visiting your world each day
  - **25 XP** the first time each player likes your world
  - **achievements:** 19 one-time goals, from 25 to 2500 XP. For example: create your world,
    trust a friend, use WorldEdit/Axiom, visit the museum, visit 10/50 worlds, like 10 worlds,
    get 10/50 likes or 25/250 visits, build 1/10/50 hours, 7/30-day streaks, get featured,
    have 5 builders.
- **Curve:** level L → L+1 needs `100 + 40·(L-1) + 2·(L-1)²` XP (level 10 ≈ 15 h of building,
  level 30 ≈ 120 h).
- **Tiers with colours:** Newcomer (1, gray), Builder (5, green), Architect (15, aqua), Master
  Builder (30, gold), Legend (50, pink), Mythic (75, red ★). A new tier is announced to everyone;
  every 10th level too.
- **`/level` menu:** your level and progress, your tier with all tiers and the next one, your
  login streak (today's and tomorrow's bonus), statistics, *How to earn XP*, achievements with
  progress bars, and a top-builders leaderboard. The head at the top of `/is` opens it too.
  `/level <player>` shows someone else's profile in chat.
- **Admin:** `/fbadmin levels reset <player|all>`, `set <player> <level>`, `give <player> <xp>`.
- **Network:** if the LevelPlaceholders plugin is installed, its MySQL table is updated through
  `/levelsync` on join, on level changes and on quit (not per block). So `%level_up%` on other
  servers and ajLeaderboards stay in step, including after the reset.
- **Placeholders:**
  - `%freebuild_level%`: the level number
  - `%freebuild_level_badge%`: `[XII]` in the tier colour
  - `%freebuild_level_roman%`, `_level_tier%`, `_level_tier_color%`, `_level_xp%`,
    `_level_needed%`, `_level_percent%`, `_level_bar%`, `_level_streak%`
  - `%freebuild_location%`

**Tab list (TAB):** the old header/footer design only showed in a world called `test`, so there
was none. Now every world gets:

- **Header:** CREATIVE, players online and ping.
- **Footer:** where you are, your level with its progress bar, Discord and the domain.
- **List:** ranks in front of names (`tablist-name-formatting` on), and the level as the number on
  the right instead of ping. The footer also shows your tier.
- **Name tags and chat (LPC):** show the coloured level badge.

If your Velocity proxy also runs TAB, the proxy's tab list wins over this one.

## Terrain templates and the Nether

**Templates.** *Natural* worlds and every player's Nether are copies of a pre-generated
template, so the server never generates vanilla terrain for players. There are several to choose
from; `/fbadmin template presets` generates the premade set once (about 30 s each for the
Overworld and 1–2 min each for the Nether):

| Overworld | Nether |
|---|---|
| Classic (mixed vanilla terrain) | Classic Nether (all Nether biomes) |
| Plains | Crimson Forest |
| Cherry Grove | Warped Forest |
| Desert | Soul Sand Valley |
| Winter (snowy taiga) | Basalt Deltas |
| Jungle | |
| Badlands | |

Themed templates force one biome everywhere, so you get real terrain in that biome's style.

- **Creating or resetting:** choosing *Natural* opens a template picker. Left-click picks a
  template; right-click walks you through a read-only **preview** of it first. `/is templates`
  (and *Terrain templates* in the menu) shows all of them.
- **Switching templates** means resetting: a world can't swap its terrain and keep its builds.
- **Admins:**
  - `/fbadmin template list`
  - `/fbadmin template generate <overworld|nether> <id> [biome|mixed] [seed] [name…]`, for example
    `/fbadmin template generate overworld mesa badlands 12345 Mesa Canyons`
  - `/fbadmin template delete <dim> <id>`

  Worlds already made from a template keep their terrain when the template changes. Defaults:
  `templates.default-overworld` and `default-nether` in `config.yml`.
- Each template takes about 50 MB on the server. A player's copy is only made when they create
  that world.

**Every world has its own Nether.**

- **Getting there:** the owner opens it with `/is nether`, the *Your Nether* button in `/is`, or
  simply a Nether portal built in their world. The first time, they pick a Nether template and
  their copy is made in a few seconds.
- **Coordinates are 1:1, with the same 1000×1000 border.** A portal at X/Z in the Overworld
  leads to the same X/Z in the Nether. If there is no portal there yet, one is built with a small
  obsidian platform.
- **The way back** finds the matching portal. It never carves a new portal into your builds; if
  none is there, you arrive at your world's spawn.
- **Same rules as the main world:** members, bans, privacy, flags, WorldEdit/Axiom limits, the
  lag guard, unloading when empty and `/is setspawn`.
- **Reset:** *Reset world* also deletes the Nether, and *Reset only the Nether* in the reset menu
  picks a new Nether style.
- **Admins:** `/fbadmin nether <player> [template]` loads or creates someone's Nether.
- **Cost:** a Nether costs nothing until it's first used (then about 30–50 MB of disk), and no
  RAM or CPU while nobody is in it.
- **Other portals:** the server still has no vanilla Nether or End. Mobs and items can't travel
  through portals.

## Custom menu artwork (GUI resource pack)

The menus are chest menus. With the optional resource pack every menu gets its own background and
every button its own icon; clicks and commands stay the same. Players without the pack (declined,
Bedrock, clients older than 1.21.4) automatically keep the normal item look.

**For the artist:** `python tools/gui_pack.py starter` makes `gui-pack/dist/FreebuildGui-artist.zip`
with the placeholder pack, an outline layer per menu and `Artist guide.html` (every menu, slot, file
name, size and rule, clickable). Give them `freebuild.admin.guipack` on a test server: with the pack in
their own `resourcepacks` folder, `/fbadmin guipack test` shows them the custom look.

**Going live when the artwork is back:**

1. Replace the folder `gui-pack/FreebuildGui` with the artist's and run `python tools/gui_pack.py zip`.
   It reports wrong sizes and missing files, then makes `gui-pack/dist/FreebuildGui.zip`.
   (Needs `pip install pillow pyyaml` once.)
2. Upload the zip somewhere with a direct download link, e.g. as a GitHub release file.
3. In `config.yml` under `gui-pack` set `enabled: true` and `url`, then `/fbadmin guipack resend`.
   `/fbadmin guipack` shows whether the download works and how many players have the pack.

For an update, replace the file behind the link and run `/fbadmin guipack resend` again.
`disabled-backgrounds` and `disabled-icons` keep the vanilla look for artwork that isn't done yet,
`hidden-titles` is for menus with a painted title. The list of menus, slots and icons is
`gui-registry.yml` in the plugin. After adding a button there, `python tools/gui_pack.py new` adds its
files with a placeholder and never overwrites existing images.

## Lag and crash protection

All worlds share one main thread, so one player's TNT cannon or redstone clock would lag everyone.
Protection is layered.

**1. Server configs**, already applied in `new freebuild server/` by `tools/harden_configs.py`.
The script keeps a `.bak` of every file it changes. Run it on the live configs at cutover with
`python -I tools/harden_configs.py "<server folder>"`.

| Setting | Was | Now |
|---|---|---|
| `spigot.yml` `max-tnt-per-tick` | 100 | 20 |
| `optimize-explosions` | false | true |
| `redstone-implementation` | VANILLA | ALTERNATE_CURRENT (much faster, same behaviour for normal builds) |
| `max-chained-neighbor-updates` | 1,000,000 | 100,000 |
| armor stands tick / collision lookups | on | off |
| `max-entity-collisions` | 8 | 2 |
| per-chunk save limits | projectiles only | + items 128, falling blocks 32, TNT 16, orbs 32… |
| item / XP merge radius | 0.5 / off | 3 / 6 |
| hopper move event, TNT moving in water, items merging through walls, pearl exploit | — | fixed / off |
| monster spawn limit | 70 | 30 |
| view / simulation distance | 16 / 8 | 12 / 6 |
| FAWE per action | 50M changes, unlimited radius | 5M changes, radius 256, brush 50, 200 entities, 200 MB history |
| Axiom | unlimited | block-buffer rate limit 40, 16 chunk sends/relights per tick, reach 128 |

Paper's own packet limiter, book limits and item validation stay on.

**2. Lag guard in the plugin** (`lag-guard:` in `plugins/FreebuildWorlds/config.yml`), for every world:

- **Caps:**
  - at most 48 primed TNT per world, 40 explosions per second, 300 blocks per explosion
  - at most 150 falling blocks per world, 300 mobs per world
  - per chunk: 40 mobs, 80 dropped items, 48 projectiles, 128 armor stands, 24 minecarts/boats
  - withers and ender dragons can't be spawned by players (commands still work)
- **Overheat:** a chunk with more than 2,500 redstone updates, 200 piston moves or 1,500 liquid
  flows per second gets that activity paused for 20 s, and players in the world are told why.
- **Emergency brake:** if the server stays above 45 ms per tick for 3 s, the world most likely
  causing it is found by score. Its TNT, falling blocks, dropped items and projectiles are
  removed, extra unnamed mobs are culled, and its redstone, pistons, liquids, explosions and
  spawning are frozen for 60 s. The owner and online admins are told.
- `/fbadmin lag` lists the busiest worlds with their numbers. `/fbadmin lag freeze|unfreeze <player>`
  freezes or unfreezes a world by hand.

**Measured on the test server** (your PC; slower hosts lag more on the old settings):

| Test | Original settings | Hardened + lag guard |
|---|---|---|
| 20,000 TNT, worst single tick | **64 ms** (over 50 ms means lag) | **39.5 ms**, including placing the 20,000 TNT; then 2–7 ms |
| 20,000 TNT, 10 s later | 15–31 ms per tick, ~1000 entities left | 2–3 ms, ~90 entities left |
| 5,000 TNT, 5 s average | 9.3 ms | 1.3 ms |
| 400 dropped items in one spot | — | capped at 64 per chunk, under 1.5 ms |

## For players

`/is` (also `/island`, `/plot`, `/p`, `/world`) opens the menu.

| Command | |
|---|---|
| `/is create [flat\|void\|normal]` | Create your world: superflat, empty sky with a small island, or natural terrain |
| `/is home [number]` | Go to your world (`/is home 2` = your second one) |
| `/is worlds` | All your worlds, and a button to create another one if you may |
| `/is visit [player] [number]` | Visit a world. Without a name it opens the browser |
| `/is search <text>` | Find worlds by name, owner or description. Also a *Search* button in the browser; right-click it to clear |
| `/is random` | Visit a random world (prefers active worlds) |
| `/is warps [player]` | A world's warps: named spots visitors can jump to. Also *right-click* a world in the browser |
| `/is warp <name>` / `/is warp <player> <name>` | Go to a warp (in the world you're in, your own, or a player's) |
| `/is setwarp <name>` / `/is delwarp <name>` | Add/move or remove a warp where you stand (main world or Nether, 10 by default, `freebuild.warps.<n>` for more) |
| `/is report [reason]` | Report the world you're in to the staff. Without a reason it opens a menu with common reasons |
| `/is like` | Like the world you're standing in (browser can sort by likes) |
| `/is trust / untrust <player>` | Let someone build |
| `/is ban / unban / kick <player>` | Manage visitors |
| `/is private` / `/is public` | Private worlds are only visible to members |
| `/is setspawn` | Where visitors arrive |
| `/is name / desc / greeting <text>` | Name, description (shown in the browser), welcome title for visitors (`-` clears) |
| `/is icon` | Use the held item as the world's icon in the browser |
| `/is settings` | Time, weather, privacy and 20 flags, in three categories (see below) |
| `/is flag <flag> [on\|off]` | Change one flag directly |
| `/is reset <type> confirm` | Start over with a new type. The old world goes to the recycle bin, so staff can restore it for 14 days |
| `/museum` | Walk through the old plot world |

All menus share one layout: a dark bar on top with an info item, and one at the bottom with Back
(left) and Close (right). The main menu shows your stats (visits this week, likes, builders,
players here) and a row with the heads of everyone in your world: left-click kicks, shift-click
bans. The flag pages show each flag's icon with a green or red switch right below it, plus a
*Reset flags* button (shift-click). Sort and filter buttons list every option with the current
one marked; left-click goes forward and right-click goes back. **Trending** sorts by visits in
the last 7 days.

The menu also has a *Customize* page (name, description and welcome message typed in chat, icon
from your hand), a *Random world* button, a like button while you're in someone else's world, and
a browser that sorts by most visited, most liked, recently active, newest or name. By default it
shows **active worlds** only (owner or a member online in the last 45 days, `browser.active-days`);
*All worlds* and searching still show everyone, with inactive ones marked. It can also filter to
featured & spotlight worlds, owners online, worlds you liked, or worlds you build in. The main menu
has a *Warps* button and, while you're in someone else's world, a *Report this world* button.

**Weekly spotlight.** Every 7 days the best public, active worlds of the last weeks (likes in the
last 14 days count 5 each, visits in the last 7 days 1 each) are put in the spotlight automatically:
they go on the spawn's featured podium, to the top of the browser, and everyone online is told.
A world can't be picked again for 4 rounds. Worlds featured by hand still come first. If nothing
qualifies it tries again the next day. Settings under `spotlight:` in `config.yml`.

### World flags

| Category | Flag (`/is flag …`) | Default |
|---|---|---|
| Environment | `animals`, `monsters` (natural spawning) | off |
| | `fire-spread`, `explosions` | off |
| | `leaf-decay`, `plant-spread` (grass/vines), `natural-decay` (ice/snow, coral, farmland) | off |
| | `crop-growth` | on |
| Physics | `redstone`, `liquid-flow`, `falling-blocks`, `pistons` | on |
| Visitors | `visitor-doors`, `visitor-buttons` (incl. pressure plates) | on |
| | `visitor-containers` | off |
| | `visitor-adventure`: visitors play in adventure mode (parkour, games, maps) | off |
| | `visitor-fly` (in adventure mode) | on |
| | `visitor-damage`: fall/fire/mob damage and hunger | off |
| | `pvp`, `visitor-drop` (drop items) | off |

Plus time (cycle, morning, noon, sunset, dusk, midnight), weather (clear, rain, natural) and privacy.
Spawn and the museum use the defaults. Crafting tables, ender chests and other workstations
always work for visitors. Migrated plots also carry over PlotSquared's `redstone`, `vine-grow`,
`kelp-grow`, `disable-physics` and `description` flags.

Owners and members can use **WorldEdit/FAWE and Axiom** anywhere inside their own world's border.
Visitors can look around but can't change anything. This also covers Axiom edits, the Axiom
time slider and teleporting into private worlds through Axiom views, `/tp`, `/tpa` and homes.

Everyone can switch their own game mode between **creative, survival and adventure** with Essentials'
`/gamemode` (`/gmc`, `/gms`, `/gma`). `freebuild.gamemode` gives them just those nodes: no spectator
and not for other players. Entering another world or logging in puts them back into creative, and in
worlds with `visitor-adventure` visitors can't leave adventure mode. To take it away from a group, set
`freebuild.gamemode` to `false` in LuckPerms.

### More than one world

Everyone can have one world. `freebuild.worlds.2` allows a second one:

```
/lp user <name> permission set freebuild.worlds.2 true
/lp group <group> permission set freebuild.worlds.2 true
```

Each world has its own settings, members, bans, warps, Nether, likes and visits; levels count per
player. A *Your worlds* button in the menu (or `/is worlds`) switches between them and creates the
second one. Commands like `/is trust` or `/is private` change the world you stand in, otherwise your
first one. With several worlds, `/is reset` only works while standing in the one to reset.

Without the permission a second world stays and can still be used, but no new one can be created. For
a third world, raise `max-worlds-per-player` in `config.yml` and give `freebuild.worlds.3`. In staff
commands `<player>` is always the first world and `<player>:2` the second, e.g.
`/fbadmin delete Steve:2 confirm`. Second worlds are saved in `islands/extra/`; older versions of the
plugin ignore them.

## For admins

| Command | |
|---|---|
| `/fbadmin info` | Loaded worlds and stats |
| `/fbadmin manage <player\|spawn\|museum>` | Open the manage menu for any world from anywhere |
| `/fbadmin flag <player\|spawn\|museum> <flag> [on\|off]` | Set one flag directly (works from the console too) |
| `/fbadmin tp <player>` | Enter any world, private ones too (not ones you're banned from, see `freebuild.admin.banbypass`) |
| `/fbadmin bypass` | Toggle building everywhere (spawn, museum, other people's worlds) |
| `/fbadmin load / unload <player\|all>` | Load or unload worlds by hand |
| `/fbadmin delete <player> confirm` | Delete a world (it goes to the recycle bin first) |
| `/fbadmin trash [player]` | Recycle bin menu: every reset/deleted world and Nether. Click restores, shift-right deletes for good |
| `/fbadmin restore <player> [n]` | Restore the newest (or n-th newest) bin entry from the console or chat |
| `/fbadmin reports [list\|close <id>]` | Report queue: left-click teleports to where it was filed, right-click marks handled, shift-right handles all reports about that world |
| `/fbadmin spotlight [rotate]` | Current spotlight, next rotation, top candidates; `rotate` picks new ones now |
| `/fbadmin template list\|presets\|generate\|delete` | Terrain templates (see *Terrain templates and the Nether*) |
| `/fbadmin nether <player> [template]` | Load or create someone's Nether |
| `/fbadmin buildspawn` | Regenerate the spawn hub (see warning above) |
| `/fbadmin feature <player>` | Toggle *featured*: shown first in the browser, with a glint and a ★ |
| `/fbadmin create <player> <type>` | Create a world for someone (they don't need to be online). `<player>:2` creates their second one, with or without the permission |
| `/fbadmin migrate dryrun\|run\|stop` | PlotSquared migration |
| `/fbadmin lag [freeze\|unfreeze <player>]` | Lag guard status: busiest worlds and their numbers |
| `/fbadmin guipack [status\|test\|preview <menu>\|icons\|resend]` | Custom menu artwork: status, artist test mode, previews, send a new version |
| `/fbadmin reload` | Reload `config.yml`, `messages.yml` and the spawn portals |

Permissions (all op by default; everything for players is on for everyone:
`freebuild.island.use`, `.create`, `.visit`, `freebuild.museum`, `freebuild.gamemode`):

| Permission | Allows |
|---|---|
| `freebuild.admin` | Admin commands, bypass mode, entering private worlds. Includes `freebuild.admin.worlds` and `.reports` |
| `freebuild.admin.reports` | Told about new reports (and on join if some are open), `/fbadmin reports`, entering reported (also private) worlds. Give it to moderators on its own |
| `freebuild.admin.worlds` | Changing any player's world: flags, time, weather, privacy, members, name, spawn point, featured |
| `freebuild.admin.guipack` | Only `/fbadmin guipack`, for the artist. Included in `freebuild.admin` |
| `freebuild.admin.banbypass` | Entering worlds you're banned from. **Not** part of `freebuild.admin` or `.reports`: without it, staff are kept out by a ban like everyone else |
| `freebuild.admin.spawn` | Changing the spawn's flags, time, weather and spawn point. **Not** part of `freebuild.admin` |
| `freebuild.admin.museum` | The same for the museum. **Not** part of `freebuild.admin` |

**Managing other worlds as an admin:** stand in the world and open `/is`. A red *⚙ Manage this
world* button opens everything the owner could change. The usual commands (`/is settings`,
`/is flag pvp off`, `/is trust`, `/is private`, `/is setspawn`, …) also act on the world you're
standing in when you're allowed to manage it, with an *[Admin]* note. `/is reset` always stays
your own. At spawn and in the museum only the settings and the spawn point apply. Setting the
spawn point at spawn also updates Essentials `/spawn`, and in the museum it changes where
`/museum` takes players. Their settings are stored in `plugins/FreebuildWorlds/special/`.

**WorldEdit/Axiom permissions.** While a player stands in a world they own or are a member of,
the plugin grants them the nodes in `builder-permissions` (`config.yml`): `worldedit.*`,
`fawe.permpack.basic`, `axiom.default`, minus a few admin nodes. It grants `axiom.use` to everyone
all the time, because Axiom checks it on join. If LuckPerms already gives these nodes globally,
that's fine: edits outside a player's own worlds are blocked by FAWE's region restrictions
(the plugin registers itself as a FAWE region provider, just like PlotSquared did) and by an
Axiom event check.

**Placeholders** (PlaceholderAPI): `%freebuild_world_owner%`, `_world_name%`, `_world_visits%`, `_world_likes%`, `_world_description%`,
`_world_members%`, `_world_privacy%`, `_world_type%`, `%freebuild_role%`, `%freebuild_is_owner%`,
`%freebuild_has_world%`.

### Recycle bin

Resetting a world, resetting a Nether and `/fbadmin delete` no longer delete anything right away.
The world folders are moved to `plugins/FreebuildWorlds/trash/<owner-uuid>/<time>/` together with
the world's settings at that moment, and deleted for good after 14 days (`trash.keep-days`).
Restoring puts the world back with its settings; if the player made a new world since, that one
goes into the bin first, so a restore can be undone too. Moving is instant when the bin is on the
same drive as the server (it is in a normal setup). Worlds in the bin still use disk space.

### Removing the museum later
Set `museum.enabled: false` in `plugins/FreebuildWorlds/config.yml`, restart, then delete
`spawn/dimensions/freebuild/museum/` (about 800 MB). The migration reads from the museum,
so keep it until the migration is done.

### Resources
- A world that isn't loaded costs no RAM or CPU, only disk: migrated worlds averaged 5.7 MB
  (about 2 GB for all 355), and a new Normal world starts as a 47 MB copy of the template.
- Loading a world takes about 20–40 ms. Worlds unload after `unload-after-seconds` (120) empty.
- Normal-terrain worlds are copies of one pre-generated template, so the server never generates
  vanilla terrain for players. Everything outside the 1000×1000 border is void.
