# MCB Builder (client)

A Fabric **client** mod for Minecraft 26.2 that builds a schematic with **your own player** on a server, the way
a patient survival player would. It walks, jumps, climbs and sneaks. It puts up and takes down its own
scaffolding, places and breaks blocks within reach, and takes its blocks from containers you point it at.

It uses the same planner as the [singleplayer mod](../builder/README.md), but drives the real client instead of
a server-side bot player.

Since 0.3.0 it also guards against falls where they hurt: it steps off edges and narrow footing carefully, takes
its own ways down without falling, places a block under a fall that would hurt, and jumps short gaps instead of
building across them.

It stops and hands control back to you on any of these: damage, low health or food, a hostile mob or another
player nearby, lava or fire nearby, a fall, a burst of server setbacks, or any key you press.

## Install

Put `mcb-client-<version>.jar` in the `mods` folder of a Minecraft 26.2 instance with Fabric Loader 0.19.5 or
newer and **Fabric API**. Java 25 is required. Meteor Client, Baritone (Meteor's build, `baritone-meteor`) and
Litematica are optional: the same jar works with or without them; see below.

Put your schematics (`.schem`, `.litematic`, `.nbt`, `.schematic`) in `.minecraft/schematics/`.

## Use

1. **Register supply containers.** Stand by your chests, barrels or placed shulker boxes and run
   `/mcbc supply here`, which registers every container within 4 blocks (`/mcbc supply here 8` reaches further).
   You can also look at one and run `/mcbc supply add`. `/mcbc supply list` and `/mcbc supply clear` also exist. The
   list is kept for each world and dimension (`config/mcb-supplies.txt`); a container that is gone drops off it.
   With no containers, the bot uses only what you carry.
2. **Fill them,** or your inventory, with what the build needs. Add **32 or more temporary blocks** of a kind the
   build doesn't use (moss, dirt, netherrack or cobblestone), and **16 or more scaffolding**. The preview lists
   what's needed. These are the least it starts with: tall builds use up many more temporary blocks (a few stacks
   for a tower of glass). Several kinds of temporary block are fine: it uses all of them.
3. **Run `/mcbc build <name>`.** The build goes 3 blocks in front of you, at your feet's height.
   - `/mcbc build <name> x y z` puts the schematic's origin at x y z, as Litematica and Baritone place it (y is the
     first layer above the ground for a file whose bottom layer has blocks). Empty layers at the bottom of the file
     are kept, so a floating build floats at its height in the file.
   - `/mcbc build litematica` uses the placement selected in Litematica (unrotated, unmirrored, saved to a file).
4. **The first `/mcbc build` is a dry run.** It changes nothing. For a minute it shows particles for:
   - the build box (green) and the area the bot works in (yellow);
   - the supply containers (blue);
   - every block it would break (red) and blocks it can't break by hand (purple).

   In chat it lists what's in the box, the materials needed against what you have, unloaded chunks, the safety
   settings and the Timer state. `/mcbc preview <name> [x y z]` does only this.

   Blocks no player gets in survival (bedrock, barriers, spawners, command blocks ...) are left out of the build
   when you have none, with what can't stay without them (a torch on a spawner). The chat names them before the
   start, and the verdict doesn't count them. If you have some, all of that kind are needed, as for any other block.
5. **Run the same `/mcbc build` again within 60 s to start.** The bot reads each container, checks that it has
   everything (if not, it says what's missing and doesn't start), clears what's in the way inside the box, and
   builds. At the end it judges the box and says PASS or FAIL.

| command | what it does |
|---|---|
| `/mcbc pause`, **K**, any movement, jump, sneak, attack, use, inventory or hotbar key, or turning the view | pauses at once and gives you control |
| `/mcbc resume` (or K again) | carries on, once the chat is closed |
| `/mcbc stop` | ends the build; what stands stays |
| `/mcbc status` | phase, blocks placed, ticks per block, setbacks, Timer state |
| `/mcbc judge` | judges the box as your client sees it |
| `/mcbc list`, `/mcbc reload` | lists schematics; re-reads `config/mcb-client.properties` |

Opening the chat pauses it, and it carries on by itself when the chat closes. If it runs out of a material
mid-build, it first reads the supply containers again, then, if there really is none left, pauses and says what it
needs. Fill a container and run `/mcbc resume`. Temporary blocks work differently: it doesn't pause for them. When one kind runs out it goes on with
another it carries or finds in the containers; when they run low it picks up what its breaking drops, takes back
temporary blocks of its own that it no longer needs, and swaps stacks at a full chest. If the containers have none
left it posts a notice once asking for more and carries on. Cells it still can't reach without them are skipped, and
a build that ends with cells missing says why.

**If you die,** the build pauses and waits. After you respawn (in the same dimension), `/mcbc resume` starts it
again where it stands: the bot reads the site and the containers again and builds what is still missing. Walk back
near the site first if you respawned far away; it says so if parts of the site are not loaded. It first walks back
to where you died and picks up what you dropped there, also up on the build or past its edge, as long as the items
are still lying there (about 280 s after the death); only then does it read the containers, and it tells you if
something is still short. With `autoResumeAfterDeath` on,
it starts again by itself once you are healthy and nothing hostile is near.

## Tactical View

Press **Z** in a world (rebind it under Options > Controls > Key Binds > Miscellaneous, "MCB Builder: Tactical
View"). The camera leaves the player and the mouse is free: an RTS-style view to place schematics, pick supply
chests and run area jobs. Press Z or Esc to close it. With Meteor Client installed it is also the `tactical-view`
module (Render category), and Meteor's Freecam is switched off while it is open and back on afterwards.

**Camera**

- Left-drag rotates around the pivot, right-drag pans, the wheel zooms (Ctrl+wheel: move speed). Middle-drag on a
  block makes it the pivot.
- WASD or the arrow keys move, E/Q up and down, Shift 4x faster. R recentres on the player.
- 1, 2 and 3 select top-down, side and orbit views. The view cube (top right) turns the camera to a face when
  clicked; right-click it to choose its block.
- 4 is a free camera: fly with the movement keys and the mouse (sprint = faster, wheel = speed). 1, 2 or 3 go back
  to Tactical View; Esc closes it.

**Panels** (the rail on the left; each key toggles its panel)

| key | panel | what |
|---|---|---|
| V | Camera | view presets, move speed, what right-click does (radial menu or move at once) |
| T | Area | area operations: pick one (1-7), left-drag its area on the ground, Confirm (Enter) |
| J | Jobs | area-job queue and history: progress, details, Pause/Resume, Cancel, Start |
| K | Schematic | pick a schematic, place it with the gizmo, choose supply containers, start the build |
| H | Help | every control |

- **Schematic:** pick one from `schematics/`; it is shown translucent where it will go. Drag an arrow of the gizmo
  to move it along that axis, a square to move it in that plane, or the ghost itself over the ground; the arrow keys
  nudge it, PgUp/PgDn raise or lower it, G drops it onto the ground. Click a chest, barrel or shulker box in the
  world to make it a supply container (click again to drop it). Start building runs the dry run; press it again
  within 60 s to start. Every action is the matching `/mcbc` command, so the builder's checks are the same.
- **Right-click** a block for a radial menu: Move here, Orbit this block, Place schematic here, Start an area here,
  Set/Unset as supply.
- **Watching:** while a build or an area job runs, Tactical View keeps its camera and panels but hands the player
  to the bot; Esc pauses it and gives you the controls back.
- **One thing drives the player at a time:** a build, an area job or a move order. A new one is refused while
  another runs (a move order in progress is cancelled by a new build or job, and it says so).

**Area operations** (Mine, Flatten, Chop Trees, Dig Path, Create Farm, Build, Clear) run on your player in
survival with the tools and blocks you carry, one job at a time. They and move orders use Baritone; without
it they are greyed out ("needs Baritone"). Schematic building needs neither Baritone nor Meteor. While a job
runs, nothing outside its area is broken: a mixin refuses any block break outside the box. Jobs are kept in
`config/mcb-client/area-jobs.json`; a job that was running when the game closed comes back queued and waits
for Start.

**Settings** are kept in `config/mcb-client-tactical.properties` (view mode, distances, move speed, zoom step,
right-click mode, ghost opacity, view-cube block...), written when the view closes.

## What goes into and onto the build (off by default)

Start the game with `-Dmcbc.fill=on` (or `MCBC_FILL=on`) and a build also gets the contents its machines need, after the last
block and before the result is judged. It has not run in a real game yet, so it is off; without it the file's contents are not even read.

- **Filled:** the items in dispensers and droppers, in hoppers a comparator reads (item filters, clocks, memories) and in rings of
  hoppers; and minecarts on their rails, empty. `/mcbc build` and `/mcbc gather` count the items with the materials.
- **Too little of something stops nothing.** Every slot gets one before any gets a second, and the rest is named at the end. The bot
  can't fill a bucket yet: water, lava and powder snow buckets have to be in your inventory or a supply container.
- **Item filters** get what they sort as in the file, and as fillers the file's items if you have them, else any cheap item of
  the same stack size that lies in none of the build's hoppers, dispensers and droppers (buttons, as a rule). A filter whose slots can't all get
  something stays empty: with a hole in it, it would sort wrong.
- **Order:** dispensers and droppers, then filters, other hoppers, hopper clocks, and minecarts last, so that nothing starts half filled. A clock that
  has something in it already (you ran the build twice) is left as it is.
- **Not filled, but on the list "left out":** items with a name or data of their own (potions, enchanted tools), what is in crafters, on
  lecterns and in containers kept at a signal level, chests that a hopper empties into a machine (yours to stock), carts' loads, sign texts, item frames
  and so on. Contents of other chests are decor and not mentioned.
- It puts nothing into your supply containers and takes nothing out of the build's. A named or enchanted item of yours is not used up.
- With the contents in, a machine may run by the time the result is judged; pistons it has moved then count as wrong, and the end text says so.

## Settings (`config/mcb-client.properties`)

| setting | default | what |
|---|---|---|
| `fightMobs` | true | (`survival=true`) a build fights monsters, eats, heals and goes on, instead of pausing for them; `hostileRadius` and `stopOnDamage` then don't stop it, health under 6 does. Players, lava, fire, hunger without food and a death still do |
| `hideAtNight` | true | (with `fightMobs`, not in a peaceful world) from dusk to morning it sits in a closed hole it digs beside the build, eats and heals; in the morning it climbs out and fills the hole. It says so in the chat. Where the ground can't be dug it says that and builds on. A big build takes about twice as long |
| `hostileRadius` | 16 | pause when a hostile mob is this close |
| `playerRadius` | 64 | pause when another player is this close (0 = off) |
| `hazardRadius` | 4 | pause near lava or fire |
| `minHealth`, `minFood` | 14, 6 | pause below these |
| `stopOnDamage` | true | pause when hurt |
| `pauseOnOwnerInput` | true | pause on your own key presses |
| `maxThinkMs` | 8000 | the longest the planner may think in one go |
| `maxClearTicks` | 200 | blocks slower than this to break by hand are left |
| `maxFall16` | 56 | the longest planned drop in sixteenths of a block (3.5 blocks: no fall damage) |
| `meteorOff` | (list) | Meteor modules switched off for the run and back on afterwards |
| `autoFill` | true | in a singleplayer world with commands allowed, fill the supply containers with what the build needs when it starts or resumes |
| `autoResumeAfterDeath` | false | after a death and respawn, start the build again by itself (otherwise: `/mcbc resume`) |
| `survival` | true | this launch plays a survival world: the planner takes the survival switch set (fighting, swimming, harvesting ...) and picks its tools and sword from your inventory (best of each kind; silk touch where a block needs it). Read once when the game starts (`/mcbc reload` does not change it); a build in adventure or spectator mode is refused. With the environment variable `MCB_SAFETY_STAGE=A` it also pauses less (being hurt or in water no longer pauses; health 6 or less still does) |

## What the server sees

- **One ordinary vanilla client.** The bot sets the view angles on your player and replaces the keyboard's
  movement input with its own key states. It clicks through the vanilla use and attack calls, at the point in
  the tick where keyboard clicks are handled. No packet is made by hand.
- **It clicks only with a view the server already has.** When the angles change, it turns the view for a tick
  first. It drops the click if the crosshair is no longer on the face it meant. The yaw always turns the short
  way round, and it makes at most one use per tick.
- **It waits for the server's answer** after each placement or finished break, so a rejected placement is seen
  as missing and tried again.
- **It stays within reach.** It uses no more than the vanilla interaction range, clicks only a face the
  crosshair ray hits, and never places against air.
- **Its picture of the world is what the server sent.** Anything unknown counts as solid.
- **It breaks only inside the build box,** plus its own temporary blocks. It never breaks your containers or
  anything outside the box.
- **It breaks with your best tool for the block,** and with silk touch when the block would not drop itself
  otherwise (stone, glass) and the build uses it, so what it breaks out of the build comes back. Your tools stay
  on the hotbar while other slots can make room for blocks, and never go into a supply container.
- **Lockstep.** While the bot thinks, the game waits. After a long think the client doesn't catch up with a burst
  of ticks.

## Meteor, Timer, Baritone

- **Meteor:** modules that would fight the bot for the hotbar, the mouse or the break timing are switched off
  for the run and on again after. Examples are auto-tool, auto-eat, speed-mine and nuker; the list is
  `meteorOff`.
- **Timer:** left as you set it. The preview and `/mcbc status` say whether it's on. **Run builds with Timer
  off.** In testing against GrimAC, a fast Timer got the player kicked within seconds, with or without the bot.
- **Baritone:** cancelled at the start, and again whenever it starts pathing during a run.

## Testing

It was tested on a local Paper 26.2 server with GrimAC 2.3.74, in survival with fall damage and drops on,
Timer off:

| build | blocks | result | setbacks | Grim flags | ticks per block |
|---|---|---|---|---|---|
| small spruce cottage | 337 | PASS | 0 | 0 | 16.3 |
| small stone tower | 346 | PASS | 0 | 0 | 35.9 |
| birch house with garden | 935 | PASS | 0 | 0 | 13.1 |
| timber-frame house | 3,381 | PASS | 0 | 23 (below the setback threshold) | 29.8 |

None of the runs changed anything outside the box. It hasn't been tested on public servers.

**Known limits:**
- It's 2–3× slower than the singleplayer bot. Most of the time is walking, and breaks are paced to stay clear of
  fast-break checks.
- It doesn't eat. It pauses when food runs low.
- Sharp turns mid-jump can still raise movement flags on strict anticheats.
- Any player in range pauses it, by design.
- Break timing assumes a server at 20 TPS.
- No redstone: redstone is live while it's built.

## Build from source

```
cd client
./build.sh 0.5.0      # -> client/build/mcb-client-0.5.0.jar
```

You need a JDK 25, `curl`, `unzip` and `python3`. The script downloads into `.deps/` at the top of the repository
the vanilla 26.2 client jar and its libraries from Mojang, plus Fabric Loader, Mixin and Fabric API from the
Fabric Maven, and Meteor Client, Meteor's Baritone and Orbit from maven.meteordev.org (compile-only, for the
optional integrations; none of them is packed into the jar). It checks each against a pinned SHA-1
(`adapter/versions/26.2.env`). None of those files are in this repository.

| path | what |
|---|---|
| `../core/` | the planner, the same code as the singleplayer mod's; the client's world is described by `mcb.bot.Rules.client` (fall-damage-safe drops, only its own blocks broken outside the box, the world re-read, the timed climb out of scaffolding) and its registered containers by `Site` |
| `../adapter/src/mcb/mc` | the bridge to the game both mods share |
| `../adapter/client/src/mcbc/` | the client mod: `LocalClient` and `ClientOracle` (the planner's body and oracle on your own player), commands, safety checks, the lockstep driver, mixins |
| `../adapter/client/src/mcbc/tactical/` | Tactical View: camera, GUI, schematic placement, area jobs (`ops/` holds the Baritone executors, loaded only when Baritone is installed) |
| `../adapter/client/src/mcbc/meteor/` | the `meteor` entrypoint (Tactical View as a Meteor module); loaded only by Meteor |
| `../adapter/client/src/mcbc/testhooks/` | a loopback HTTP API for automated tests; off unless the JVM is started with `-Dmcbc.testhooks=true` |

The client planner's behaviour is checked headless, without a Minecraft client, by `../tools/client-check.sh`.

## License

MIT. See [LICENSE](../LICENSE). The bundled Noto Sans and Noto Sans Mono fonts
(`adapter/client/resources/assets/mcb-client/font/`) are under the SIL Open Font License 1.1 (`ofl.txt` there).
Meteor Client (GPL-3.0) and Baritone (LGPL-3.0) are not bundled; the mod only calls them when they are installed.
