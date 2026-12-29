package mcb.headless;

import java.nio.file.Paths;
import mcb.bot.Body;
import mcb.bot.Grid;
import mcb.bot.Rules;
import mcb.env.BotClient;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Does the body come to rest in running water shallow enough to stand in (54de4e52 start 4: a stream one wide on ice, 400,000 ticks afloat)?
 * A trough one wide, eight long, a source at its end; the bot is put above the cell n away from the source and settles, five times.
 * One line per place: floor n ticks (of each settle) ground feetY.   java ... mcb.headless.WadeTest [floors] [distances]
 */
public final class WadeTest {
    static Env env;
    static void set(int x, int y, int z, BlockState s) { env.level.setBlock(new BlockPos(x, y, z), s, 3); }
    public static void main(String[] a) throws Exception {
        String fs = a.length > 0 ? a[0] : "stone,ice,hole", ns = a.length > 1 ? a[1] : "0,1,2,3,4,5,6";
        env = Env.boot(Paths.get(System.getenv().getOrDefault("MCB_WORK", "/work/w") + "/tmp/wadetest-" + ProcessHandle.current().pid()));
        int gy = env.level.getMinY();
        while (!env.level.getBlockState(new BlockPos(0, gy, 0)).isAir()) gy++;
        System.out.println("floor\tn\tticks\tground\tfeetY\tz moved");
        int trial = 0;
        for (String floor : fs.split(",")) for (String n : ns.split(",")) { System.out.println(run(floor, Integer.parseInt(n), 64 * trial + 8, 8, gy + 2)); trial++; }
        System.exit(0);
    }
    static String run(String floor, int n, int x, int z0, int y) {
        env.pinSite(x - 8, z0 - 12, x + 8, z0 + 8, x, z0);
        BlockState bed = floor.equals("stone") ? Blocks.STONE.defaultBlockState() : Blocks.BLUE_ICE.defaultBlockState();
        for (int d = -1; d <= 8; d++) for (int dx = -1; dx <= 1; dx++) for (int h = -2; h <= 0; h++)
            if (h < 0 || dx != 0 || d < 0 || d == 8) set(x + dx, y + h, z0 - d, h < 0 && dx == 0 ? bed : Blocks.STONE.defaultBlockState());
        if (floor.equals("hole")) set(x, y - 1, z0 - 3, Blocks.AIR.defaultBlockState());
        set(x, y, z0, Blocks.WATER.defaultBlockState());
        BotClient c = env.join("Bot" + x / 64, x + 0.5, y + 6, z0 + 3.5);
        for (int i = 0; i < 80; i++) c.tick();   // (the water runs)
        Grid g = new Grid(x, y + 300, z0, 1, 1, 1, new char[1], x - 1, z0 - 1, 3, 3, 3, Block.getId(Blocks.STONE.defaultBlockState()), false);
        var level = env.level;
        g.outside = (px, py, pz) -> { int id = Block.getId(level.getBlockState(new BlockPos(px, py, pz))); return mcb.build.StateInfo.air[id] ? 0 : id; };
        Body b = new Body(c, g, Rules.client(56));
        c.player.setPos(x + 0.5, y + 0.3, z0 - n + 0.5);
        for (int i = 0; i < 4 && (i < 2 || c.onGround()); i++) { c.keys(false, false, false, false, true, false, false); b.tick(); }   // (off the ground, as after a dig from under itself)
        c.releaseKeys();
        StringBuilder t = new StringBuilder(), on = new StringBuilder();
        for (int k = 0; k < 5; k++) { long t0 = b.ticks; if (!c.onGround()) b.settle(); t.append(k == 0 ? "" : ",").append(b.ticks - t0); on.append(c.onGround() ? 1 : 0); }
        String row = floor + "\t" + n + "\t" + t + "\t" + on + "\t" + String.format("%.2f", c.y() - y) + "\t" + String.format("%.2f", c.z() - (z0 - n + 0.5));
        env.server.getPlayerList().remove(c.player);
        env.wipe(x - 6, y - 3, z0 - 12, x + 6, y + 8, z0 + 6);
        env.unpinSite();
        return row;
    }
}
