package mcb.headless;

import java.nio.file.Paths;
import mcb.bot.Body;
import mcb.bot.Grid;
import mcb.bot.Rules;
import mcb.env.BotClient;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * (default3 12-13, catch fix step 3) MCB_BLOCKDOWN tested on purpose: the bot stands on a one-block stone ledge of height H
 * over a floor (stone, or a 5x4 field of an odd block as in CatchTest: fence, carpet, stairs, lantern, chain, slab) with
 * 64 moss blocks, and goes down with Body.blockDown toward the drop (east). One line per trial:
 * floor H ok hpLost ticks placed broken netBlocks feetY why.   Run with MCB_HARNESS_FALLS=1.
 *   java ... mcb.headless.DescendTest [heights] [floors]
 */
public final class DescendTest {
    static Env env; static int gy;
    static void set(int x, int y, int z, BlockState s) { env.level.setBlock(new BlockPos(x, y, z), s, 3); }
    public static void main(String[] a) throws Exception {
        String hs = a.length > 0 ? a[0] : "4,5,6,8,10,12,16,24";
        String fs = a.length > 1 ? a[1] : "stone,fence,carpet,stairs,lantern,chain,slab";
        env = Env.boot(Paths.get(System.getenv().getOrDefault("MCB_WORK", "/work/w") + "/tmp/descendtest-" + ProcessHandle.current().pid()));
        env.setFallDamage(true); env.setBlockDrops(true);
        gy = env.level.getMinY();
        while (!env.level.getBlockState(new BlockPos(0, gy, 0)).isAir()) gy++;
        System.out.println("floor\tH\tok\thpLost\tticks\tplaced\tbroken\tnetBlocks\tfeetY\twhy");
        int trial = 0;
        for (String floor : fs.split(",")) for (String h : hs.split(",")) {
            int H = Integer.parseInt(h), x0 = 64 * (trial % 40) + 8, z0 = 64 * (trial / 40) + 8; trial++;
            System.out.println(run(floor, H, x0, z0));
        }
        System.exit(0);
    }
    static String run(String floor, int H, int x0, int z0) {
        env.pinSite(x0 - 8, z0 - 8, x0 + 8, z0 + 8, x0, z0);
        int fy = gy;
        BlockState odd = switch (floor) { case "fence" -> Blocks.OAK_FENCE.defaultBlockState(); case "carpet" -> Blocks.MOSS_CARPET.defaultBlockState();
            case "stairs" -> Blocks.STONE_STAIRS.defaultBlockState(); case "lantern" -> Blocks.LANTERN.defaultBlockState();
            case "chain" -> Blocks.IRON_CHAIN.defaultBlockState(); case "slab" -> Blocks.STONE_SLAB.defaultBlockState(); default -> null; };
        for (int dx = 0; dx <= 4; dx++) for (int dz = -2; dz <= 2; dz++) { set(x0 + dx, fy - 1, z0 + dz, Blocks.STONE.defaultBlockState()); if (odd != null && dx > 0) set(x0 + dx, fy, z0 + dz, odd); }
        int top = fy + H - 1 + (odd != null ? 1 : 0);   // (H to the top of the odd block's cell, as CatchTest)
        for (int y = fy; y <= top; y++) set(x0, y, z0, Blocks.STONE.defaultBlockState());
        BotClient c = env.join("Bot" + (x0 / 64) + "_" + (z0 / 64), x0 + 0.5, top + 1, z0 + 0.5);
        c.player.setHealth(20f);
        c.player.getInventory().setItem(3, new ItemStack(Items.MOSS_BLOCK, 64));
        c.selectSlot(3);
        for (int i = 0; i < 70; i++) c.tick();
        c.player.setHealth(20f);
        c.clearChanges();
        Grid g = new Grid(x0, fy + 300, z0, 1, 1, 1, new char[1], x0 - 1, z0 - 1, 3, 3, 3, Block.getId(Blocks.STONE.defaultBlockState()), false);
        var level = env.level;
        g.outside = (x, y, z) -> { int id = Block.getId(level.getBlockState(new BlockPos(x, y, z))); return mcb.build.StateInfo.air[id] ? 0 : id; };
        Body b = new Body(c, g, Rules.client(56));
        int moss = BuiltInRegistries.ITEM.getId(Items.MOSS_BLOCK);
        float hp0 = c.health(); int n0 = c.count(moss);
        boolean ok; String err = "";
        try { ok = b.blockDown(moss, 1, 0); } catch (Body.OutOfTime e) { ok = false; err = "died"; }
        for (int i = 0; i < 20; i++) b.tick();   // (pick-ups land)
        float lost = hp0 - (c.dead() ? 0 : c.health());
        String row = floor + "\t" + H + "\t" + (ok ? 1 : 0) + "\t" + String.format("%.0f", lost) + "\t" + b.bdTicks + "\t" + b.bdPlaced + "\t" + b.bdBroken + "\t"
            + (n0 - c.count(moss)) + "\t" + String.format("%.2f", c.y() - fy) + "\t" + b.bdWhy + err;
        env.server.getPlayerList().remove(c.player);
        env.wipe(x0 - 6, fy, z0 - 6, x0 + 8, top + 3, z0 + 6);
        env.unpinSite();
        return row;
    }
}
