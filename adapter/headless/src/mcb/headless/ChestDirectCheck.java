package mcb.headless;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.env.BotClient;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;

/**
 * (survmid, owner 12-10: MCB_CHESTDIRECT) Does a container click open the INTENDED container, from close, diagonal,
 * far and lower stands, and do the right items move? Run once per arm, as the switches are read from the environment:
 * nothing set (MCB_CHESTDIRECT, the default since 12-11), MCB_CHESTDIRECT=off MCB_CHESTAIM=1 (the aim at the block, q0e3),
 * and MCB_CHESTDIRECT=off alone (the old fixed-point aim, the control). CHESTDIRECT wins over CHESTAIM, so it must be off
 * for the other two.
 * <p>
 * The layout is a hut wall: two chests stacked (the survival hut's far wall, where the old aim opened the upper chest
 * for the lower one), a double chest, a chest under glass (a solid block above a chest stops it opening in vanilla, in
 * every arm), and a barrel. Each container holds one item kind no other container has. For every (container, stand)
 * pair the bot is put on the stand and reads the container as the survival bot does (Supplies.survey: walk, aim, click,
 * read). Then it opens the container again (Supplies.aimContainer and a click), takes slot 0 with a quick move, and
 * the world's container must have lost exactly what the inventory gained.
 * Prints one line per pair and "chestdirect check: PASS n/n" (exit 0) or "FAIL" (exit 1).
 */
public final class ChestDirectCheck {
    record Box(String name, BlockPos pos, BlockPos other, Item[] items) { }

    public static void main(String[] a) throws Exception {
        Path universe = Files.createTempDirectory("mcb-chestdirect-");
        Env env = Env.boot(universe);
        StateInfo.init();
        var level = env.level;
        int ox = 0, oz = 0;
        int oy = level.getMinY();
        { BlockPos.MutableBlockPos g = new BlockPos.MutableBlockPos(ox, oy, oz); while (!level.getBlockState(g).isAir()) g.setY(++oy); }
        int wz = oz + 6;   // the wall line; stands are on its north side (z < wz)
        List<Box> boxes = new ArrayList<>();
        var north = Direction.NORTH;
        // two chests stacked (the hut's far wall)
        BlockPos lo = new BlockPos(ox, oy, wz), up = lo.above();
        level.setBlock(lo, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, north), 3);
        level.setBlock(up, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, north), 3);
        boxes.add(new Box("lower chest of a stack", lo, null, new Item[] {Items.STONE}));
        boxes.add(new Box("upper chest of a stack", up, null, new Item[] {Items.DIRT}));
        // a double chest: left half at x+3 (connects east), right half at x+4
        BlockPos dl = new BlockPos(ox + 3, oy, wz), dr = dl.east();
        level.setBlock(dl, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, north).setValue(ChestBlock.TYPE, ChestType.LEFT), 3);
        level.setBlock(dr, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, north).setValue(ChestBlock.TYPE, ChestType.RIGHT), 3);
        boxes.add(new Box("double chest (left half)", dl, dr, new Item[] {Items.OAK_PLANKS, Items.GLASS}));
        // a chest with a (non-solid) block above
        BlockPos gc = new BlockPos(ox + 7, oy, wz);
        level.setBlock(gc, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, north), 3);
        level.setBlock(gc.above(), Blocks.GLASS.defaultBlockState(), 3);
        boxes.add(new Box("chest under glass", gc, null, new Item[] {Items.SAND}));
        // a barrel
        BlockPos br = new BlockPos(ox + 10, oy, wz);
        level.setBlock(br, Blocks.BARREL.defaultBlockState(), 3);
        boxes.add(new Box("barrel", br, null, new Item[] {Items.COBBLESTONE}));
        // fill: each container its own kind(s); a double chest's two halves each their own
        for (Box b : boxes) {
            fill(level, b.pos, b.items[0]);
            if (b.other != null) fill(level, b.other, b.items[1]);
        }
        // the grid: round the wall, from three below the ground
        int gx0 = ox - 8, gz0 = oz - 4, gx1 = ox + 18, gz1 = wz + 6, y0 = oy - 3, gy1 = oy + 6;
        env.pinSite(gx0 - 2, gz0 - 2, gx1 + 2, gz1 + 2, ox, oz);
        BotClient client = env.join("ChestBot", ox + 0.5, oy, oz + 0.5);
        for (int i = 0; i < 3; i++) client.tick();
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        char[] tgt = new char[1];
        Grid grid = new Grid(ox - 6, oy, oz - 3, 1, 1, 1, tgt, gx0, y0, gz0, gx1 - gx0 + 1, gz1 - gz0 + 1, gy1 - y0 + 1, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), false);
        grid.outside = (x, y, z) -> stone;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int y = y0; y <= gy1; y++) for (int z = gz0; z <= gz1; z++) for (int x = gx0; x <= gx1; x++) {
            int id = Block.getId(level.getBlockState(q.set(x, y, z)));
            grid.cur[grid.idx(x, y, z)] = (char) (StateInfo.air[id] ? 0 : id);
        }
        client.clearChanges();
        client.takeLoadedChunks();
        mcb.env.ServerOracle oracle = new mcb.env.ServerOracle(env);
        // stands: {dx, dy, dz} from the container's column, on the wall's north side
        int[][] stands = { {0, 0, -1}, {1, 0, -1}, {-1, 0, -1}, {0, 0, -2}, {1, 0, -2}, {0, 0, -3}, {0, -1, -1} };
        String[] standNames = { "close", "close diag +x", "close diag -x", "two away", "two away diag", "three away", "below (pit)" };
        int pass = 0, total = 0;
        // the lower stand last: then a pit is dug in front of each container's column (feet one below the ground)
        for (int si = 0; si < stands.length; si++) for (Box b : boxes) {
            int[] s = stands[si];
            if (s[1] < 0) {
                BlockPos pit = new BlockPos(b.pos.getX(), oy - 1, wz - 1);
                if (!level.getBlockState(pit).isAir()) { level.setBlock(pit, Blocks.AIR.defaultBlockState(), 3); grid.cur[grid.idx(pit.getX(), pit.getY(), pit.getZ())] = 0; }
            }
            int sx = b.pos.getX() + s[0], sy = oy + s[1], sz = wz + s[2];
            if (s[1] < 0 && s[0] != 0) continue;
            // the pit stand is a cell whose floor is one below the ground
            if (!level.getBlockState(new BlockPos(sx, sy, sz)).isAir() || !level.getBlockState(new BlockPos(sx, sy + 1, sz)).isAir()) continue;
            total++;
            client.adminTeleport(sx + 0.5, sy, sz + 0.5);
            for (int i = 0; i < 5; i++) client.tick();
            client.clearChanges();
            Site.Stock st = new Site.Stock(mcb.build.ItemInfo.AIR, 0, b.pos.getX(), b.pos.getY(), b.pos.getZ(), 0);
            st.ax = sx; st.ay = sy; st.az = sz;
            st.px = b.pos.getX() + 0.5; st.py = b.pos.getY() + 0.45; st.pz = b.pos.getZ() + 0.5;   // the old fixed point
            Site site = new Site(new mcb.build.Target(new mcb.schem.Schem(1, 1, 1, tgt)), ox - 6, oy, oz - 3, ClientRun.carried(client));
            site.stock.add(st);
            site.containerBlocks.add(b.pos.asLong());
            if (b.other != null) site.containerBlocks.add(b.other.asLong());
            Builder r = ClientPlanner.builder(client, grid, site, oracle, ClientRun.maxFall16);
            r.maxTicks = Long.MAX_VALUE;
            r.survey();
            // 1. what the survey read: exactly this container's kinds
            Map<String, Integer> read = new TreeMap<>();
            for (Site.Stock x : site.stock) if (x.count > 0) read.merge(mcb.build.ItemInfo.name(x.item), x.count, Integer::sum);
            Map<String, Integer> want = new TreeMap<>();
            want.put(name(b.items[0]), 64 * 27);
            if (b.other != null) want.put(name(b.items[1]), 64 * 27);
            boolean surveyOk = r.surveyFailures.isEmpty() && read.equals(want);
            // 2. the items move: open again, quick-move menu slot 0, the world's container lost what the bot gained
            int before = invTotal(client), worldBefore = worldTotal(level, b);
            r.aimContainer(st);
            client.clickUse();
            client.tick();
            for (int w = 0; w < 10 && !client.containerOpen(); w++) client.tick();
            boolean opened = client.containerOpen();
            if (opened) { client.clickSlot(0, 0, mcb.game.SlotClick.QUICK_MOVE); client.tick(); client.tick(); client.closeScreen(); client.tick(); }
            int gained = invTotal(client) - before, lost = worldBefore - worldTotal(level, b);
            java.util.Set<String> kinds = new java.util.TreeSet<>(), allowed = new java.util.TreeSet<>();
            for (int i = 0; i < 36; i++) { var x = client.inventorySlot(i); if (!x.isEmpty()) kinds.add(mcb.build.ItemInfo.name(x.getItem())); }
            for (Item it : b.items) allowed.add(name(it));
            boolean moveOk = opened && gained == 64 && lost == 64 && allowed.containsAll(kinds);
            // put it back for the next stand (admin side: the container(s) refilled, the bot emptied)
            fill(level, b.pos, b.items[0]);
            if (b.other != null) fill(level, b.other, b.items[1]);
            client.player.getInventory().clearContent();
            for (int i = 0; i < 2; i++) client.tick();
            boolean ok = surveyOk && moveOk;
            if (ok) pass++;
            String hit = client.lastHit() == null ? "-" : (client.lastHit().x - b.pos.getX()) + "," + (client.lastHit().y - b.pos.getY()) + "," + (client.lastHit().z - b.pos.getZ()) + " f" + client.lastHit().face;
            System.out.println("chestdirect " + (ok ? "ok  " : "FAIL") + " | " + b.name + " from " + standNames[si] + " (" + (sx - b.pos.getX()) + "," + (sy - b.pos.getY()) + "," + (sz - b.pos.getZ()) + ")"
                + " | read " + read + (r.surveyFailures.isEmpty() ? "" : " failures " + r.surveyFailures) + " | take: opened=" + opened + " took " + kinds + " gained " + gained + " world lost " + lost + " | last hit (rel) " + hit);
        }
        System.out.println("chestdirect counters: directs " + Builder.chestDirects + ", aims " + Builder.chestAims + ", aim fallbacks " + Builder.chestAimFallbacks);
        System.out.println("chestdirect check: " + (pass == total ? "PASS" : "FAIL") + " " + pass + "/" + total
            + " (MCB_CHESTDIRECT=" + mcb.bot.Sw.env("MCB_CHESTDIRECT") + " MCB_CHESTAIM=" + mcb.bot.Sw.env("MCB_CHESTAIM") + ")");
        System.exit(pass == total ? 0 : 1);
    }

    static String name(Item i) { return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).getPath(); }

    static void fill(net.minecraft.server.level.ServerLevel level, BlockPos p, Item item) {
        if (level.getBlockEntity(p) instanceof Container c) for (int i = 0; i < 27; i++) c.setItem(i, new ItemStack(item, 64));
    }

    static int invTotal(BotClient c) { int n = 0; for (int i = 0; i < 36; i++) { var x = c.inventorySlot(i); if (!x.isEmpty()) n += x.getCount(); } return n; }

    static int worldTotal(net.minecraft.server.level.ServerLevel level, Box b) {
        int n = 0;
        for (BlockPos p : b.other == null ? List.of(b.pos) : List.of(b.pos, b.other))
            if (level.getBlockEntity(p) instanceof Container c) for (int i = 0; i < c.getContainerSize(); i++) n += c.getItem(i).getCount();
        return n;
    }

    static int worldCount(net.minecraft.server.level.ServerLevel level, Box b, Item item) {
        int n = 0;
        for (BlockPos p : b.other == null ? List.of(b.pos) : List.of(b.pos, b.other))
            if (level.getBlockEntity(p) instanceof Container c) for (int i = 0; i < c.getContainerSize(); i++) if (c.getItem(i).is(item)) n += c.getItem(i).getCount();
        return n;
    }
}
