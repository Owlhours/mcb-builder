package mcb.headless;

import java.nio.file.Paths;
import java.util.Map;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.bot.Rules;
import mcb.build.Site;
import mcb.build.Target;
import mcb.env.BotClient;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Review 14.1 with the game's own physics: a walk without temporary blocks ({@link Builder#walkTo}, as after a death) to the other side of a
 * channel two wide, whose ends can be walked round. {@code dry}: nothing in it; {@code lava}: lava; {@code behind}: dry, a strip one wide, lava
 * behind the strip, the goal on it. One line per case: case, there, jumped over the channel, lowest feet y, health, ticks.
 */
public final class GapLavaTest {
    static final int SX = 13, SY = 6, SZ = 15;
    static Env env;
    public static void main(String[] a) throws Exception {
        env = Env.boot(Paths.get(System.getenv().getOrDefault("MCB_WORK", "/work/w") + "/tmp/gaplava-" + ProcessHandle.current().pid()));
        int gy = env.level.getMinY();
        while (!env.level.getBlockState(new BlockPos(0, gy, 0)).isAir()) gy++;
        System.out.println("case\tthere\tover\tfeetY\thealth\tticks");
        int k = 0;
        for (String c : (a.length > 0 ? a[0] : "dry,lava,behind").split(",")) System.out.println(run(c, 64 * k++ + 8, gy, 8));
        System.exit(0);
    }
    static void set(int x, int y, int z, BlockState s) { env.level.setBlock(new BlockPos(x, y, z), s, 3); }
    static String run(String name, int ox, int oy, int oz) {
        env.pinSite(ox - 8, oz - 8, ox + SX + 8, oz + SZ + 8, ox, oz);
        // two layers of stone, feet at y 2; the channel at x 5 and 6, z 1 to 13, goes down through both
        for (int x = 0; x < SX; x++) for (int z = 0; z < SZ; z++) for (int y = 0; y < 2; y++) set(ox + x, oy + y, oz + z, Blocks.STONE.defaultBlockState());
        for (int z = 1; z < SZ - 1; z++) for (int x = 5; x <= 9; x++) {
            if (x == 7 || x > 7 && !name.equals("behind")) continue;
            boolean lava = name.equals("lava") && x < 7 || x > 7;
            set(ox + x, oy + 1, oz + z, Blocks.AIR.defaultBlockState());
            set(ox + x, oy, oz + z, lava ? Blocks.LAVA.defaultBlockState() : Blocks.AIR.defaultBlockState());
        }
        BotClient c = env.join("Gap" + ox / 64, ox + 2.5, oy + 2, oz + 7.5);
        for (int i = 0; i < 10; i++) c.tick();
        Target target = new Target(new mcb.schem.Schem(SX, SY, SZ, new char[SX * SY * SZ]));
        Grid g = new Grid(ox, oy, oz, SX, SY, SZ, target.ids, 4, 4, 4, 4, Block.getId(Blocks.STONE.defaultBlockState()));
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) {
            int id = Block.getId(env.level.getBlockState(new BlockPos(x, y, z)));
            g.set(x, y, z, mcb.build.StateInfo.air[id] ? 0 : id);
        }
        Builder b = new Builder(c, g, new Site(target, ox, oy, oz, Map.of()), null, Rules.client(56));
        b.verbose = System.getenv("GAP_LOG") != null;
        long t0 = b.ticks, jumps = mcb.bot.Gap.landed + mcb.bot.Gap.missed;
        boolean there = b.walkTo(ox + 7, oy + 2, oz + 7, 200000);
        String row = name + "\t" + there + "\t" + (mcb.bot.Gap.landed + mcb.bot.Gap.missed > jumps) + "\t" + String.format("%.2f", c.y() - oy) + "\t" + c.health() + "\t" + (b.ticks - t0);
        env.server.getPlayerList().remove(c.player);
        env.wipe(ox - 6, oy - 1, oz - 6, ox + SX + 6, oy + 8, oz + SZ + 6);
        env.unpinSite();
        return row;
    }
}
