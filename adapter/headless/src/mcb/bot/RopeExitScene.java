package mcb.bot;

import java.nio.file.Paths;
import java.util.Map;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.env.BotClient;
import mcb.env.Env;
import mcb.env.ServerOracle;
import mcb.schem.Schem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * MCB_ROPEEXIT in a real server world. A stone wall 10 high, a bridge of 16 dirt (the bot's own way, on its rope) from
 * its top over open air outside the box, a chest, and the bot on the ground past the far end with 24 dirt. The rope is taken down: the walk
 * back to its far end fails, the bot climbs back to it, and taking the bridge up from that end leaves it on the wall.
 * OK: the bot ends where a way to the chest is left. Run with MCB_HARNESS_FALLS=1.
 *   java ... mcb.bot.RopeExitScene
 */
public final class RopeExitScene {
    static final int H = 10, LEN = 16, X = 8, Z = 8;

    public static void main(String[] a) throws Exception {
        Sw.clientWorld();
        Env env = Env.boot(Paths.get(System.getenv().getOrDefault("MCB_WORK", "/work/w") + "/tmp/ropeexit-" + ProcessHandle.current().pid()));
        env.setFallDamage(true);
        env.setBlockDrops(true);
        StateInfo.init();
        ServerOracle oracle = new ServerOracle(env);
        int oy = env.level.getMinY();
        while (!env.level.getBlockState(new BlockPos(0, oy, 0)).isAir()) oy++;
        env.pinSite(X - 8, Z - 8, X + LEN + 16, Z + 8, X, Z);
        BlockState stone = Blocks.STONE.defaultBlockState(), dirt = Blocks.DIRT.defaultBlockState();
        // the box: the wall, two thick and three wide, built
        char[] ids = new char[2 * H * 3];
        java.util.Arrays.fill(ids, (char) Block.getId(stone));
        Schem s = new Schem(2, H, 3, ids);
        Target target = new Target(s);
        for (int x = 0; x < 2; x++) for (int y = 0; y < H; y++) for (int z = 0; z < 3; z++) env.level.setBlock(new BlockPos(X + x, oy + y, Z + z), stone, 3);
        int bridgeY = oy + H - 1, bz = Z + 1;
        for (int k = 0; k < LEN; k++) env.level.setBlock(new BlockPos(X + 2 + k, bridgeY, bz), dirt, 3);
        // the chest, and the bot beside it
        int cx = X + 8, cz = Z - 4;
        env.level.setBlock(new BlockPos(cx, oy, cz), Blocks.CHEST.defaultBlockState(), 3);
        BotClient c = env.join("Rope", X + LEN + 2.5, oy, Z + 1.5);
        int item = BuiltInRegistries.ITEM.getId(Items.DIRT);
        c.player.getInventory().setItem(0, new ItemStack(Items.DIRT, 24));
        c.selectSlot(0);
        for (int i = 0; i < 40; i++) c.tick();
        c.player.setHealth(20f);
        c.clearChanges();

        Site site = new Site(target, X, oy, Z, Map.of(item, 64));
        Site.Stock home = new Site.Stock(item, 0, cx, oy, cz, 0);
        home.ax = cx; home.ay = oy; home.az = cz + 1;
        home.px = cx + 0.5; home.py = oy; home.pz = cz + 1.5;
        site.stock.add(home);
        Grid g = new Grid(X, oy, Z, s.sx, s.sy, s.sz, target.ids, 24, 10, 10, 6, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()));
        for (int y = oy; y < oy + H + 5; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++)
            if (g.in(x, y, z)) g.cur[g.idx(x, y, z)] = (char) Block.getId(env.level.getBlockState(new BlockPos(x, y, z)));
        Builder b = new Builder(c, g, site, oracle, Rules.client(48));
        b.maxTicks = 20000;
        b.wallLimitMs = 120_000;
        b.verbose = System.getenv("MCB_VERBOSE") != null;
        for (int k = 0; k < LEN; k++) {
            int x = X + 2 + k, cell = g.idx(x, bridgeY, bz);
            b.scaffold.add(cell);
            b.rope.add(new int[] {Nav.BRIDGE, x - 1, bridgeY + 1, bz, x, bridgeY + 1, bz, cell});
        }
        b.checkScaffold();
        b.nav.climbH = b.climbHNow();   // (as after any route of a run: none has been planned yet)
        boolean homeBefore = b.plainWayOut(b.cx(), b.cy(), b.cz());
        boolean wallBefore = b.plainWayOut(X + 1, bridgeY + 1, bz);
        b.undoRope();
        for (int i = 0; i < 40; i++) b.tick();
        int left = 0;
        for (int k = 0; k < LEN; k++) if (env.level.getBlockState(new BlockPos(X + 2 + k, bridgeY, bz)).is(Blocks.DIRT)) left++;
        boolean out = b.plainWayOut(b.cx(), b.cy(), b.cz());
        System.out.println("way home (nothing new put down) from the chest " + homeBefore + ", from the wall top with the bridge " + wallBefore);
        System.out.println("climbs back " + b.ropeOutClimbs + " (there " + b.ropeOutBack + "); bridge left " + left + "/" + LEN
            + "; bot at x+" + (b.cx() - X) + " y+" + (b.cy() - oy) + " z+" + (b.cz() - Z) + ", ticks " + b.ticks + ", health " + c.health()
            + "; loose " + c.count(item) + "; way home " + out);
        System.out.println(out && b.ropeOutBack > 0 ? "OK" : b.ropeOutBack == 0 ? "NOT REACHED (no climb back)" : "STRANDED");
        System.exit(out && b.ropeOutBack > 0 ? 0 : 1);
    }
}
