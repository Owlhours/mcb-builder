package mcb.headless;

import java.util.ArrayList;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.build.Judge;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.env.BotClient;
import mcb.env.Depot;
import mcb.env.Env;
import mcb.env.Team;
import mcb.schem.Schem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * (multibot experiment) One build by N bots at once, each with its own planner and its own share of the cells, ticking
 * in lock step on one server (see {@link Team}). Site, chests, judge: as {@link BuildRun}. With N = 1 it is
 * BuildRun's run tick for tick, up to the tick limit: there is no staging here ({@link StageRun}, MCB_STAGE), so a build still
 * making progress after 48 hours ends short. To compare with BuildRun rows, run those with MCB_STAGE=off.
 *
 * Splits ({@code split}):
 *  slab   - N slabs across the longer horizontal axis, equal target cells each (static).
 *  slabw  - the same with cells weighted by height (4 + y).
 *  stripe - columns dealt round-robin in bands of {@code band} along the longer axis (static, interleaved).
 * With -Dsteal=true a bot that runs out of work takes over part of a partner's (see steal).
 */
public final class MultiRun {
    public static final class Outcome {
        public Judge.Result judge;
        public String status = "";
        public long ticks, placed, broken, trips, scaffoldPlaced, wallMs, targetBlocks, skipped;
        public long[] botTicks, botCells, botPlaced;
        public long steals, stolenCells, soloRepairs, mainTicks, buildTicks, strays, partnerTemp, adopted;
        public String skipReasons = "";
        /** (round 2) per bot: tick it was "built"; summed repair ticks / solo-pass ticks / barrier wait; split passes; stacks moved */
        public long[] botBuilt;
        public long helps, helped, helpTicks;
        public String lastTail = "";
        /** (endgame experiment) Builder.egStats per bot, joined by | */
        public String eg = "";
        public long shares, sharedCells, shareTicks;
        public long repairTicks, soloRepairTicks, waitTicks, splitRepairs, stacksMoved, splitCells;
    }

    public static Outcome run(Env env, Schem schem, int n, String split, int band, long tickLimit) throws Exception {
        BuildRun.oracle(env);
        StateInfo.init();
        long t0 = System.currentTimeMillis();
        Outcome out = new Outcome();
        Target target = new Target(schem);
        out.targetBlocks = target.blocks;
        int[] sxz = BuildRun.siteXZ(); int ox = sxz[0], oz = sxz[1];   // (combined: MCB_SITE, as BuildRun)
        Site site = new Site(target, ox, Depot.groundTop(env, ox, oz), oz);
        if (!Depot.fitsWorld(env, site)) { out.status = "too tall for the world"; out.judge = Judge.judge(target, new char[target.ids.length]); return out; }
        int scaffoldCount = (int) Math.min(64L * 54 * 20, 64 * 27 + target.blocks * 3 + 64L * target.sy * 2);
        int towerCount = (int) Math.min(64L * 54 * 20, 64 * 27 + target.blocks * 3 + 64L * target.sy * 8);
        int[] owner = null;
        Site[] sites = new Site[n];
        sites[0] = site;
        boolean ownChests = n > 1 && !Boolean.getBoolean("sharedChests");
        if (n > 1) {
            Grid g0 = new Grid(ox, site.oy, oz, target.sx, target.sy, target.sz, target.ids, 6, 6, 6, 1, 0);
            owner = owners(g0, target, n, split, band);
        }
        if (ownChests) {
            for (int k = 1; k < n; k++) sites[k] = new Site(target, ox, site.oy, oz);
            ownDepots(env, sites, target, owner, n);
        } else {
            Depot.setUp(env, site, scaffoldCount, towerCount);
            for (int k = 1; k < n; k++) {
                // a shared ledger (one list) or each bot's own picture of the same chests
                if (Boolean.getBoolean("sharedLedger")) { sites[k] = site; continue; }
                Site sk = sites[k] = new Site(target, ox, site.oy, oz);
                for (Site.Stock st : site.stock) { Site.Stock c = new Site.Stock(st.item, st.count, st.chestX, st.chestY, st.chestZ, st.slot); c.setAccess(st); sk.stock.add(c); }
            }
        }
        for (int k = 1; k < n; k++) { sites[k].depotRows = site.depotRows; sites[k].depotCols = site.depotCols; }
        int depotDepth0 = Site.ROW_GAP + site.depotRows * Site.ROW_PITCH + 2;
        int marginX0 = Math.max(6, site.depotCols * 2 - target.sx + 4);
        env.pinSite(ox - marginX0, oz - depotDepth0, ox + target.sx + marginX0, oz + target.sz + 6, ox, oz - 2);
        int seed = System.getenv("MCB_SEED") == null ? 0 : Integer.parseInt(System.getenv("MCB_SEED"));
        BotClient[] cl = new BotClient[n];
        int x0 = Math.floorMod(seed, Math.max(1, Math.min(target.sx, 12)));
        for (int k = 0; k < n; k++) {
            int dx = k == 0 ? x0 : Math.min(target.sx - 1, x0 + (int) ((long) k * target.sx / n));
            cl[k] = env.join("Bot" + (ox / 64) + (k == 0 ? "" : "_" + k), ox + 0.5 + dx, site.oy, oz - 2 + 0.5);
        }
        for (int i = 0; i < 3; i++) for (BotClient c : cl) c.tick();
        for (BotClient c : cl) c.clearChanges();
        int depotDepth = Site.ROW_GAP + site.depotRows * Site.ROW_PITCH + 2;
        int marginX = Math.max(6, site.depotCols * 2 - target.sx + 4);
        int ground = Block.getId(Blocks.GRASS_BLOCK.defaultBlockState());
        int top = Math.min(8, env.level.getMaxY() - (site.oy + target.sy));
        Builder[] bs = new Builder[n];
        Grid[] gs = new Grid[n];
        for (int k = 0; k < n; k++) {
            gs[k] = new Grid(ox, site.oy, oz, target.sx, target.sy, target.sz, target.ids, marginX, depotDepth, 6, top, ground);
            bs[k] = new Builder(cl[k], gs[k], sites[k], BuildRun.oracle(env));
            bs[k].maxTicks = tickLimit;
            bs[k].wallLimitMs = BuildRun.wallLimitMs;
            bs[k].verbose = Integer.getInteger("mverbose", -1) == k;
        }
        // every bot sees every chest (its own ledger only names its own; the grid would otherwise miss the others')
        if (n > 1) {
            int chest = StateInfo.defaultState("chest");
            for (Site sk : sites) for (Site.Stock st : sk.stock) for (Grid gk : gs) { gk.set(st.chestX, st.chestY, st.chestZ, chest); gk.set(st.chestX + 1, st.chestY, st.chestZ, chest); }
        }
        Grid g = gs[0];
        out.botCells = new long[n];
        if (n > 1) {
            wire(bs, cl, gs, owner, target, ox, oz, ownChests, sites, out);
            final int sx = target.sx;
            for (int c = 0; c < owner.length; c++) for (int y = 0; y < target.sy; y++) {
                int x = c % sx, z = c / sx;
                if (g.tgt[g.idx(ox + x, site.oy + y, oz + z)] != 0) out.botCells[owner[c]]++;
            }
        }
        Team team = new Team(env);
        for (BotClient c : cl) team.add(c);
        final String[] crash = new String[n];
        team.run(k -> {
            try { bs[k].run(); }
            catch (RuntimeException e) { bs[k].status = "crash: " + e; crash[k] = String.valueOf(e); if (System.getenv("MCB_MTRACE") != null) e.printStackTrace(); }
            if (System.getenv("MCB_MTRACE") != null) { StringBuilder inv = new StringBuilder("INV" + k + " t=" + bs[k].ticks + ":"); for (int q = 0; q < 36; q++) { var st = cl[k].inventorySlot(q); if (!st.isEmpty()) inv.append(' ').append(st.getItem()).append('x').append(st.getCount()); } System.err.println(inv); }
            // a bot that is done logs out (it would otherwise stand about, in the way)
            if (!Boolean.getBoolean("stayIn")) env.server.getPlayerList().remove(cl[k].player);
            else while (true) { boolean any = false; for (int j = 0; j < n; j++) if (j != k && (bs[j].status.isEmpty() || bs[j].status.equals("built"))) any = true; if (!any) break; cl[k].tick(); }
        });
        out.botTicks = new long[n]; out.botPlaced = new long[n]; out.botBuilt = new long[n];
        for (int k = 0; k < n; k++) out.botBuilt[k] = bs[k].buildTicks;
        StringBuilder st = new StringBuilder();
        java.util.TreeMap<String, Integer> skips = new java.util.TreeMap<>();
        for (int k = 0; k < n; k++) {
            Builder b = bs[k];
            out.botTicks[k] = b.ticks; out.botPlaced[k] = b.placed;
            out.ticks = Math.max(out.ticks, b.ticks);
            out.strays += b.strays; out.partnerTemp += b.partnerTemp; out.adopted += b.adopted;
            out.mainTicks = Math.max(out.mainTicks, b.mainTicksAt); out.buildTicks = Math.max(out.buildTicks, b.buildTicks);
            out.helpTicks += b.helpTicks; out.shareTicks += b.shareTicks;
            out.repairTicks += b.repairTicks; out.soloRepairTicks += b.soloRepairTicks; out.waitTicks += b.waitTicks; out.splitRepairs += b.splitRepairs;
            out.placed += b.placed; out.broken += b.broken; out.trips += b.trips; out.scaffoldPlaced += b.scaffoldPlaced; out.skipped += b.skippedCells;
            if (k > 0) st.append(',');
            st.append(b.status);
            b.skipReasons.forEach((r, c) -> skips.merge(r, c, Integer::sum));
            if (System.getenv("MCB_MTRACE") != null) System.err.println("BOT" + k + " " + b.status + " ticks=" + b.ticks + " placed=" + b.placed + " broken=" + b.broken + " brk=" + b.BREAK_LOG + " skips=" + b.skipReasons + " | " + b.navStats() + " | " + b.metrics());
        }
        out.status = st.toString();
        { StringBuilder e = new StringBuilder(); for (int k = 0; k < n; k++) { if (k > 0) e.append('|'); e.append(bs[k].egStats()); } out.eg = e.toString(); }
        { // the last bot's tail after "built", by activity
            int L = 0; for (int k = 1; k < n; k++) if (bs[k].ticks > bs[L].ticks) L = k;
            Builder b = bs[L];
            StringBuilder tl = new StringBuilder("bot" + L + ";scaf=" + b.builtScaffold);
            if (b.builtUse != null) {
                java.util.List<java.util.Map.Entry<String, Long>> d = new ArrayList<>();
                for (var e : b.tickUse.entrySet()) { long v = e.getValue() - b.builtUse.getOrDefault(e.getKey(), 0L); if (v > 0) d.add(java.util.Map.entry(e.getKey(), v)); }
                d.sort((p, q) -> Long.compare(q.getValue(), p.getValue()));
                for (int q = 0; q < d.size() && q < 8; q++) tl.append(';').append(d.get(q).getKey()).append('=').append(d.get(q).getValue());
            }
            long sc = 0; for (Builder b2 : bs) sc += b2.builtScaffold;
            tl.append(";allScaf=").append(sc);
            out.lastTail = tl.toString();
        }
        out.skipReasons = skips.toString();
        for (int i = 0; i < 5; i++) env.tickServer();
        char[] snap = site.snapshot(mcb.mc.Convert.view(env.level));
        out.judge = Judge.judge(target, snap, new mcb.mc.GameSurvival(env.level), null, site.grassReach(snap, mcb.mc.Convert.view(env.level)));
        for (BotClient c : cl) if (env.server.getPlayerList().getPlayer(c.player.getUUID()) != null) env.server.getPlayerList().remove(c.player);
        env.wipe(g.x0, site.oy, g.z0, g.x0 + g.nx - 1, site.oy + g.ny, g.z0 + g.nz - 1);
        for (int i = 0; i < 3; i++) env.tickServer();
        env.unpinSite();
        out.wallMs = System.currentTimeMillis() - t0;
        return out;
    }

    /**
     * Each bot gets chests of its own (labelled chests): what its own cells need plus the reserve, and its own
     * temporary blocks and scaffolding, laid out as Depot.setUp lays out one depot (bot 0's stacks first, so with a
     * split across x each bot's chests are roughly in front of its own part).
     */
    public static void ownDepots(Env env, Site[] sites, Target target, int[] owner, int n) {
        int sx = target.sx, sz = target.sz;
        java.util.List<java.util.Map<Integer, Integer>> work = sites[0].sharedWork(owner, n, RES_MIN, RES_FRAC);
        java.util.List<java.util.List<net.minecraft.world.item.ItemStack>> per = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            java.util.Map<Integer, Integer> need = new java.util.LinkedHashMap<>();
            long blocks = 0;
            for (int y = 0, i = 0; y < target.sy; y++) for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++, i++) {
                int id = target.ids[i];
                if (id == 0 || owner[x + z * sx] != k) continue;
                blocks++;
                if (StateInfo.itemCount[id] == 0) continue;
                int it = StateInfo.item[id];
                if (it == mcb.build.ItemInfo.AIR) continue;
                need.merge(it, (int) StateInfo.itemCount[id], Integer::sum);
                int extra = StateInfo.contentItem[id];
                if (extra != mcb.build.ItemInfo.NONE) need.merge(extra, 1, Integer::sum);
            }
            if (MULTI_POUR && k == 0) sites[0].addFluidBuckets(need);
            int scaffoldCount = (int) Math.min(64L * 54 * 20, 64 * 27 + blocks * 3 + 64L * target.sy * 2);
            int towerCount = (int) Math.min(64L * 54 * 20, 64 * 27 + blocks * 3 + 64L * target.sy * 8);
            java.util.List<net.minecraft.world.item.ItemStack> stacks = new ArrayList<>();
            addStacks(stacks, mcb.mc.BlockFacts.item(sites[0].scaffoldItem), scaffoldCount);
            addStacks(stacks, net.minecraft.world.item.Items.SCAFFOLDING, towerCount);
            for (var e : need.entrySet()) { int c = e.getValue(); addStacks(stacks, mcb.mc.BlockFacts.item(e.getKey()), c + Math.max(RES_MIN, (int) (c * RES_FRAC))); }
            for (var e : work.get(k).entrySet()) addStacks(stacks, mcb.mc.BlockFacts.item(e.getKey()), e.getValue());   // (its reserve is in it)
            per.add(stacks);
        }
        int ox = sites[0].ox, oy = sites[0].oy, oz = sites[0].oz;
        int perChest = 45, perStack = perChest * Site.STACK_HEIGHT;
        int total = 0;
        for (var l : per) total += l.size();
        int chestStacks = Math.max(1, (total + perStack - 1) / perStack);
        int depotCols = sites[0].depotCols = Math.max(3, Math.min(24, (sx + 1) / 2));
        sites[0].depotRows = (chestStacks + depotCols - 1) / depotCols;
        int k = 0, si = 0;
        while (k < n && si >= per.get(k).size()) { k++; si = 0; }
        for (int c = 0; c < chestStacks && k < n; c++) {
            int row = c / depotCols, col = c % depotCols;
            int cx = ox + col * 2, cz = oz - Site.ROW_GAP - row * Site.ROW_PITCH;
            for (int h = 0; h < Site.STACK_HEIGHT && k < n; h++) {
                int cy = oy + h;
                net.minecraft.core.BlockPos west = new net.minecraft.core.BlockPos(cx, cy, cz), east = west.east();
                var base = Blocks.CHEST.defaultBlockState().setValue(net.minecraft.world.level.block.ChestBlock.FACING, net.minecraft.core.Direction.SOUTH);
                env.level.setBlock(west, base.setValue(net.minecraft.world.level.block.ChestBlock.TYPE, net.minecraft.world.level.block.state.properties.ChestType.RIGHT), 2);
                env.level.setBlock(east, base.setValue(net.minecraft.world.level.block.ChestBlock.TYPE, net.minecraft.world.level.block.state.properties.ChestType.LEFT), 2);
                var bw = (net.minecraft.world.level.block.entity.ChestBlockEntity) env.level.getBlockEntity(west);
                var be = (net.minecraft.world.level.block.entity.ChestBlockEntity) env.level.getBlockEntity(east);
                for (int s = 0; s < perChest && k < n; s++) {
                    var st = per.get(k).get(si);
                    (s < 27 ? bw : be).setItem(s % 27, st.copy());
                    sites[k].stock.add(new Site.Stock(mcb.mc.BlockFacts.itemId(st.getItem()), st.getCount(), cx, cy, cz, s));
                    si++;
                    while (k < n && si >= per.get(k).size()) { k++; si = 0; }
                }
            }
        }
    }

    /** (round 2) each bot's reserve per kind: max(RES_MIN, RES_FRAC x its need); round 1 = max(4, need/20) */
    static final int RES_MIN = Integer.getInteger("resMin", 4);
    static final double RES_FRAC = Double.parseDouble(System.getProperty("resFrac", "0.05"));

    private static void addStacks(java.util.List<net.minecraft.world.item.ItemStack> out, net.minecraft.world.item.Item item, int count) {
        int max = new net.minecraft.world.item.ItemStack(item).getMaxStackSize();
        while (count > 0) { int c = Math.min(max, count); out.add(new net.minecraft.world.item.ItemStack(item, c)); count -= c; }
    }

    static boolean lastAlongX = true;
    static final int COL_W = Integer.getInteger("colW", 12);
    static final double DIST_W = Double.parseDouble(System.getProperty("distW", "0.5"));
    static final double HIGH_W = Double.parseDouble(System.getProperty("highW", "2"));

    /** Static owners per column; -1 for none (tile split). */
    public static int[] owners(Grid g, Target t, int n, String split, int band) {
        int sx = t.sx, sz = t.sz;
        int[] owner = new int[sx * sz];
        long[] colCells = new long[sx * sz];
        long total = 0;
        for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) {
            long c = 0;
            // slabw: cells weighted by height (a high cell takes a climb or scaffolding: roughly 1 + y/4 times the work)
            for (int y = 0; y < t.sy; y++) if (g.tgt[g.idx(g.ox + x, g.oy + y, g.oz + z)] != 0) c += split.equals("slabw") || split.equals("slabc") ? 4 + y : 4;
            // (round 2) slabc: plus a cost per column (getting there and back: a constant and the distance from the
            // chest side, z) and for every cell above reach from the ground (a tower or scaffolding)
            if (split.equals("slabc") && c > 0) {
                int top = 0;
                for (int y = 0; y < t.sy; y++) if (g.tgt[g.idx(g.ox + x, g.oy + y, g.oz + z)] != 0) top = y;
                c += COL_W + (long) (DIST_W * z) + (long) (HIGH_W * Math.max(0, top - 3));
            }
            colCells[x + z * sx] = c; total += c;
        }
        // the slabs are cut across the longer side; -Daxis=x: always across x, so every bot's slab reaches the front,
        // where the chests are (cut across z, the front slab's walls shut the back slab's bot off from the chests)
        // -Daxis=auto: across x when that still gives every bot 3 columns or more, else across the longer side
        String axis = System.getProperty("axis", "long");
        boolean alongX = axis.equals("x") || (axis.equals("auto") && sx >= 3 * n) || sx >= sz;
        lastAlongX = alongX;
        int len = alongX ? sx : sz, wid = alongX ? sz : sx;
        long[] line = new long[len];
        for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) line[alongX ? x : z] += colCells[x + z * sx];
        int[] lineOwner = new int[len];
        if (split.equals("stripe")) {
            for (int a = 0; a < len; a++) lineOwner[a] = (a / Math.max(1, band)) % n;
        } else { // slab: cut where the running count passes k/n of the total
            long run = 0; int k = 0;
            for (int a = 0; a < len; a++) {
                lineOwner[a] = Math.min(k, n - 1);
                run += line[a];
                while (k < n - 1 && run * n >= total * (k + 1)) k++;
            }
        }
        for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) owner[x + z * sx] = lineOwner[alongX ? x : z];
        return owner;
    }

    /** (MCB_MULTIPOUR=1) With own chests: buckets for the plan's water and lava in bot 0's chests, and one bot pours, the
     *  one that has the solo repair (it takes over every chest, and all its partners are done by then). */
    static final boolean MULTI_POUR = "1".equals(mcb.bot.Sw.env("MCB_MULTIPOUR"));

    /** Gives each bot its share (owner per column), its view of its partners' temporary blocks, the solo repair
     *  (unless -DeachRepairs=true) and work stealing (-Dsteal=true). */
    public static void wire(Builder[] bs, BotClient[] cl, Grid[] gs, int[] owner0, Target target, int ox, int oz, boolean ownChests, Site[] sites, Outcome out) {
        int n = bs.length, sx = target.sx;
        TailBarrier tb = new TailBarrier();
        tb.at = new boolean[n];
        final boolean[] passed = new boolean[n];   // told no by soloRepair: will not repair the whole any more
        final boolean[] solo = new boolean[n];
        for (int k = 0; k < n; k++) {
            final int kk = k;
            final Grid gk = gs[k];
            if (MULTI_POUR && ownChests) bs[k].mayPour = () -> bs[kk].soloRepair == null ? kk == 0 : solo[kk];
            bs[k].mine = i -> { int x = gk.xOf(i) - ox, z = gk.zOf(i) - oz; return x < 0 || z < 0 || x >= sx || z >= target.sz || owner0[x + z * sx] == kk; };
            bs[k].sharedSupply = !ownChests;
            bs[k].teamTemp = i -> { for (int j = 0; j < n; j++) if (j != kk && bs[j].ownsTemp(i)) return true; return false; };
            if (!Boolean.getBoolean("eachRepairs")) bs[k].soloRepair = () -> {
                for (int j = 0; j < n; j++) if (j != kk && !passed[j] && working(bs[j])) { passed[kk] = true; return false; }
                // the last to ask has the repair: partners that were told no may still be pouring (status "built"), so it
                // waits for them before it takes over their chests and temporary blocks
                long w0 = bs[kk].ticks;
                for (int j = 0; j < n; j++) while (j != kk && working(bs[j])) bs[kk].tick();
                bs[kk].waitTicks += bs[kk].ticks - w0;
                bs[kk].mine = null; bs[kk].teamTemp = null;
                for (int j = 0; j < n; j++) if (j != kk) for (int i : bs[j].tempCells()) bs[kk].adoptStray(i);
                // the partners' chests are its now too (what is left in them, as their ledgers say)
                if (ownChests) for (int j = 0; j < n; j++) if (j != kk && sites[j] != sites[kk]) for (Site.Stock st : sites[j].stock) if (st.count > 0) {
                    Site.Stock c = new Site.Stock(st.item, st.count, st.chestX, st.chestY, st.chestZ, st.slot); c.setAccess(st); sites[kk].stock.add(c); st.count = 0;
                }
                solo[kk] = true;
                out.soloRepairs++;
                return true;
            };
            if (Boolean.getBoolean("steal")) bs[k].steal = () -> STEAL2 ? steal2(kk, bs, cl, owner0, target, ox, oz, sites, out) : steal(kk, bs, cl, owner0, target, ox, oz, ownChests, sites, out);
            if (Boolean.getBoolean("share") && ownChests) bs[k].shareTail = () -> steal2(kk, bs, cl, owner0, target, ox, oz, sites, out, true);
            if (Boolean.getBoolean("help")) bs[k].helpClean = () -> help(kk, bs, ox, oz, target, out);
            String tail = System.getProperty("tail", "solo");
            bs[k].ownRepair = tail.contains("own");
            if (tail.contains("split") && ownChests) bs[k].tailSplit = () -> splitTail(kk, bs, cl, owner0, target, ox, oz, sites, out, tb);
        }
    }

    // ------------------------------------------------------------------------------------------- round 2: the tail
    /**
     * (-Dhelp=true) Bot k is through its own end game. The partner with the most scaffolding still standing (at least
     * helpMin pieces, in its end game, not at the chests) hands over the pieces of whole columns (x, z) that stand at
     * least helpDist blocks (horizontally) from it, those nearer to k than to it first, about helpFrac of its pieces.
     */
    /**
     * (-DhelpComp=true) As help, but by whole connected pieces of scaffolding (blocks touching, edges and corners too):
     * one with any block within helpDist (horizontally) of the partner stays its own, the others go - nearest to the
     * helper first - until about helpFrac of its blocks have. So nothing the partner stands on or climbs by now is
     * taken from under it.
     */
    static boolean helpComp(int k, Builder v, Builder me, int dmin, int most, Outcome out) {
        var g = v.g;
        int vx = v.cx(), vz = v.cz(), mx = me.cx(), mz = me.cz();
        it.unimi.dsi.fastutil.ints.IntOpenHashSet left = new it.unimi.dsi.fastutil.ints.IntOpenHashSet(v.tempCells());
        java.util.List<int[]> comps = new ArrayList<>();
        java.util.List<Integer> dist = new ArrayList<>();
        while (!left.isEmpty()) {
            int s0 = left.iterator().nextInt();
            left.remove(s0);
            it.unimi.dsi.fastutil.ints.IntArrayList comp = new it.unimi.dsi.fastutil.ints.IntArrayList();
            comp.add(s0);
            boolean near = false; int dm = Integer.MAX_VALUE;
            for (int q = 0; q < comp.size(); q++) {
                int i = comp.getInt(q), x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
                if (Math.max(Math.abs(x - vx), Math.abs(z - vz)) < dmin) near = true;
                dm = Math.min(dm, Math.max(Math.abs(x - mx), Math.abs(z - mz)));
                for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    if (!g.in(x + dx, y + dy, z + dz)) continue;
                    int j = g.idx(x + dx, y + dy, z + dz);
                    if (left.remove(j)) comp.add(j);
                }
            }
            if (!near) { comps.add(comp.toIntArray()); dist.add(dm); }
        }
        if (comps.isEmpty()) return false;
        Integer[] order = new Integer[comps.size()];
        for (int q = 0; q < order.length; q++) order[q] = q;
        java.util.Arrays.sort(order, (p, q) -> !dist.get(p).equals(dist.get(q)) ? dist.get(p) - dist.get(q) : comps.get(p)[0] - comps.get(q)[0]);
        int want = (int) Math.ceil(most * Double.parseDouble(System.getProperty("helpFrac", "0.5"))), got = 0;
        for (int q : order) {
            if (got >= want) break;
            for (int i : comps.get(q)) { v.dropTemp(i); if (me.g.cur[i] != 0) me.adoptStray(i); got++; }
        }
        out.helps++; out.helped += got;
        return got > 0;
    }

    static boolean help(int k, Builder[] bs, int ox, int oz, Target t, Outcome out) {
        int n = bs.length;
        int best = -1, most = Integer.getInteger("helpMin", 24) - 1;
        for (int j = 0; j < n; j++) if (j != k && bs[j].status.equals("built") && !bs[j].isRestocking() && bs[j].tempCount() > most) { most = bs[j].tempCount(); best = j; }
        if (best < 0) return false;
        Builder v = bs[best], me = bs[k];
        int vx = v.cx(), vz = v.cz(), mx = me.cx(), mz = me.cz();
        int dmin = Integer.getInteger("helpDist", 6);
        java.util.Map<Long, it.unimi.dsi.fastutil.ints.IntArrayList> cols = new java.util.HashMap<>();
        for (int i : v.tempCells()) {
            int x = v.g.xOf(i), z = v.g.zOf(i);
            if (Math.max(Math.abs(x - vx), Math.abs(z - vz)) < dmin) continue;
            cols.computeIfAbsent(((long) x << 32) | (z & 0xffffffffL), q -> new it.unimi.dsi.fastutil.ints.IntArrayList()).add(i);
        }
        if (Boolean.getBoolean("helpComp")) return helpComp(k, v, me, dmin, most, out);
        if (cols.isEmpty()) return false;
        java.util.List<Long> keys = new ArrayList<>(cols.keySet());
        java.util.function.ToIntFunction<Long> score = key -> { int x = (int) (key >> 32), z = (int) (long) key; return Math.max(Math.abs(x - mx), Math.abs(z - mz)) - Math.max(Math.abs(x - vx), Math.abs(z - vz)); };
        keys.sort((p, q) -> { int a = score.applyAsInt(p), b = score.applyAsInt(q); return a != b ? Integer.compare(a, b) : Long.compare(p, q); });
        int want = (int) Math.ceil(most * Double.parseDouble(System.getProperty("helpFrac", "0.5"))), got = 0;
        for (long key : keys) {
            if (got >= want) break;
            for (int i : cols.get(key)) { v.dropTemp(i); if (me.g.cur[i] != 0) me.adoptStray(i); got++; }
        }
        out.helps++; out.helped += got;
        return got > 0;
    }

    static final boolean STEAL2 = Boolean.getBoolean("steal2");
    static final boolean STEAL_RES = !"false".equals(System.getProperty("stealRes"));
    /** The reserve kept on a need of q items of a kind (as the chests were filled: max(resMin, resFrac x q); none on 0). */
    static long reserve(long q) { return q <= 0 ? 0 : Math.max(RES_MIN, (long) (q * RES_FRAC)); }
    /** The tail barrier of one run: who has arrived, and whether the split has been made. */
    static final class TailBarrier { boolean[] at; boolean split; boolean[] share; }

    static boolean working(Builder b) { return b.status.isEmpty() || b.status.equals("built"); }

    /**
     * tail=split: bot k is through its own work (main programme, end game, own repair if asked). It waits until every
     * partner is too (or has stopped), then the first to see that splits what is still bad - by every bot's picture
     * of it, cells missing, wrong or left over - into slabs of columns along the same axis as the first split, by bad
     * cells; each bot's ownership becomes its slab, partners' temporary blocks in it become its own, and stacks of
     * the kinds its slab still takes move to its ledger from partners who do not need them (whole stacks, each on one
     * ledger only). True when k's slab has work.
     */
    static boolean splitTail(int k, Builder[] bs, BotClient[] cl, int[] owner, Target t, int ox, int oz, Site[] sites, Outcome out, TailBarrier tb) {
        int n = bs.length, sx = t.sx, sz = t.sz;
        tb.at[k] = true;
        long w0 = bs[k].ticks;
        while (!tb.split) {
            boolean all = true;
            for (int j = 0; j < n; j++) if (j != k && !tb.at[j] && working(bs[j])) all = false;
            if (all) break;
            bs[k].tick();
        }
        bs[k].waitTicks += bs[k].ticks - w0;
        if (!tb.split) {
            tb.split = true;
            tb.share = new boolean[n];
            java.util.List<Integer> who = new ArrayList<>();
            for (int j = 0; j < n; j++) if (tb.at[j] && bs[j].status.equals("built")) who.add(j);
            // bad cells per column, by the picture of the bot that sees most of them there (pictures differ a little)
            long[] bad = new long[sx * sz];
            long total = 0;
            for (int c = 0; c < sx * sz; c++) {
                int m = 0;
                for (int j : who) m = Math.max(m, bs[j].badIn(ox + c % sx, oz + c / sx));
                bad[c] = m; total += m;
            }
            out.splitCells = total;
            if (total == 0 || who.isEmpty()) return false;
            boolean alongX = lastAlongX;
            int len = alongX ? sx : sz;
            long[] line = new long[len];
            for (int c = 0; c < sx * sz; c++) line[alongX ? c % sx : c / sx] += bad[c];
            int m = who.size();
            int[] lineOwner = new int[len];
            long run = 0; int q = 0;
            for (int a = 0; a < len; a++) {
                lineOwner[a] = who.get(Math.min(q, m - 1));
                run += line[a];
                while (q < m - 1 && run * m >= total * (q + 1)) q++;
            }
            int[] old = owner.clone();
            for (int c = 0; c < sx * sz; c++) owner[c] = lineOwner[alongX ? c % sx : c / sx];
            for (int c = 0; c < sx * sz; c++) if (bad[c] > 0) tb.share[owner[c]] = true;
            // temporary blocks: whoever owns the column now takes down what stands in it
            for (int j : who) for (int i : bs[j].tempCells()) {
                int x = bs[j].g.xOf(i) - ox, z = bs[j].g.zOf(i) - oz;
                if (x < 0 || z < 0 || x >= sx || z >= sz) continue;
                int o = owner[x + z * sx];
                if (o != j) { bs[j].dropTemp(i); bs[o].adoptStray(i); }
            }
            // the bots that stopped (out of time ...): their temporary blocks and stacks go to whoever owns the columns
            for (int j = 0; j < n; j++) if (!who.contains(j)) {
                for (int i : bs[j].tempCells()) { int x = bs[j].g.xOf(i) - ox, z = bs[j].g.zOf(i) - oz; if (x >= 0 && z >= 0 && x < sx && z < sz) bs[owner[x + z * sx]].adoptStray(i); }
            }
            // stock: what each bot's columns take now, against what it carries and its ledger
            java.util.Map<Integer, Integer>[] need = new java.util.HashMap[n];
            for (int j = 0; j < n; j++) need[j] = new java.util.HashMap<>();
            for (int c = 0; c < sx * sz; c++) if (bad[c] > 0) bs[owner[c]].badItems(ox + c % sx, oz + c / sx, need[owner[c]]);
            out.stacksMoved += moveStock(who, bs, cl, sites, need);
            // now every bot's own columns are scanned again for its main programme (repair re-queues what fails)
            for (int j : who) for (int c = 0; c < sx * sz; c++) if (old[c] != owner[c]) {
                if (old[c] == j) bs[j].dropColumn(ox + c % sx, oz + c / sx);
            }
        }
        return tb.share != null && tb.share[k];
    }

    /**
     * Whole stacks move between ledgers so that each bot in who has, per kind, what need says (carried + ledger),
     * taken from bots with more than their own need; each stack stays on one ledger only (no shared slots). Returns
     * the number of stacks moved.
     */
    static int moveStock(java.util.List<Integer> who, Builder[] bs, BotClient[] cl, Site[] sites, java.util.Map<Integer, Integer>[] need) {
        java.util.Set<Integer> kinds = new java.util.HashSet<>();
        for (int j : who) kinds.addAll(need[j].keySet());
        int moved = 0;
        for (int it : kinds) {
            long[] have = new long[bs.length];
            for (int j : who) { have[j] = cl[j].count(it); for (Site.Stock st : sites[j].stock) if (st.item == it && st.count > 0) have[j] += st.count; }
            for (int j : who) {
                long want = need[j].getOrDefault(it, 0) - have[j];
                while (want > 0) {
                    // a donor: the bot with the most beyond its own need, its smallest stack that does not leave it short
                    // (else its largest)
                    Site.Stock best = null; int from = -1;
                    for (int d : who) {
                        if (d == j || sites[d] == sites[j]) continue;
                        long spare = have[d] - need[d].getOrDefault(it, 0);
                        for (Site.Stock st : sites[d].stock) {
                            if (st.item != it || st.count <= 0 || st.count > spare) continue;
                            boolean sBig = st.count >= want, bBig = best != null && best.count >= want;
                            if (best == null || sBig && !bBig || sBig && bBig && st.count < best.count || !sBig && !bBig && st.count > best.count) { best = st; from = d; }
                        }
                    }
                    if (best == null) break;
                    Site.Stock cp = new Site.Stock(best.item, best.count, best.chestX, best.chestY, best.chestZ, best.slot);
                    cp.setAccess(best);
                    sites[j].stock.add(cp);
                    have[j] += best.count; have[from] -= best.count; want -= best.count;
                    best.count = 0;
                    moved++;
                }
            }
        }
        return moved;
    }

    /**
     * (round 2, -Dsteal=true -Dsteal2=true) Work stealing with the stock going along: bot k has nothing of its own left
     * in the main programme. The partner with the most cells still to do (at least stealMin; in its main programme;
     * not at the chests just now) hands over about half of them - the columns nearer to k than to itself first, none
     * within 6 blocks of it - and for each column the stacks it takes move from the partner's ledger to k's (whole
     * stacks, on one ledger only; k's own surplus counts first). A column whose kinds cannot go along without leaving
     * the partner short stays.
     */
    static boolean steal2(int k, Builder[] bs, BotClient[] cl, int[] owner, Target t, int ox, int oz, Site[] sites, Outcome out) { return steal2(k, bs, cl, owner, t, ox, oz, sites, out, false); }

    /** tail = true (-Dshare=true): the same in the tail - bot k is through its own end game, and takes over columns
     *  that a partner still in its end game (status built) has cells left in (put off, failed ...), at least shareDist
     *  blocks from where the partner is, about half of them, with their stock. */
    static boolean steal2(int k, Builder[] bs, BotClient[] cl, int[] owner, Target t, int ox, int oz, Site[] sites, Outcome out, boolean tail) {
        int n = bs.length, sx = t.sx;
        int best = -1; long bestLeft = 0;
        long[] left = new long[n];
        for (int c = 0; c < owner.length; c++) {
            int j = owner[c];
            if (j == k || bs[j].isRestocking() || sites[j] == sites[k]) continue;
            if (tail ? !bs[j].status.equals("built") : !bs[j].status.isEmpty() || !bs[j].inMain()) continue;
            left[j] += bs[j].remainingIn(ox + c % sx, oz + c / sx);
        }
        for (int j = 0; j < n; j++) if (j != k && left[j] > bestLeft) { bestLeft = left[j]; best = j; }
        if (best < 0 || bestLeft < (tail ? Integer.getInteger("shareMin", 1) : Integer.getInteger("stealMin", 48))) return false;
        final int j = best;
        int vx = bs[j].cx() - ox, vz = bs[j].cz() - oz, tx = bs[k].cx() - ox, tz = bs[k].cz() - oz;
        java.util.List<int[]> cols = new ArrayList<>();
        for (int c = 0; c < owner.length; c++) {
            if (owner[c] != j) continue;
            int x = c % sx, z = c / sx;
            int r = bs[j].remainingIn(ox + x, oz + z);
            if (r == 0) continue;
            int dv = Math.max(Math.abs(x - vx), Math.abs(z - vz)), dt = Math.max(Math.abs(x - tx), Math.abs(z - tz));
            if (dv < (tail ? Integer.getInteger("shareDist", 8) : 6)) continue;
            cols.add(new int[] {c, dt - dv, r});
        }
        cols.sort((p, q) -> p[1] != q[1] ? p[1] - q[1] : p[0] - q[0]);
        // the victim's remaining need and holdings; the thief's surplus (its holdings beyond its own remaining need)
        java.util.Map<Integer, Integer> vNeed = new java.util.HashMap<>(), tNeed = new java.util.HashMap<>();
        for (int c = 0; c < owner.length; c++) {
            if (owner[c] == j) colItems(bs[j], ox + c % sx, oz + c / sx, vNeed, 1);
            else if (owner[c] == k) colItems(bs[k], ox + c % sx, oz + c / sx, tNeed, 1);
        }
        java.util.Map<Integer, Long> tSpare = new java.util.HashMap<>(), vHave = new java.util.HashMap<>();
        java.util.Map<Integer, java.util.List<Site.Stock>> ledger = new java.util.HashMap<>();
        for (Site.Stock st : sites[j].stock) if (st.count > 0) { ledger.computeIfAbsent(st.item, q -> new ArrayList<>()).add(st); vHave.merge(st.item, (long) st.count, Long::sum); }
        for (var l : ledger.values()) l.sort((p, q) -> p.count - q.count);
        java.util.Set<Site.Stock> moving = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        java.util.Map<Integer, Integer> tStolen = new java.util.HashMap<>();
        long half = tail ? Math.max(1, (long) Math.ceil(bestLeft * Double.parseDouble(System.getProperty("shareFrac", "0.5")))) : bestLeft / 2, moved = 0;
        int ncols = 0;
        for (int[] e : cols) {
            if (moved >= half) break;
            int c = e[0], x = ox + c % sx, z = oz + c / sx;
            java.util.Map<Integer, Integer> col = new java.util.HashMap<>();
            colItems(bs[j], x, z, col, 1);
            java.util.List<Site.Stock> add = new ArrayList<>();
            boolean ok = true;
            for (var ce : col.entrySet()) {
                int it = ce.getKey(), q = ce.getValue();
                long spare = tSpare.computeIfAbsent(it, i2 -> { long h = cl[k].count(i2); for (Site.Stock st : sites[k].stock) if (st.item == i2 && st.count > 0) h += st.count; return h - tNeed.getOrDefault(i2, 0); });
                // (STEAL_RES, on unless -DstealRes=false) both keep a reserve on what they are to build: the thief on
                // what it takes over, the victim on what it keeps (blocks broken by mistake cost stock; drops are off)
                long tRes = STEAL_RES ? reserve(tStolen.getOrDefault(it, 0) + q) : 0;
                long more = q + tRes - spare;
                if (more <= 0) continue;
                // stacks of the victim's, smallest first, while it keeps what its other cells take
                long keepNeed = vNeed.getOrDefault(it, 0) - q;
                if (STEAL_RES) keepNeed += reserve(keepNeed);
                long vh = vHave.getOrDefault(it, 0L) + cl[j].count(it);
                for (Site.Stock st : moving) if (st.item == it) vh -= st.count;
                for (Site.Stock st : ledger.getOrDefault(it, java.util.List.of())) {
                    if (more <= 0) break;
                    if (moving.contains(st) || add.contains(st)) continue;
                    if (vh - st.count < keepNeed) continue;
                    add.add(st); vh -= st.count; more -= st.count;
                }
                if (more > 0) { ok = false; break; }
            }
            if (!ok) continue;
            for (Site.Stock st : add) { moving.add(st); tSpare.merge(st.item, (long) st.count, Long::sum); }
            for (var ce : col.entrySet()) { tSpare.merge(ce.getKey(), (long) -ce.getValue(), Long::sum); vNeed.merge(ce.getKey(), -ce.getValue(), Integer::sum); tStolen.merge(ce.getKey(), ce.getValue(), Integer::sum); }
            owner[c] = k;
            bs[j].dropColumn(x, z);
            bs[k].takeColumn(x, z);
            moved += e[2];
            ncols++;
        }
        if (ncols == 0) return false;
        for (Site.Stock st : moving) {
            Site.Stock cp = new Site.Stock(st.item, st.count, st.chestX, st.chestY, st.chestZ, st.slot);
            cp.setAccess(st);
            sites[k].stock.add(cp);
            st.count = 0;
            out.stacksMoved++;
        }
        if (tail) { out.shares++; out.sharedCells += moved; } else { out.steals++; out.stolenCells += moved; }
        return true;
    }

    /** Steal with shared stacks (default) rather than only where whole stacks can move. */
    static final boolean SHARE_STEAL = !Boolean.getBoolean("moveStacks");
    static boolean alreadyShared(Builder thief, Site.Stock st) {
        for (Site.Stock x : thief.exactStacks) if (x.chestX == st.chestX && x.chestY == st.chestY && x.chestZ == st.chestZ && x.slot == st.slot) return true;
        return false;
    }

    /** Adds what the cells of a column still take (by bot b's picture and ownership) into m. */
    static void colItems(Builder b, int x, int z, java.util.Map<Integer, Integer> m, int sign) {
        var g = b.g;
        for (int y = g.oy; y < g.oy + g.sy; y++) {
            int i = g.idx(x, y, z);
            if (!b.wouldNeed(i)) continue;
            int st = g.tgt[i];
            if (StateInfo.itemCount[st] == 0) continue;
            m.merge(StateInfo.item[st], sign * StateInfo.itemCount[st], Integer::sum);
            int extra = StateInfo.contentItem[st];
            if (extra != mcb.build.ItemInfo.NONE) m.merge(extra, sign, Integer::sum);
        }
    }

    /** Stacks (smallest first) that make at least want, leaving at least keep in the rest; null if there are none. */
    static java.util.List<Site.Stock> pick(java.util.List<Site.Stock> stacks, int want, int keep) {
        if (want <= 0) return new ArrayList<>();
        if (stacks == null) return null;
        long total = 0;
        for (Site.Stock st : stacks) total += Math.max(0, st.count);
        java.util.List<Site.Stock> out = new ArrayList<>();
        long got = 0;
        for (Site.Stock st : stacks) { if (got >= want) break; if (st.count <= 0) continue; out.add(st); got += st.count; }
        if (got < want || total - got < keep) return null;
        return out;
    }

    /**
     * Work stealing: bot k has nothing of its own left in the main programme. The partner with the most cells still
     * to do (at least STEAL_MIN, still in its main programme) gives up about half of them: its columns farthest from
     * where it is now (none within 6 blocks of it), until half its remaining cells are handed over. With chests of
     * their own, the stacks for those cells go along (the victim's ledger entries move to the thief's).
     */
    static boolean steal(int k, Builder[] bs, BotClient[] cl, int[] owner, Target t, int ox, int oz, boolean ownChests, Site[] sites, Outcome out) {
        int n = bs.length, sx = t.sx, sz = t.sz;
        int best = -1; long bestLeft = 0;
        long[] left = new long[n];
        for (int c = 0; c < owner.length; c++) {
            int j = owner[c];
            if (j == k || bs[j].status.length() > 0 || !bs[j].inMain()) continue;
            left[j] += bs[j].remainingIn(ox + c % sx, oz + c / sx);
        }
        for (int j = 0; j < n; j++) if (j != k && left[j] > bestLeft) { bestLeft = left[j]; best = j; }
        int min = Integer.getInteger("stealMin", 48);
        if (best < 0 || bestLeft < min) return false;
        final int j = best;
        int vx = bs[j].cx() - ox, vz = bs[j].cz() - oz;
        java.util.List<int[]> cols = new ArrayList<>();
        for (int c = 0; c < owner.length; c++) {
            if (owner[c] != j) continue;
            int x = c % sx, z = c / sx;
            int r = bs[j].remainingIn(ox + x, oz + z);
            if (r == 0) continue;
            int d = Math.max(Math.abs(x - vx), Math.abs(z - vz));
            if (d < 6) continue;
            cols.add(new int[] {c, d, r});
        }
        cols.sort((p, q) -> q[1] - p[1]);
        long half = bestLeft / 2, moved = 0;
        int ncols = 0;
        // what the victim's cells still take, what it carries, and its ledger (stack sizes per kind, smallest first)
        java.util.Map<Integer, Integer> vNeed = new java.util.HashMap<>(), tNeed = new java.util.HashMap<>();
        java.util.Map<Integer, java.util.List<Site.Stock>> ledger = new java.util.HashMap<>();
        if (ownChests) {
            for (int c = 0; c < owner.length; c++) if (owner[c] == j) colItems(bs[j], ox + c % sx, oz + c / sx, vNeed, 1);
            for (Site.Stock st : sites[j].stock) if (st.count > 0) ledger.computeIfAbsent(st.item, q -> new ArrayList<>()).add(st);
            for (var l : ledger.values()) l.sort((p, q) -> p.count - q.count);
        }
        for (int[] e : cols) {
            if (moved >= half) break;
            int c = e[0], x = ox + c % sx, z = oz + c / sx;
            if (ownChests) {
                // the column goes only if its kinds can go along without leaving the victim short
                java.util.Map<Integer, Integer> col = new java.util.HashMap<>();
                colItems(bs[j], x, z, col, 1);
                boolean ok = true;
                for (var ce : col.entrySet()) {
                    int it = ce.getKey();
                    int want = tNeed.getOrDefault(it, 0) + ce.getValue();
                    int keep = Math.max(0, vNeed.getOrDefault(it, 0) - ce.getValue() - cl[j].count(it));
                    if (pick(ledger.get(it), want, keep) == null) { ok = false; break; }
                }
                if (!ok && !SHARE_STEAL) continue;
                for (var ce : col.entrySet()) { tNeed.merge(ce.getKey(), ce.getValue(), Integer::sum); vNeed.merge(ce.getKey(), -ce.getValue(), Integer::sum); }
            }
            owner[c] = k;
            bs[j].dropColumn(x, z);
            bs[k].takeColumn(x, z);
            moved += e[2];
            ncols++;
        }
        if (ncols == 0) return false;
        if (ownChests) {
            // the victim's stacks of those kinds become shared: the thief gets them on its list too, and both take from
            // them exactly what they want (Supplies.putBack), so neither leaves the other short
            for (var e : tNeed.entrySet()) {
                java.util.List<Site.Stock> l = ledger.get(e.getKey());
                if (l == null) continue;
                for (Site.Stock st : l) {
                    if (st.count <= 0 || bs[j].exactStacks.contains(st) && alreadyShared(bs[k], st)) continue;
                    Site.Stock cp = new Site.Stock(st.item, st.count, st.chestX, st.chestY, st.chestZ, st.slot);
                    cp.setAccess(st);
                    sites[k].stock.add(cp);
                    bs[k].exactStacks.add(cp);
                    bs[j].exactStacks.add(st);
                }
            }
        }
        out.steals++; out.stolenCells += moved;
        return true;
    }
}
