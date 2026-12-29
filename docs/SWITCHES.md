# Switches

Every `MCB_*` environment variable the bot and its harness still read, one row each.

How they work. A switch is an environment variable read when its class loads. The switches still under test with a
baked-in default are listed in `core/src/mcb/bot/Sw.java` (`Sw.DEFAULTS`) and read through `Sw.env`: a variable that is
set always wins, `MCB_<X>=off` turns one of them off, and `MCB_STOCK=1` turns every baked-in default off at once (each
one's behaviour without it). Every other switch is off, or at the default shown here, unless it is set.

The rule (checked by `tools/check-switches.sh` in CI): every switch the code reads has a row here (or a default in
`Sw.DEFAULTS` and a row here), and no doc names a switch that no code reads. A new switch needs its row in this file or
CI fails. A switch is temporary: a behaviour that proves itself becomes permanent code with no switch, and one that is
rejected is removed together with its code.

## Switches under test (baked-in default)

The 20 entries of `Sw.DEFAULTS` that apply everywhere (the survival-world-only ones follow). Turn one off with `MCB_<X>=off`, all of them with `MCB_STOCK=1`.

| switch | default | what it does |
|---|---|---|
| `MCB_ANYFACE` | 1 | Any face within reach whose block can take the click will do (a back face, one behind a wall): the click is sent as a forced hit, for placements and breaks alike; no sight of the face is required. |
| `MCB_ATTACHFIRST` | 1 | Choice of the next cell: a cell with nothing to attach to but a cell still to come beside or below it waits for that one (penalty `MCB_ATTACH_PEN`); only cells with no such neighbour start a new part on a temporary support. |
| `MCB_ATTACH_PEN` | 1000 | `MCB_ATTACHFIRST`: the cost added to a cell that waits for its neighbour (300 when the variable is off). |
| `MCB_ATTACH_MINH` | 3 | `MCB_ATTACHFIRST`: only cells with at least this many empty levels under them get the penalty (0 = all). |
| `MCB_CATCH` | 1 | Where falls hurt: when the fall at landing would be `MCB_CATCH_MIN` or more, the bot sneaks and places scaffolding on the floor under it, which cancels the fall; the piece is booked as a temporary block. Also read by the client mod's safety check. |
| `MCB_CATCHSIDE` | 1 (owner 12-13; `off` turns it off) | (default3 12-13, owner: fall catch "near 100% reliable"; with MCB_CATCH) A landing with no full flat top (fence, carpet, lantern, chain, slab, stairs: the catch's "nofloor") gets its scaffolding piece in the nearest neighbouring column that can hold one (free cell, sturdy top under it, the piece's top above the landing's top, room above); the bot clicks that floor's top face and steers into the column, sneaking once over it. Counters catchSideFires / catchSideSaved. |
| `MCB_CATCHSIDE_MIN` | 6 | (with MCB_CATCHSIDE) the side catch acts only on falls predicted at least this many blocks: shorter ones were never saved in the drop test, and in builds their prediction was often wrong (acting cost passes). |
| `MCB_BLOCKDOWN` | 1 (owner 12-13; `off` turns it off) | (default3 12-13, owner's catch design step 3, legal variant) Body.blockDown: down a drop no landing can catch with loose full blocks only: a block on the side face of the block underfoot toward the drop (walk onto it, sneaking), then repeatedly a block on the BOTTOM face of the block underfoot and break the one underfoot (a 1-block drop), until the rest is a harmless drop. Scaffolding cannot do this: by the game's rules (ScaffoldTable) a piece never survives under a block or beside a plain block. Counters bd*. |
| `MCB_EXACTSELF` | 1 (owner 12-14; `off` turns it off) | (default3 12-14, straggler repair; only after the main programme, v2) Placing.exactClick answers from the placement table when the bot's own body overlaps the target cell (it is planned from another stance, where the body is not in the way): without it the game refuses the block for the body in the way, every stance looks bad and the bot never moves off (a4fe10w0: a carpet over the wire it stood on). |
| `MCB_ENDDOWN` | off | (default3 12-14, straggler repair) With MCB_BLOCKDOWN: stranded when the end game begins, the bot first climbs down with loose blocks (Body.blockDown, as STRANDHOLD does during the build), then cleans up (23ad37w1: stranded on a slab ledge 5.5 up, the whole clean-up failed). Counter endDowns. |
| `MCB_ENDMEND` | tidy | The repair at the very end (the last pass over cells the bot broke out itself) and the scaffolding it puts up after all: `tidy` gives the new pieces one clean-up of their own, breaking nothing of the build; `ban` lets the pass put up none; `off` neither. In the end game's turns, the clean-ups that are to put nothing up hold to it under `tidy` and `ban` (errands inside them cleared the rule). |
| `MCB_SAFEPUSH` | 1 | Where falls hurt: the unstuck push goes only if each of the next two cells that way is a wall or has footing no deeper than the planner's capped drop. |
| `MCB_CLIMBH` | 12 | Route search estimate: height still to go costs this much a level (climbing a standing column) instead of the new-column cost, so a standing column is found when the goal is high up; `1` = the climb cost. |
| `MCB_KEPTOUT` | 1 | A bot that may break out (shut in, or in the last clean-up) asks for the way to a new column with searches that are kept from spot to spot; off = up to four searches from zero for every spot (minutes of thinking). |
| `MCB_CLIMBH_SCOPE` | 1 | `MCB_CLIMBH` applies only with a finite supply where falls do not hurt (the capped depot); off = everywhere. |
| `MCB_EAT` | 1 | Eat when the food bar is down to 14 (or below 20 while hurt) and something to eat is carried. |
| `MCB_KITOWNTOOL` | off | (not measured) Client mod only, with `MCB_TOOLS`: also when a kit was picked from the inventory (every survival build), a block is broken with the player's best tool for it, silk touch where the block is wanted back and no tool with 10 uses or fewer left. Off: the first tool with the kit's item id, whatever its enchantments. Gathered builds (they spare their tools) are not changed. |
| `MCB_TOOLS` | 1 | Break with the kit tool that fits the block, when it is carried (and the survival harness clears the box at that tool's speed). In the client (no kit): with the player's own best tool for the block, silk touch when the block drops itself only with it and the build uses it; the player's tools stay on the hotbar while other slots can make room, and never go into a supply container. |
| `MCB_HUTNIGHT` | 1 | At nightfall into the supply hut, the doorway walled off from inside with two temporary blocks, the night waited out; in the morning the blocks come down and work goes on. |
| `MCB_RECOVER` | 1 | Survival env: full item recovery after a death (off = walk back and pick up); items floating in water count as lying. |
| `MCB_RECOVER_WAIT` | 1 | With `MCB_RECOVER`: before going back, wait in the hut while hostile mobs are near the death spot (as long as the despawn timer allows). |
| `MCB_HOPPERFLOOR` | 1 | A hopper counts as a full block to stand on (its rim), so a bot on a floor of hoppers is not stranded; `2` = also a bot sunk into a hopper's bowl stands on the rim. (reach 12-08; switches had removed it as an untaken candidate, the merge keeps it.) |
| `MCB_SWEEPBACK` | 1 | A cell a sweep put a block into but did not finish (snow short of layers, a slab not doubled) stays its column's next cell, so the main pass comes back to it; `2` = any unfinished cell (cost 12 % ticks on b2fd8aad). |
| `MCB_CHESTAIM` | off (was 1 in every env from 12-10; replaced by `MCB_CHESTDIRECT` 12-11; `1` gives it back when CHESTDIRECT is off) | (survmid) A container is clicked with an aim that hits the container block itself (`aimAtBlock`; ANYFACE's forced hit), not at its fixed centre point, which from a close stand is seen past the edge of the chest above: in the survival hut the lower chest under the spare-kit chest was read and restocked as the spare kit. Falls back to the old point. |
| `MCB_CHESTDIRECT` | 1 (every env; owner rule 12-11: replaces CHESTAIM, equal on survival seed 0 + ChestDirectCheck 35/35; `off` turns it off) | (survmid, owner 12-10: "don't cast a ray for the chests ... just send a packet to open the chest") Every container click (survey, restock, put back) is a use-on-block for the intended container's own position, made as a forced hit (ANYFACE's mechanism): the face whose normal points most toward the eye, a point on that face nearest the eye. No look ray, no visibility check, no turn; the server's reach is the only rule. Container stands were already chosen by reach only (no sight), so they are unchanged. Wins over `MCB_CHESTAIM`. Row column `chest_directs`. Check: `mcb.headless.ChestDirectCheck` (stacked chests, a double chest, a chest under glass, a barrel; 7 stands each incl. below: the intended container opens and 64 items move). |
| `MCB_LEFTCLEAR` | 1 (survival only; owner 12-11: on although the seed-0 A/B was NOT SHOWN; `off` turns it off) | (survmid, survival runs only) After the late kinds, before the end game, the box is cleared once more with the first clear's rule (SurvivalRun/ClientRun `clearable`): blocks the first clear could not reach (high on the box edge before anything stood there, leaves the bot stood on) are otherwise never tried again and stay as leftovers. Trace events `clear_left` (always) name each cell a clear gave up on, with the reason. |
| `MCB_CLEARTRAP` | off | (client world, builds whose caller asks for it) The box clear accepts a stance whose way out needs digging. |
| `MCB_CROUCH` | off | (client world, builds whose caller asks for it) Placing also from spots only a sneaking body fits (1.5 high). |
| `MCB_STAIRSFIRST` | off | (client world, builds whose caller asks for it) A stairs cell under a natural roof is built before the floor in front of it. |
| `MCB_LEFTPAIR` | 1 (survival and the client mod; narrow-switch rule 12-12) | The clearing passes (left clear, clearBox) do not take down the second part of a two-part block (an extended piston head, an upper door/plant half, a bed head) whose first part stands correct: breaking it takes the correct part with it (abd9b6a5: both sticky pistons lost in the left clear). |
| `MCB_FLUIDS` | 1 (every env; `off` turns it off; it was off for a while after a run drowned in its own pour) | (idea-fluids) After repair, a pour phase (`core/src/mcb/bot/Pour.java`) gives the schematic's water and lava source cells and waterlogged blocks from a bucket. Bodies are 6-connected wet cells of one fluid, each flood-simulated on the world as it stands (down without limit, sideways 7 for water, 3 for lava). A body is skipped if its fluid would leave the box, wash a block away, meet the other fluid or reach a temporary block. Water goes before lava, lowest cells first. Buckets come from the supply (`Site` adds them to the requirements). Each pour is a real item use with an aimed look. In a build with something to pour the bot never stands in a fluid (no stand in water or lava) and keeps 1 cell from lava. Poured fluid that the target wants is not a stray. The full clean-up runs after the pours. The judge is unchanged unless `MCB_FLUIDJUDGE` is set. Its flood check counts an open fence gate as holding fluid, as the game does. Lava is poured while the build goes up, as water is (cells above it wait; a place on temporary blocks if none serves), and the client's lava stop passes over lava where the schematic has lava. |
| `MCB_VINEGROWN` | 1 | Vines that grew from the vines of the build are left where they are (they count as right, like grass that spreads; that part is in the judge and has no switch). |
| `MCB_WATERHOLD` | on (`=off`) | A pause or stop of a build (not of a live gathering run, which recovers by itself) with the player in running water keeps him: back to the last dry footing beside him, else where he is, until a movement key (seen at a farm: paused "in water", drifted down a drop into lava). |
| `MCB_COUNTDECOR` | on (`=off`) | Blocks without a collision box are decoration to judge and builder, so a build without its cane said PASS, missing 0. On: cane, saplings, torches, rails and redstone (wire, lever, buttons, pressure plates, tripwire) are counted and repaired like any block; flowers, grass and the like stay decoration. The judge's survival rule then sees the schematic's water (cane beside it is not "cannot stay"). Not in mcsim/fastsim. |
| `MCB_CARPETDOOR` | on (`off` turns it off) | A closed door or gate is walked through from and onto a floor up to 3/16 high too (carpet, one layer of snow). Before, both floors had to be level with the block: a carpeted room with a closed door had no way out (ea71f9f5: the bot stayed in it, 33,000 blocks missing). |
| `MCB_DEEPOUT` | 1 (`off` turns it off) | With `MCB_FLUIDS`: water sources (and water plants) that touch each other in a body deeper than one layer are not part of the build: no bucket, no pour, not judged; what only stands beside such water is judged as if it were not there. Water that runs into it is left out with its sources (it would flood the empty basin). Blocks touching it are built dry. The player is told how many. |
| `MCB_LOWPILLAR` | 1 (`off` turns it off) | A column of temporary blocks also from soul sand and mud (14/16 high): the jump from there carries the feet over the second level, so the block goes on top of the soul sand and the bot stands two up; and back down into that cell. Before, a bot at the foot of a shaft with such a floor had no way up (8303b52f). Only the builder's walker, not the client's own walker (`Nav.lowPillar`). |
| `MCB_LOWSTEP` | 1 (`off` turns it off) | From a floor at most half a block high (a shut trapdoor, a carpet), where nothing beside can be stood on and a block or open trapdoor reaches up to the level of the floor's cell there: a temporary block goes on top of that, and the bot steps up onto it and goes on from there. Before, a bot on shut trapdoors between a wall and open trapdoors had no way out (09be98d2). Only the builder's walker. |
| `MCB_MINEHEAD` | 1 (`off` turns it off) | Breaking a way out sideways from a floor inside the cell (soul sand, a slab): where the head reaches into the third cell up, that one is broken too, also when it is the only one in the way. Before, the two lower ones were broken and the bot had no way (8303b52f). |
| `MCB_SUPPLYFIX` | 1 (survival, client env and client mod; owner Q1 + Q5 12-11, recovery bundle) | (survmid, owner 12-09) When the way to a container's registered stand fails (the supply hut burned or was blown up, the way is blocked, the floor before the chest is gone), the bot looks for another stand in reach of the container (no hazard; nearest first; `_TRIES` 12 routes, with digging), else waits `_WAIT` (600) ticks and tries again, at most `_WAITS` (6) times, before it is stranded as before. A container that is gone is dropped from the list. Restock and survey. |
| `MCB_SUPPLYWAITCAP` | 1 (with SUPPLYFIX: survival, client env, client mod; narrow-switch rule 12-12) | (survmid) With MCB_SUPPLYFIX: its wait-and-retry for an unreachable container waits only while waiting can help (a hostile mob within 16 blocks, or night/thunder), and never again for a container whose recovery failed twice (3aa40858 client: 336 waits and a FAIL; SUPPLYFIX off: PASS). |
| `MCB_TREEFELL` | 2 (survival only; owner 12-11, the narrow form) | (survmid, owner 12-10: "teach the bot what a tree is, and that chopping a tree's logs causes its leaves to disappear", levelling only) In the clear (clearBox): a tree = 26-connected natural logs + the non-persistent leaves within leaf distance 6. At a log or such a leaf the bot chops every log of that tree it can reach (also outside the box: those logs only, BuildState.mayBreak treeAllow), leaves the leaves to decay, goes on with the clear and the levelling, then breaks the leaves still there (after waiting at most `MCB_TREEFELL_WAIT` = 2,400 ticks from the felling). Rows: `tree_felled`, `tree_logs`, `tree_logs_left`, `leaves_decayed`, `leaves_timeout`; in every arm: `leaves_hand` (leaves broken in a clear), `clear_ticks`, `leftover_leaves` (box cells to be air holding leaves at the end). |
| `MCB_TREEFELL_WAIT` | 2400 (600 with `MCB_TREEFELL=2`) | See `MCB_TREEFELL`: the most ticks the felled trees' leaves are waited for (from the first wait) before the ones still there are broken. |
| `MCB_LEVELGAP` | 1 (survival only; with TREEFELL, owner 12-11) | (despawn) MCB_LEVEL's fill: a failed dip cell is retried after the rest of its layer; a walk-through plant counts as fillable in the column scan (a flower at a dip bottom was taken for the ground and the column dropped as too deep) and is broken first under a one-cell allowance (BuildState.levelAllow). |
| `MCB_SUPPLYFIX_TRIES` | 12 | See `MCB_SUPPLYFIX`. |
| `MCB_SUPPLYFIX_WAIT` | 600 | See `MCB_SUPPLYFIX`. |
| `MCB_SUPPLYFIX_WAITS` | 6 | See `MCB_SUPPLYFIX`. |
| `MCB_SUPPLYFIX_ROUNDS` | 4 | See `MCB_SUPPLYFIX`: after the repair, a bot that was cut off from its chests during the run and whose build still fails waits (`_WAIT` x `_WAITS`), forgets the stranding and repairs again, at most this many rounds (two rounds that place nothing end it). |
| `MCB_PITESCAPE` | 1 (survival, client env and client mod; owner Q1 + Q5 12-11, recovery bundle) | (survmid, stranded recovery) Cut off from its chests while standing below the site's floor (a dip it filled round itself, a cave it fell into; the last-resort searches never break ground under the floor): the bot climbs out on its own column (breaks the block over its head unless it is lava, water or a container; a finished build cell there, e.g. floor it laid over its own pit, is put back later as brokenOut; outside the box only natural ground (dirt, stone, sand, leaves, ores ... as the quarry digs), one cell at a time; a loose block under its feet, or a scaffolding block when no loose one is left; a loose block under its feet; again) until it stands at floor level or higher and a route to the chests exists. Events `pit_escape`, `pit_escape_end`. |
| `MCB_PITESCAPE_MAX` | 40 | See `MCB_PITESCAPE`: most blocks one climb puts under the bot. |
| `MCB_ATTACKREL` | 1 (survival, client env and client mod; owner Q1 + Q5 12-11, recovery bundle) | (survmid) A break that follows an open screen (a chest, the inventory for a tool swap) first lets the attack key up for one tick: the client keeps its attack delay at 10000 while a screen is open and clears it only on a tick with the key up, so a break started with the key held never swings. |
| `MCB_ENDBREAK` | 1 (every env) | Before a click on a door, gate or trapdoor the bot lets one tick pass if it still counts as breaking a block. The game drops a use click in that state; the step through the door was then barred for good and the bot shut in its own hut (23d2277e, survival, start 1, 1,853 pieces left). `off`: no such tick |
| `MCB_DOORHALF` | 1 (every env) | After opening the lower half of a door the bot waits up to 10 ticks for the news of the upper half instead of clicking that too, which shut the door again and barred the step for good. off: as before. |
| `MCB_LEFTCLEAR` | 1 in survival (see the row above; this older row said off) | (survmid) After the late kinds, before the end game, the box is cleared once more with the first clear's rule (SurvivalRun/ClientRun `clearable`): blocks the first clear could not reach (high on the box edge before anything stood there, leaves the bot stood on) are otherwise never tried again and stay as leftovers. Trace events `clear_left` (always) name each cell a clear gave up on, with the reason. |
| `MCB_STRANDHOLD` | 1 (survival, client env and client mod; owner Q1 + Q5 12-11, recovery bundle) | (survmid) Stranded (no way to the chests) is not a reason to give cells up: before the 'blocked when nothing else was left' flush and before a cell is skipped as 'stranded without material', the bot tries to get back: rounds of FLOOD_SEAL unstrand (water) -> MCB_PITESCAPE climb (below the floor; needs that switch) -> a wait -> the way to the chests again. Still stranded: the cell is put off, not skipped. Trace events `strand_hold` / `strand_hold_end`. |
| `MCB_STRANDHOLD_ROUNDS` | 3 | See `MCB_STRANDHOLD`: rounds per hold. |
| `MCB_UNTRAP` | 1 (survival only; owner OK 12-11 for the next bundle, narrow path; `off` turns it off) | (despawn; tested by variance 12-11) End-game clean-up: before every piece left is given up because no route works from where the bot stands, get it out first (below the floor: the pit escape `Moves.pitEscapeAny`; then its own temporary blocks next to its feet/head cell are broken; step-down from natural leaves outside the footprint) and try the clean-up once more. Trace event `untrap`. |
| `MCB_UNTRAP_MAX` | 3 | See `MCB_UNTRAP`: untrap attempts per run. |
| `MCB_EGESCAPE` | 1 (survival only; owner OK 12-11 for the next bundle, narrow path; `off` turns it off) | (variance 12-11; needs `MCB_UNTRAP`) The untrap's water step: with the feet in water (no stand under MCB_FLUIDS, so no route starts there and the pit escape cannot pillar), FLOOD_SEAL's unstrand first (seal the water round the bot, the feet cell drains), then the untrap as before. Trace event `egescape`. |
| `MCB_STRANDHOLD_WAIT` | 600 | See `MCB_STRANDHOLD`: ticks waited in a round (the first round does not wait below the floor). |
| `MCB_STRANDHOLD_MAX` | 12 | See `MCB_STRANDHOLD`: most holds in one run. |
| `MCB_CREEPER` | 7 (survival, client env and client mod; owner Q1 + Q5 12-11, recovery bundle; was off) | (survmid) With MCB_FIGHT: a creeper within this many blocks (e.g. 7) starts the fight, not only one within 4, so the sword is in hand, its meter full and the view on the creeper when it walks into reach (at 4 a blast usually came before the second hit). |
| `MCB_CREEPER_WAIT` | 100 | See `MCB_CREEPER`: ticks a fight waits for a creeper that is still coming. |
| `MCB_SURV_MOVECHEST` | off | (survmid, harness test hook) At this tick the survival runner moves the first storage chest's contents into a new double chest beside the hut's porch and removes the old chest (tests MCB_SUPPLYFIX's rescan). |
| `MCB_SURVEYDIAG` | off | (survmid, measuring only) Survival runner prints the kit as filled per chest half and as the bot's survey read it (`FILLDIAG`, `SURVEYDIAG` lines). |
| `MCB_LOGOFF` | `night` (survival only; owner 12-10) | (survmid, survival harness + bot; `off` turns it off, rows then say `surv_env` 2 instead of `2+logoff`) `night`: in the walled hut at nightfall the bot logs off; the harness (Env.logoff) logs the player out (PlayerList.remove), releases the site's forced chunks so they unload by the vanilla ticket rules, runs the server with nobody near until morning (cheap ticks; time and weather go on), then logs the same profile in again (placeNewPlayer, saved data read back) and pins the site again. The time offline counts toward the run's clock. Row columns `logoffs`, `logoff_ticks`. |
| `MCB_SEALGROUND` | 1 | The "would this placement shut me in?" check is asked only once the bot stands (it was skipped for the ticks of a fall). |
| `MCB_FREELOOK` | 5 | Where no stance gives a dropper, dispenser, observer or piston its facing with a real look, it is clicked with a free look (the look sets the facing; the ray need not hit the clicked block: allowed on 9b9t, owner 12-07); `5` = a piston only after the end game; `1`-`4` earlier forms. Each use is a trace event. Set `off` on a server that checks the look against the clicked block. |

### In a survival world only (default3, 2026-12-08)

Baked-in defaults that apply only once the survival env has declared a survival world (`Sw.survivalWorld()`, at the
start of the survival boot); elsewhere (depot, capped, client env, the singleplayer and client mods) each is off unless
set, and set it acts everywhere. survival3's recommended set without `MCB_ROPENIGHT` (owner 12-08). Listed in
`Sw.SURVIVAL_ONLY`.

| switch | default | what it does |
|---|---|---|
| `MCB_STRAYBOX` | 1 | Only blocks inside the build box can become strays (reconcile). |
| `MCB_LAVAGUARD` | 1 | Lava is an obstacle with a one-cell margin: no stand with lava beside the feet, the head or the floor. |
| `MCB_LAVAWAY` | 1 | No way through lava: the route search does not drop, dig or let go of a ladder down a column with lava between here and the floor, and does not walk from a floor lower than a full block (soul sand, farmland) onto a piece of scaffolding that hangs on its neighbours: such a piece bears only feet that come in at its bottom or higher. A bot that is in lava already may still go down out of it. |
| `MCB_SNOWGUARD` | 1 | Powder snow is an obstacle (not walked into, not stood in). |
| `MCB_SWIM` | 1 | Water is swum through at its surface. |
| `MCB_WATERMOVE` | 1 (`off` turns it off) | (on by default) Movement in water (`WaterSteer`; includes `MCB_SWIM`, and the way out onto a bank one block up where the water is deep enough for it): with any part of the body in water the push of the stream is worked out from the levels round it and steered against, walking and standing still; no sneaking, sprinting or normal jump there; in deep water it stays afloat. The planner wades through shallow water, running or still, with the head dry, and the client pauses "in water" only after 2 s under or 60 s without getting anywhere. |
| `MCB_WETLID` | 1 (`off` turns it off) | Afloat in water with a block two over it (iron bars, glass) and a bank one up beside: a search that may break its way breaks that block from the water and goes out over the bank; the block is put back later. Not with water or lava over that block or beside it, nor with sand over it. Before, the block held the head down and the bot floated there to the end (8303b52f start 3: 1,935 missing). |
| `MCB_FLOODSEAL` | 1; `place` in the client env and the client mod | Water-bearing neighbours are sealed with a loose block before a break opens them; ice is broken with silk touch; water in a target cell is placed into. `place`: only that last part, and only from stands reached without wading (the client mod pauses when the player is in water). |
| `MCB_SNOWDIG` | last | Powder snow in the way is dug out with the shovel (route steps); `last` = snow steps only in a second search after one without them found no way. |
| `MCB_CELLCLEAR` | 1; also in the client env and the client mod | A target cell held by another block breakable by hand in reasonable time is cleared and then placed, instead of skipped; never one the clear before the build may not break (supply containers, blocks the preview leaves). |
| `MCB_CLEARSTOCK` | 1 | A trip to the containers before clearing the box, so the clearing has temporary blocks at hand to climb back out. |
| `MCB_SURV_SLACK` | 3%,1 | Survival env kit: extra material of each kind; `<p>%[,<min>]` = max(min, ceil(n * p / 100)), anything else set = n + max(4, n/20) (the round-1 formula), off = the exact bill. |
| `MCB_FIGHT` | 1 | At safe points (each tick of a walk, before a break, before each cell, at route searches) a hostile melee mob within `MCB_FIGHT_R` is fought with the kit sword: the view turns toward it over a few ticks (`MCB_FIGHT_TURN`), and the attack goes only when the crosshair's own pick hits the mob within reach and the cooldown is full, after 0..`MCB_FIGHT_JITTER` ticks. Needs a sword (the survival kit; the client mod hands none). |
| `MCB_EAT_HP` | 18 | With `MCB_EAT`: eat (food under 20) whenever health is under this (14 when off). |
| `MCB_TILL` | 1 | Farmland cells: dirt is placed, then tilled with the kit hoe. |
| `MCB_HARVEST` | 1 | Out of stock of a natural block the build needs (dirt, grass, sand, ...): it is dug from the ground round the site, clear of the build and the containers, with the silk-touch tool. |
| `MCB_TOOLWORK` | off; 1 in the client mod for builds that ask for it (`BuildSetup.toolWork`; `/mcbc build` does not; `off` turns it off) | Farmland and dirt paths are built as dirt, then a hoe or shovel is used on them, instead of placed from the farmland and path items no survival player has. Survival has `MCB_TILL` for farmland. |
| `MCB_GRASSDIRT` | 1 (survival; in the client mod only for builds that ask for it: `BuildSetup.grassDirt`) | The bot treats grass under a block that kills grass as satisfied by dirt, as the judge does. |
| `MCB_RETURNCELL` | 1 | Client mod, builds without supply chests: the cell the way-out checks lead to lies beside the build when the player stands in it; before, that cell of the build stayed empty ("missing 1"). |
| `MCB_OWNRESERVE` | 1 | Builds without supply chests: of a block that is lost when broken (glass, panes) only what is carried beyond the build's need counts as reserve for breaking one's way out. |
| `MCB_OWNDROPS` | 1 | Out of a block, client mod: the bot first picks up what of it lies about, climbing with temporary blocks if need be, and only then asks the player and waits. |
| `MCB_REPAIRTWICE` | 1 | The repair at the end goes over the bad cells twice: first only with ways that take no finished block out (a leaf before a door's opening), then with any, as before. |
| `MCB_GREWIN` | 1 | A natural growth (vines, snow, ice, mushrooms, cane, short grass ...) that came into a cell the build leaves empty, after that cell was clear in this run, is neither left over nor a stray. Not counted as grown: what is back within 100 ticks of being cleared (a refused break), and what the bot holds in its hand. The record is in memory only: after a restart what grew in before counts as left over again. `off`: counted as before. |
| `MCB_SHORTCOL` | 1 | A climb of the clean-up that ran out of blocks and broke nothing is remembered (blocks, height above its ground). While bag and containers hold no more than that, a piece 7 or more above where it came gets only ways whose blocks the bot holds (walking, a short bridge); one that wants more than the failed climb had is given up, one line each. More blocks clear it. |
| `MCB_LEVEL` | 4 | Before building, the dips under the footprint up to this deep are filled with the loose block (cut first); see `MCB_LEVEL_MAX`, `_KEEP`, `_CARRY`. |

## Switches under test (off by default)

| switch | default | what it does |
|---|---|---|
| `-Dmcbc.bridgeEnd` | on | Gather run: when no loose block is left that Baritone may place, Baritone is stopped at the next safe point before its list is emptied. Off, the list goes at once, and it can walk off the end of the bridge it is laying (scene bridge-end: dead, 46 deep). |
| `-Dmcbc.bridgeStand` | on | Baritone (any path, a gather run's or a typed one): a path under way whose next step wants a block, the bot crouching, the feet unmoved and nothing swung for 8 s (gaps in the crouch of up to 1 s do not count; not while eating, hurt, in water or with a screen open): the path is taken back, the bot walks crouched to the middle of the block that carries it and the order is given again; at most 3 times at one spot, with a log line each time. Off, a bridge step whose aim misses its ledge's edge by a hair stands for as long as the run lasts. |
| `-Dmcbc.homeLift` | on | Gather run, the way home: 12 or more below home, when four searches from the same place found no way, the bot goes 8 blocks up first and asks again from there. Off: it asks again and again from where it stands. |
| `-Dmcbc.jobs` | on | Job memory: a gather-and-build is kept on disk (config/mcb-jobs) and goes on by itself after a crash, a restart, a kick or up to three deaths; never after /mcbc stop or after the player left (then /mcbc resume). `off`: nothing is kept, a job ends with the game. |
| `-Dmcbc.walkBlocks` | on | On the walks a run begins with, before its first round (to what a death dropped, back to the site), Baritone may put down the dirt, cobblestone and the like the bot carries by then. `off`: nothing, as before: with an empty bag at the start it stayed so all the way. |
| `-Dmcbc.siteGround` | on | Gather run: it does not mine the ground under home and the chests for the loads, nor what already stands where the build wants it; a step with more than 64 blocks still to get also leaves the ground beside and under the build box (6 each way) alone; when none is found farther off, the ones beside the box (not under it, home or a chest) are taken after all. `off`: as before. |
| `-Dmcbc.bulk` | auto | Gather run: a build whose material is over one inventory load is gathered a load at a time into chest caches (or carried shulker boxes), then carried to the site. `auto`: above the size limit; `on`: any size; `off`: never. The caches are written to a ledger, and each is opened and checked before it is used or broken. |
| `-Dmcbc.recover` | on | Gather run, recovery rules: after a failed step it goes on another way (again, from elsewhere, the thing set aside, home and afresh), at most 40 rounds or 60 minutes without gain, then it ends and says why. Not in the Nether. `report`: only says in the log when it seems stuck or slow. `off`: three equal failures or one failed walk home end the run. |
| `-Dmcbc.bulkMinSlots` | 48 | `mcbc.bulk`: the size limit of `auto`, in inventory slots of material. |
| `-Dmcbc.holeOut` | on | Gather run: in a flooded one-wide hole whose edge it can't reach, the bot that came up for air there twice digs a step into the wall above the water and gets out. `off`: it waits for a way of Baritone's, which digs nothing beside water. |
| `-Dmcbc.bulkBatchSlots` | 16 | `mcbc.bulk`: slots of the goal gathered before it is put away. |
| `-Dmcbc.bulkFullFree` | 4 | `mcbc.bulk`: a load is put away when the inventory has this few free slots left. |
| `-Dmcbc.bulkSiteR` | 30 | `mcbc.bulk`: within this many blocks of the build site, material goes straight into a chest at the site. |
| `-Dmcbc.bulkShulker` | true | `mcbc.bulk`: `false` leaves carried shulker boxes unused. |
| `-Dmcbc.ledger` | `<game dir>/mcb/gather-ledger.tsv` | `mcbc.bulk`: the ledger file. |
| `-Dmcbc.clearTools` | on | A gathered build whose box holds 12 or more blocks that want a pickaxe (stone, ores) has stone pickaxes for them on its goal (121 blocks each, 18 at most), counted at the plan and once more beside the box. They are left out, and the build goes on, when they can't be had. `off`: what is there is dug out with what is carried, by hand if need be. |
| `-Dmcbc.clearOres` | on | A gathered build digs ores (also in deepslate) out of its box before it builds: up to 500 ticks a block by hand. `off`: what takes longer than `maxClearTicks` (200) by hand is left standing, as in a build that was not gathered. |
| `-Dmcbc.spareClear` | on | A gathered build breaks a block whose own tool it does not carry (gravel, dirt without a shovel) with nothing that wears in hand. `off`: with whatever tool is held, which wears it out. |
| `-Dmcbc.moreTemp` | on | A gathered build with 256 blocks or more still to place that runs out of temporary blocks pauses, the run fetches more (32, 64, 128, 128) and it goes on. `off`: it goes on without them. |
| `-Dmcbc.concrete` | on | Gather run (`off` turns it off): makes concrete from powder set in one water cell and mined back with a pickaxe. A colour that cannot be had is left out of the build. |
| `-Dmcbc.deepOut` | on | Gather run: 10 s on one spot, or 30 s in all, far below the base with no way out, it digs out through natural ground 8 and more under the lowest container of the base (one more than 16 below the start is not counted). `off`: it stands there until the run fails. |
| `-Dmcbc.climbLater` | on | Gather run, the way home: a bot far below home with nothing to climb with is asked again every 20 s whether it has dirt by now. `off`: asked once. |
| `-Dmcbc.wetSite` | on | A build site under water (three deep or more on more than half of the box floor, or two deep or more over a floor up to 3 blocks down in the ground, and nowhere air at head height in it; water of the build's own does not count) is refused when it is placed (`/mcbc build`, its preview, a Litematica placement) and before a gather, which then gets nothing. `off`: it gathers everything first and fails at the site. |
| `-Dmcbc.waterSky=on` (client) | off | Filling buckets: the search for water does not end after 49 chunks at the first cave water, but goes on (up to 200 blocks) until it has seen some open to the sky or none still to come can be better; the way to a pool gets 2 s more for each block up or down. Off: a flooded cave under the site hides the river 80 blocks away. On, the search can take up to a minute longer where all water is deep. |
| `-Dmcbc.safeStep` | on | Gather run, Baritone's walk: a step down one block with a fall beyond the landing that would leave less than 10 health (no water below) is taken Baritone's careful way, without running. `off`: it may run on off the edge. |
| `-Dmcbc.afterburn=off` (client) | on | A gathering run that has left lava or fire and still burns (up to 16 s) goes on with its work. Off: burning alone counts as the next of the six flights that end the run, with no fire near, and a new furnace is blamed for it. |
| `-Dmcbc.hotStation=off` (client) | on | A furnace or crafting table beside which a gathering run has fled from lava or fire twice is passed by; the next plan makes another. Off: it goes back to it until six flights in 10 minutes end the run. |
| `-Dmcbc.errandNatural=off` (client) | on | On its walks after a death the bot knows which containers belong to the land (it waits for the game's answer and keeps what its survey knew). Off: it takes them for a player's base there, where it may break and put down nothing |
| `MCB_RECOVER_NONIGHT` | off | Survival env, after a death: the bot that goes back for its items takes no hut night (up to 10,900 ticks, the drops last 6,000), neither before it sets out nor on the way; `MCB_RECOVER_WAIT` alone decides whether it waits for daylight. |
| `MCB_SIDEHEAD` | off | A cell the bot breaks or clears into from the side has no head room for a jump or a pillar while the block two above its floor stands (only feet and head height are opened). Off: taken as open, and a jump against that block may be planned; it fails and the route is planned again. Changes builder routes, not in mcsim/fastsim. |
| `-Dmcb.oldDoors` | off | Reading a schematic from before 1.13 (every `.schematic`, others by their data version): the two halves of a door are made to agree, facing and open from the lower one, hinge and powered from the upper one, as the files hold them. Off: every such door is hinged right, and its upper half counts as wrong. On, the content hash of an old build with doors changes: its cached `.mcb` file must be made again, also for the simulators, and its older rows do not compare. |
| `MCB_NSNKEEP` | off | (not measured) Picking up drops, reclaiming loose blocks and restocking leave the "put nothing up" rule of the last clean-up, the mending pass and BOUND in force. Off: the first drop picked up in such a pass allows new pillars and bridges for the rest of it. |
| `-Dmcbc.nightDrop` | on | Night falls and a wanted item just broken loose lies within a few steps, with no mob within 10 blocks: it is picked up before the bot digs in, for at most 5 s a night in all. Off: it digs in at once, and by morning the item is gone (a village's only bell) |
| `MCB_CANEFLOW` | on (`=off`) | (needs `MCB_COUNTDECOR`) The judge's survival rule also sees the schematic's flowing water (where a source or a waterlogged block of the schematic feeds it) and waterlogged blocks, so cane beside them is counted and not "cannot stay". Off: only source cells, and a farm by a stream passes without its cane. Makes the judge stricter there. Not in mcsim/fastsim. |
| `-Dmcbc.colShut` | on | Gather run, coming up for air under a ceiling: when the open water it swims to comes no nearer for 1.5 s (seen between two blocks corner to corner, where the body does not fit), it takes another way and digs if it must. `off`: it swims against the blocks until it drowns. |
| `-Dmcbc.pullOut` | on | Gather run, coming up for air: a bubble column over magma pulls the body down as soon as it touches it, and the jump key does not lift it any more. The bot steps out of such a column first, and takes none as its way up. `off`: it holds jump on the floor until it drowns. |
| `-Dmcbc.silkGet=off` (client) | on | Gathering: with a silk touch tool carried, ores, packed and blue ice, podzol, mycelium and mushroom blocks are gathered as themselves (the planner knows them as sources only then). Plain ice not (Baritone never breaks it); a tool in a chest is not yet taken for this. |
| `-Dmcbc.village=off` (client) | on | Gathering: more goods out of villages, looked up as hay is: the brewing stand of a church (only what the blaze rods at hand do not make), the bell of a meeting place (both walked up to and taken by hand, a bell also off the bottom of the pool under it), and carrots, potatoes and beetroot seeds from the fields. Nothing else the bot has gives these (`Sources.VILLAGE`). Only what the game itself built a village with, cell by cell from the village's own plans (hay likewise): a stand, bell or crop a player put into a village's house, or anywhere else, is left alone; so are the village's own fields within 32 blocks of a chest or barrel that is not of its plans (a player lives there), base known or not. `-Dmcbc.village=scene` (test scenes only) drops that. |
| `-Dmcbc.hay=off` (client) | on | Gathering: hay bales from villages, by hand; each is crafted into 9 wheat (targets, packed mud, bread). In singleplayer the game is asked which villages stand within 1,280 blocks of the site, and those are read, the nearest first (`TreeScan`, `mcb.gather.Villages`). Only from villages the game itself made: bales anywhere else are left alone, base known or not. `-Dmcbc.village=scene` (test scenes only) drops that. |
| `MCB_KEEPPANES` | 1 | Taking down a lone temporary block outside a wall: finished glass with no spare is broken only when there is no way through other blocks either, with one temporary block more if need be. |
| `MCB_LAVA_HANG` | 1 (`off` turns it off) | No scaffolding column is broken while the bot stands on a scaffolding piece it may hold up (within 7 steps, no column of its own) with lava as the first thing below. Without it the clean-up took away the ends of a bridge over a poured lava pool and the bot burned (scene bridge-over-lava). |
| `MCB_FLUIDS_KEEPOUT` | 1 (`off` turns it off) | With `MCB_FLUIDS`: once a lava source is poured, no route leads into the cells its body may flood (feet or head), dry as they still are; a bot already in one may walk out. Without it the bot crossed a half-filled lava trough and burned (507ec583, every start). |
| `-Dmcbc.furnaceFull` | on | Gather run, one furnace: all is smelted and the bag has no room for it: the step says so after 5 s ("no room in the bag for what the furnace made"), and the recovery rules act for a full bag. `off`: it says "the furnace ran out of fuel" after 30 s and tries the furnace again. |
| `-Dmcbc.spentBlock` | on | A temporary block that still goes down while the bot stops walking (`mcbc.bridgeEnd`), or is lost on the way straight down (`mcbc.comeOff`), counts as spent: the build starts with one fewer, never below 24. Off: it gathers the missing one first. |
| `-Dmcbc.comeOffIsland` | on | With `mcbc.comeOff`, while gathering: a minute on a few blocks in the air with no way to the ground (its own column and the bridge from it) and it goes straight down. Not where a whole column of its own beside it goes to the ground: that one it digs down. Off: only from a single block. |
| `-Dmcbc.comeOff` | on | Gather run, the way home: no nearer for 20 s while more than 3 above the site, on a block of loose stuff (dirt, cobblestone ...) with a fall of more than 3 under it, the bot goes straight down by its own hands: it breaks that block where the fall costs at most 2 health, else it first puts a loose block under it. The same while gathering after 30 s on a single block with such a fall on every side. `off`: it stands there until the time is over. |
| `-Dmcbc.longPaths` | on | Gather run, the way home: more than 64 blocks from home a path that brings no gain is dropped after 20, 20, 40, 80 .. 320 s instead of every 20 s, which turned the bot back half way round a detour. |
| `-Dmcbc.lavaShun=off` (client) | on | While gathering, once the bot has fled twice from lava at one place, breaking blocks within 3 of it costs the path search 100 times as much and a step there 10 times, so the way home leads somewhere else; a walk home that gets no closer for 30 s may lead past it again. Off: the same way is planned after every flight. |
| `-Dmcbc.lavaGain=off` (client) | on | While gathering, a flight from lava does not count towards the six that end the run when lava was shut off with a block since the flight before (at most 12 such flights in 10 minutes). Off: every flight counts, and one small pool ends the run. |
| `-Dmcb.sameSearch` | on | Clean-up: a stance or a tunnel that was not found is not searched for again while no tick has passed and the rules, the grid and the noted stances are unchanged (endGame calls the clean-up from several places; a stuck bot thought for minutes: scene-corner-over-slope, far-ground-much-dirt). Same answers, less thinking. `off`: searched every time. `check`: searched as well, and a different answer is counted (SAMESEARCH lines). |
| `-Dmcbc.wetBlockSolid=off` (client) | on | Baritone takes a solid block that holds water (mangrove roots, fence, leaves, stairs) as solid. Off: as plain water, and it walks against it (about 25 s at one root). |
| `-Dmcbc.clearTallPlant=off` (client) | on | Baritone clears a plant two blocks high (tall grass, large fern) at its feet before it pillars up. The same before it climbs or bridges onto a block it puts down where such a plant stands, and for a plant round its own eyes that stops the look. Off: it neither clears it nor sees past its upper half, and jumps on the spot for ever (seen: 500 s). |
| `-Dmcbc.farmWait=off` (client) | on | A container that is both named as a supply and the chest of a farm (`/mcbc farm add`), and in which mob drops were seen, counts as still filling: a gather that needs more of them than is there waits beside it, looks in every 10 s and goes on when there is enough. After 5 minutes without anything new it stops waiting, and also when, at the pace seen in the first 5 minutes or later, the whole wait would take more than an hour (`-Dmcbc.farmWait=MINUTES` for another limit). `off`: only what lies in the chest at the survey counts. |
| `-Dmcbc.keptBoxPath` | on | Gather run, while it fetches what a half-built build ran out of: the path search knows that nothing may be broken or put down in the build's box and goes round it. `off`: it plans through the box, is refused and stands still until the time is over. |
| `-Dmcbc.concreteWaterBack` | on | Gather run, only while concrete is wanted: the first water seen is remembered, and walked back to when none is within 64 blocks. `off`: never looked for |
| `-Dmcbc.floatForPath` | on | Gather run, the way home: after swimming up for air the bot stays at the surface until its next path has started (20 s at most; not with lava within 4 blocks). `off`: it lets go at once, sinks, and looks for the way from the bottom. |
| `-Dmcbc.wayDown` | on | Gather run, the way home: before it goes to a site 12 or more blocks below, the bot makes the stone pickaxes the way down needs (two uses a block), unless those it carries have that left. If they can't be had it goes without. `off`: it goes with what it has, and without a pickaxe stays standing on the rock above a deep site. |
| `-Dmcbc.farChest=off` | on | A supply container named beyond 64 blocks (and beyond `baseRadius`), up to 1000 blocks from where the plan is asked for (a mob farm's chest): `/mcbc supply add x y z` takes it out of sight, the survey walks there, looks into it and comes back, and the run takes from it; the builder does not walk there. `off`: only containers within `baseRadius`. |
| `MCB_FLUIDS_EARLY` | off | (idea-fluids, experimental) With `MCB_FLUIDS`: water is poured during the build once its body is contained, not only at the end (no gain measured on the fluid builds). |
| `MCB_FLUIDS_STRICT` | off | (idea-fluids) With `MCB_FLUIDS`: poured fluid may flow only into the schematic's wet cells (a body that would spill anywhere else is skipped). |
| `MCB_DRYSTOP` | 1 (`off` turns it off) | `MCB_FLUIDS`: a source that gave no water, or a stand no way leads to, is not tried a second time (some 240 ticks each); the next nearest ones are, and with none left, or after three trips to the supply without a bucket, the rest of the dry cells ask no more. Forgotten with every pour, every bucket filled, each round, and when the sources to take from change; |
| `MCB_FLUIDS_WETSIDES` | 1 (`off` turns it off) | `MCB_FLUIDS`: in the flood forecast a waterlogged block (fence, ladder, trapdoor) over an open cell runs to the sides too, as the game's sources do; a body that would leave the box or wash a block away that way is not poured. Off: such a block is taken to run down only, and its water may run out of the box. |
| `MCB_FLUIDS_HATCH` | 1 (`off` turns it off) | `MCB_FLUIDS`: a waterlogged trapdoor that opens by hand is filled too: the bot opens it, empties the bucket against the block beside or under it, and closes it again. Off, such trapdoors stay dry, and cane beside them does not stand. Iron trapdoors are not filled either way |
| `MCB_CANEWAIT` | 1 (`off` turns it off) | `MCB_FLUIDS`: sugar cane is not tried before it could stand (on cane, or on ground with water beside it). It waits without a click and goes in once the water is there; if none comes it is skipped with the reason "no water beside it". Off: it is clicked in vain on every pass. |
| `MCB_FLUIDS_SCAFMAX` | 32 | `MCB_FLUIDS`: the pour phase stops when it has put up more temporary blocks than this to reach pour stances. |
| `MCB_TAKEBEHIND` | `pour`: with `MCB_FLUIDS`, in builds with something to pour (`1` = in every build, `off`) | In the clean-up the bot takes the loose blocks of its way along before it leaves a level for one three or more below, instead of coming back up for them (scene `pen`). |
| `MCB_FLUIDS_WCAP` | no cap | `MCB_FLUIDS`: at most this many water buckets on the supply list. Without it: one for each water source and each waterlogged block of the build, 27 at most with more than 1,000 of them. `16`: the cap before. |
| `MCB_FLUIDS_LCAP` | 256 | `MCB_FLUIDS`: at most this many lava buckets added to the supply requirements. |
| `MCB_DEATHFAILS` | off | (headless "depot" runner) `1`: a run whose bot died does not pass, as in the client rows, also when every block already stands right (`BuildRun.Outcome.pass()`, the gate rows). Off: the blocks alone decide, and the status column says `died`. |
| `MCB_MULTIPOUR` | off | (`1`) `MCB_FLUIDS` with several bots that have chests of their own: the water and lava buckets go into the first bot's chests, and only the bot that has the solo repair pours, when its partners are done. Off: no buckets are stocked and the fluids stay dry. |
| `MCB_FLUIDJUDGE` | off | (idea-fluids) The judge counts the schematic's fluid source cells and waterlogging as part of the target (owner question open: fluids are not judged by default). |
| `MCB_PASSFULL` | off | (idea-fluids) The rows get a `pass_full` column judged as with `MCB_FLUIDJUDGE`; nothing else changes. |
| `MCB_FASTUNDO` | off | Taking a pillar down: when the next piece lies right under the one just broken, attack stays held on it through the fall, as a player digging down holds the button. |
| `MCB_MULTIFACE` | off | (spare-1227off, =1 turns it on: 338667d3 passed 6 of 8 without the plants, 4 of 8 with them) Vines, glow lichen, sculk veins and resin clumps with several faces in one cell are placed, a click and an item for each face (before: "cannot be placed by hand"). A face whose neighbour is still to be built waits and the column goes on; one that only a temporary block would hold is not placed; one nothing will ever hold is given up. Left out: a vine whose every face hangs from the vine above, a face lost later (not repaired, as with one face). A vine's top face under a block whose own top is not full (a bottom slab) goes on but drops at the next change beside it: the game's rule. Not in mcsim/fastsim. |
| `MCB_MUSHROOM` | off | (spare-1227off, =1 turns it on: 338667d3 passed 6 of 8 without the plants, 4 of 8 with them) Small mushrooms are placed: on mycelium, podzol and nylium in any light, elsewhere on a solid block once the light there is under 13 (sky or lamp, the hour does not matter). Until then the cell waits without a search for a stand, the column goes on. In daylight on other ground they stay out. The order of lamps and mushrooms is not planned. Not in mcsim/fastsim. |
| `MCB_AIMX` | off | For blocks that take their state from the click, the click search also tries the four edges of each face at the point nearest the eye. (reach: cost a dev130 build in the capped depot.) |
| `MCB_LOWCOL` | off | The stance planner also tries a lower temporary column (a second pass, up to 7 below the cell). (reach: gave nothing.) |
| `MCB_WIDECONE` | off | (noface probe 12-14) When no spot of the stance planner's step 1 gives the click, also the standable spots outside its set in reachDiag's box (dx, dz -4..4, feet -6..+3). |
| `MCB_HELPCHAIN` | off | (noface probe 12-14) A cell about to be put off after its 12th vain try with no face to click first gets one more try with the chained helper (a helper resting on a second helper), which the main pass otherwise allows only when nothing else may go next. Not in builds with pistons. |
| `MCB_CHAINRETRY` | 256 | (noface 12-14; default on, owner 12-16, depot A/B huge33 BETTER ON BAD CELLS, dev130 guard OK; `off` or 0 = the plain 6-neighbour retry) The retry of put-off neighbours after a placement follows the chain, up to N cells per placement: hanging columns of upright logs are built top-down in the main pass. |
| `MCB_CHAINR` | 2 | (noface 12-14; default 2, owner 12-16) With MCB_CHAINRETRY: the put-off cells within this Manhattan distance of a placed block are retried (2: also the cell whose helper spot the new block anchors). |
| `MCB_BUDGETX` | 1 | (noface probe 12-14) Every route search's expansion budget (callers' caps and the distance rule) times k. |
| `MCB_HELPEARLY` | off | `<mask>`, bit 1: in a build with pistons too, a cell with nothing to click on gets its chained helper as soon as the main pass has nothing else to do. (reach: gave nothing.) |
| `MCB_STAGE` | restart | (staging, headless runner; on; `off` = one stretch of 48 hours; the default leaves runs with a shorter limit and prepared rungs alone) A build that is not done after 48 hours but still makes steady progress goes on into the next 48-hour stage, up to `MCB_STAGE_MAX` stages. `restart`: each further stage is a new bot on the world as it stands (a player who logs back on); `cont`: one bot over all stages. |
| `MCB_STAGE_TICKS` | 3456000 | (with `MCB_STAGE`) Length of a stage in ticks (48 h). |
| `MCB_STAGE_MAX` | 8 | (with `MCB_STAGE`) Most stages of one build. |
| `MCB_DEPOT_FALLS` | off | (headless "depot" runner, staged or not) `1`: the bot plans as if falls hurt, with the client mod's limit of 3.5 blocks a drop. Without it the bot of a headless run jumps off its own high way unhurt and has to build a new tower to get back, which uses up the supply of huge staged builds. 4a761cdc, one play each: deepest fall 26.9 -> 3.4 blocks, 66,307 -> 77,756 ticks, both pass. |
| `MCB_STAGE_WIN` | 432000 | (with `MCB_STAGE`) The last ticks (6 h) over which progress is measured. |
| `MCB_STAGE_MIN` | 2000 | (with `MCB_STAGE`) Least gain in cells over that window that counts as steady progress. |
| `MCB_STAGE_FRAC` | 0.005 | (with `MCB_STAGE`) The same as a share of the target cells; the larger of the two counts. |
| `MCB_STAGE_SAMPLE` | 24000 | (with `MCB_STAGE`) Ticks between two samples of the progress. |
| `MCB_STAGE_CLEAN` | 1 | (with `MCB_STAGE`) Temporary blocks taken down count as progress too; `0`: built cells only. |
| `MCB_HUNGNEAR` | off | Planning a stand on a loose block hung in the air (no column has ground under it): of the spots noted the nearest 24 are kept, so those beside the cell are tried. Off, later spots overwrite them, and in open air only spots two columns off are left. |
| `MCB_HUNGWALK` | off | `1`: the walk to a stand on a loose block hung in the air searches as far as the plan for it did (6,000 cells more). Off, it may find no way where the plan had one, and the block is done from elsewhere. Off because it was slower (12-28: 896c4378 +22 %, da0c7935 +26 %, 395c354e -4 %). |
| `MCB_CLOSESEAL` | off | The fine placement from a spot right beside the cell (placeClose) asks again at the spot whether the block would shut the bot in; if so the spot is set aside and the cell waits. Off, it asks only before it sets out, about the place it leaves. |

## Planner numbers (for tuning)

Values the planner reads at class load; each default is the value the code runs with.

| switch | default | what it does |
|---|---|---|
| `MCB_CATCH_MIN` | 4 | `MCB_CATCH`: the shortest fall (blocks) the catch acts on - the shortest fall that costs health. |
| `MCB_CATCH_RESERVE` | 2 | `MCB_CATCH`, where falls hurt: the last n scaffolding pieces carried are kept for the catch (left out of the planner's counts). |
| `MCB_KEEP2_D` | 4 | Keep-near (finite supply): the rope stays when the next stance is at most this far across from the bot and not below it. |
| `MCB_KEEP_MAX` | 160 | Keep-near: only while the rope is shorter than this. |
| `MCB_ROPEKEEP_D` | 4 | Rope keep (client sites): the rope stays when the next stance is at most this far from the rope's end, at about its height. |
| `MCB_ROPEKEEP_MAX` | 32 | Rope keep: only while the rope is shorter than this. |
| `MCB_ROPESTAY_N` | 6000 | Rope stay: search budget of the plain way (no temporary block) to the next stance and back to the rope's top. |
| `MCB_ROPESTAY_BACKN` | 20000 | Rope stay: search budget of the walk back to the top of the bot's own way once a rope has stayed (3000 before any has). |
| `MCB_ROPESTAY_DOWN` | 1000 | Rope stay: the plain way may go at most this far below the rope's top (1000 = no limit). |
| `MCB_ROPESTAY_DY` | 1000 | Rope stay: only while the bot and the stance are at most this far above the rope's top (1000 = no limit). |
| `MCB_ROPESTAY_MAX` | 96 | Rope stay: only while the rope is shorter than this. |
| `MCB_ROPESTAY_MIN` | 24 | Rope stay: with fewer loose blocks than this carried (finite supply), the rope comes down as before. |
| `MCB_STEPOFF_FALL16` | 16 | Step-off: the extra fall (in 1/16 block) allowed to break a one-piece island from on top, at nearly full health. |
| `MCB_GAP_MAX` | 4 | Gap jumps: the widest gap planned. |
| `MCB_GAP_COST` | 8 | Gap jumps: the route cost of a jump. |
| `MCB_GAP_DOWNMAX` | 6 | Gap jumps: the furthest drop (blocks below the take-off) planned. |
| `MCB_DEPOT_PACE_MIN` | 1000 | A depot build of at least this many target cells counts as behind its pace from the start (the pace-gated speed-ups on throughout). |
| `MCB_ROPE_LITTER` | 64 | Depot: while the bot takes a rope in, the build no longer counts as behind its pace once more than this many of its loose temporary blocks stand, so it walks back for its rope (-1 = off). |
| `MCB_NEARCLEAN_W` | 4 | Clean-up behind pace: the next piece is the cheapest to walk to plus this many blocks for every level below the highest. |
| `MCB_ROPEOUT_D` | 1000 | Rope out: a way outside the box is taken down now only within this distance of its far end (1000 = no limit). |
| `MCB_ROPEOUT_H` | 8 | Rope out: counts rope pieces outside the box this high or more above its floor. |
| `MCB_ROPEOUT_N` | 1 | Rope out: applies once this many rope pieces stand outside the box. |
| `MCB_UNDOPICK_R` | 24 | Taking a pillar down: drops lying on its level within this radius are walked to and picked up first. |
| `MCB_ROPEEXIT` | 1 (; `off` turns it off) | The bot's own recorded way, climbed back to from below (rope out, hung way back), is left standing for the clean-up when its starting end has no way to the chests without it (nothing new put down) and the bot has one from where it stands. A search that ran out of its limit counts as unknown. |
| `MCB_BREAKHELD` | 1 (; `off` turns it off) | A tick in which the client holds the end of a break back (Timer: not sooner than at 20 ticks a second) does not use up the tick limit of the break, up to 16 times the limit. Off: every tick counts. |
| `MCB_THRIFT_MIN` | 160 | Client sites: with fewer loose temporary blocks than this (carried and in the containers), drops are picked up whenever there is room. |
| `MCB_PICKUP_MIN` | 1000 | With fewer temporary blocks than this in all (carried and in the supplies), the supply counts as finite and own drops are picked up whenever there is room (latched). |
| `MCB_PICK_ROUNDS` | 48 | Pickup: items walked to in one go. |
| `MCB_PICK_CLIMB_MIN` | 1 | Pickup: a heap of own drops up on the build is climbed to when it holds at least this many items. |
| `MCB_PICK_ROOM` | 4 | Pickup: loading leaves the last n inventory slots free for the drops (0 = off). |
| `MCB_BOUND_FRAC` | 0.4 | Bound: when this fraction of the temporary blocks stand, the bot takes down its own idle pieces nearby. |
| `MCB_BOUND_LOW` | 0.2 | Bound: takes pieces down until this fraction stand (or none near is left). |
| `MCB_BOUND_R` | 12 | Bound: pieces within this many blocks of the bot. |
| `MCB_BOUND_GAP` | 1500 | Bound: checked every this many ticks. |
| `MCB_BOUND_IDLE_D` | 4 | Bound: a piece is idle when no cell still to build lies within this distance across (8 below to 2 above). |
| `MCB_DW_GAP` | 2500 | Drop watch: every this many ticks the bot looks for its own temporary drops and goes to collect them. |
| `MCB_DW_R` | 96 | Drop watch: within this radius. |
| `MCB_QUARRY_MIN` | 32 | Quarry (finite supply, no loose blocks in the containers): digs ground for loose blocks when it carries fewer than this. |
| `MCB_QUARRY_N` | 192 | Quarry: at most this many blocks a trip. |
| `MCB_QUARRY_GAP` | 4000 | Quarry: at most once every this many ticks. |
| `MCB_QUARRY_MARGIN` | 20 | Headless runner, capped depot: the margin of ground round the build to dig from (0 = no quarry ground). |
| `MCB_QUARRYHILL` | off | Quarry on client sites: digs the top block of each column round the site (a slope, a wood), not only ground at the height of the box's floor. It goes when fewer than a sixteenth of the build's blocks are carried (8 to 32) or they have run out, and brings them up to an eighth (16 to 192); on such a trip the bot stands neither in water nor within 5 blocks of lava. A build block that lies on the ground out of reach is waited for (twice at most) before the player is asked for more. Without supply containers the planner is shown 12 blocks round the box and 12 below its floor (otherwise 6 and 1); out there it leaves the world's own changes alone and fetches only drops it needs. A client started with JVM flags: `-Dmcb.quarryHill=true`. |
| `-Dmcb.clearFresh` | on | Clearing the box: a new pass asks again for what an earlier pass could not reach (seen: 67 cells marked while shut in were refused without a search after the bot was free, 13-16 logs stayed). `off` as before. |
| `-Dmcb.clearLow` | on | Clearing the box: for a block no other stand reaches, also temporary columns that end three to seven below it (as `MCB_LOWCOL` does for placing), and they may stand in cells the target fills later. A closed ceiling under a hillside needs both (seen: 23 cells of the top layer stayed). `off` as before. |
| `-Dmcb.quarryFloor` | on | Quarry: a block is dug only where a full block lies under it, so the bot does not fall into a hollow the gatherer left under the turf (seen: the top never built). `off` as before. |
| `-Dmcb.quarryWalk` | on | Quarry: from the second dug block on it walks to the next one without putting temporary blocks down (it dug two holes and refilled them on its way: 192 dug, 57 carried). `off` as before. |
| `-Dmcb.cleanFoot` | on | Clean-up: a temporary block it can't reach from 12 or more blocks off is tried once more from the ground below it (seen: 29 pieces of a hanging way stayed, the route search ran out of steps on the wide ground). `off` as before. |
| `MCB_GIVE_COST` | 0 | All-kinds cheat: a fetch from storage at hand costs this many ticks standing still. |
| `MCB_PICK_DY` | 0.4 | Choice of the next cell (armed from a checkpoint's tick): weight of the height difference. |
| `MCB_PICK_UP` | 0 | Choice of the next cell (armed): extra weight per block for cells above the bot. |
| `MCB_TS_PER` | 45 | Time check (armed): ticks reserved per standing temporary piece for the clean-up at the end. |
| `MCB_RS_LOOSE` | -1 | Restock (armed): at most n stacks of loose blocks per load (-1 = no limit). |
| `MCB_RS_TOWER` | -1 | Restock (armed): at most n stacks of scaffolding per load (-1 = no limit). |

## Survival

Behaviours that act only with what the survival env (or the client mod) hands the planner; off by default (those on by
default in a survival world are in the table above).

| switch | default | what it does |
|---|---|---|
| `MCB_BREATHE` | 1 (every env, as `MCB_FLUIDS`; before, survival only) | With the head under water for 100 ticks the bot goes up for air before anything else: the nearest reachable air within 16 blocks, through water, or through natural ground when there is no open way; it stays up until the air is full, and may then leave the water over a bank one block up (the ladder's drownings). A break that takes long stops when air is short. |
| `MCB_SWIMUP` | off | With swimming: also exits onto a bank one block up (off until a live check: an old one saw the jump fall short, 26.2's own player movement makes it at surface levels 0-3, see WaterExitTest). |
| `MCB_DIGDRY` | 1 (`off` turns it off) | The last-resort way out goes down through the floor only when there is no other way, where water comes after, the head would be under it and no side is open below (or a source stands in the bot's own cell, also one that a waterlogged block there would leave): water in the bot's own cell, or beside the block and a fall of two or more (9bdef81b, 60a10dbb drowned in such holes). |
| `MCB_FLOODGUARD` | off | Survival harness box clearing: a cell the target leaves empty, with water beside or above it, is not opened. |
| `MCB_SNOWDIG_COST` | 6 | `MCB_SNOWDIG`: route cost per powder-snow cell broken. |
| `MCB_SNOWDIG_PIT` | 30 | `MCB_SNOWDIG`: extra cost for going down into a pit. |
| `MCB_FLEE` | off | Hurt below 12 with a hostile mob within 6 blocks: into the hut, doorway walled, wait until healed (18) with no hostile within 16. |
| `MCB_FIGHTWATER` | 1 (survival only; owner 12-12) | (variance 12-11) The fight checks of the place / break / care paths also run with the feet or eyes in a water cell (they ran on the ground only; a bot in water was hit to death without fighting back: q0e3 5022b206 s3). Scenario water-fight-5022b206-s3. `MCB_FIGHTWATER=off` turns it off. |
| `MCB_FLURRY` | off | Fighting bot, against two mobs and more in reach: strikes each as soon as it can be hurt again, not only with a full swing. Acts only with survival=true. |
| `MCB_TORCHES` | off | Standing outside the box where block light is under 8, the bot puts a torch from the kit at its feet. |
| `MCB_SLEEP` | off | At night go to the bed and sleep; if it cannot be used, wait beside it until day. |
| `MCB_RECOVER_JUDGE` | off | With `MCB_RECOVER`: `kit` = kit items replaced from the spare-kit chest count as recovered; default (strict): every item must come back by pickup. |
| `MCB_EATROUTE` | 1 | With `MCB_EAT`: hunger is looked at from every route search too, not only between cells (long restocks starved the bot with food on it). |
| `MCB_ROPENIGHT` | off | Before a hut night, the bot's own rope is taken down first, and a hut trip whose way failed is tried again 100 ticks later. Left off (owner 12-08: no gain). |
| `MCB_HOTFLOOR` | off; 1 in the client mod | A stand on magma, or with cactus, fire or a lit campfire beside the feet or head, costs `MCB_HOTFLOOR_COST` more; the walk sneaks over magma. It does not stand on magma for its work either. |
| `MCB_DECAYSTAND` | off; 1 in the client mod | The bot does not stand for its work on natural leaves cut off from their log (distance 7): they decay, and it would fall. With these two, also: in the client mod grown sweet berry bushes count as a hazard (JVM setting `-Dmcbc.berryHurt=off` turns that off). |
| `MCB_HOTFLOOR_COST` | 12 | `MCB_HOTFLOOR`: the route cost added. |
| `MCB_REPAIR` | off | With breakable tools (`MCB_SURV_BREAKABLE`): a tool worn past `MCB_REPAIR_AT` goes to the off hand and experience bottles are thrown at the feet until it is mended. |
| `MCB_REPAIR_AT` | 0.75 | `MCB_REPAIR`: the wear (damage / max) at which a tool is mended. |
| `MCB_SAFETY40` | off | The client mod's fall pause (and the planner's model of it) at a predicted fall of 4.0 blocks instead of 3.9 (26.2 does no harm below 4). |
| `MCB_SAFETY_STAGE` | off | `A`: the client mod's survival pause profile, stage A , in a `survival=true` launch only: with `MCB_FIGHT` damage no longer pauses the job and the health floor is 6; with `MCB_SWIM` being in water no longer pauses it. Hostile mobs, lava/fire, falls, players and hunger still do (stage B waits for a Grim-lab run). Rule: `mcb.bot.SafetyRule`. |
| `MCB_TOOLSCAN` | off | A break holds the best tool of its class the bot carries, by slot (`mcb.bot.KitPicker`: silk touch first for a block that drops itself only with it, then material, silk touch, efficiency, unbreaking, hotbar), and a fight the best sword; not the first slot that holds the kit's item id. |
| `MCB_LINT` | off | Report only: the Grim linter watches the headless client's packets and the rows get a `lint` column (flags per check, e.g. `FastBreak=2,FarPlace=1`; report only). `1` / `9b9t`: FastBreak, MultiActionsC, AirLiquidPlace, FarPlace; `grim`: also PositionPlace and PositionBreakA (left out on 9b9t, where ANYFACE is allowed). Rules: `mcb.bot.GrimLint` (MCB's own code from GrimAC 8eb5f28's documented conditions); read-only, the run is unchanged. |
| `MCB_FIGHT_R` | 3.5 | `MCB_FIGHT`: how close (eye to the mob's box) a melee mob must be to start a fight. |
| `MCB_FIGHT_MAX` | 300 | `MCB_FIGHT`: a fight ends after this many ticks. |
| `MCB_FIGHT_IGNORE` | 600 | `MCB_FIGHT`: a mob that stays out of sword reach is ignored this many ticks, doubling each time. |
| `MCB_FIGHTMISS` | off | `MCB_FIGHT`: a blow the client dropped because the crosshair was not on the mob does not count and does not begin the 60 ticks of the give-up anew; and a loose plant round the bot's own eye (it stands in tall grass or a large fern), which stops the game's pick whichever way it looks, is broken before the first blow. Off: such blows count as struck, up to `MCB_FIGHT_MAX` ticks a fight. |
| `MCB_HITBACK` | on (`=off`) | A mob given up as out of reach (`MCB_FIGHT_IGNORE`) is fought again as soon as it stands within 2.5 blocks of the eye and the bot has lost health since (seven blows of a zombie without one struck back, then dead). |
| `MCB_SWEEPLOOK` | on (`=off`) | `MCB_FIGHT`: a bot that lost health while it places everything in reach from one spot looks for the mob, and fights it, before the next block (7 or 8 blows during one such sweep). |
| `MCB_FIGHT_TURN` | 25 | `MCB_FIGHT`: the most the view turns in a tick while fighting (degrees of yaw; pitch 0.6 of it). |
| `MCB_FIGHT_JITTER` | 3 | `MCB_FIGHT`: an attack waits a random 0..n ticks after the cooldown is full. |
| `MCB_SANDFLOOR` | 1 (survival only) | After `MCB_LEVEL`: a falling block of the bottom layer over a hole gets one loose block right under it, put against a neighbour . |
| `MCB_LENDBLOCK` | 1 (`off` turns it off; not the depot) | No container can be reached, no other loose kind is carried and the loose blocks do not get the bot there: it bridges with a full block of the loose list that the build uses too (dirt; netherrack and cobblestone with a pickaxe), only if one such kind in the bag, with the loose blocks, covers the whole way. Back to the loose kind at the next container; the borrowed blocks count as scaffolding, so the clean-up takes them. |
| `MCB_LENDDOWN` | 1 (`off` turns it off; needs `MCB_LENDBLOCK`, not the depot) | Stranded up high with fewer than 2 loose blocks, `blockDown` borrows a build block as `MCB_LENDBLOCK` does (same list, one kind with at least 2 carried) and lays and breaks it again level by level. A borrowed block that stays (the step out to a side) is never put in a cell of the build, and the clean-up takes it. |
| `MCB_STRANDDOWN` | 1 (`off` turns it off; needs `MCB_BLOCKDOWN`) | A trip in the clean-up that ends stranded, with `MCB_LENDBLOCK` refusing, is followed by `blockDown` (with `MCB_LENDDOWN`'s loan if need be) as a strand during the build is, at most once per cell stood on. Does not need `MCB_ENDDOWN`. |
| `MCB_LENDNO_DEEP` | off (diagnosis) | A refused `MCB_LENDBLOCK` writes a `lendno` trace event (way found, node limit, bridge and tower pieces, blocks carried, which condition said no; one per cell stood on and reason; nothing moves differently). With this set, a refusal whose search found no way searches once more with five times the node limit and adds the result to the event. Nothing walks what it finds. |
| `MCB_STANDPAID` | off | (night13: off, =1 turns it on: it refused the way to a chest 164 times, bot stranded) The other stands tried by a container that cannot be reached, and the last search of a shut-in bot, took a way that needs more temporary blocks than are carried and laid them until they ran out. Such a way is now searched again without blocks; if none, the part of it before the first block is still walked. |
| `MCB_LEVEL_MAX` | 512 | `MCB_LEVEL`: at most this many blocks filled per run. |
| `MCB_LEVEL_KEEP` | 64 | `MCB_LEVEL`: fills only while more loose blocks than this stay for climbing (carried and in the containers). |
| `MCB_LEVEL_CARRY` | 32 | `MCB_LEVEL`: loose blocks the bot always keeps on itself while levelling. |
| `MCB_TOWERSTRIP` | 1 (every env; default3 12-11: targeted BETTER vs placebo, bad cells 8/1 p 0.039; guards OK; `off` turns it off; the depot keeps the old rule) | (default3 12-11) Towers and loose pillars stay out of the columns within 1 block of a registered supply container instead of out of the whole strip north of the box (`z < oz-1`); a bot in a pit there (e.g. its own harvest shaft) can climb out again. Depot: unchanged. |
| `MCB_SURV_SPARE` | 4 (survival env; owner 12-11) | The survival hut gets this many EMPTY double chests (registered, before the spare-kit chest) for put-backs; sized from data: at most 191 stacks of debris taken in over a run (q0e3 null + big8 traces, p99 99), 4 doubles = 216. The `surv_env` marker says `+spare<n>`; 0 = the old hut (put-backs could find no room: a2247ce0 salt 4 deadlock). |
| `MCB_PUTSPARE` | 1 (survival only; owner 12-12: "Yes, on in survival"; `off` turns it off) | (default3 12-11) At the start of a restock trip with at most one free inventory slot, debris (kinds no chest entry holds, not kept) goes first into the nearest registered containers with room (< 50 used slots by the bot's record), at most 3 per trip; each is re-read after. Uses the hut's spare chests (`MCB_SURV_SPARE`). |
| `MCB_TIMER` | `customv2` (bundle 12-11, owner Q2: default-on candidate; lab only) | Timer+ (Meteor+ Custom v2) modelled in the harness: sent client ticks per server tick by TimerPlan (`off`/`0` = old path; `const:<m>`; `customv2[:mult=12,air=2,delay=6,recharge=1.43x2,onlymove=1,rod=0,adapt=...]`), break and use-click pacing on the virtual clock, gate off in fights. Lab A/B (travel mode): both-pass ticks x0.654 [0.581, 0.734], passes 46 -> 47, deaths 3 -> 0, no fall difference on small43; NOT SHOWN on passes. **Needs the owner's own real-server setback check before 9b9t use (Q5); lab only.** Client-mod default only: the timer acts in the client; the headless harness models it. |
| `MCB_TIMER_WHEN` | `travel` (bundle 12-11) | When `MCB_TIMER` is on: `trip` (route walks outside the footprint box grown by `MCB_TIMER_SITE`), `travel` (route walks), `always`. |
| `MCB_TIMER_SITE` | 3 | See `MCB_TIMER_WHEN=trip`: blocks the footprint box is grown by. |

### The survival env (harness conditions)

| switch | default | what it does |
|---|---|---|
| `MCB_SURV_ENV` | 3 | Survival env version (row column `surv_env`; abcheck refuses to pair rows of different versions). 3 (12-10): env 2 + `MCBX_DETSHUFFLE=1` (required). 2 (owner 12-10): scaffolding and loose blocks effectively unlimited in the hut (`MCB_SURV_SCAF`, `MCB_SURV_LOOSE`), no death cap; 1: capped as the capped env (-Dloose/-Dscaf, 256 + 64), 12 deaths at most. See docs/SURVIVAL-ENV.md. |
| `MCB_SURV_SCAF` | 6912 | Env 2: scaffolding pieces in the hut (two double chests). |
| `MCB_SURV_LOOSE` | 6912 | Env 2: loose temporary blocks in the hut (two double chests). |
| `MCB_SURV_TICKS` | 3456000 | Tick limit of a run (48 hours; the clock runs through deaths). |
| `MCB_SURV_MAXDEATHS` | 12 (env 1) / none (env 2) | At most this many deaths, then the run stops. |
| `MCB_SURV_MOBR` | 16 | Radius round the bot in which mobs count as encountered. |
| `MCB_SURV_RELIEF` | 12 | Reject sites whose estimated ground range over the footprint exceeds this (0 = keep any). |
| `MCB_SURV_NOSITE` | (none) | A survival run whose site picker rejected all its candidates (`site_tries` 200, 2000 with `MCB_SURV_WATER`) stops before the bot starts, status `unfit: no site`; do not count the row. `build`: it builds on the last rejected candidate, as before. |
| `MCB_SURV_TIME` | 1000 | Day time at the start. |
| `MCB_SURV_TORCHES` | 0 | The kit carries n torches (for `MCB_TORCHES`). |
| `MCB_SURV_BREAKABLE` | off | Breakable tools with mending plus a chest of experience bottles. |
| `MCB_SURV_FORTUNE` | off | The kit's pickaxe has fortune III instead of silk touch. |
| `MCB_SURV_TOOLHINT` | on | `off`: the harness does not hand the bot its kit's item ids (tools, sword); the bot picks them from its own inventory at the start of every segment (`Builder.pickKit`), as the client mod does in a `survival=true` launch. Client parity arm: `MCB_SURV_TOOLHINT=off MCB_TOOLSCAN=1`. |
| `MCB_SURV_BOTTLES` | 0 | With `MCB_SURV_BREAKABLE`: the kit carries n experience bottles (for `MCB_REPAIR`). |
| `MCB_SURV_MOAT` | off | A closed ring of still water, 2 wide and 2 deep, between the build and the hut (swimming test). |
| `MCB_SURV_PORCH` | off | `1`: the hut's plank path ends one block outside the box; without it its last row lies inside the box (up to three floor cells become planks or a hole). Changes the env: `surv_env` ends in `+porch`. |
| `MCB_SURV_WATER` | off | Site list with water in and round the footprint (swimming test). |
| `MCB_SURV_NOMOBS` | off | No mob spawning of any kind; everything else stays vanilla survival. |
| `MCB_SURV_NOSKIP` | off | Sleeping never skips the night (as on a server with other players awake). |
| `MCB_SURV_TERRAIN` | off | Directory: the generated terrain of a site is saved on its first run and put back exactly on later runs. |
| `MCB_GRASSFORDIRT` | on | Test runner only (SurvivalRun): grass in a dirt cell is done, as in the mod's gathered builds. `off`: only dirt is. |

## Shulker boxes (logistics)

| switch | default | what it does |
|---|---|---|
| `MCB_SHULKER` | off | n empty shulker boxes in the supply: a visit to the chests packs loads into boxes, and in the field a missing kind is unpacked from a box beside the bot; also turns drops on for the box break. |
| `MCB_BOX_MIN` | 80000,16 | Boxes only on builds with at least this many blocks and kinds; smaller builds run exactly as without boxes. |
| `MCB_BOX_R` | 10 | Unpacking a box: the kinds of the cells still to build within this radius of the bot are the ones taken out. |
| `MCB_BOX_RELOAD` | 32 | A kind the boxes hold is not loaded again until they hold less than this of it. |
| `MCB_BOX_FAR` | 1 | How far from the bot's own cell a box may be placed (0 = side cell at the same level, 1 = also diagonal, higher = also a level up or down). |
| `MCB_BOX_STAND_R` | 10 | No spot for a box where the bot stands: the search for a stand that has one reaches this far across. |
| `MCB_BOX_STAND_DOWN` | 10 | ... and this far down. |
| `MCB_BOX_WALK` | on | After breaking a box the bot steps onto its cell to pick the drop up; `0` = off. |
| `MCB_BOX_RIM` | off | `1`: a box is placed only where every side cell has a floor or is filled, so the drop cannot fall off an edge. |
| `MCB_BOXSAFE` | off | `1` (noshulkerloss, measurement): a box goes diagonal to the bot only if one corner cell between them is a cell to stand in, and after the break the bot walks round that corner onto the box cell; otherwise the box goes beside the bot (or the bot looks for a stand). No box within 2 cells of a piston part (a piston machine's moving space crushes it), and a box that went into the cell below (its floor gave way) is taken back. Diagonal boxes with both corners blocked were all the lost boxes in the bigdepot shulker runs. |
| `MCB_BOX_ALL` | off | Test switch: no load stays loose, every build kind comes out of a box. |
| `MCB_BOXTOOL` | off | Harness depot: tools for breaking the boxes (`item[*n]`, e.g. `diamond_pickaxe*4`). |

## Runs, checks and diagnostics

Read by the harness or by measurement code; none of them changes a bot decision.

| switch | default | what it does |
|---|---|---|
| `MCBX_PF` and `MCBX_PF*` | (on) | Exact speed-ups of the route search (list: `PerfSw.java`). Fourteen are on by themselves: PFCORE, PFDRY, PFDRYOUT, PFMEMO, PFCELL, PFRULE, PFLAND, PFOCACHE, PFCLEAR, PFQ2MEMO, PFOUTMEMO, PFSCAFBITS, PFLAVA, PFCLEARMEMO. `MCBX_PFxxx=0` one off, `=check` old and new side by side (stops at the first difference), `MCBX_PF=0` all off that are not set by themselves. They change no result, only computing time. |
| `MCB_FREELOOK_LOG` | off | Logs each free-look click (`MCB_FREELOOK`). |
| `MCB_REACHDIAG` | off | Per skipped cell, logs whether some eye position would give the click by the bot's own rules (nat, natx, col, colx, hnat, hcol, none). |
| `MCB_NOFACEDIAG` | off (0) | (noface 12-14, measuring only, needs a trace) For 1 cell in N: reachDiag's class at the first no-face / no-way put-off (trace event nf_skip), at the main pass's end (nf_main) and at the run's end (nf_end, with a route check). |
| `MCB_STRANDDIAG` | off | Logs the restock planner's state when a stranding is detected. |
| `MCB_STOCK` | off | Every baked-in default of `Sw.DEFAULTS` off (each behaviour without it). |
| `MCB_CHEAT` | off | Cheat ladder rungs, comma-separated (measurement only; see `core/src/mcb/bot/Cheat.java`). |
| `MCB_SITE` | 64,64 | Build-site corner X,Z (each site is a different deterministic draw). |
| `MCB_SEED` | 0 | The bot starts k blocks further along the front of the build: another course through the same run. |
| `MCB_WORK` | harness work dir | Data directory of the harness. |
| `MCB_VERBOSE` | off | The planner's log. |
| `MCB_VERBOSE_FROM` | -1 | The planner's log only from this tick ... |
| `MCB_VERBOSE_TO` | max | ... to this tick. |
| `MCB_TRACE` | off | With the log: doors, cells blocked, stance adjustments and gates logged. |
| `MCB_WATCH` | off | `x,y,z` (relative to the build origin): every change to that one cell logged. |
| `MCB_PARANOID` | off | Logs (up to 3 times) the first cell after which the bot has no way out, with its surroundings. |
| `MCB_MTRACE` | off | Multibot/headless trace: per-bot inventory and break log on stderr, crash stack traces. |
| `MCB_TRACE2` | off | Prefix: where the ticks go, one line per route walked and per target cell event (`prefix.routes.tsv`, `prefix.cells.tsv`). |
| `MCB_FOOTMEMO_CHECK` | off | Self-check of the route search's footing memo: every remembered answer is compared. |
| `MCB_HARNESS_GRAZE` | off | `1`: the harness body keeps its sprint while it slides along a wall at under 8 degrees, as the client does (LocalPlayer.isHorizontalCollisionMinor). Changes harness rows. |
| `MCB_NAVQ_CHECK` | off | Self-check of the route search's 4-ary heap against a binary heap kept alongside. |
| `MCB_WAITCHUNKS` | off | `1`: the headless harness waits, after it has pinned the site, until every chunk there has its entities loaded. Until then a chunk runs no scheduled block or fluid tick (sand hangs, water stands, scaffolding keeps a wrong distance), which makes up all of a short scene. |
| `MCB_HARNESS_FALLS` | off | The harness counts the bot player's falls as a real server does from its movement packets, so falls hurt. |
| `MCB_CLIENT_FREEFALL` | off | Client env ceiling run: no fall damage and no cap on planned drops. |
| `MCB_PINALL` | off | Sites wider than the view distance allows are pinned too (all chunks forced), so runs repeat. |
| `MCB_DETRAND` | off | Runs with block drops on repeat exactly (needs the detrand java agent). |
| `MCB_HARNESS_SWIM` | off | `1`: the harness body follows the client in water: held sneak sinks it 0.04 a tick more, and a swimming sprint is not ended by a wall or shallow water. Changes harness rows. |
| `MCB_DETRAND_SALT` | unset | Placebo arm of targeted A/Bs: a long mixed into the seeds `MCB_DETRAND` resets (level random, random-tick positions, drops, entity seeds, the bot player's random); world seed, site, seed column and bot rules unchanged. Unset or 0 = no change. Needs `MCB_DETRAND`. |
| `MCB_SURV_DET` | off | Survival env determinism (with the detrand agent): background tasks on the server thread, level randoms from fixed seeds. |
| `MCB_SURV_DET_NOORDER` | off | `MCB_SURV_DET` without the insertion-ordered hash sets and maps. |
| `MCB_SURV_DET_ORDERED` | (none) | `MCB_SURV_DET`: more classes whose hash sets and maps get insertion order (comma-separated). |
| `MCB_DETPROBE` | off | Directory: a per-tick line of the world's hidden state, to find the first tick two runs part. |
| `MCB_DETPROBE_DUMP` | off | With `MCB_DETPROBE`: also a gzipped dump of the site's blocks. |
| `MCB_DET_HTRACE` | off | `owner#method,...`: identity hashes each traced call asked for. |
| `MCB_TIMELINE` | off | File: a timeline TSV of the run, one line every `MCB_TL_EVERY` ticks. |
| `MCB_TL_EVERY` | 2000 | Timeline interval. |
| `MCB_CKPT_AT` | off | Write a checkpoint at this tick. |
| `MCB_CKPT_SAVE` | ckpt.txt | The checkpoint file. |
| `MCB_CKPT_STOP` | off | Stop at the checkpoint. |
| `MCB_CKPT_LOG` | the record file + `.verdict` | (scenarios, ckpt-resume fix 12-11) Where the checkpoint lines are appended (besides the process's raw stderr); default `MCB_CKPT_SAVE` / `MCB_RESUME` + `.verdict`. |
| `MCB_RESUME` | off | Resume from a checkpoint record. |
| `MCB_FROM_TICK` | 0 | Checkpoint-armed knobs act from this tick on. |
| `MCB_SCAFDUMP` | off | File: every `MCB_SCAFDUMP_EVERY` ticks one line per standing temporary block. |
| `MCB_SCAFDUMP_EVERY` | 100000 | Interval of the temporary block dump. |
| `MCB_CURDUMP` | off | File: the bot's picture of the grid and its body at tick `MCB_CURDUMP_AT`. |
| `MCB_CURDUMP_AT` | -1 | Tick of that dump. |
| `MCB_REPLAY` | off | Directory: write a replay trace of the run. |
| `MCB_REPLAY_DETAIL` | full | Trace detail (`basic` or `full`). |
| `MCB_REPLAY_ARM` | default | Trace header: run.arm. |
| `MCB_REPLAY_BOX` | host name | Trace header: run.box. |
| `MCB_REPLAY_CAMPAIGN` | from the runner | Trace header: run.campaign. |
| `MCB_REPLAY_BRANCH` | build properties | Trace header: bot.branch. |
| `MCB_REPLAY_SHA` | build properties | Trace header: bot.commit. |
| `MCB_REPLAY_DIRTY` | build properties | Trace header: bot.dirty. |
| `MCB_REPLAY_CLASSES` | classes dir | Trace header: bot.build. |
| `MCB_REPLAY_HARNESS` | build properties | Trace header: harness.commit. |

## Read outside this repository

Read by the mcb-sim harness (its run and build scripts) or, where the line says "Gather run", by mcb-gather; not by code in this repository.

| switch | default | what it does |
|---|---|---|
| `MCB_CLASSES` | harness/build/classes | The compiled bot classes a harness run uses. |
| `MCB_SNAP` | off | The harness run takes a private copy of the classes. |
| `MCB_OUT` | build/classes | Where the harness build puts the compiled classes. |
| `MCB_BUILDER` | ../mcb-builder | The checkout of this repository the harness builds from. |
| `MCB_OOSMEMO` | 1 (survival only; owner Q13 12-12) | (survmid) A restock trip for an item that came back without it is not made again while the bot's own picture of the chests still shows none of it (doCell); the cell is skipped "out of stock" at once. Row `oos_memo_skips`; trace event `oos_memo` (first 50). |
| `MCB_FIGHTSTALE` | 1 (survival only; owner Q13 12-12) | (survmid) The no-attack time of back-to-back fights (a new one within 200 ticks) against the same mob adds up, so the fight give-up (60 ticks without an attack -> the mob is ignored for a while) is reached (005a5c50 s1: a creeper out of reach above held the bot in 1,563 ten-tick fights until it starved). Row `stale_give_ups`. |
| `MCB_STRIPTRAP` | on | (`off` turns it off) Gather run: having stood still for 5 s, shut in on all sides, within 2 blocks of the base on the way out of it or home, the bot may break and place there until it is out. |
| `MCB_DIRTONCE` | 1 | Gather run: after ONE failed search for dirt it builds with the dirt it carries, if that is enough (24); before, after three. |
| `MCB_SUPPLYAGAIN` | 1 | Gather run: a build that does not start for want of what a registered supply chest was to give: the run takes it from the chest itself (or gathers it, if it never stood at that chest) and tries once more. |
| `MCB_SANDCOL` | 1 | Gather run: a block under a pile of falling blocks (sand, gravel) counts as under water when there is water on top of the pile. `=off`: only with water right on it (seen: "found no sand"). |
| `MCB_STAGE` | restart | (staging, headless runner; on, `off` = one stretch of 48 hours; the default leaves runs with a shorter limit and prepared rungs alone) A build that is not done after 48 hours but still makes steady progress goes on into the next 48-hour stage, up to `MCB_STAGE_MAX` stages. `restart`: each further stage is a new bot on the world as it stands (a player who logs back on); `cont`: one bot over all stages. The bot is asked once a stage, before the 48 hours are over: when less than 45 ticks for every temporary block standing plus 40,000 are left (10,000 standing: 6.8 hours early; 75,000: nearly the whole stage). |
| `MCB_STAGE_TICKS` | 3456000 | (with `MCB_STAGE`) Length of a stage in ticks (48 h). |
| `MCB_STAGE_MAX` | 8 | (with `MCB_STAGE`) Most stages of one build. |
| `MCB_STAGE_WIN` | 432000 | (with `MCB_STAGE`) The last ticks (6 h) over which progress is measured. |
| `MCB_STAGE_MIN` | 2000 | (with `MCB_STAGE`) Least gain in cells over that window that counts as steady progress. |
| `MCB_STAGE_FRAC` | 0.005 | (with `MCB_STAGE`) The same as a share of the target cells; the larger of the two counts. |
| `MCB_STAGE_SAMPLE` | 24000 | (with `MCB_STAGE`) Ticks between two samples of the progress. |
| `MCB_STAGE_CLEAN` | 1 | (with `MCB_STAGE`) Temporary blocks taken down count as progress too; `0`: built cells only. |
| `MCB_CHESTONCE` | off | (`1` turns it on; off: with it a chest behind fire is given up as "no way" before the fire is seen, SurveyHazardTest) Survey: a chest without a way to it is given up at once when the bot has not moved since it last asked; before, after five searches. |
