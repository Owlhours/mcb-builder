package mcb.bot;

import java.util.Map;

/**
 * Baked-in defaults of the switches still under test. An environment variable that is set always wins; {@code MCB_<X>=off}
 * turns one of these off, and {@code MCB_STOCK=1} turns all of them off (each one's behaviour without it).
 * Behaviours that proved themselves are permanent code, not switches (switches clean-up, 2026-12-08).
 * default3 (2026-12-08) adds survival3's recommended survival set (round 2's best set + survival3's switches), on by
 * default in a survival world only ({@link #SURVIVAL_ONLY}, {@link #survivalWorld()}).
 * reach (2026-12-08) adds HOPPERFLOOR (kept although switches had removed it as dead), SWEEPBACK, SEALGROUND and
 * FREELOOK=5, everywhere; AIMX, LOWCOL and HELPEARLY stay off.
 */
public final class Sw {
    private Sw() { }
    static final boolean STOCK = System.getenv("MCB_STOCK") != null;
    static final Map<String, String> DEFAULTS = Map.ofEntries(
        // scaffold experiment 2026-12-03: no sight requirement for a placement (owner question open)
        Map.entry("MCB_ANYFACE", "1"),
        // faults of builds without supply chests: the way out ends beside the build and not in
        // it; glass is broken only when a spare one is carried; a block the build
        // waits for is first looked for where it lies about, on the roof too. =off turns each off.
        Map.entry("MCB_RETURNCELL", "1"), Map.entry("MCB_OWNRESERVE", "1"), Map.entry("MCB_KEEPPANES", "1"), Map.entry("MCB_OWNDROPS", "1"),
        // The repair first makes its way without taking a finished block out (a leaf before a door).
        Map.entry("MCB_REPAIRTWICE", "1"),
        // vines that grew from the vines of the build are left where they are
        Map.entry("MCB_VINEGROWN", "1"), Map.entry("MCB_GREWIN", "1"), Map.entry("MCB_SHORTCOL", "1"),
        // the end of a large build (Finish.java, docs/SWITCHES.md): all off here; on in a client world (BigSet.java). As measured:
        // MCB_KEEPWAYS=24 MCB_LASTMEND=1 MCB_SWEEPLAVA=1 MCB_CLEANFREE=1 MCB_MAINFREE=64 MCB_FIRSTSTEP=1 MCB_FOOTING=1 MCB_BACKFIRST=1 MCB_TS_PER=30 MCB_LASTLOOK=1 MCB_SANDSTRING=1 MCB_CHESTWAY=1
        // MCB_KEEPWAYS (n pieces): the clean-up leaves a long column standing as a way up for as long as something higher is left to take down
        // MCB_CLEANFREE: a clean-up try failed at once because the bot is shut in, or 40 in a row found no way: out of there, back to the chests, and again;
        // in the client also: the sweep from up high leaves the bot's way down, four loose blocks stay in the bag, and it gets down on them when nothing else is left
        // MCB_MAINFREE (n cells): the same in the main part, before all blocked cells are put off
        // MCB_HOMELOOK (n cells): after that way home the searches may be long until n cells are placed
        // MCB_FARLOOK (n times the steps): a block with good places to click it from, but no way to them: once more with long searches
        // MCB_FIRSTSTEP: squeezed in beside a post or a pane the bot gets unstuck; a column is begun at its foot, not at a piece that hangs round the head
        // MCB_FOOTING: a loose block on a carpet for a column to stand on; a helper block on a column's side where there is nothing else for it
        // MCB_LASTLOOK (n times the steps): long searches for the few pieces and cells left at the very end
        // MCB_LASTMEND (n rounds): what the bot broke out of the build in its last turns is mended with temporary blocks allowed
        // MCB_BACKFIRST: the time limit ended the main part and the first clean-up left time: the build goes on before the rounds for the last pieces
        // MCB_SANDSTRING: sand and gravel may lie on a string, a torch or a sign, as in the game
        // MCB_CHESTWAY: a longer search for the way to a chest before the bot counts as cut off
        // MCB_TRIPONCE (pour): a trip for water that took no tick and brought nothing is not tried again from there in the same tick
        // MCB_LAVAOUT: lava touches the bot: out of it to the nearest dry floor before anything else; the client mod pauses only then
        // MCB_TOWATER (with MCB_LAVAOUT, the client mod only): a player on fire goes into water near by, or empties a water bucket at its feet and fills it again
        // MCB_AFLOAT: afloat in water no way leads out of: a loose block under the feet, and a way from there
        // MCB_STALLPAUSE (minutes; the client mod only): nothing placed, broken or fetched for that long: the job pauses and says where the player is
        // MCB_SWEEPLAVA: no walkway piece goes from under the bot over lava in the two places that did not ask; no way through a block with lava beside it
        // less walking in a large build (LessWalking.java, docs/SWITCHES.md): all off here; on in a client world (BigSet.java). As measured, on top of that one:
        // MCB_LOADSIM=1 MCB_CHESTTOUR=1 MCB_STRAIGHT=1 MCB_WALKPLACE=1 MCB_RUNJUMP=1 MCB_TOUROUT=1 MCB_FOOTTRAP=1 MCB_POUROUT=1
        // large builds that fail (Fail.java, docs/SWITCHES.md): all off here; on in a client world (BigSet.java). As measured, on top of the one above:
        // MCB_CLEANEST=30 MCB_CLEANWING=1 MCB_CLEANWORTH=3000 MCB_DRYCLIMB=1 MCB_HOLDSME=1 MCB_KEEPWALKS=1 MCB_LAVALATE=1 MCB_LOOSEFIRST=1 MCB_OWNLAST=1 MCB_RODORDER=1 MCB_SANDCHAIN=1
        // MCB_SCARCE=10,50,60,60,70 MCB_SIGNORDER=1 MCB_TALLGO=24 MCB_UNSAFEMAX=8 MCB_BREAKWORTH=32 MCB_COLTRIES=4 MCB_BACKMAX=6 MCB_AGAIN=4 MCB_ENOUGH=3 MCB_WEBSINK=1 MCB_DRYDIG=1
        // (the simulator calls MCB_SANDCHAIN MCB_SANDFLOOR; that name is taken here, below, for something else)
        // a way of its own the bot climbed back to is not taken up where that cuts the way off its start
        Map.entry("MCB_ROPEEXIT", "1"),
        // ticks in which a Timer holds the end of a break back are not digging time
        Map.entry("MCB_BREAKHELD", "1"),
        // bridging experiment 2026-12-04: build hanging cells outward from structure (owner question open)
        Map.entry("MCB_ATTACHFIRST", "1"), Map.entry("MCB_ATTACH_PEN", "1000"), Map.entry("MCB_ATTACH_MINH", "3"),
        // deaths experiment 2026-12-05 (int2 REPORT): a scaffolding block placed under a fall that would hurt (client
        // only; real-client pauses 164 -> 94, deaths 6 -> 1). Stays a switch for its fall pattern (anticheat).
        Map.entry("MCB_CATCH", "1"),
        // (WaterHold) every env; it read "off" as not set and could not be turned off
        Map.entry("MCB_WATERHOLD", "1"),
        // no way through the dry part of a lava pool that is being poured: the bot burned in its own lava (507ec583)
        Map.entry("MCB_FLUIDS_KEEPOUT", "1"),
        // a column of loose blocks also from soul sand and mud: at the foot of a shaft with such a floor there was no way up. =off
        Map.entry("MCB_LOWPILLAR", "1"),
        // breaking out sideways from soul sand or a slab: the third cell up goes too, the head is in it. =off
        Map.entry("MCB_MINEHEAD", "1"),
        // from a low floor (shut trapdoors) up onto a loose block put on an open trapdoor beside it. =off
        Map.entry("MCB_LOWSTEP", "1"),
        // a scaffolding column is not broken from a bridge over lava that it holds up
        Map.entry("MCB_LAVA_HANG", "1"),
        // default3's catch fix (owner 12-13: "have both on, this only seems like a good thing"): the side catch onto a
        // neighbouring column for a landing with no full flat top (falls of 6+ blocks), and the loose-block descend when
        // stranded high. Every env (each only acts where it can: falls that hurt / a stranded bot). =off turns either off.
        Map.entry("MCB_CATCHSIDE", "1"), Map.entry("MCB_BLOCKDOWN", "1"),
        // default3's straggler repair (owner 12-14): after the main programme, the placement check trusts the table when the
        // bot's own body is in the target cell (R7: +3 exact builds, 0 lost). Every env; =off turns it off.
        Map.entry("MCB_EXACTSELF", "1"),
        // deaths fl2 set: refuse an unstuck push that could drop the bot (client only); int2's one real client loss
        // (0f7a3400) is this refusal, so it stays a switch
        Map.entry("MCB_SAFEPUSH", "1"),
        // pillar worker (int2): climb height 12, scoped by MCB_CLIMBH_SCOPE to a finite supply without fall damage
        // (the capped depot); huge3 re-measures it
        Map.entry("MCB_CLIMBH", "12"), Map.entry("MCB_CLIMBH_SCOPE", "1"),
        // a bot that may break out plans its column spots with kept searches too: no minutes of thinking between two ticks
        Map.entry("MCB_KEPTOUT", "1"),
        // int3 2026-12-07: survival behaviours that need what only a survival run or the client mod hands the planner
        // (food items, kit tools, the hut, a death to recover from); without it they do nothing. MCB_EAT on in the client
        // mod by the owner's decision (12-06; still needs a live check).
        Map.entry("MCB_EAT", "1"), Map.entry("MCB_TOOLS", "1"), Map.entry("MCB_HUTNIGHT", "1"),
        Map.entry("MCB_RECOVER", "1"), Map.entry("MCB_RECOVER_WAIT", "1"),
        // reach experiment 2026-12-08 (reach REPORT.md): a hopper is a floor (a bot on a field of hoppers was stranded for
        // the rest of the run), a cell a sweep started but did not finish stays its column's next cell, the "would this
        // shut me in?" check is asked after landing, and a free-look click (the owner, 12-07: allowed on 9b9t; on a
        // server that checks the look against the clicked block set MCB_FREELOOK=off) where no stance gives a dropper /
        // dispenser / observer / piston its facing with a real look - =5: a piston only after the end game.
        // MCB_AIMX stays off (it cost a dev130 build in the capped depot), MCB_LOWCOL and MCB_HELPEARLY stay off.
        Map.entry("MCB_HOPPERFLOOR", "1"), Map.entry("MCB_SWEEPBACK", "1"), Map.entry("MCB_SEALGROUND", "1"),
        Map.entry("MCB_FREELOOK", "5"),
        // default3 2026-12-08 (owner: "Make it default now"): survival3's recommended survival set (survival3 REPORT.md:
        // 98 survival runs 71 pass / 40 deaths with round 2's set -> 80 / 0). Round 2's best set (survival2, no SLEEP: 9b9t
        // has none):
        Map.entry("MCB_STRAYBOX", "1"), Map.entry("MCB_LAVAGUARD", "1"), Map.entry("MCB_SNOWGUARD", "1"),
        Map.entry("MCB_SWIM", "1"), Map.entry("MCB_CLEARSTOCK", "1"), Map.entry("MCB_STAGE", "restart"), Map.entry("MCB_FLOODSEAL", "1"),
        Map.entry("MCB_CELLCLEAR", "1"), Map.entry("MCB_SNOWDIG", "last"),
        // survival3: sword fights, kit slack (harness kit), tilling, eat when hurt, harvest natural blocks when out of
        // stock, dirt for grass under a grass killer, level the dips under the footprint. Not MCB_ROPENIGHT (owner 12-08:
        // no benefit; without it survival mid 5 -> 7)
        Map.entry("MCB_FIGHT", "1"), Map.entry("MCB_SURV_SLACK", "3%,1"),
        Map.entry("MCB_TILL", "1"), Map.entry("MCB_EAT_HP", "18"), Map.entry("MCB_HARVEST", "1"),
        Map.entry("MCB_GRASSDIRT", "1"), Map.entry("MCB_LEVEL", "4"),
        // survmid 2026-12-10 (owner: LOGOFF accepted; LOGOFF-REPORT: survival A/B NOT SHOWN, passes 38 -> 38, wall clock
        // -36 %): the hut night as a log-off. Survival only (the survival harness sets the hook); MCB_LOGOFF=off turns it off.
        Map.entry("MCB_LOGOFF", "night"),
        // survmid's CHESTDIRECT replaces CHESTAIM (owner rule 2026-12-11: better-or-equal + the scenario): every container
        // click is a direct use-on-block on the intended container (no ray, no turn). Survival seed-0 A/B vs CHESTAIM:
        // 46 -> 46, 54 of 55 rows identical; ChestDirectCheck 35/35. Every env; MCB_CHESTDIRECT=off turns it off (then
        // MCB_CHESTAIM=1 gives the CHESTAIM click back).
        Map.entry("MCB_CHESTDIRECT", "1"),
        // survmid's LEFTCLEAR (owner 2026-12-11: "keep vine clearing on, 1 extra death doesn't mean it's the fixes fault"):
        // the box is cleared once more after the late kinds, and a stand where a clear break was refused (fall/footing) is
        // not used again. Survival only (SurvivalRun sets Builder.leftClearHere); MCB_LEFTCLEAR=off turns it off.
        Map.entry("MCB_LEFTCLEAR", "1"),
        // survmid's recovery bundle (owner Q1 2026-12-11, Q3 on q0e3: FASTER x0.892, passes 46 -> 49, bad cells 14/8; big8
        // shaft traps escaped 21 of 28): MCB_SUPPLYFIX (the way to a chest fails: other stands, rescan, wait-and-repair
        // rounds), MCB_PITESCAPE (below the floor and cut off: climb out on its own column), MCB_STRANDHOLD (stranded is
        // not a reason to give cells up: unstrand / pit escape / wait / retry first), MCB_ATTACKREL (one tick with the
        // attack key up after a screen, before a break), MCB_CREEPER=7 (creeper handling radius). Survival only (as
        // judged); MCB_<X>=off turns each off.
        // (SUPPLYWAITCAP: narrow-switch rule 12-12, with SUPPLYFIX; MCB_SUPPLYWAITCAP=off turns it off)
        Map.entry("MCB_SUPPLYFIX", "1"), Map.entry("MCB_SUPPLYWAITCAP", "1"), Map.entry("MCB_PITESCAPE", "1"), Map.entry("MCB_STRANDHOLD", "1"),
        Map.entry("MCB_ATTACKREL", "1"), Map.entry("MCB_CREEPER", "7"),
        // idea-fluids, recheck on q0e3 by loops 2026-12-11 (owner rule: BETTER or equal on the fluid builds, no harm in
        // survival): the bot pours the schematic's water and lava source cells from a bucket, last. fluid37 (depot) bad
        // cells 13/1 (p 0.002), passes 21 -> 26; survival small43 + mid12 no harm shown. Every env (the depot and client
        // guards of idea-fluids test it there; survival has no buckets in its supply, so it pours nothing there).
        // MCB_FLUIDS=off turns it off. The fluid judge (MCB_FLUIDJUDGE, MCB_PASSFULL) stays off: judging fluids is an
        // owner question of its own.
        // (owner Q14 2026-12-12: "FLUIDS off until it's fixed": no default; a759de13 drowned in the water it poured in the
        // depot and client guards, and survival stocked buckets for fluid builds).
        // (the drowning is mended) On again in every
        // env. It acts only in builds with water or lava to pour. MCB_FLUIDS=off turns it off.
        Map.entry("MCB_DEEPOUT", "1"),
        Map.entry("MCB_FLUIDS", "1"),
        // watermove: the bot walks and swims by its own water handler
        // (WaterSteer), in every env; swimming (Grid.SWIM) is on with it. MCB_WATERMOVE=off turns it off.
        Map.entry("MCB_WATERMOVE", "1"),
        // a use click right after a break is dropped by the game while the player still counts as breaking: one tick first. MCB_ENDBREAK=off.
        Map.entry("MCB_ENDBREAK", "1"),
        // the upper half of a door just opened is waited for, not clicked (that shut the door again). MCB_DOORHALF=off.
        Map.entry("MCB_DOORHALF", "1"),
        // default3's TOWERSTRIP (2026-12-11, owner rule: targeted BETTER on bad cells vs placebo 8/1 p 0.039, passes 2 -> 5;
        // no-harm seed 0 48 -> 49; depot + client guards OK): towers/pillars stay out of the columns next to a supply
        // container only, not the whole strip north of the box. Every env (the depot keeps the old rule); MCB_TOWERSTRIP=off.
        Map.entry("MCB_TOWERSTRIP", "1"),
        // timer+ in travel mode (owner 2026-12-11 Q2 "default-on candidate"; lab A/B NOT SHOWN: both-pass ticks x0.654
        // [0.581, 0.734], passes 46 -> 47, deaths 3 -> 0): Meteor+ Custom v2 timer while the bot walks a route, off in fights.
        // Needs the owner's own real-server setback check before 9b9t use (Q5); lab only. MCB_TIMER=off turns it off.
        // in builds with something to pour (with MCB_FLUIDS); 1: in every build; off: never
        Map.entry("MCB_TAKEBEHIND", "pour"),
        // water at an edge with no wall: a waterlogged block over an open cell runs to the sides too.
        // Real game: 9 blocks of ground flooded without; none of the 748 bodies poured in 90 plans is refused by it. MCB_FLUIDS_WETSIDES=off: as before.
        Map.entry("MCB_FLUIDS_WETSIDES", "1"),
        // trapdoors that hold water: opened, filled, closed again; before they stayed dry
        Map.entry("MCB_FLUIDS_HATCH", "1"),
        // sugar cane waits, without a click, until water stands beside its ground
        Map.entry("MCB_CANEWAIT", "1"),
        Map.entry("MCB_TIMER", "customv2"), Map.entry("MCB_TIMER_WHEN", "travel"),
        // despawn's UNTRAP + variance's EGESCAPE (owner OK 2026-12-11, narrow path: the end-game clean-up's untrap and its
        // water step; targeted 26 -> 28 passes, 2/0, NOT SHOWN; no-harm small43 40 -> 40): survival only (tested there).
        Map.entry("MCB_UNTRAP", "1"), Map.entry("MCB_EGESCAPE", "1"),
        // (variance 12-11, owner 12-12) fight while in water, survival only: scenario water-fight-5022b206-s3 A FAIL / B PASS;
        // next3 seed-0 A/B 50 -> 50 (never fires there), combined check with FIGHTSTALE/FLEERANGED PASS
        Map.entry("MCB_FIGHTWATER", "1"),
        // survmid's LEFTPAIR (narrow-switch rule 12-12): the clearing passes keep a piston head / upper half / bed head whose
        // first part stands correct; scenario leftpair-abd9b6a5-s0-salt3 A FAIL / B PASS; seed-0 A/B FASTER (49 -> 49, bad
        // cells 1/0, ticks x0.992). MCB_LEFTPAIR=off turns it off.
        Map.entry("MCB_LEFTPAIR", "1"),
        // default3's PUTSPARE (owner 12-12: "Yes, on in survival"; with the food fix 8206ed1: 6 seeds vs the next3 null
        // 297 -> 297, bad cells 42/26 p 0.068, a2247ce0 deadlock scenario PASS). Survival only; MCB_PUTSPARE=off turns it off.
        Map.entry("MCB_PUTSPARE", "1"),
        // Registered containers: cut off from the containers with too few loose blocks to get back, the bot borrows plain build blocks
        // (dirt, netherrack, cobblestone) from its bag for the way; =off turns it off.
        Map.entry("MCB_LENDBLOCK", "1"), Map.entry("MCB_LENDDOWN", "1"), Map.entry("MCB_STRANDDOWN", "1"),
        // survmid's TREEFELL (owner request 12-10, narrow =2) with despawn's LEVELGAP (fills the plant-bottom dip holes the
        // felling's changed paths ran into). Re-test on next3 (own A, FALLS=1): passes 48 -> 50, bad cells 11/8, targeted
        // vs placebo 18 -> 18; blocks broken -19 %, leftover cells 522 -> 52, leaves decay instead of being broken.
        // Survival only; MCB_TREEFELL=off / MCB_LEVELGAP=off turn them off.
        Map.entry("MCB_TREEFELL", "2"), Map.entry("MCB_LEVELGAP", "1"),
        // every env; with pouring on, two builds of dev130 walked down into their own old lava (46968c5a, d1fd403a)
        Map.entry("MCB_LAVAWAY", "1"),
        // afloat under a lid (iron bars, glass) with a bank beside: the lid is broken from the water, when the bot may break its way. =off
        Map.entry("MCB_WETLID", "1"),
        // survmid's null-runaway fixes (owner Q13 2026-12-12: "Both on, survival only"): MCB_OOSMEMO (no repeated chest trip for
        // an item the stock picture shows none of; restock-loop-bcfe0ffa-s4: wasted trips 967 -> 11) and MCB_FIGHTSTALE
        // (back-to-back fights against one mob share their no-attack time, so the give-up is reached; offground-starve-
        // 005a5c50-s1 FAIL -> PASS). Seed-0 A/Bs NOT SHOWN (no harm). MCB_<X>=off turns each off.
        Map.entry("MCB_OOSMEMO", "1"), Map.entry("MCB_FIGHTSTALE", "1"),
        // hunger is looked at from route searches too; one block
        // under bottom-layer sand and gravel over holes
        Map.entry("MCB_EATROUTE", "1"), Map.entry("MCB_SANDFLOOR", "1"),
        // every env: pouring (MCB_FLUIDS) is on in all of them, and outside survival nothing watched the bot's breath in its own water
        // (60a10dbb, d426c142 drowned)
        Map.entry("MCB_BREATHE", "1"), Map.entry("MCB_DIGDRY", "1"),
        // no more trips for water after three in a row that brought none; =off turns it off
        Map.entry("MCB_DRYSTOP", "1"));

    /** (default3) survival3's recommended set: these defaults apply only in a survival world, declared by
     *  {@link #survivalWorld()} (the survival env's boot, before the planner's classes load). Elsewhere (depot, capped,
     *  client env, the singleplayer and client mods) they stay off unless set, so those runs are unchanged; set in the
     *  environment they act everywhere, as before. */
    static final java.util.Set<String> SURVIVAL_ONLY = java.util.Set.of(
        "MCB_STRAYBOX", "MCB_LAVAGUARD", "MCB_SNOWGUARD", "MCB_SWIM", "MCB_CLEARSTOCK", "MCB_FLOODSEAL", "MCB_CELLCLEAR",
        "MCB_SNOWDIG", "MCB_FIGHT", "MCB_SURV_SLACK", "MCB_TILL", "MCB_EAT_HP", "MCB_HARVEST", "MCB_GRASSDIRT", "MCB_LEVEL",
        "MCB_LOGOFF", "MCB_LEFTCLEAR", "MCB_SUPPLYFIX", "MCB_SUPPLYWAITCAP", "MCB_PITESCAPE", "MCB_STRANDHOLD", "MCB_ATTACKREL", "MCB_CREEPER",
        "MCB_UNTRAP", "MCB_EGESCAPE", "MCB_TREEFELL", "MCB_LEVELGAP", "MCB_OOSMEMO", "MCB_FIGHTSTALE", "MCB_FIGHTWATER", "MCB_LEFTPAIR", "MCB_PUTSPARE", "MCB_SANDFLOOR");
    /** (owner Q5 12-11) The recovery switches also take their survival-only defaults in a client world (the client env
     *  and the client mod), declared by {@link #clientWorld()}; the depot stays as it was. */
    static final java.util.Set<String> CLIENT_TOO = java.util.Set.of(
        "MCB_SUPPLYFIX", "MCB_SUPPLYWAITCAP", "MCB_PITESCAPE", "MCB_STRANDHOLD", "MCB_ATTACKREL", "MCB_CREEPER");
    /** Survival-only switches of which a client world takes a part: their default there. MCB_FLOODSEAL=place:
     *  a target cell that holds water is placed into, and nothing else of the switch (Body.WATER_PLACE). */
    static final Map<String, String> CLIENT_DEFAULTS = Map.of("MCB_FLOODSEAL", "place",
        // farmland and dirt paths made with a hoe or shovel, and dirt for grass the block above kills: only for a build that
        // asks for it (the client mod's BuildSetup; /mcbc build does not)
        "MCB_TOOLWORK", "1", "MCB_GRASSDIRT", "1",
        // the client mod pauses a build that hurts the player: magma is gone round where it can be (the walk sneaks over it), and it
        // stands for its work neither on magma nor on leaves that are about to decay
        "MCB_HOTFLOOR", "1", "MCB_DECAYSTAND", "1",
        // a cell a tree's leaves or log still stand in (the clearing before the build could not get at it) is cleared once it is in reach, not
        // skipped as occupied for good (seen: up to 21 wrong cells in a corner over lower ground)
        "MCB_CELLCLEAR", "1",
        // the clearing at every start (a build gone on with, too) keeps the head of a piston that stands extended: breaking it takes the piston along
        "MCB_LEFTPAIR", "1");
    private static volatile boolean client;
    /** This process runs a client world (ClientRun, the client mod): the CLIENT_TOO and CLIENT_DEFAULTS
     *  switches take their defaults from here on. Fails if one of them was already read (its reader would keep the off value). */
    public static void clientWorld() {
        for (String n : readOutside) if (clientOwn(n)) throw new IllegalStateException("client-world switch defaults read before the client world: " + n);
        client = true;
    }
    private static volatile boolean survival;
    /** Survival-only defaults asked for before {@link #survivalWorld()}: their readers would have the wrong value. */
    private static final java.util.Set<String> readOutside = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** (default3) This process runs a survival world: survival3's set (SURVIVAL_ONLY) takes its defaults from here on.
     *  Fails if one of them was already read (its reader would keep the non-survival value). */
    public static void survivalWorld() {
        if (!SURVIVAL_ONLY.stream().noneMatch(readOutside::contains)) throw new IllegalStateException("survival-only switch defaults read before the survival world: " + readOutside);
        survival = true;
    }
    public static boolean survival() { return survival; }

    /** (MCB_REPLAY) The names of the switches with a baked-in default. */
    public static java.util.Set<String> defaultNames() { return DEFAULTS.keySet(); }

    /** (bundle 12-11) Set in the process environment itself (not from a baked-in default): for a caller whose meaning
     *  differs between an explicit setting and the bundle default (BotClient's gate-less timer). */
    public static boolean given(String name) { return System.getenv(name) != null; }

    /** Like System.getenv, with the baked-in defaults; null = off. */
    public static String env(String name) {
        String set = System.getenv(name);
        boolean world = survival || (client && clientOwn(name));
        if (set == null && !STOCK && !world && (SURVIVAL_ONLY.contains(name) || clientOwn(name))) readOutside.add(name);
        return client ? (survival ? resolveClientSurvival(name, set, STOCK) : resolveClient(name, set, STOCK)) : resolve(name, set, STOCK, survival);
    }

    /** {@link #env}'s rule, without the process environment: `set` = the variable's value (null = not set), `stock` =
     *  MCB_STOCK set. (Unit tests: core/test/mcb/bot/SwTest.) */
    static String resolve(String name, String set, boolean stock) { return resolve(name, set, stock, true); }
    /** As above; `survival` = a survival world (SURVIVAL_ONLY defaults apply only there). */
    static String resolve(String name, String set, boolean stock, boolean survival) {
        if (set != null) return "off".equals(set) ? null : set;
        if (!survival && SURVIVAL_ONLY.contains(name)) return null;
        return stock ? null : DEFAULTS.get(name);
    }

    /** As above, in a client world ({@link #CLIENT_TOO}, {@link #CLIENT_DEFAULTS}). */
    static String resolveClient(String name, String set, boolean stock) {
        if (set == null && !stock && CLIENT_DEFAULTS.containsKey(name)) return CLIENT_DEFAULTS.get(name);
        if (set == null && !stock && BIG && BigSet.VALUES.containsKey(name)) return BigSet.VALUES.get(name);
        return resolve(name, set, stock, CLIENT_TOO.contains(name));
    }
    /** MCB_BIGSET=off: a client world without {@link BigSet}. */
    static final boolean BIG = !"off".equals(System.getenv("MCB_BIGSET"));
    /** A switch with a default of its own in a client world. */
    private static boolean clientOwn(String name) { return CLIENT_TOO.contains(name) || CLIENT_DEFAULTS.containsKey(name) || BIG && BigSet.VALUES.containsKey(name); }

    /** What a client's survival launch takes of the survival-only switches: the fight, the meal and the creeper. Water and lava are
     *  the client's own (with MCB_SWIM it drowned, with MCB_LAVAGUARD it went on into lava; 4 dead of 43 runs, without them 0). The rest is the survival harness's building: with it on, builds that pass without them came out wrong, short or not at all
     *  (seven test places; one of them 0 of 6, 6 of 6 without). */
    static final java.util.Set<String> CLIENT_SURVIVAL = java.util.Set.of(
        "MCB_FIGHT", "MCB_FIGHTSTALE", "MCB_FIGHTWATER", "MCB_CREEPER", "MCB_EAT_HP");

    /** A client world with survival=true: the client's own settings, and {@link #CLIENT_SURVIVAL} on top. */
    static String resolveClientSurvival(String name, String set, boolean stock) {
        return set == null && CLIENT_SURVIVAL.contains(name) ? resolve(name, null, stock, true) : resolveClient(name, set, stock);
    }

    /** (survival3) A numeric switch value; d when unset or empty. */
    public static int envInt(String name, int d) { String v = env(name); try { return v == null || v.isBlank() ? d : Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return d; } }
    public static double envDouble(String name, double d) { String v = env(name); try { return v == null || v.isBlank() ? d : Double.parseDouble(v.trim()); } catch (NumberFormatException e) { return d; } }
}
