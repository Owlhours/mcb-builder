package mcb.headless;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.build.Judge;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.env.BotClient;
import mcb.env.Env;
import mcb.schem.Schem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/**
 * One build with the client mod's planner settings, in the headless game: the planner as the client mod sets it up
 * ({@code mcbc.Job.run}), on the server-side bot player instead of a real client.
 *
 * <ul>
 * <li>fall damage on, and the client's {@link mcb.bot.Rules} (planned drops capped, nothing outside the box broken but
 *     the bot's own blocks, the world re-read, the timed climb out of scaffolding columns);</li>
 * <li>the client's supply model: the chests are set up and filled as for a headless run, then <i>registered</i> the way
 *     {@code /mcbc supply here} registers containers (an access point beside each), read by walking to each and
 *     opening it ({@code Supplies.survey}), and the loose block is chosen from what is there;</li>
 * <li>the grid laid out round the box and the containers, and read from the world (unknown cells as solid stone).</li>
 * </ul>
 *
 * This is how the client mod's planner can be checked without a Minecraft client: two versions of the planner that
 * play the same course here (the same ticks, counts and {@link Client#trace}) make the same decisions in the client
 * mod, which hands them the same observations. The real client adds latency, server acknowledgements and safety
 * stops on top; those are in the client mod's own {@code mcb.env.Client}, not in the planner.
 */
public final class ClientRun {
    /** What a client-mode run returns: the judge, and the bot's counters. */
    public static final class Outcome {
        public Judge.Result judge;
        public String status = "";
        public long ticks, placed, broken, scaffoldPlaced, scaffoldLeft, trips, refusedBreaks, fallBreaksRefused, trace, targetBlocks;
        public int surveyFailures;
        /** (cheat ladder) removed, looseOut, freed, freedUp, freedDown */
        public long[] ladder = new long[6];
        public String skips = "";
        public boolean died;
        /** (killAtPlaced) where it died, what it picked up there, and what the start check after the death said
         *  ("" when it started again). */
        public int[] diedAt;
        public int pickedUp = -1, lyingAfter = -1;
        public String restart;
        public int climbPicked = -1;
        public long climbLeft = -1;
    }
    /** (checks) mcbc.Job as it was before the second, climbing try at what was dropped at a death and the wider grid for it. */
    public static boolean NO_CLIMB_PICKUP = Boolean.getBoolean("mcb.noClimbPickup");

    /** (checks) A death once the bot has placed this many blocks: killed as /kill kills (what it carries drops where
     *  it stands), back at the start at once (doImmediateRespawn), then started again as mcbc.Job does after a death:
     *  the world and the containers read again, first what was dropped picked up, then the start check. -1: none. */
    public static int killAtPlaced = -1;
    /** (checks) Exactly what the build needs in the chests (no extra). */
    public static boolean exactMaterials;

    private static mcb.env.ServerOracle oracle;

    /** The client mod's default (Config.maxFall16). */
    public static int maxFall16 = 56;

    /** (checks) Temporary blocks and scaffolding put in the chests instead of the usual plenty; -1: the usual. */
    public static int looseSupply = -1, scaffoldingSupply = -1;
    /** (checks) Everything is carried and there are no containers, as after a gathering run (mcbc.Job.addPlaceholders);
     *  and what is broken drops, as in a survival world (the headless world has block drops off otherwise). */
    public static boolean carryAll;
    /** (checks, with carryAll) The kind of temporary block carried; null: the one the site prefers. */
    public static Item looseKind;
    /** (checks) A recorded site: the build stands at floorY (instead of on the flat ground), the bot starts at startAt
     *  (from the box's corner) and carries just this (with carryAll). Null / MIN_VALUE: the usual. */
    public static int floorY = Integer.MIN_VALUE;
    public static double[] startAt;
    public static Map<Item, Integer> carried;
    /** (checks) The last run's supply counters (mcb.bot.ModView.supplyStats). */
    public static String lastStats = "";
    /** (checks) Called with the world before the bot joins: ox, oy, oz of the box (to shape the ground round it). */
    public static java.util.function.Consumer<int[]> ground;
    /** (checks) The share of the build material put in the chests (1: all of it and the usual extra). */
    public static double materialShare = 1;
    /** (checks) Called with the bot and the container reader before the containers are read (the reader can move
     *  the bot: as mcbc.Job does after a death, to pick up what lies about). */
    public static java.util.function.BiConsumer<BotClient, Builder> beforeSurvey;
    /** (checks) Called when the build is done, before it is judged: where mcbc.Job fills the build's containers. */
    public interface AfterBuild { void accept(BotClient c, Builder b, Site site); }
    public static AfterBuild afterBuild;
    /** (checks) The owner, asked when the bot is out of an item (Builder.shortage): true when it says there is more
     *  now. Null: an owner who never answers (the planner goes on as it would without one). */
    public static java.util.function.BiPredicate<BotClient, Integer> owner;

    // Site's depot layout, spelled out here so that this file also compiles against the client mod's old Site; but
    // stacked two high, not three: the client mod registers only containers it can open standing on the ground or
    // one block lower (mcbc.Job.findAccess), so a third chest would be refused.
    static final int ROW_GAP = 5, ROW_PITCH = 3, STACK_HEIGHT = 2;

    static final class Container { BlockPos pos, other; int ax, ay, az; double px, py, pz; boolean reachable; }

    /** MCB_CLIENT_MOBS=1: the build at survival conditions, as on a server: hard, hostile mobs, nights, hunger; the bot wears and carries
     *  the survival kit and fights as the client mod's supplied build does (Config.fightMobs). =nokit: iron armour and an iron sword.
     *  =none: the same without mobs (the control). No pause for low health is modelled: weaker than the mod, which rests then. */
    public static final String MOBS = System.getenv("MCB_CLIENT_MOBS");
    public static long hurt; public static double lowest = 20, lost;
    private static void mobWorld(Env env, BotClient c) {
        var r = env.level.getGameRules();
        for (var g : java.util.List.of(net.minecraft.world.level.gamerules.GameRules.ADVANCE_TIME, net.minecraft.world.level.gamerules.GameRules.BLOCK_DROPS)) r.set(g, true, env.server);
        if (!"none".equals(MOBS)) for (var g : java.util.List.of(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS, net.minecraft.world.level.gamerules.GameRules.SPAWN_MONSTERS,
            net.minecraft.world.level.gamerules.GameRules.SPAWN_PHANTOMS, net.minecraft.world.level.gamerules.GameRules.SPAWN_PATROLS)) r.set(g, true, env.server);
        env.server.setDifficulty(net.minecraft.world.Difficulty.HARD, true);
        env.server.getPlayerList().setViewDistance(6); env.server.getPlayerList().setSimulationDistance(6);
        SurvivalRun.giveKit(env, c);
        if ("nokit".equals(MOBS)) {
            var S = net.minecraft.world.entity.EquipmentSlot.HEAD;
            c.player.setItemSlot(S, new ItemStack(Items.IRON_HELMET)); c.player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            c.player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS)); c.player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            var inv = c.player.getInventory();
            for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.NETHERITE_SWORD)) inv.setItem(i, new ItemStack(Items.IRON_SWORD));
        }
        hurt = 0; lowest = 20; lost = 0;
        float[] was = {20};
        c.afterTick = () -> {
            // (the test ground is flat and at slime depth, a server's surface is not)
            if (env.serverTicks % 5 == 0) for (var s : env.level.getEntitiesOfClass(net.minecraft.world.entity.monster.cubemob.Slime.class, c.player.getBoundingBox().inflate(100))) s.discard();
            float h = c.player.getHealth();
            if (h < was[0] - 0.01f) { hurt++; lost += was[0] - h; var ds = c.player.getLastDamageSource(); by.merge(ds == null ? "?" : ds.getMsgId() + (ds.getEntity() == null ? "" : ":" + net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(ds.getEntity().getType()).getPath()), 1, Integer::sum); }
            lowest = Math.min(lowest, h); was[0] = h;
            if (Boolean.getBoolean("mobs.watch") && env.serverTicks % 200 == 0 && watched != null) System.out.printf(java.util.Locale.ROOT, "WATCH t%d clock %d placed %d at %.1f %.1f %.1f health %.1f food %d near16 %d near48 %d doing %s %s%n", watched.ticks, env.clockTicks(), watched.placed, c.x(), c.y(), c.z(), h, c.player.getFoodData().getFoodLevel(), c.hostilesNear(16), c.hostilesNear(48), mcb.bot.ModView.activity(watched), watched.restState());
        };
    }
    private static Builder watched;
    public static final java.util.TreeMap<String, Integer> by = new java.util.TreeMap<>();

    public static Outcome run(Env env, Schem schem) {
        mcb.bot.Sw.clientWorld();   // (owner Q5 12-11) the recovery switches' defaults apply in the client env too
        StateInfo.init();
        // (before the join and DetRand.reset, as BuildRun does: the oracle's own player takes an entity seed, which would
        // otherwise shift every later entity's random by one in this JVM's first build only)
        if (oracle == null) oracle = new mcb.env.ServerOracle(env);
        Outcome out = new Outcome();
        Target target = new Target(schem);
        out.targetBlocks = target.blocks;
        int[] sxz = BuildRun.siteXZ(); int ox = sxz[0], oz = sxz[1];
        int oy = env.level.getMinY();   // (the first air layer above the ground)
        { BlockPos.MutableBlockPos g = new BlockPos.MutableBlockPos(ox, oy, oz); while (!env.level.getBlockState(g).isAir()) g.setY(++oy); }
        if (floorY != Integer.MIN_VALUE) oy = floorY;
        // (descent experiment, a ceiling only) MCB_CLIENT_FREEFALL=1: no fall damage and no cap on planned drops
        boolean freeFall = System.getenv("MCB_CLIENT_FREEFALL") != null;
        if (freeFall) maxFall16 = mcb.bot.Nav.NO_FALL_LIMIT;
        env.setFallDamage(!freeFall);
        if (carryAll) env.level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.BLOCK_DROPS, true, env.server);
        // ---- the supply chests: laid out and filled as for a headless run (same counts), but not known to the bot
        Site dry = new Site(target, ox, oy, oz, null);
        int scaffoldCount = (int) Math.min(64L * 54 * 20, 64 * 27 + target.blocks * 3 + 64L * target.sy * 2);
        int towerCount = (int) Math.min(64L * 54 * 20, 64 * 27 + target.blocks * 3 + 64L * target.sy * 8);
        if (looseSupply >= 0) scaffoldCount = looseSupply;
        if (scaffoldingSupply >= 0) towerCount = scaffoldingSupply;
        if (ground != null) ground.accept(new int[] {ox, oy, oz});
        List<BlockPos> chests = carryAll ? List.of() : placeChests(env, target, dry, ox, oy, oz, scaffoldCount, towerCount);
        // ---- mcbc.Job's layout: the box, the containers, 2 more round them, then a margin of 6
        int x0 = ox, z0 = oz, x1 = ox + target.sx - 1, z1 = oz + target.sz - 1;
        List<Container> containers = new ArrayList<>();
        for (BlockPos p : chests) {
            Container c = new Container();
            c.pos = p;
            BlockState s = env.level.getBlockState(p);
            if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE) c.other = p.relative(ChestBlock.getConnectedDirection(s));
            containers.add(c);
            x0 = Math.min(x0, p.getX() - 2); z0 = Math.min(z0, p.getZ() - 2); x1 = Math.max(x1, p.getX() + 2); z1 = Math.max(z1, p.getZ() + 2);
            if (c.other != null) { x0 = Math.min(x0, c.other.getX() - 2); z0 = Math.min(z0, c.other.getZ() - 2); x1 = Math.max(x1, c.other.getX() + 2); z1 = Math.max(z1, c.other.getZ() + 2); }
        }
        int m = mcb.bot.ModView.siteMargin(chests.isEmpty());
        int gx0 = x0 - m, gz0 = z0 - m, gx1 = x1 + m, gz1 = z1 + m;
        int top = Math.min(8, env.level.getMaxY() - (oy + target.sy));
        int gy1 = oy - 1 + target.sy + 1 + Math.max(0, top) - 1;
        int gy0 = Math.min(oy - 1, Math.max(env.level.getMinY(), oy - mcb.bot.ModView.siteDepth(chests.isEmpty())));
        for (Container c : containers) findAccess(env, c, gx0, gz0, gx1, gz1, oy);
        int pm = killAtPlaced >= 0 ? 18 : 2;   // (a death: the wider pickup grid's chunks too)
        env.pinSite(gx0 - pm, gz0 - pm, gx1 + pm, gz1 + pm, ox, oz - 2);
        int seed = System.getenv("MCB_SEED") == null ? 0 : Integer.parseInt(System.getenv("MCB_SEED"));
        DetRand.resetEntityIds(DetRand.PLAYER_IDS);   // (MCB_DETRAND, see there)
        BotClient client = env.join("Bot" + (ox / 64), ox + 0.5 + Math.floorMod(seed, Math.max(1, Math.min(target.sx, 12))), oy, oz - 2 + 0.5);
        DetRand.reset(env, client, seed);   // MCB_DETRAND: drops repeat (no-op otherwise)
        if (carryAll) {
            List<ItemStack> all = new ArrayList<>();
            if (carried != null) for (var e : carried.entrySet()) addStacks(all, e.getKey(), e.getValue());
            else {
            addStacks(all, looseKind != null ? looseKind : mcb.mc.BlockFacts.item(dry.scaffoldItem), scaffoldCount);
            addStacks(all, Items.SCAFFOLDING, towerCount);
            for (Map.Entry<Integer, Integer> e : dry.requirements().entrySet()) addStacks(all, mcb.mc.BlockFacts.item(e.getKey()), e.getValue());
            }
            if (startAt != null) client.adminTeleport(ox + startAt[0], oy + startAt[1], oz + startAt[2]);
            for (ItemStack st : all) if (!client.player.getInventory().add(st)) throw new IllegalStateException("more than the bot can carry");
        }
        if (MOBS != null) mobWorld(env, client);
        for (int i = 0; i < 3; i++) client.tick();
        client.clearChanges();
        // ---- the grid from the world (mcbc.Job.run)
        int nx = gx1 - gx0 + 1, nz = gz1 - gz0 + 1, ny = gy1 - gy0 + 1;
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        Grid grid = new Grid(ox, oy, oz, target.sx, target.sy, target.sz, target.ids, gx0, gy0, gz0, nx, nz, ny, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), false);
        var level = env.level;
        grid.outside = (x, y, z) -> {
            if (!BotClient.loaded(level, x, z)) return stone;
            int id = Block.getId(level.getBlockState(new BlockPos(x, y, z)));
            return StateInfo.air[id] ? 0 : id;
        };
        readGrid(level, grid, gy0 + 1, gy1, gx0, gz0, gx1, gz1, stone);
        client.clearChanges();
        client.takeLoadedChunks();
        DetRand.resetEntityIds(DetRand.ITEM_IDS);   // MCB_DETRAND: entity ids independent of earlier builds in this JVM (no-op otherwise)
        // ---- read the containers
        Site site0 = new Site(target, ox, oy, oz, carried(client));
        for (Container c : containers) {
            Site.Stock st = new Site.Stock(mcb.build.ItemInfo.AIR, 0, c.pos.getX(), c.pos.getY(), c.pos.getZ(), 0);
            st.ax = c.ax; st.ay = c.ay; st.az = c.az; st.px = c.px; st.py = c.py; st.pz = c.pz;
            site0.stock.add(st);
            site0.containerBlocks.add(c.pos.asLong());
            if (c.other != null) site0.containerBlocks.add(c.other.asLong());
        }
        if (containers.isEmpty()) {   // (mcbc.Job.addPlaceholders: the start cell stands in for the supply place)
            BlockPos at = client.player.blockPosition();
            Site.Stock st = new Site.Stock(mcb.build.ItemInfo.AIR, 0, at.getX(), at.getY(), at.getZ(), 0);
            st.ax = at.getX(); st.ay = at.getY(); st.az = at.getZ(); st.px = at.getX() + 0.5; st.py = at.getY(); st.pz = at.getZ() + 0.5;
            site0.stock.add(st);
        }
        Builder reader = ClientPlanner.builder(client, grid, site0, oracle, maxFall16);
        reader.maxTicks = Long.MAX_VALUE;
        if (beforeSurvey != null) beforeSurvey.accept(client, reader);
        reader.survey();
        out.surveyFailures = reader.surveyFailures.size();
        Map<Integer, Integer> have = carried(client);
        for (Site.Stock s : site0.stock) if (s.count > 0) have.merge(s.item, s.count, Integer::sum);
        Site site = new Site(target, ox, oy, oz, have);
        site.stock.addAll(site0.stock);
        site.containerBlocks.addAll(site0.containerBlocks);
        // ---- build
        Builder[] cur = { null };
        boolean[] killed = { false };
        if (killAtPlaced >= 0) client.afterTick = () -> {
            // the death: after a tick in which the count reached killAtPlaced, /kill (vanilla death drops)
            if (killed[0] || cur[0] == null || cur[0].placed < killAtPlaced) return;
            killed[0] = true;
            out.diedAt = new int[] { (int) Math.floor(client.x()), (int) Math.floor(client.y()), (int) Math.floor(client.z()) };
            client.player.kill(env.level);
        };
        mcb.bot.Body.hurtWhy = () -> { var ds = client.player.getLastDamageSource(); return ds == null ? "?" : ds.getMsgId(); };
        // MCB_REPLAY: traced from the main planner's start (after the survey); not with a scripted death (killAtPlaced)
        TraceWriter tw = null;
        if (TraceWriter.ON && killAtPlaced < 0) { tw = new TraceWriter(env, client, site, target, grid); client.addTap(tw); mcb.bot.Trace.sink = tw; mcb.bot.Trace.full = TraceWriter.FULL; }
        Builder b = build(client, grid, site, client, out, cur);
        long ticks0 = 0, placed0 = 0, broken0 = 0, trips0 = 0;
        client.afterTick = null;
        if (MOBS != null) System.out.printf(java.util.Locale.ROOT, "MOBS %s hurt %d lost %.1f lowest %.1f by %s back %d charges %d rests %d shelters %d (%d ticks) offmap %d pitstuck %d food %d clock %d%n", MOBS, hurt, lost, lowest, by, Builder.backSteps, Builder.charges, Builder.rests, Builder.shelters, Builder.shelterTicks, Builder.offMap, Builder.stuckInHole, client.player.getFoodData().getFoodLevel(), env.clockTicks());
        if (killed[0]) {
            // ---- doImmediateRespawn: alive again at the start spot, with nothing
            ticks0 = b.ticks; placed0 = b.placed; broken0 = b.broken; trips0 = b.trips;
            try {
                java.lang.reflect.Field dead = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("dead");
                dead.setAccessible(true);
                dead.setBoolean(client.player, false);
                // (the server's respawn clears this; until then it takes no clicks from the player)
                java.lang.reflect.Field w = net.minecraft.server.network.ServerGamePacketListenerImpl.class.getDeclaredField("waitingForRespawn");
                w.setAccessible(true);
                w.setBoolean(client.player.connection, false);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            client.player.deathTime = 0;
            client.player.setHealth(client.player.getMaxHealth());
            client.player.getInventory().clearContent();
            client.adminTeleport(ox + 0.5, oy, oz - 2 + 0.5);
            // (as the real client says once the respawned world is shown; the server ignores its clicks till then)
            client.player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
            for (int i = 0; i < 45; i++) client.tick();
            if (Boolean.getBoolean("mcb.verbose")) System.out.println("REVIVED alive=" + client.player.isAlive() + " loaded=" + client.player.connection.hasClientLoaded() + " hp=" + client.player.getHealth() + " mode=" + client.player.gameMode() + " removed=" + client.player.isRemoved() + " pos=" + client.x() + "," + client.y() + "," + client.z() + " dead=" + client.dead());
            // ---- mcbc.Job.run again: the site, the dropped items, the containers, the start check
            readGrid(level, grid, gy0 + 1, gy1, gx0, gz0, gx1, gz1, stone);
            client.clearChanges();
            client.takeLoadedChunks();
            Site s0 = new Site(target, ox, oy, oz, carried(client));
            for (Site.Stock st : site0.stock) {
                Site.Stock n = new Site.Stock(mcb.build.ItemInfo.AIR, 0, st.chestX, st.chestY, st.chestZ, 0);
                n.ax = st.ax; n.ay = st.ay; n.az = st.az; n.px = st.px; n.py = st.py; n.pz = st.pz;
                if (s0.stock.stream().noneMatch(o -> o.chestX == n.chestX && o.chestY == n.chestY && o.chestZ == n.chestZ)) s0.stock.add(n);
            }
            s0.containerBlocks.addAll(site0.containerBlocks);
            // (mcbc.Job: the pickup on a grid wider by DEATH_MARGIN; the build's grid read again after it)
            int dm = NO_CLIMB_PICKUP ? 0 : 16, dr = NO_CLIMB_PICKUP ? 12 : 18;
            Grid pg = new Grid(ox, oy, oz, target.sx, target.sy, target.sz, target.ids, gx0 - dm, gz0 - dm, nx + 2 * dm, nz + 2 * dm, ny, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), false);
            pg.outside = grid.outside;
            readGrid(level, pg, oy, gy1, gx0 - dm, gz0 - dm, gx1 + dm, gz1 + dm, stone);
            client.clearChanges();
            Builder r2 = ClientPlanner.builder(client, pg, s0, oracle, maxFall16);
            r2.maxTicks = Long.MAX_VALUE;
            out.pickedUp = r2.pickUpAround(out.diedAt[0], out.diedAt[1], out.diedAt[2], dr, 5000);
            out.lyingAfter = 0;
            int[] li = client.lyingItems(96);
            for (int k = 4; k < li.length; k += 5) out.lyingAfter += li[k];
            if (Boolean.getBoolean("mcb.verbose")) for (int k = 0; k + 4 < li.length; k += 5)
                System.out.println("LYING " + (li[k] - ox) + "," + (li[k + 1] - oy) + "," + (li[k + 2] - oz) + " " + mcb.mc.BlockFacts.item(li[k + 3]) + " x" + li[k + 4] + " died@" + (out.diedAt[0] - ox) + "," + (out.diedAt[1] - oy) + "," + (out.diedAt[2] - oz) + " bot@" + (client.x() - ox) + "," + (client.y() - oy) + "," + (client.z() - oz));
            r2.survey();
            Map<Integer, Integer> have2;
            Site site2;
            List<String> shortList;
            for (int attempt = 0; ; attempt++) {
                have2 = carried(client);
                for (Site.Stock st : s0.stock) if (st.count > 0) have2.merge(st.item, st.count, Integer::sum);
                site2 = new Site(target, ox, oy, oz, have2);
                site2.stock.addAll(s0.stock);
                site2.containerBlocks.addAll(s0.containerBlocks);
                Map<Integer, Integer> need = site2.stillNeeded(mcb.mc.Convert.view(level));
                shortList = new ArrayList<>();
                for (var e : need.entrySet()) { int h = have2.getOrDefault(e.getKey(), 0); if (h < e.getValue()) shortList.add((e.getValue() - h) + " " + mcb.mc.BlockFacts.item(e.getKey())); }
                int loose = have2.getOrDefault(site2.scaffoldItem, 0), tower = have2.getOrDefault(mcb.build.ItemInfo.SCAFFOLDING, 0);
                if (loose < 32) shortList.add((32 - loose) + " loose");
                if (tower < 16) shortList.add((16 - tower) + " scaffolding");
                // (mcbc.Job) short, and some of what was dropped still lies there: climb to it
                if (shortList.isEmpty() || attempt > 0 || NO_CLIMB_PICKUP || r2.lyingAround(out.diedAt[0], out.diedAt[1], out.diedAt[2], dr) == 0) break;
                out.climbPicked = r2.pickUpAroundClimbing(out.diedAt[0], out.diedAt[1], out.diedAt[2], dr, 5000);
                if (out.climbPicked == 0) break;
            }
            readGrid(level, grid, gy0 + 1, gy1, gx0, gz0, gx1, gz1, stone);
            client.clearChanges();
            client.takeLoadedChunks();
            out.climbLeft = out.climbPicked < 0 ? -1 : r2.scaffoldLeft();
            out.restart = shortList.isEmpty() ? "" : "short of " + String.join(", ", shortList);
            if (shortList.isEmpty()) b = build(client, grid, site2, client, out, cur);
            else b.status = "not started again: " + out.restart;
        }
        if (afterBuild != null && b.status.equals("done")) afterBuild.accept(client, b, site);
        out.status = b.status;
        lastStats = mcb.bot.ModView.supplyStats(b) + " " + java.util.Arrays.toString(b.pickWhy);
        out.ticks = ticks0 + b.ticks; out.placed = placed0 + b.placed; out.broken = broken0 + b.broken; out.trips = trips0 + b.trips;
        out.scaffoldPlaced = b.scaffoldPlaced; out.scaffoldLeft = b.scaffoldLeft();
        out.ladder = new long[] { b.scaffoldRemoved, b.looseOut, b.freed, b.freedUp, b.freedDown, b.scaffoldPeak };
        out.skips = b.skipReasons.toString();
        { StringBuilder sb = new StringBuilder(); for (var e : b.tickUse.entrySet()) sb.append(e.getKey().replace(' ', '_').replace(':', '_')).append(':').append(e.getValue()).append(','); sb.append(b.scafCounters()); if (b.hurtLog.length() > 0) sb.append("hurtlog:").append(b.hurtLog); if (b.pauseLog.length() > 0) sb.append(" pauselog:").append(b.pauseLog); BuildRun.lastActs = sb.toString(); }
        out.refusedBreaks = b.refusedBreaks; out.fallBreaksRefused = b.fallBreaksRefused; out.died = b.died;
        out.trace = client.trace;
        if (tw != null) try { tw.botDone(b, null); } catch (Throwable e) { tw = tw.drop("botDone", e); }
        for (int i = 0; i < 5; i++) { env.tickServer(); if (tw != null) try { tw.settleTick(); } catch (Throwable e) { tw = tw.drop("settleTick", e); } }
        char[] snap = site.snapshot(mcb.mc.Convert.view(env.level));
        mcb.mc.GameSurvival surv = new mcb.mc.GameSurvival(env.level);
        // (judge parity 12-12) the layer above the box, as SurvivalRun gives it (the Q9 soil rules read it); none above the build height
        char[] above = env.level.isOutsideBuildHeight(site.oy + target.sy) ? null : site.aboveLayer(mcb.mc.Convert.view(env.level));
        out.judge = Judge.judge(target, snap, surv, above, site.grassReach(snap, mcb.mc.Convert.view(env.level)));
        if (tw != null) try { tw.judged(out.judge, snap, surv); } catch (Throwable e) { tw = tw.drop("judged", e); }
        if (tw != null) {
            if (TraceWriter.deferWrite) TraceWriter.pending = tw;
            else try { tw.write(null, null, new java.util.HashMap<>(java.util.Map.of("runner", "ClientRun"))); } catch (Throwable e) { TraceWriter.failed("trace not written", e); }
        }
        env.server.getPlayerList().remove(client.player);
        env.wipe(grid.x0, oy, grid.z0, grid.x0 + grid.nx - 1, oy + grid.ny, grid.z0 + grid.nz - 1);
        for (int i = 0; i < 3; i++) env.tickServer();
        env.unpinSite();
        env.setFallDamage(false);
        return out;
    }

    private static Builder build(BotClient bc, Grid grid, Site site, BotClient client, Outcome out, Builder[] cur) {
        Builder b = ClientPlanner.builder(bc, grid, site, oracle, maxFall16);
        cur[0] = b;
        b.verbose = Boolean.getBoolean("mcb.verbose");
        b.maxTicks = Long.getLong("ticks", 48L * 3600 * 20);   // (hugefix: -Dticks=)
        if (MOBS != null) {
            b.foods.add(Item.getId(Items.GOLDEN_CARROT)); b.foods.add(Item.getId(Items.COOKED_BEEF));
            b.pickKit(); b.bareHands = b.backStep = b.meetCreepers = true;
            b.hideAtNight = !"none".equals(MOBS);
            watched = b;
        }
        b.shortage = owner == null ? item -> false : item -> owner.test(client, item);
        try {
            b.clearBox(i -> {
                int w = grid.cur[i];
                float h = StateInfo.destroyTime[w];
                int bt = h < 0 ? -1 : (int) Math.ceil(h * (StateInfo.needsTool[w] ? 100 : 30) * 1.05f) + 1;
                if (bt < 0 || bt > 200) return false;
                if (!grid.inBox(grid.xOf(i), grid.yOf(i), grid.zOf(i))) return false;
                if (mcb.mc.BlockFacts.state(w).getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) return false;
                return !site.containerBlocks.contains(BlockPos.asLong(grid.xOf(i), grid.yOf(i), grid.zOf(i)));
            });
            b.run();
        } catch (RuntimeException e) {
            b.status = "crash: " + e;
        }
        return b;
    }

    private static void readGrid(net.minecraft.server.level.ServerLevel level, Grid grid, int oy, int gy1, int gx0, int gz0, int gx1, int gz1, int stone) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int y = oy - 1; y <= gy1; y++) for (int z = gz0; z <= gz1; z++) for (int x = gx0; x <= gx1; x++) {
            int id = BotClient.loaded(level, x, z) ? Block.getId(level.getBlockState(q.set(x, y, z))) : stone;
            grid.cur[grid.idx(x, y, z)] = (char) (StateInfo.air[id] ? 0 : id);
        }
    }

    static Map<Integer, Integer> carried(BotClient c) {
        Map<Integer, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < 36; i++) { mcb.game.Stack s = c.inventorySlot(i); if (!s.isEmpty()) m.merge(s.getItem(), s.getCount(), Integer::sum); }
        return m;
    }

    /** The depot's chest layout (mcb.env.Depot.setUp), filled the same way; returns the west block of each double chest. */
    static List<BlockPos> placeChests(Env env, Target target, Site dry, int ox, int oy, int oz, int scaffoldCount, int towerCount) {
        Map<Integer, Integer> need = dry.requirements();
        List<ItemStack> stacks = new ArrayList<>();
        addStacks(stacks, mcb.mc.BlockFacts.item(dry.scaffoldItem), scaffoldCount);
        addStacks(stacks, Items.SCAFFOLDING, towerCount);
        for (Map.Entry<Integer, Integer> e : need.entrySet()) { int n = e.getValue(); addStacks(stacks, mcb.mc.BlockFacts.item(e.getKey()), exactMaterials ? n : (int) Math.round((n + Math.max(4, n / 20)) * materialShare)); }
        mcb.env.Depot.addBoxSupply(stacks);   // (logistics: MCB_SHULKER boxes, MCB_BOXTOOL tools; after the materials)
        int perChest = 45, perStack = perChest * STACK_HEIGHT;
        int chestStacks = Math.max(1, (stacks.size() + perStack - 1) / perStack);
        int depotCols = Math.max(3, Math.min(24, (target.sx + 1) / 2));
        List<BlockPos> out = new ArrayList<>();
        int si = 0;
        for (int k = 0; k < chestStacks; k++) {
            int row = k / depotCols, col = k % depotCols;
            int cx = ox + col * 2, cz = oz - ROW_GAP - row * ROW_PITCH;
            for (int h = 0; h < STACK_HEIGHT && si < stacks.size(); h++) {
                BlockPos west = new BlockPos(cx, oy + h, cz), east = west.east();
                BlockState base = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH);
                env.level.setBlock(west, base.setValue(ChestBlock.TYPE, ChestType.RIGHT), 2);
                env.level.setBlock(east, base.setValue(ChestBlock.TYPE, ChestType.LEFT), 2);
                ChestBlockEntity bw = (ChestBlockEntity) env.level.getBlockEntity(west), be = (ChestBlockEntity) env.level.getBlockEntity(east);
                for (int s = 0; s < perChest && si < stacks.size(); s++, si++) (s < 27 ? bw : be).setItem(s % 27, stacks.get(si).copy());
                out.add(west);
            }
        }
        return out;
    }

    private static void addStacks(List<ItemStack> out, Item item, int count) {
        int max = new ItemStack(item).getMaxStackSize();
        while (count > 0) { int n = Math.min(max, count); out.add(new ItemStack(item, n)); count -= n; }
    }

    /** mcbc.Job.findAccess: a cell beside the container to stand in (floor under it, two free cells), inside the grid,
     *  from which the middle of the container is within reach. */
    static void findAccess(Env env, Container c, int gx0, int gz0, int gx1, int gz1, int oy) {
        var level = env.level;
        BlockPos[] blocks = c.other == null ? new BlockPos[] {c.pos} : new BlockPos[] {c.pos, c.other};
        double best = Double.MAX_VALUE;
        for (BlockPos b : blocks) for (Direction d : Direction.Plane.HORIZONTAL) for (int dy = -1; dy <= 0; dy++) {
            BlockPos s = b.relative(d).above(dy);
            if (s.getX() < gx0 || s.getX() > gx1 || s.getZ() < gz0 || s.getZ() > gz1 || s.getY() < oy - 1) continue;
            BlockState feet = level.getBlockState(s), head = level.getBlockState(s.above()), floor = level.getBlockState(s.below());
            boolean standable = feet.getCollisionShape(level, s).isEmpty() && head.getCollisionShape(level, s.above()).isEmpty()
                && floor.isFaceSturdy(level, s.below(), Direction.UP) && feet.getFluidState().isEmpty();
            if (!standable) continue;
            double ex = s.getX() + 0.5, ey = s.getY() + 1.62, ez = s.getZ() + 0.5;
            double px = b.getX() + 0.5, py = b.getY() + 0.45, pz = b.getZ() + 0.5;
            double dist = Math.sqrt((ex - px) * (ex - px) + (ey - py) * (ey - py) + (ez - pz) * (ez - pz));
            if (dist > 3.6) continue;
            double score = dist + (dy != 0 ? 0.5 : 0) + (s.getY() != oy ? 0.2 : 0);
            if (score < best) { best = score; c.ax = s.getX(); c.ay = s.getY(); c.az = s.getZ(); c.px = px; c.py = py; c.pz = pz; c.reachable = true; }
        }
    }
}
